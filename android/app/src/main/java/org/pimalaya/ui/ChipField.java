package org.pimalaya.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import org.pimalaya.R;

/**
 * A field of removable chips, then the input: the composer's recipients, one
 * chip per address, under its name where it has one ({@link Recipient}), and
 * the task sheet's categories ({@link #tags}).
 *
 * <p>A typed separator (comma, semicolon, space), the keyboard's action and
 * focus loss all make a chip, so a pasted list splits by itself. Backspace on
 * an empty input takes the last chip back for correction.
 */
public final class ChipField extends ViewGroup {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    /** The narrowest the input gets before it wraps to a line of its own. */
    private static final int INPUT_MIN_DP = 96;

    private static final int GAP_DP = 4;

    /** What chips leave free of a line, to press for the input: they go when pressed. */
    private static final int PRESS_DP = 40;

    private final EditText input;

    /** The chips' entries; a recipient as its field spells it. */
    private final List<String> entries = new ArrayList<>();

    /** What ends an entry as it is typed; spaces too for an address. */
    private String separators = "[,;\\s]";

    /** Whether the entries are tags rather than recipients. */
    private boolean tags;

    /**
     * The recipient whose address was taken back to be corrected, its name
     * given back if the address stays; null for none.
     */
    private Recipient taken;

    /**
     * How many separators the input holds that end nothing, an address taken
     * back having come with them; fewer as they are removed.
     */
    private int spared;

    /** How a chip's remove action is described, its entry the argument. */
    private int removeLabel = R.string.compose_remove_recipient;

    /** Told when an entry is typed, added or removed; null for nobody. */
    private Runnable onChanged;

    /** Inflated from a layout. */
    public ChipField(Context context, AttributeSet attrs) {
        super(context, attrs);

        input = new EditText(context);
        input.setBackground(null);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        input.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        input.setPadding(dp(4), dp(8), dp(4), dp(8));
        int hint = attrs == null ? 0 : attrs.getAttributeResourceValue(ANDROID, "hint", 0);
        if (hint != 0) {
            input.setHint(hint);
        }
        addView(input);

        input.addTextChangedListener(
                new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    @Override
                    public void afterTextChanged(Editable text) {
                        int separating = separating(text.toString());
                        if (separating > spared) {
                            commit(text.toString());
                        } else {
                            spared = separating;
                        }
                        changed();
                    }
                });
        input.setOnEditorActionListener(
                (view, action, event) -> {
                    commit(input.getText().toString());
                    return false;
                });
        input.setOnKeyListener(
                (view, code, event) -> {
                    if (code != KeyEvent.KEYCODE_DEL
                            || event.getAction() != KeyEvent.ACTION_DOWN
                            || input.length() > 0
                            || entries.isEmpty()) {
                        return false;
                    }
                    String last = entries.remove(entries.size() - 1);
                    removeViewAt(getChildCount() - 2);
                    if (!tags) {
                        taken = Recipient.parse(last).get(0);
                        last = taken.address();
                        spared = separating(last);
                    }
                    input.setText(last);
                    input.setSelection(input.length());
                    return true;
                });
        input.setOnFocusChangeListener(
                (view, focused) -> {
                    if (!focused) {
                        commit(input.getText().toString());
                    }
                    requestLayout();
                });
        setOnClickListener(
                view -> {
                    focus();
                    getContext()
                            .getSystemService(InputMethodManager.class)
                            .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                });
    }

    /**
     * Turns the field into one of tags: a comma or a semicolon ends an entry,
     * spaces staying inside it, typed as words rather than an address, each
     * chip's remove action described by {@code removeLabel}.
     */
    public void tags(int removeLabel) {
        tags = true;
        separators = "[,;]";
        this.removeLabel = removeLabel;
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
    }

    /** The entries, the one still typed included, trimmed. */
    public List<String> entries() {
        List<String> all = new ArrayList<>(entries);
        all.addAll(split(input.getText().toString()));
        return all;
    }

    /** Puts the caret in the input. */
    public void focus() {
        input.requestFocus();
    }

    /**
     * The recipients comma separated, as the bridge reads them, input included.
     */
    public String value() {
        return String.join(", ", entries());
    }

    /** Empties the field. */
    public void clear() {
        entries.clear();
        taken = null;
        removeViews(0, getChildCount() - 1);
        input.setText("");
    }

    /** Replaces the field's recipients with the comma separated ones. */
    public void set(String recipients) {
        clear();
        commit(recipients);
    }

    /** The entries a text holds, trimmed, blanks dropped. */
    private List<String> split(String text) {
        List<String> all = new ArrayList<>();
        if (tags) {
            for (String tag : text.split(separators + "+")) {
                if (!tag.isBlank()) {
                    all.add(tag.trim());
                }
            }
            return all;
        }
        if (taken != null && text.trim().equals(taken.address())) {
            return List.of(taken.toString());
        }
        for (Recipient recipient : Recipient.parse(text)) {
            boolean same =
                    taken != null
                            && recipient.name().isEmpty()
                            && recipient.address().equalsIgnoreCase(taken.address());
            all.add((same ? new Recipient(taken.name(), recipient.address()) : recipient).toString());
        }
        return all;
    }

    /** How many separators a text holds, outside an address's quotes. */
    private int separating(String text) {
        String open = tags ? text : text.replaceAll("\"(?:[^\"\\\\]++|\\\\.)*+\"", "");
        return open.length() - open.replaceAll(separators, "").length();
    }

    /** Turns every entry of the text into a chip, leaving the input empty. */
    private void commit(String text) {
        List<String> ended = split(text);
        if (!ended.isEmpty()) {
            taken = null;
        }
        for (String entry : ended) {
            addChip(entry);
        }
        if (input.length() > 0) {
            input.setText("");
        }
    }

    private void addChip(String entry) {
        entries.add(entry);
        String shown = tags ? entry : Recipient.parse(entry).get(0).shown();

        TextView chip = new TextView(getContext());
        chip.setText(shown);
        chip.setTextSize(14);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        chip.setBackgroundResource(R.drawable.recipient_chip);
        chip.setPadding(dp(12), dp(6), dp(8), dp(6));
        chip.setCompoundDrawablePadding(dp(4));
        Drawable close = getContext().getDrawable(R.drawable.ic_close);
        close.setBounds(0, 0, dp(16), dp(16));
        chip.setCompoundDrawablesRelative(null, null, close, null);
        chip.setContentDescription(
                getContext().getString(removeLabel, shown));
        chip.setOnClickListener(
                view -> {
                    entries.remove(indexOfChild(view));
                    removeView(view);
                    changed();
                });
        addView(chip, getChildCount() - 1);
        changed();
    }

    /** Runs whenever an entry is typed, added or removed. */
    public void setOnChanged(Runnable onChanged) {
        this.onChanged = onChanged;
    }

    private void changed() {
        if (onChanged != null) {
            onChanged.run();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        int gap = dp(GAP_DP);
        int x = 0;
        int y = 0;
        int line = 0;

        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            boolean last = index == getChildCount() - 1;
            if (last) {
                // NOTE: the input takes what the line has left, or a line
                // of its own when that is too narrow to type in. Idle, it
                // takes none, unseen in what the chips leave it.
                int left = width - x;
                if (folds(x, width)) {
                    left = Math.max(0, left);
                } else if (left < dp(INPUT_MIN_DP)) {
                    x = 0;
                    y += line + gap;
                    line = 0;
                    left = width;
                }
                child.measure(
                        MeasureSpec.makeMeasureSpec(left, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            } else {
                child.measure(
                        MeasureSpec.makeMeasureSpec(chipLine(width), MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (wraps(index, x, width)) {
                    x = 0;
                    y += line + gap;
                    line = 0;
                }
            }
            x += child.getMeasuredWidth() + gap;
            line = Math.max(line, child.getMeasuredHeight());
        }

        setMeasuredDimension(
                MeasureSpec.getSize(widthSpec),
                y + line + getPaddingTop() + getPaddingBottom());
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int width = right - left - getPaddingLeft() - getPaddingRight();
        int gap = dp(GAP_DP);
        // NOTE: the line heights first, so each child sits centred in its line.
        int[] lineHeights = lineHeights(width, gap);
        int x = 0;
        int y = 0;
        int row = 0;
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            int childWidth = child.getMeasuredWidth();
            if (wraps(index, x, width)) {
                x = 0;
                y += lineHeights[row] + gap;
                row++;
            }
            if (child == input) {
                input.setAlpha(folds(x, width) ? 0 : 1);
            }
            int offset = (lineHeights[row] - child.getMeasuredHeight()) / 2;
            int childLeft = getPaddingLeft() + x;
            int childTop = getPaddingTop() + y + offset;
            child.layout(
                    childLeft,
                    childTop,
                    childLeft + childWidth,
                    childTop + child.getMeasuredHeight());
            x += childWidth + gap;
        }
    }

    /** Whether nobody types in the input, and nothing is in it. */
    private boolean idle() {
        return input.length() == 0 && !input.hasFocus();
    }

    /** Whether the input is left the end of the chips' line, too narrow to type in. */
    private boolean folds(int x, int width) {
        return idle() && x > 0 && width - x < dp(INPUT_MIN_DP);
    }

    /** What a line holds of chips. */
    private int chipLine(int width) {
        return Math.max(0, width - dp(PRESS_DP));
    }

    /** Whether a child starts a line, {@code x} being where the last ended. */
    private boolean wraps(int index, int x, int width) {
        boolean last = index == getChildCount() - 1;
        return x > 0
                && !(last && folds(x, width))
                && x + getChildAt(index).getMeasuredWidth() > (last ? width : chipLine(width));
    }

    /** The height of each line, in the order they are laid out. */
    private int[] lineHeights(int width, int gap) {
        List<Integer> heights = new ArrayList<>();
        int x = 0;
        int line = 0;
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            if (wraps(index, x, width)) {
                heights.add(line);
                x = 0;
                line = 0;
            }
            line = Math.max(line, child.getMeasuredHeight());
            x += child.getMeasuredWidth() + gap;
        }
        heights.add(line);

        int[] result = new int[heights.size()];
        for (int index = 0; index < result.length; index++) {
            result[index] = heights.get(index);
        }
        return result;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
