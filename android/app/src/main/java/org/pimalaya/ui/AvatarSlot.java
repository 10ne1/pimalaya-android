package org.pimalaya.ui;

import android.content.res.ColorStateList;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import org.pimalaya.R;

/**
 * A row's avatar, one code for every domain (layout/avatar_slot.xml): mail,
 * contacts, calendar entries, tasks and files.
 *
 * <p>The disc in the palette's tones under its letter or a glyph, an ink disc
 * and its check in its place while the row is picked, on the grey its row then
 * takes, at its size. What a row has to mark sits on it, as no row keeps a
 * column for a mark.
 */
public final class AvatarSlot {
    /** How much of an avatar is left on a row stepping back. */
    private static final float BACK_ALPHA = 0.7f;

    private AvatarSlot() {}

    /**
     * Binds the slot inside {@code row}, its disc under {@code letter}.
     *
     * @param letter the disc's letter, empty for none
     * @param seed what the disc's hue is derived from (an address, a card)
     * @param declared a colour the row's owner has (a calendar's), whose hue
     *     wins, or null
     */
    public static void bind(
            Host host,
            View row,
            String letter,
            String seed,
            String declared,
            boolean picked) {
        bind(host, row, letter, 0, seed, declared, picked);
    }

    /**
     * Binds the slot inside {@code row}, {@code glyph} in the letter's place
     * when not 0, drawn in the disc's ink.
     */
    public static void bind(
            Host host,
            View row,
            String letter,
            int glyph,
            String seed,
            String declared,
            boolean picked) {
        row.setActivated(picked);
        TextView disc = row.findViewById(R.id.avatar_disc);
        disc.setText(glyph == 0 ? letter : "");
        Avatar.paint(disc, seed, declared);
        disc.setVisibility(picked ? View.INVISIBLE : View.VISIBLE);

        ImageView mark = row.findViewById(R.id.avatar_glyph);
        mark.setVisibility(glyph == 0 || picked ? View.GONE : View.VISIBLE);
        if (glyph != 0) {
            mark.setImageResource(glyph);
            mark.setImageTintList(
                    ColorStateList.valueOf(Avatar.ink(host, seed, declared)));
        }

        ImageView check = row.findViewById(R.id.avatar_check);
        check.setVisibility(picked ? View.VISIBLE : View.GONE);
        if (picked) {
            check.setImageTintList(ColorStateList.valueOf(host.getColor(R.color.surface)));
        }
    }

    /** Marks a row's avatar unread, over its disc or its check. */
    public static void unread(View row, boolean unread) {
        row.findViewById(R.id.avatar_unread).setVisibility(unread ? View.VISIBLE : View.GONE);
    }

    /**
     * Steps a row's avatar back, as its texts take the secondary tone: a
     * message not downloaded, an entry that is over. A picked row's check and
     * an unread one's badge stay whole.
     */
    public static void back(View row, boolean back) {
        float alpha = back ? BACK_ALPHA : 1f;
        row.findViewById(R.id.avatar_disc).setAlpha(alpha);
        row.findViewById(R.id.avatar_glyph).setAlpha(alpha);
    }
}
