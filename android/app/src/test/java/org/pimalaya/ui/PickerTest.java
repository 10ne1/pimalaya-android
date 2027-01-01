package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowAlertDialog;

/** The dialog an account, a calendar or an address book is picked in. */
@RunWith(RobolectricTestRunner.class)
public class PickerTest {
    private static final String LONG =
            "jane.montgomery.whitfield.the.third@consulting.department.example.org";

    private StubHost host;

    @Before
    public void setUp() {
        host = Robolectric.buildActivity(StubHost.class).setup().get();
    }

    @Test
    public void aTapPicksAndCloses() {
        List<String> picked = new ArrayList<>();
        Picker.one(
                host,
                R.string.compose_from_title,
                List.of("jane@example.org", LONG),
                mail -> mail,
                picked::add);

        rows().getChildAt(1).performClick();

        assertEquals(List.of(LONG), picked);
        assertFalse(dialog().isShowing());
    }

    @Test
    public void aLongAddressScrollsSidewaysOnItsOneLine() {
        Picker.one(
                host,
                R.string.compose_from_title,
                List.of("jane@example.org", LONG),
                mail -> mail,
                mail -> {});

        ViewGroup rows = rows();
        View sideways = (View) rows.getParent();
        View list = (View) sideways.getParent();
        // NOTE: a character is a pixel wide here.
        int width = LONG.length();
        list.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        list.layout(0, 0, width, list.getMeasuredHeight());

        assertEquals(1, ((TextView) rows.getChildAt(1)).getLineCount());
        assertTrue(sideways.canScrollHorizontally(1));
        assertEquals(
                "every row takes the tap to its end",
                rows.getWidth(), rows.getChildAt(0).getWidth());
    }

    @Test
    public void severalAreTickedThenConfirmed() {
        List<List<Boolean>> picked = new ArrayList<>();
        several(true, picked);

        rows().getChildAt(0).performClick();
        rows().getChildAt(1).performClick();
        assertEquals("nothing before OK", List.of(), picked);
        ok().performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(List.of(List.of(false, true)), picked);
    }

    @Test
    public void oneAtLeastIsTickedWhereNoneIsNoAnswer() {
        several(false, new ArrayList<>());
        assertTrue(ok().isEnabled());

        rows().getChildAt(0).performClick();
        assertFalse(ok().isEnabled());
        rows().getChildAt(1).performClick();
        assertTrue(ok().isEnabled());
    }

    private void several(boolean none, List<List<Boolean>> picked) {
        Picker.several(
                host,
                R.string.manage_books_title,
                List.of("Contacts", "Friends"),
                new boolean[] {true, false},
                none,
                book -> book,
                ticked -> picked.add(List.of(ticked[0], ticked[1])));
    }

    private static AlertDialog dialog() {
        return ShadowAlertDialog.getLatestAlertDialog();
    }

    private static ViewGroup rows() {
        return dialog().findViewById(R.id.picker_rows);
    }

    private static View ok() {
        return dialog().getButton(AlertDialog.BUTTON_POSITIVE);
    }
}
