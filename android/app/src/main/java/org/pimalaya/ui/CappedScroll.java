package org.pimalaya.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/**
 * A scroll as tall as what it holds, up to a share of the screen.
 *
 * <p>For text of any length over something that fills the rest of a page: the
 * text shows whole while it fits the share and scrolls past it, so it never
 * pushes the rest out.
 */
public final class CappedScroll extends ScrollView {
    /** The most of the screen's height it takes. */
    static final float SHARE = 0.4f;

    public CappedScroll(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int cap = Math.round(getResources().getDisplayMetrics().heightPixels * SHARE);
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            cap = Math.min(cap, MeasureSpec.getSize(heightMeasureSpec));
        }
        super.onMeasure(
                widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
    }
}
