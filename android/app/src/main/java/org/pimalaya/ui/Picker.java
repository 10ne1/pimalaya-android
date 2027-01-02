package org.pimalaya.ui;

import android.app.AlertDialog;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.pimalaya.R;

/**
 * The dialog a person picks an account, a calendar or an address book in.
 *
 * <p>One for every domain, so where an item goes is asked the same way
 * everywhere: a tap picks and closes, or ticks where several can be taken.
 * Collections stand under their accounts, which open and close as in a list's
 * filters ({@link AccountFold}).
 */
public final class Picker {
    private Picker() {}

    /**
     * Asks for one of {@code offered}, handed to {@code picked} at a tap; the
     * dialog answered is cancelled when none is.
     */
    public static <T> AlertDialog one(
            Host host,
            int title,
            List<T> offered,
            Function<T, CharSequence> label,
            Consumer<T> picked) {
        return one(host, title, offered, label, null, null, picked);
    }

    /**
     * {@link #one(Host, int, List, Function, Consumer)} with a mark before
     * each, such as a color, and the {@code current} one checked.
     */
    public static <T> AlertDialog one(
            Host host,
            int title,
            List<T> offered,
            Function<T, CharSequence> label,
            Function<T, Drawable> mark,
            T current,
            Consumer<T> picked) {
        View view = View.inflate(host, R.layout.picker, null);
        AlertDialog dialog = dialog(host, title, view).create();
        for (T choice : offered) {
            View row = row(host, view.findViewById(R.id.picker_rows), label.apply(choice));
            if (mark != null) {
                mark(host, row, 36).setImageDrawable(mark.apply(choice));
            }
            check(row, choice.equals(current));
            row.setOnClickListener(tapped -> take(dialog, picked, choice));
        }
        dialog.show();
        return dialog;
    }

    /**
     * Asks for one collection among {@code offered}, under their accounts, in
     * the order given; the {@code current} one is checked, null for none.
     */
    public static <T> void collection(
            Host host,
            int title,
            List<T> offered,
            Function<T, String> name,
            Function<T, String> account,
            T current,
            Consumer<T> picked) {
        View view = View.inflate(host, R.layout.picker, null);
        AlertDialog dialog = dialog(host, title, view).create();
        Map<String, List<Integer>> accounts = byAccount(offered, account);
        for (Map.Entry<String, List<Integer>> each : accounts.entrySet()) {
            AccountFold fold = fold(host, view, each.getKey(), false, accounts.size() == 1);
            for (int index : each.getValue()) {
                T choice = offered.get(index);
                View row = under(host, fold, name.apply(choice));
                boolean on = choice.equals(current);
                check(row, on);
                if (on) {
                    fold.taken(name.apply(choice));
                }
                row.setOnClickListener(tapped -> take(dialog, picked, choice));
            }
        }
        dialog.show();
    }

    /**
     * Asks which collections of {@code offered} to take, under their accounts,
     * {@code checked} ticked first, handed to {@code picked} on OK.
     *
     * @param none whether taking none is an answer; OK is greyed if not
     */
    public static <T> void collections(
            Host host,
            int title,
            List<T> offered,
            boolean[] checked,
            boolean none,
            Function<T, String> name,
            Function<T, String> account,
            Consumer<boolean[]> picked) {
        boolean[] on = checked.clone();
        View view = View.inflate(host, R.layout.picker, null);
        AlertDialog dialog =
                dialog(host, title, view)
                        .setPositiveButton(
                                android.R.string.ok, (shown, which) -> picked.accept(on))
                        .create();
        Map<String, List<Integer>> accounts = byAccount(offered, account);
        for (Map.Entry<String, List<Integer>> each : accounts.entrySet()) {
            List<Integer> own = each.getValue();
            AccountFold fold = fold(host, view, each.getKey(), true, accounts.size() == 1);
            Map<Integer, ImageView> boxes = new LinkedHashMap<>();
            Runnable draw =
                    () -> {
                        boxes.forEach((index, box) -> box(on[index]).draw(host, box));
                        fold.ticked(count(own, on), own.size());
                        confirmable(dialog, none || any(on));
                    };
            for (int index : own) {
                View row = under(host, fold, name.apply(offered.get(index)));
                boxes.put(index, mark(host, row, 24));
                row.setAccessibilityDelegate(
                        new View.AccessibilityDelegate() {
                            @Override
                            public void onInitializeAccessibilityNodeInfo(
                                    View read, AccessibilityNodeInfo info) {
                                super.onInitializeAccessibilityNodeInfo(read, info);
                                info.setCheckable(true);
                                info.setChecked(on[index]);
                            }
                        });
                row.setOnClickListener(
                        tapped -> {
                            on[index] = !on[index];
                            draw.run();
                        });
            }
            fold.onTick(
                    () -> {
                        boolean all = count(own, on) == own.size();
                        own.forEach(index -> on[index] = !all);
                        draw.run();
                    });
            draw.run();
        }
        dialog.show();
        confirmable(dialog, none || any(on));
    }

    private static AlertDialog.Builder dialog(Host host, int title, View view) {
        return new AlertDialog.Builder(host)
                .setTitle(title)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, (shown, which) -> shown.cancel());
    }

    private static <T> void take(AlertDialog dialog, Consumer<T> picked, T choice) {
        dialog.dismiss();
        picked.accept(choice);
    }

    /** Where each account's collections are in {@code offered}. */
    private static <T> Map<String, List<Integer>> byAccount(
            List<T> offered, Function<T, String> account) {
        Map<String, List<Integer>> accounts = new LinkedHashMap<>();
        for (int index = 0; index < offered.size(); index++) {
            accounts.computeIfAbsent(account.apply(offered.get(index)), key -> new ArrayList<>())
                    .add(index);
        }
        return accounts;
    }

    /** An account's row in the dialog, a tap opening and closing it. */
    private static AccountFold fold(
            Host host, View view, String account, boolean boxed, boolean opened) {
        SidewaysText name = new SidewaysText(host);
        write(host, name.text(), account);
        name.text().setTypeface(Faces.MEDIUM);
        int edge = host.dp(24);
        AccountFold fold = new AccountFold(host, account, name, boxed, edge, edge, opened);
        fold.row.setOnClickListener(
                tapped -> {
                    boolean opening = !fold.opened();
                    fold.under.setVisibility(opening ? View.VISIBLE : View.GONE);
                    fold.point(opening);
                    if (opening) {
                        fold.under.post(() -> reveal(fold));
                    }
                });
        ViewGroup rows = view.findViewById(R.id.picker_rows);
        rows.addView(fold.row);
        rows.addView(fold.under);
        return fold;
    }

    /** Scrolls the dialog to an account just opened, its row kept in view. */
    private static void reveal(AccountFold fold) {
        fold.under.requestRectangleOnScreen(
                new Rect(
                        0,
                        -fold.row.getHeight(),
                        fold.under.getWidth(),
                        fold.under.getHeight()));
    }

    /** A collection's row, set in from its account's. */
    private static View under(Host host, AccountFold fold, CharSequence name) {
        View row = row(host, fold.under, name);
        row.setPaddingRelative(
                row.getPaddingStart() + host.dp(24),
                row.getPaddingTop(),
                row.getPaddingEnd(),
                row.getPaddingBottom());
        return row;
    }

    private static View row(Host host, ViewGroup rows, CharSequence label) {
        View row = host.getLayoutInflater().inflate(R.layout.picker_row, rows, false);
        write(host, ((SidewaysText) row.findViewById(R.id.picker_text)).text(), label);
        rows.addView(row);
        return row;
    }

    private static void write(Host host, TextView text, CharSequence label) {
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        text.setTextColor(host.resolveColor(android.R.attr.textColorPrimary));
    }

    /** The glyph before a row's text, {@code size} dp wide. */
    private static ImageView mark(Host host, View row, int size) {
        ImageView mark = row.findViewById(R.id.picker_mark);
        mark.getLayoutParams().width = host.dp(size);
        mark.getLayoutParams().height = host.dp(size);
        mark.setVisibility(View.VISIBLE);
        return mark;
    }

    /** Marks a row as the one taken now. */
    private static void check(View row, boolean on) {
        row.setSelected(on);
        row.findViewById(R.id.picker_check).setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private static FilterPanel.Box box(boolean on) {
        return on ? FilterPanel.Box.ON : FilterPanel.Box.OFF;
    }

    /** Lets OK be tapped or not, once the dialog shows it. */
    private static void confirmable(AlertDialog dialog, boolean answers) {
        Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (ok != null) {
            ok.setEnabled(answers);
        }
    }

    private static int count(List<Integer> own, boolean[] on) {
        return (int) own.stream().filter(index -> on[index]).count();
    }

    private static boolean any(boolean[] on) {
        for (boolean ticked : on) {
            if (ticked) {
                return true;
            }
        }
        return false;
    }
}
