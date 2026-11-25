package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BackgroundColorTest {
    @Test public void chosenBackgroundOverridesThemeAndStaysOpaque() {
        assertEquals(0xFF0D1017, Config.chosenBackgroundColor(true, 0xFF0D1017, 0xFF000000));
        assertEquals(0xFF070B14, Config.chosenBackgroundColor(true, 0x00070B14, 0xFF000000));
    }

    @Test public void unsetChoiceKeepsThemeBackground() {
        assertEquals(0xFF000000, Config.chosenBackgroundColor(false, 0xFF0D1017, 0xFF000000));
    }
}
