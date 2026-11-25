package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MemoryCleanerTest {
    @Test public void protectsCoreAndSonyPackages() {
        String self = "com.gathin.tvhome";
        assertFalse(MemoryCleaner.isSafeToKill(self, self));
        assertFalse(MemoryCleaner.isSafeToKill("android", self));
        assertFalse(MemoryCleaner.isSafeToKill("com.android.systemui", self));
        assertFalse(MemoryCleaner.isSafeToKill("com.android.tv.settings", self));
        assertFalse(MemoryCleaner.isSafeToKill("com.google.android.gms", self));
        assertFalse(MemoryCleaner.isSafeToKill("com.sony.dtv.tvx", self));
        assertFalse(MemoryCleaner.isSafeToKill("com.mediatek.network", self));
        assertFalse(MemoryCleaner.isSafeToKill("mtktvapi.agent", self));
    }

    @Test public void allowsBackgroundStreamingAndUserApps() {
        String self = "com.gathin.tvhome";
        assertTrue(MemoryCleaner.isSafeToKill("in.startv.hotstar", self));
        assertTrue(MemoryCleaner.isSafeToKill("com.netflix.ninja", self));
        assertTrue(MemoryCleaner.isSafeToKill("com.google.android.youtube.tv", self));
        assertTrue(MemoryCleaner.isSafeToKill("org.videolan.vlc", self));
        assertTrue(MemoryCleaner.isSafeToKill("com.sonyliv", self));
    }

    @Test public void snapshotAndResultClampNegativeDeltas() {
        MemoryCleaner.Snapshot before = new MemoryCleaner.Snapshot(1400, 1946, 4_000_000_000L, 8_000_000_000L);
        MemoryCleaner.Snapshot afterMoreFree = new MemoryCleaner.Snapshot(1150, 1946, 4_000_000_000L, 8_000_000_000L);
        MemoryCleaner.Result freed = new MemoryCleaner.Result(before, afterMoreFree, 3);
        assertEquals(546L, before.freeMb);
        assertEquals(796L, afterMoreFree.freeMb);
        assertEquals(250L, freed.freedMb);

        MemoryCleaner.Snapshot afterHigherUse = new MemoryCleaner.Snapshot(1450, 1946, 4_000_000_000L, 8_000_000_000L);
        MemoryCleaner.Result nonNegative = new MemoryCleaner.Result(before, afterHigherUse, 0);
        assertEquals(0L, nonNegative.freedMb);
    }
}
