package org.pimalaya.ui;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import org.pimalaya.R;

/**
 * A scroll of sections, each a few rows about one thing.
 *
 * <p>Two looks over the same rows. Cards, a label heading each, for settings,
 * dialogs and flows. Lines ({@link #lines}), as the lists draw their rows, for
 * the page of a contact, an entry or a task: the section's icon where a list
 * has its avatar, no label written.
 */
public final class Sections {
    private final Activity activity;
    private final LinearLayout container;
    private final Ui ui;

    private final int labelColor;
    private final int dividerColor;

    /** Whether the sections are drawn as lines rather than as cards. */
    private final boolean lines;

    /** A page builder adding its sections to {@code container} as cards. */
    public Sections(Activity activity, LinearLayout container) {
        this(activity, container, false);
    }

    /** A page builder drawing its sections as the lists draw their rows. */
    public static Sections lines(Activity activity, LinearLayout container) {
        return new Sections(activity, container, true);
    }

    private Sections(Activity activity, LinearLayout container, boolean lines) {
        this.activity = activity;
        this.container = container;
        this.lines = lines;
        this.ui = new Ui(activity);
        this.labelColor = ui.resolveColor(android.R.attr.textColorSecondary);
        this.dividerColor = activity.getColor(R.color.divider_light);
    }

    /** Empties the page, before a render fills it again. */
    public void clear() {
        container.removeAllViews();
    }

    /**
     * Adds a section as one card: icon and label, optional action, items.
     *
     * <p>An empty section vanishes unless kept, as a card of its label alone. A
     * title of 0 draws the card without a header. Drawn as lines, a section
     * has no header: the action is left out, the page's own bar adding what it
     * would, and an empty section vanishes either way.
     */
    public void section(int title, int icon, List<View> items, View action, boolean keepEmpty) {
        if (items.isEmpty() && (lines || !keepEmpty)) {
            return;
        }
        if (lines) {
            lined(title, icon, items);
            return;
        }

        // NOTE: the card clips to its outline, so a row's ripple rounds
        // with the corners it sits in.
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_group);
        card.setClipToOutline(true);
        if (title != 0) {
            card.addView(header(title, icon, action, items.isEmpty()));
        }
        for (int index = 0; index < items.size(); index++) {
            if (index > 0) {
                hairline(card, ui.dp(16));
            }
            card.addView(items.get(index));
        }

        int gutter = activity.getResources().getDimensionPixelSize(R.dimen.card_gutter);
        LinearLayout.LayoutParams cardParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.setMarginStart(gutter);
        cardParams.setMarginEnd(gutter);
        cardParams.topMargin = container.getChildCount() == 0 ? ui.dp(8) : gutter;
        container.addView(card, cardParams);
    }

    /**
     * Draws a section as lines, a hairline parting it from the one above.
     *
     * <p>Its rows touch the hairlines, so a pressed one is coloured up to them.
     */
    private void lined(int title, int icon, List<View> items) {
        if (container.getChildCount() > 0) {
            hairline(container, 0);
        }
        LinearLayout section = new LinearLayout(activity);
        section.setOrientation(LinearLayout.VERTICAL);
        section.addView(title == 0 ? items.get(0) : led(title, icon, items.get(0)));
        for (View item : items.subList(1, items.size())) {
            hairline(section, dimen(R.dimen.section_text));
            section.addView(item);
        }
        container.addView(section);
    }

    /** A section's first row under its icon, which says the section's name. */
    private View led(int title, int icon, View row) {
        ImageView glyph = new ImageView(activity);
        glyph.setImageResource(icon);
        glyph.setImageTintList(ColorStateList.valueOf(labelColor));
        glyph.setContentDescription(activity.getString(title));

        // NOTE: on the row's first lines, however many its text runs to.
        int size = dimen(R.dimen.item_icon);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size);
        params.setMarginStart(dimen(R.dimen.section_icon));
        params.topMargin = (dimen(R.dimen.section_row) - size) / 2;

        FrameLayout frame = new FrameLayout(activity);
        frame.addView(glyph, params);
        frame.addView(row);
        return frame;
    }

    /** Adds a hairline to a column, {@code start} pixels in. */
    private void hairline(LinearLayout column, int start) {
        View line = new View(activity);
        line.setBackgroundColor(dividerColor);
        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1);
        params.setMarginStart(start);
        column.addView(line, params);
    }

    private int dimen(int id) {
        return activity.getResources().getDimensionPixelSize(id);
    }

    /** A card's header: its icon, its label and the optional action. */
    private View header(int title, int icon, View action, boolean alone) {
        ImageView iconView = new ImageView(activity);
        iconView.setImageResource(icon);
        iconView.setImageTintList(ColorStateList.valueOf(labelColor));

        TextView label = new TextView(activity);
        label.setText(title);
        label.setTextColor(labelColor);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTypeface(Faces.MEDIUM);
        LinearLayout.LayoutParams labelParams =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        labelParams.setMarginStart(ui.dp(8));

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(ui.dp(16), ui.dp(6), ui.dp(6), alone ? ui.dp(6) : 0);
        header.setMinimumHeight(ui.dp(44));
        header.addView(iconView, new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)));
        header.addView(label, labelParams);
        if (action != null) {
            header.addView(action);
        }
        return header;
    }

    /**
     * A row: title over a diminished subtitle, with an optional trailing view.
     *
     * <p>A null action leaves it unpressable, as a reader's page wants;
     * otherwise it is tappable with the platform's ripple.
     */
    public View row(CharSequence title, CharSequence subtitle, View trailing, Runnable onClick) {
        TextView titleView = new TextView(activity);
        titleView.setText(title);
        titleView.setTextColor(ui.resolveColor(android.R.attr.textColorPrimary));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);

        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(titleView);

        if (subtitle != null && subtitle.length() > 0) {
            TextView subtitleView = new TextView(activity);
            subtitleView.setText(subtitle);
            subtitleView.setTextColor(labelColor);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            text.addView(subtitleView);
        }

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (lines) {
            row.setPaddingRelative(
                    dimen(R.dimen.section_text), ui.dp(8), ui.dp(16), ui.dp(8));
            row.setMinimumHeight(dimen(R.dimen.section_row));
        } else {
            row.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        }
        if (onClick != null) {
            row.setBackgroundResource(
                    ui.resolveAttr(android.R.attr.selectableItemBackground));
            row.setOnClickListener(view -> onClick.run());
        }
        row.addView(
                text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (trailing != null) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
            params.setMarginStart(ui.dp(12));
            row.addView(trailing, params);
        }

        return row;
    }

    /** A row whose value reads first, its property named under it. */
    public View value(CharSequence value, int label) {
        return row(value, activity.getString(label), null, null);
    }
}
