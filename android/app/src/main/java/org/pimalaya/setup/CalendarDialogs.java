package org.pimalaya.setup;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Patterns;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.pimalaya.R;
import org.pimalaya.client.CalendarRole;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.PillField;

/** The dialogs a calendar's page edits its name and its people with. */
final class CalendarDialogs {
    private CalendarDialogs() {}

    /** What a person may do, as the page says it of them. */
    static int roleOf(CalendarRole role) {
        if (role == null) {
            return R.string.calendar_role_other;
        }
        return switch (role) {
            case FREE_BUSY -> R.string.calendar_role_free_busy;
            case READ -> R.string.calendar_role_read;
            case WRITE -> R.string.calendar_role_write;
            case MANAGE -> R.string.calendar_role_manage;
        };
    }

    /** What a person may do, as the dialog offers it. */
    private static int choiceOf(CalendarRole role) {
        return switch (role) {
            case FREE_BUSY -> R.string.calendar_share_free_busy;
            case READ -> R.string.calendar_share_read;
            case WRITE -> R.string.calendar_share_write;
            case MANAGE -> R.string.calendar_share_manage;
        };
    }

    /** Asks for a calendar's name, which cannot be left empty. */
    static void name(Host host, String name, Consumer<String> named) {
        PillField field = PillField.of(host, R.string.item_name, name, false, true);
        field.input.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        LinearLayout content = column(host);
        content.addView(field.view);
        AlertDialog dialog =
                new AlertDialog.Builder(host)
                        .setTitle(R.string.item_name)
                        .setView(content)
                        .setPositiveButton(
                                android.R.string.ok,
                                (shown, which) -> named.accept(field.text()))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
        offer(dialog, field, typed -> !typed.isEmpty());
        type(host, field);
    }

    /**
     * Asks who a calendar is shared with and what they may do.
     *
     * @param takes whether an address can be added
     */
    static void share(
            Host host, Predicate<String> takes, BiConsumer<String, CalendarRole> added) {
        PillField field = PillField.of(host, R.string.item_email, "", false, true);
        field.input.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        RadioGroup roles = roles(host, CalendarRole.READ);
        LinearLayout content = column(host);
        content.addView(field.view);
        content.addView(roles);
        content.addView(note(host));
        AlertDialog dialog =
                new AlertDialog.Builder(host)
                        .setTitle(R.string.calendar_share_title)
                        .setView(scrolled(host, content))
                        .setPositiveButton(
                                R.string.add_title,
                                (shown, which) -> added.accept(field.text(), picked(roles)))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
        offer(
                dialog,
                field,
                typed -> Patterns.EMAIL_ADDRESS.matcher(typed).matches() && takes.test(typed));
        type(host, field);
    }

    /**
     * Asks what a person already there may do from now on, null handed to
     * {@code changed} to stop sharing with them.
     */
    static void person(
            Host host, String address, CalendarRole role, Consumer<CalendarRole> changed) {
        RadioGroup roles = roles(host, role);
        LinearLayout content = column(host);
        content.addView(roles);
        content.addView(note(host));
        new AlertDialog.Builder(host)
                .setTitle(address)
                .setView(scrolled(host, content))
                .setPositiveButton(
                        android.R.string.ok, (shown, which) -> changed.accept(picked(roles)))
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(
                        R.string.calendar_unshare, (shown, which) -> changed.accept(null))
                .show();
    }

    private static LinearLayout column(Host host) {
        LinearLayout content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(host.dp(24), 0, host.dp(24), 0);
        return content;
    }

    private static View scrolled(Host host, View content) {
        ScrollView scroll = new ScrollView(host);
        scroll.addView(content);
        return scroll;
    }

    /** The four roles, the least first, {@code current} picked. */
    private static RadioGroup roles(Host host, CalendarRole current) {
        RadioGroup group = new RadioGroup(host);
        group.setPadding(0, host.dp(8), 0, 0);
        for (CalendarRole role : CalendarRole.values()) {
            RadioButton radio = new RadioButton(host);
            radio.setId(View.generateViewId());
            radio.setTag(role);
            radio.setText(choiceOf(role));
            radio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            radio.setTextColor(host.resolveColor(android.R.attr.textColorPrimary));
            radio.setMinHeight(host.dp(48));
            radio.setGravity(Gravity.CENTER_VERTICAL);
            radio.setPadding(host.dp(12), 0, 0, 0);
            group.addView(
                    radio,
                    new RadioGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
            if (role == current) {
                group.check(radio.getId());
            }
        }
        return group;
    }

    private static CalendarRole picked(RadioGroup roles) {
        return (CalendarRole) roles.findViewById(roles.getCheckedRadioButtonId()).getTag();
    }

    /** That the server emails them, which a change of role does too. */
    private static TextView note(Host host) {
        TextView note = new TextView(host);
        note.setText(R.string.calendar_share_note);
        note.setTextColor(host.resolveColor(android.R.attr.textColorSecondary));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        note.setPadding(0, host.dp(8), 0, 0);
        return note;
    }

    /** Greys the dialog's answer until what is typed can be taken. */
    private static void offer(AlertDialog dialog, PillField field, Predicate<String> taken) {
        View answer = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        answer.setEnabled(taken.test(field.text()));
        field.input.addTextChangedListener(
                new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence text, int at, int left, int come) {}

                    @Override
                    public void onTextChanged(CharSequence text, int at, int left, int come) {}

                    @Override
                    public void afterTextChanged(Editable text) {
                        answer.setEnabled(taken.test(field.text()));
                    }
                });
    }

    private static void type(Host host, PillField field) {
        field.input.setSelection(field.input.getText().length());
        field.input.requestFocus();
        host.showKeyboard();
    }
}
