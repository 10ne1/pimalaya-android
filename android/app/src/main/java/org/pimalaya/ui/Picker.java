package org.pimalaya.ui;

import android.app.AlertDialog;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckedTextView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import org.pimalaya.R;

/**
 * The dialog a person picks an account, a calendar or an address book in.
 *
 * <p>One for every domain, so where an item goes is asked the same way
 * everywhere: a tap picks and closes, or ticks where several can be taken.
 */
public final class Picker {
    private Picker() {}

    /** Asks for one of {@code offered}, handed to {@code picked} at a tap. */
    public static <T> void one(
            Host host,
            int title,
            List<T> offered,
            Function<T, CharSequence> label,
            Consumer<T> picked) {
        View view = View.inflate(host, R.layout.picker, null);
        ViewGroup rows = view.findViewById(R.id.picker_rows);
        AlertDialog dialog =
                new AlertDialog.Builder(host)
                        .setTitle(title)
                        .setView(view)
                        .setNegativeButton(android.R.string.cancel, null)
                        .create();
        for (T choice : offered) {
            TextView row = row(host, rows, R.layout.picker_row, label.apply(choice));
            row.setOnClickListener(
                    tapped -> {
                        dialog.dismiss();
                        picked.accept(choice);
                    });
        }
        dialog.show();
    }

    /**
     * {@link #one(Host, int, List, Function, Consumer)} with a mark before
     * each, such as a color, and the {@code current} one checked.
     */
    public static <T> void one(
            Host host,
            int title,
            List<T> offered,
            Function<T, CharSequence> label,
            Function<T, Drawable> mark,
            T current,
            Consumer<T> picked) {
        View view = View.inflate(host, R.layout.picker, null);
        ViewGroup rows = view.findViewById(R.id.picker_rows);
        AlertDialog dialog =
                new AlertDialog.Builder(host)
                        .setTitle(title)
                        .setView(view)
                        .setNegativeButton(android.R.string.cancel, null)
                        .create();
        int size = host.dp(36);
        for (T choice : offered) {
            TextView row = row(host, rows, R.layout.picker_row, label.apply(choice));
            Drawable drawn = mark.apply(choice);
            drawn.setBounds(0, 0, size, size);
            Drawable check = null;
            if (choice.equals(current)) {
                check = host.getDrawable(R.drawable.ic_check).mutate();
                check.setTint(host.getColor(R.color.accent_mark));
                check.setBounds(0, 0, host.dp(20), host.dp(20));
                row.setSelected(true);
            }
            row.setCompoundDrawablePadding(host.dp(14));
            row.setCompoundDrawablesRelative(drawn, null, check, null);
            row.setOnClickListener(
                    tapped -> {
                        dialog.dismiss();
                        picked.accept(choice);
                    });
        }
        dialog.show();
    }

    /**
     * Asks which of {@code offered} to take, {@code checked} ticked first,
     * handed to {@code picked} on OK.
     *
     * @param none whether taking none is an answer; OK is greyed if not
     */
    public static <T> void several(
            Host host,
            int title,
            List<T> offered,
            boolean[] checked,
            boolean none,
            Function<T, CharSequence> label,
            Consumer<boolean[]> picked) {
        View view = View.inflate(host, R.layout.picker, null);
        ViewGroup rows = view.findViewById(R.id.picker_rows);
        List<CheckedTextView> ticks = new ArrayList<>();
        AlertDialog dialog =
                new AlertDialog.Builder(host)
                        .setTitle(title)
                        .setView(view)
                        .setPositiveButton(
                                android.R.string.ok,
                                (shown, which) -> picked.accept(ticked(ticks)))
                        .setNegativeButton(android.R.string.cancel, null)
                        .create();
        for (int index = 0; index < offered.size(); index++) {
            CheckedTextView row =
                    (CheckedTextView)
                            row(
                                    host,
                                    rows,
                                    R.layout.picker_check,
                                    label.apply(offered.get(index)));
            row.setChecked(checked[index]);
            row.setOnClickListener(
                    tapped -> {
                        row.toggle();
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                .setEnabled(none || any(ticks));
                    });
            ticks.add(row);
        }
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(none || any(ticks));
    }

    private static TextView row(Host host, ViewGroup rows, int layout, CharSequence label) {
        TextView row = (TextView) host.getLayoutInflater().inflate(layout, rows, false);
        row.setText(label);
        rows.addView(row);
        return row;
    }

    private static boolean[] ticked(List<CheckedTextView> ticks) {
        boolean[] ticked = new boolean[ticks.size()];
        for (int index = 0; index < ticked.length; index++) {
            ticked[index] = ticks.get(index).isChecked();
        }
        return ticked;
    }

    private static boolean any(List<CheckedTextView> ticks) {
        return ticks.stream().anyMatch(CheckedTextView::isChecked);
    }
}
