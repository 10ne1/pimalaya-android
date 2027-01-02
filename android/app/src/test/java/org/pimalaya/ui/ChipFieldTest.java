package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

/** A field left alone is as high as its chips; typing in it opens it a line. */
@RunWith(RobolectricTestRunner.class)
public class ChipFieldTest {
    private static final String LONG = "somebody.with.a.long.name@a.long.example.org";

    private ChipField field;
    private View elsewhere;
    private int width;

    @Before
    public void show() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();
        activity.setTheme(R.style.AppTheme);
        LinearLayout page = new LinearLayout(activity);
        elsewhere = new EditText(activity);
        field = new ChipField(activity, null);
        page.addView(elsewhere);
        page.addView(field);
        activity.setContentView(page);
        // One chip and less than an input beside it, a letter being
        // measured one pixel wide here.
        width = Math.round(150 * activity.getResources().getDisplayMetrics().density);
        elsewhere.requestFocus();
    }

    @Test
    public void anIdleFieldTakesNoLineForItsInput() {
        int empty = lay();
        field.set(LONG);

        assertEquals(empty, lay());
        assertTrue("within the field", input().getRight() <= field.getWidth());
        assertTrue("can take the focus", input().getWidth() > 0);
    }

    @Test
    public void pressingItOpensALineToTypeIn() {
        field.set(LONG);
        int idle = lay();

        field.performClick();
        assertTrue(input().hasFocus());
        assertTrue(lay() > idle);
        assertEquals(width, input().getWidth());

        elsewhere.requestFocus();
        assertEquals(idle, lay());
    }

    @Test
    public void everyChipStillShows() {
        field.set(LONG + ", other." + LONG);
        lay();

        View first = field.getChildAt(0);
        View second = field.getChildAt(1);
        assertTrue(second.getTop() >= first.getBottom());
        assertTrue(second.getBottom() <= field.getHeight());
    }

    private EditText input() {
        return (EditText) field.getChildAt(field.getChildCount() - 1);
    }

    /** Lays the field out as its parent does, and tells its height. */
    private int lay() {
        field.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        field.layout(0, 0, width, field.getMeasuredHeight());
        return field.getHeight();
    }
}
