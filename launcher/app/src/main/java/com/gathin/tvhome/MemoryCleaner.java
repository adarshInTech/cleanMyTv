package com.gathin.tvhome;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Environment;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * Inspects real TV RAM and internal storage and cleans cached background user/streaming apps.
 * Drives an inline pill + floating status capsule synced with Choreographer so animations run
 * smoothly even when system animator scales are 0.0, without popup dialogs or header reflow.
 */
final class MemoryCleaner {
    private static final long MIN_SWEEP_MS = 680L;
    private static final long TOAST_FADE_MS = 180L;
    private static final long POP_MS = 240L;
    private static final long HOLD_RESULT_MS = 3200L;
    private static final int DONE_FOCUSED_COLOR = 0xFF059669;
    private static final int DONE_UNFOCUSED_COLOR = 0xFF4ADE80;

    private MemoryCleaner() {}

    private static final String[] PROTECTED_PREFIXES = {
            "com.android.",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.katniss",
            "com.google.android.webview",
            "com.google.android.inputmethod",
            "com.google.android.packageinstaller",
            "com.google.android.permissioncontroller",
            "com.google.android.ext.",
            "com.google.android.apps.mediashell",
            "com.google.android.tv.remote",
            "com.sony.dtv.",
            "com.sonyericsson.",
            "com.sony.huey.",
            "com.mediatek."
    };

    static final class Snapshot {
        final long usedMb;
        final long totalMb;
        final long freeMb;
        final long freeStorageBytes;
        final long totalStorageBytes;

        Snapshot(long usedMb, long totalMb, long freeStorageBytes, long totalStorageBytes) {
            this.usedMb = usedMb;
            this.totalMb = totalMb;
            this.freeMb = Math.max(0L, totalMb - usedMb);
            this.freeStorageBytes = freeStorageBytes;
            this.totalStorageBytes = totalStorageBytes;
        }
    }

    static final class Result {
        final Snapshot before;
        final Snapshot after;
        final int killedCount;
        final long freedMb;

        Result(Snapshot before, Snapshot after, int killedCount) {
            this.before = before;
            this.after = after;
            this.killedCount = killedCount;
            this.freedMb = Math.max(0L, after.freeMb - before.freeMb);
        }
    }

    /** True only for non-core third-party/streaming apps safe to kill in the background. */
    static boolean isSafeToKill(String pkg, String selfPkg) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(selfPkg)) return false;
        if ("android".equals(pkg) || "mtktvapi.agent".equals(pkg)) return false;
        for (String prefix : PROTECTED_PREFIXES) {
            if (pkg.startsWith(prefix)) return false;
        }
        return true;
    }

    static Snapshot readSnapshot(Context ctx) {
        long[] mem = MemInfo.readUsedOfTotalMb();
        long usedMb = 0;
        long totalMb = 0;
        if (mem != null) {
            usedMb = mem[0];
            totalMb = mem[1];
        } else {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(info);
                totalMb = info.totalMem / (1024L * 1024L);
                long freeMb = info.availMem / (1024L * 1024L);
                usedMb = Math.max(0L, totalMb - freeMb);
            }
        }
        File data = Environment.getDataDirectory();
        return new Snapshot(usedMb, totalMb, data.getFreeSpace(), data.getTotalSpace());
    }

    @android.annotation.SuppressLint("QueryPermissionsNeeded")
    static Result cleanNow(Context ctx) {
        Snapshot before = readSnapshot(ctx);
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        int killed = 0;
        if (am != null) {
            String self = ctx.getPackageName();
            PackageManager pm = ctx.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo app : apps) {
                if (!app.enabled || (app.flags & ApplicationInfo.FLAG_STOPPED) != 0) continue;
                if (!isSafeToKill(app.packageName, self)) continue;
                try {
                    am.killBackgroundProcesses(app.packageName);
                    killed++;
                } catch (SecurityException ignored) {
                    // Skip any package the OS protects.
                }
            }
        }
        System.gc();
        try {
            Thread.sleep(120);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Snapshot after = readSnapshot(ctx);
        return new Result(before, after, killed);
    }

    static String formatRowSummary(Context ctx, Result res) {
        String freeGb = formatGb(res.after.freeStorageBytes);
        String totalGb = formatGb(res.after.totalStorageBytes);
        if (res.freedMb > 0) {
            return ctx.getString(R.string.clean_row_done, res.freedMb, res.after.freeMb, freeGb, totalGb);
        }
        return ctx.getString(R.string.clean_row_optimal, res.after.freeMb, freeGb, totalGb);
    }

    static String formatGb(long bytes) {
        return String.format(Locale.getDefault(), "%.1f GB",
                Math.max(0L, bytes) / (1024.0 * 1024 * 1024));
    }

    static void cleanSettingsRow(Activity activity, TextView row) {
        if (Boolean.TRUE.equals(row.getTag(R.id.cleanMemoryChoice))) return;
        row.setTag(R.id.cleanMemoryChoice, Boolean.TRUE);
        row.setText(R.string.clean_cleaning_stats);
        Context appCtx = activity.getApplicationContext();
        new Thread(() -> {
            Result res = cleanNow(appCtx);
            activity.runOnUiThread(() -> {
                row.setTag(R.id.cleanMemoryChoice, Boolean.FALSE);
                if (activity.isFinishing() || activity.isDestroyed()) return;
                row.setText(formatRowSummary(activity, res));
            });
        }, "clean-mem-row").start();
    }

    static PillController attachPill(Activity activity, View pill, ImageView icon,
                                     View toast, ImageView toastIcon, TextView toastText,
                                     Runnable onCleaned) {
        PillController controller = new PillController(
                activity, pill, icon, toast, toastIcon, toastText, onCleaned);
        pill.setOnClickListener(v -> controller.trigger());
        return controller;
    }

    static final class PillController {
        private final Activity activity;
        private final View pill;
        private final ImageView icon;
        private final View toast;
        private final ImageView toastIcon;
        private final TextView toastText;
        private final Runnable onCleaned;
        private final ColorStateList defaultTint;
        private final ColorStateList donePillTint;
        private final ColorStateList doneToastTint;
        private final ColorStateList whiteTint;
        private final float toastSlidePx;

        private boolean cleaning;
        private int generation;
        private long spinStartMs;
        private Result pendingResult;
        private boolean spinFinished;

        private final Runnable spinFrame = new Runnable() {
            @Override
            public void run() {
                if (!cleaning) return;
                long elapsed = SystemClock.uptimeMillis() - spinStartMs;
                float cycle = (elapsed % MIN_SWEEP_MS) / (float) MIN_SWEEP_MS;
                float eased = cycle < 0.5f
                        ? 4f * cycle * cycle * cycle
                        : 1f - (float) Math.pow(-2f * cycle + 2f, 3) / 2f;
                float angle = eased * 720f;
                float pulse = 1f + 0.14f * (float) Math.sin(cycle * Math.PI * 2.0);
                icon.setRotation(angle);
                icon.setScaleX(pulse);
                icon.setScaleY(pulse);
                toastIcon.setRotation(angle * 0.5f);

                if (elapsed <= TOAST_FADE_MS) {
                    float k = Math.min(1f, elapsed / (float) TOAST_FADE_MS);
                    float easeOut = 1f - (1f - k) * (1f - k);
                    toast.setAlpha(easeOut);
                    toast.setTranslationY(toastSlidePx * (1f - easeOut));
                } else if (toast.getAlpha() < 1f) {
                    toast.setAlpha(1f);
                    toast.setTranslationY(0f);
                }

                if (pendingResult != null && elapsed >= MIN_SWEEP_MS) {
                    spinFinished = true;
                    showDone(pendingResult);
                    return;
                }
                icon.postOnAnimation(this);
            }
        };

        private final Runnable fadeOutAction = this::startFadeOut;

        PillController(Activity activity, View pill, ImageView icon,
                       View toast, ImageView toastIcon, TextView toastText, Runnable onCleaned) {
            this.activity = activity;
            this.pill = pill;
            this.icon = icon;
            this.toast = toast;
            this.toastIcon = toastIcon;
            this.toastText = toastText;
            this.onCleaned = onCleaned;
            ColorStateList currentTint = icon.getImageTintList();
            this.defaultTint = currentTint != null ? currentTint
                    : new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_focused}, new int[0]},
                    new int[]{0xFF111111, 0xFFFFFFFF});
            this.donePillTint = new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_focused}, new int[0]},
                    new int[]{DONE_FOCUSED_COLOR, DONE_UNFOCUSED_COLOR});
            this.doneToastTint = ColorStateList.valueOf(DONE_UNFOCUSED_COLOR);
            this.whiteTint = ColorStateList.valueOf(0xFFFFFFFF);
            this.toastSlidePx = 8f * pill.getResources().getDisplayMetrics().density;
            pill.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) { cancel(); }
            });
        }

        void trigger() {
            if (cleaning) return;
            cleaning = true;
            spinFinished = false;
            pendingResult = null;
            final int runId = ++generation;
            pill.removeCallbacks(fadeOutAction);
            icon.removeCallbacks(spinFrame);

            pill.setActivated(true);
            icon.setImageResource(R.drawable.ic_clean);
            icon.setImageTintList(defaultTint);
            icon.setRotation(0f);
            icon.setScaleX(1f);
            icon.setScaleY(1f);

            toastIcon.setImageResource(R.drawable.ic_clean);
            toastIcon.setImageTintList(whiteTint);
            toastIcon.setRotation(0f);
            toastIcon.setScaleX(1f);
            toastIcon.setScaleY(1f);
            toastText.setText(R.string.clean_cleaning_stats);
            toast.setAlpha(0f);
            toast.setTranslationY(toastSlidePx);
            toast.setVisibility(View.VISIBLE);

            spinStartMs = SystemClock.uptimeMillis();
            icon.postOnAnimation(spinFrame);

            Context appCtx = activity.getApplicationContext();
            new Thread(() -> {
                Result res = cleanNow(appCtx);
                activity.runOnUiThread(() -> {
                    if (runId != generation || activity.isFinishing() || activity.isDestroyed()) return;
                    pendingResult = res;
                    long elapsed = SystemClock.uptimeMillis() - spinStartMs;
                    if (elapsed >= MIN_SWEEP_MS && !spinFinished) {
                        spinFinished = true;
                        cleaning = false;
                        icon.removeCallbacks(spinFrame);
                        showDone(res);
                    }
                });
            }, "clean-mem").start();
        }

        private void showDone(Result res) {
            cleaning = false;
            final int runId = generation;
            icon.removeCallbacks(spinFrame);
            icon.setRotation(0f);
            icon.setImageResource(R.drawable.ic_clean_done);
            icon.setImageTintList(donePillTint);

            toast.setAlpha(1f);
            toast.setTranslationY(0f);
            toastIcon.setRotation(0f);
            toastIcon.setImageResource(R.drawable.ic_clean_done);
            toastIcon.setImageTintList(doneToastTint);
            toastText.setText(res.freedMb > 0
                    ? activity.getString(R.string.clean_toast_done, res.freedMb, res.after.freeMb)
                    : activity.getString(R.string.clean_toast_optimal, res.after.freeMb));
            if (onCleaned != null) onCleaned.run();

            final long popStart = SystemClock.uptimeMillis();
            icon.postOnAnimation(new Runnable() {
                @Override
                public void run() {
                    if (runId != generation) return;
                    float t = Math.min(1f, (SystemClock.uptimeMillis() - popStart) / (float) POP_MS);
                    float scale;
                    if (t < 0.6f) {
                        float k = t / 0.6f;
                        scale = 0.55f + (1.20f - 0.55f) * (1f - (1f - k) * (1f - k));
                    } else {
                        float k = (t - 0.6f) / 0.4f;
                        scale = 1.20f - 0.20f * k;
                    }
                    icon.setScaleX(scale);
                    icon.setScaleY(scale);
                    toastIcon.setScaleX(scale);
                    toastIcon.setScaleY(scale);
                    if (t < 1f) icon.postOnAnimation(this);
                    else {
                        icon.setScaleX(1f);
                        icon.setScaleY(1f);
                        toastIcon.setScaleX(1f);
                        toastIcon.setScaleY(1f);
                    }
                }
            });

            pill.removeCallbacks(fadeOutAction);
            pill.postDelayed(fadeOutAction, HOLD_RESULT_MS);
        }

        private void startFadeOut() {
            final int runId = generation;
            final long start = SystemClock.uptimeMillis();
            toast.postOnAnimation(new Runnable() {
                @Override
                public void run() {
                    if (runId != generation || cleaning) return;
                    float t = Math.min(1f, (SystemClock.uptimeMillis() - start) / (float) TOAST_FADE_MS);
                    toast.setAlpha(1f - t);
                    toast.setTranslationY(-toastSlidePx * 0.5f * t);
                    if (t < 1f) {
                        toast.postOnAnimation(this);
                    } else {
                        resetIdle();
                    }
                }
            });
        }

        private void resetIdle() {
            cleaning = false;
            pendingResult = null;
            icon.removeCallbacks(spinFrame);
            pill.setActivated(false);
            icon.setRotation(0f);
            icon.setScaleX(1f);
            icon.setScaleY(1f);
            icon.setImageResource(R.drawable.ic_clean);
            icon.setImageTintList(defaultTint);
            toast.setVisibility(View.GONE);
            toast.setAlpha(0f);
            toast.setTranslationY(0f);
        }

        void cancel() {
            generation++;
            cleaning = false;
            pendingResult = null;
            pill.removeCallbacks(fadeOutAction);
            icon.removeCallbacks(spinFrame);
            resetIdle();
        }
    }
}
