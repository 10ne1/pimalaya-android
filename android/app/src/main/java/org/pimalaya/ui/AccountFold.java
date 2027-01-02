package org.pimalaya.ui;

import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.pimalaya.R;

/**
 * An account's row over its collections, in a list's filters ({@link
 * FilterPanel}) and in the dialog a collection is picked in ({@link Picker}):
 * its box ticks them all, the rest of it opens and closes them.
 */
final class AccountFold {
    /** The account's row. */
    final LinearLayout row;

    /** Where its collections go, under the row. */
    final LinearLayout under;

    private final Host host;

    /** Null where one collection only is taken. */
    private final ImageView box;

    /** What is taken of the account, under its name. */
    private final TextView taken;

    private final ImageView chevron;

    /**
     * The row of {@code account}, {@code name} showing it, its glyphs {@code
     * start} and {@code end} away from the edges.
     */
    AccountFold(
            Host host,
            String account,
            View name,
            boolean boxed,
            int start,
            int end,
            boolean opened) {
        this.host = host;
        int icon = dimen(R.dimen.item_icon);
        int gap = dimen(R.dimen.item_padding);

        row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dimen(R.dimen.item_height));
        row.setBackgroundResource(host.ui.resolveAttr(android.R.attr.selectableItemBackground));
        row.setPaddingRelative(boxed ? 0 : start, 0, end, 0);

        if (boxed) {
            // NOTE: the box takes the row's padding, so a finger has room on
            // it.
            box = new ImageView(host);
            box.setScaleType(ImageView.ScaleType.CENTER);
            box.setPaddingRelative(start, 0, gap, 0);
            box.setContentDescription(host.getString(R.string.filter_tick_all, account));
            box.setBackgroundResource(
                    host.ui.resolveAttr(android.R.attr.selectableItemBackgroundBorderless));
            row.addView(
                    box,
                    new LinearLayout.LayoutParams(
                            start + icon + gap, dimen(R.dimen.item_height)));
        } else {
            box = null;
        }

        taken = new TextView(host);
        taken.setSingleLine(true);
        taken.setEllipsize(android.text.TextUtils.TruncateAt.END);
        taken.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        taken.setTextColor(host.resolveColor(android.R.attr.textColorSecondary));
        taken.setVisibility(View.GONE);
        LinearLayout text = new LinearLayout(host);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(name);
        text.addView(taken);
        row.addView(
                text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        chevron = new ImageView(host);
        chevron.setImageTintList(
                ColorStateList.valueOf(host.resolveColor(android.R.attr.textColorSecondary)));
        row.addView(chevron, new LinearLayout.LayoutParams(icon, icon));

        under = new LinearLayout(host);
        under.setOrientation(LinearLayout.VERTICAL);
        under.setVisibility(opened ? View.VISIBLE : View.GONE);
        point(opened);
    }

    /** Runs {@code tick} at a tap on the box. */
    void onTick(Runnable tick) {
        box.setOnClickListener(view -> tick.run());
    }

    /** Shows {@code ticked} of the account's {@code all} collections ticked. */
    void ticked(int ticked, int all) {
        FilterPanel.Box.of(ticked, all).draw(host, box);
        taken(ticked == 0 ? null : host.getString(R.string.filter_count_of, ticked, all));
    }

    /** Says what is taken of the account under its name, nothing for null. */
    void taken(CharSequence what) {
        taken.setText(what);
        taken.setVisibility(what == null ? View.GONE : View.VISIBLE);
    }

    boolean opened() {
        return under.getVisibility() == View.VISIBLE;
    }

    /** Points the chevron, which says what a tap on the row does. */
    void point(boolean opened) {
        chevron.setImageResource(opened ? R.drawable.ic_expand_less : R.drawable.ic_expand_more);
        chevron.setContentDescription(
                host.getString(opened ? R.string.filter_fold : R.string.filter_unfold));
    }

    private int dimen(int id) {
        return host.getResources().getDimensionPixelSize(id);
    }
}
