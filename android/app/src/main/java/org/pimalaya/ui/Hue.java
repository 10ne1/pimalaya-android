package org.pimalaya.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import org.pimalaya.R;

/**
 * The eight hues the discs are drawn in ({@link Avatar}), by slot, each named
 * and with the color it is sent to a server as.
 *
 * <p>That color sits well inside its slot of 45 degrees, so a server that
 * rounds it hands the same hue back.
 */
public enum Hue {
    CORAL(R.string.hue_coral, "#E67F60"),
    AMBER(R.string.hue_amber, "#E0C53F"),
    OLIVE(R.string.hue_olive, "#6D9E47"),
    GREEN(R.string.hue_green, "#3C9E70"),
    TEAL(R.string.hue_teal, "#369BA8"),
    BLUE(R.string.hue_blue, "#5E75D1"),
    VIOLET(R.string.hue_violet, "#A670CC"),
    PINK(R.string.hue_pink, "#E0709F");

    /** Its name, as a person reads it. */
    public final int label;

    /** The {@code #RRGGBB} a server is sent. */
    public final String color;

    Hue(int label, String color) {
        this.label = label;
        this.color = color;
    }

    /**
     * The hue a named thing is drawn in, from its {@code declared} color when
     * it has one, else from {@code seed} ({@link Avatar#paint}).
     */
    public static Hue of(String seed, String declared) {
        return values()[Avatar.slot(seed, declared)];
    }

    /** The disc the lists draw it as, without a letter. */
    public Drawable disc(Context context) {
        return Avatar.disc(context, Avatar.fill(context, ordinal()));
    }
}
