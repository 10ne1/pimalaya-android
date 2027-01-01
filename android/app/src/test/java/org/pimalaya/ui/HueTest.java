package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** The hue a calendar's color is drawn, named and sent as. */
@RunWith(RobolectricTestRunner.class)
public class HueTest {
    @Test
    public void everyColorSentIsDrawnInTheHuePicked() {
        for (Hue hue : Hue.values()) {
            assertEquals(hue, Hue.of("any", hue.color));
        }
    }

    @Test
    public void aColorOfTheServersIsNamedByItsHue() {
        assertEquals(Hue.BLUE, Hue.of("any", "#9a9cff"));
        assertEquals(Hue.TEAL, Hue.of("any", "#4986e7"));
        assertEquals(Hue.CORAL, Hue.of("any", "#ffad46"));
        assertEquals("no hue of its own", Hue.of("any", null), Hue.of("any", "#c2c2c2"));
    }
}
