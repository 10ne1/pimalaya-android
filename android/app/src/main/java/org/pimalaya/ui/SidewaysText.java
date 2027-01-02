package org.pimalaya.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.TextView;

/**
 * A row's text, never wrapped, scrolling sideways on its own when longer than
 * its room. A tap on it is a tap on the row it stands in.
 */
public final class SidewaysText extends HorizontalScrollView {
    private final TextView text;
    private final GestureDetector taps;

    public SidewaysText(Context context) {
        this(context, null);
    }

    public SidewaysText(Context context, AttributeSet attributes) {
        super(context, attributes);
        text = new TextView(context);
        text.setHorizontallyScrolling(true);
        addView(text, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        setFillViewport(true);
        setHorizontalScrollBarEnabled(false);
        setHorizontalFadingEdgeEnabled(true);
        setFadingEdgeLength((int) (32 * getResources().getDisplayMetrics().density));
        // NOTE: the row is what a keyboard or a screen reader stops on.
        setFocusable(false);
        taps =
                new GestureDetector(
                        context,
                        new GestureDetector.SimpleOnGestureListener() {
                            @Override
                            public void onShowPress(MotionEvent event) {
                                row().setPressed(true);
                            }

                            @Override
                            public boolean onSingleTapUp(MotionEvent event) {
                                return row().performClick();
                            }
                        });
        taps.setIsLongpressEnabled(false);
    }

    /** The text, for its words, size and color. */
    public TextView text() {
        return text;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // NOTE: nothing to scroll, the row takes the finger itself.
        if (!canScrollHorizontally(1) && !canScrollHorizontally(-1)) {
            return false;
        }
        taps.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            row().setPressed(false);
        }
        return super.onTouchEvent(event);
    }

    /** What this text is the text of: the first view around it taking taps. */
    private View row() {
        View row = this;
        while (!row.isClickable() && row.getParent() instanceof View) {
            row = (View) row.getParent();
        }
        return row;
    }
}
