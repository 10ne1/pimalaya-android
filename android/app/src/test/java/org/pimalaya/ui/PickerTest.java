package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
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
    private static final String JANE = "jane@example.org";
    private static final String JOHN = "john@example.com";
    private static final List<String> OFFERED =
            List.of(JANE + "/Family", JOHN + "/Home", JOHN + "/Work");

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
    public void aLongAddressScrollsSidewaysOnItsOwn() {
        List<String> picked = new ArrayList<>();
        Picker.one(
                host,
                R.string.compose_from_title,
                List.of("jane@example.org", LONG),
                mail -> mail,
                picked::add);
        // NOTE: a character is a pixel wide here.
        layOut(LONG.length());

        SidewaysText brief = text(rows().getChildAt(0));
        SidewaysText lengthy = text(rows().getChildAt(1));
        assertEquals(1, lengthy.text().getLineCount());
        assertTrue(lengthy.canScrollHorizontally(1));
        assertFalse("the others stand still", brief.canScrollHorizontally(1));
        assertFalse("its row takes the finger", touch(brief, MotionEvent.ACTION_DOWN, 1));

        touch(lengthy, MotionEvent.ACTION_DOWN, 40);
        touch(lengthy, MotionEvent.ACTION_MOVE, 2);
        touch(lengthy, MotionEvent.ACTION_UP, 2);
        assertEquals("a drag picks nothing", List.of(), picked);

        touch(lengthy, MotionEvent.ACTION_DOWN, 5);
        touch(lengthy, MotionEvent.ACTION_UP, 5);
        assertEquals("a tap picks", List.of(LONG), picked);
    }

    @Test
    public void severalAccountsStartClosedAndOpenOneByOne() {
        List<String> picked = new ArrayList<>();
        collection(null, picked);
        assertEquals(List.of(JANE, JOHN), shown());

        rows().getChildAt(2).performClick();
        assertEquals(List.of(JANE, JOHN, "Home", "Work"), shown());
        rows().getChildAt(0).performClick();
        rows().getChildAt(2).performClick();
        assertEquals(List.of(JANE, "Family", JOHN), shown());
        assertEquals("opening picks nothing", List.of(), picked);

        under(0).getChildAt(0).performClick();
        assertEquals(List.of(JANE + "/Family"), picked);
        assertFalse(dialog().isShowing());
    }

    @Test
    public void anAccountAloneStartsOpen() {
        Picker.collection(
                host,
                R.string.calendar_target_title,
                List.of(JOHN + "/Home", JOHN + "/Work"),
                PickerTest::name,
                PickerTest::account,
                null,
                picked -> {});

        assertEquals(List.of(JOHN, "Home", "Work"), shown());
    }

    @Test
    public void theOneTakenNowIsNamedUnderItsClosedAccount() {
        collection(JOHN + "/Work", new ArrayList<>());

        assertEquals(List.of(JANE, JOHN, "Work"), shown());
        assertFalse(under(1).getChildAt(0).isSelected());
        assertTrue(under(1).getChildAt(1).isSelected());
    }

    @Test
    public void severalAreTickedThenConfirmed() {
        List<List<Boolean>> picked = new ArrayList<>();
        several(true, picked);
        assertEquals(List.of(JANE, "1 of 1", JOHN), shown());

        under(0).getChildAt(0).performClick();
        under(1).getChildAt(1).performClick();
        assertEquals(List.of(JANE, JOHN, "1 of 2"), shown());
        assertEquals("nothing before OK", List.of(), picked);
        ok().performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(List.of(List.of(false, false, true)), picked);
    }

    @Test
    public void anAccountsBoxTicksItsCollectionsAndLeavesItClosed() {
        List<List<Boolean>> picked = new ArrayList<>();
        several(true, picked);

        under(1).getChildAt(0).performClick();
        box(1).performClick();
        assertEquals(
                "partly ticked, it ticks whole first",
                List.of(JANE, "1 of 1", JOHN, "2 of 2"), shown());
        box(0).performClick();
        ok().performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(List.of(List.of(false, true, true)), picked);
    }

    @Test
    public void oneAtLeastIsTickedWhereNoneIsNoAnswer() {
        several(false, new ArrayList<>());
        assertTrue(ok().isEnabled());

        box(0).performClick();
        assertFalse(ok().isEnabled());
        under(1).getChildAt(0).performClick();
        assertTrue(ok().isEnabled());
    }

    private void collection(String current, List<String> picked) {
        Picker.collection(
                host,
                R.string.calendar_target_title,
                OFFERED,
                PickerTest::name,
                PickerTest::account,
                current,
                picked::add);
    }

    private void several(boolean none, List<List<Boolean>> picked) {
        Picker.collections(
                host,
                R.string.manage_books_title,
                OFFERED,
                new boolean[] {true, false, false},
                none,
                PickerTest::name,
                PickerTest::account,
                ticked -> picked.add(List.of(ticked[0], ticked[1], ticked[2])));
    }

    private static String account(String collection) {
        return collection.substring(0, collection.indexOf('/'));
    }

    private static String name(String collection) {
        return collection.substring(collection.indexOf('/') + 1);
    }

    private static AlertDialog dialog() {
        return ShadowAlertDialog.getLatestAlertDialog();
    }

    private static ViewGroup rows() {
        return dialog().findViewById(R.id.picker_rows);
    }

    /** The collections of an account, its row just before them. */
    private static ViewGroup under(int account) {
        return (ViewGroup) rows().getChildAt(account * 2 + 1);
    }

    private static View box(int account) {
        return ((ViewGroup) rows().getChildAt(account * 2)).getChildAt(0);
    }

    private static SidewaysText text(View row) {
        return row.findViewById(R.id.picker_text);
    }

    private static View ok() {
        return dialog().getButton(AlertDialog.BUTTON_POSITIVE);
    }

    private static void layOut(int width) {
        View list = (View) rows().getParent();
        list.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        list.layout(0, 0, width, list.getMeasuredHeight());
    }

    private static boolean touch(View view, int action, float across) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, action, across, 1, 0);
        boolean taken = view.dispatchTouchEvent(event);
        event.recycle();
        return taken;
    }

    /** The texts in view, top to bottom. */
    private static List<String> shown() {
        List<String> shown = new ArrayList<>();
        texts(rows(), shown);
        return shown;
    }

    private static void texts(View view, List<String> into) {
        if (view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof TextView) {
            into.add(((TextView) view).getText().toString());
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                texts(group.getChildAt(index), into);
            }
        }
    }
}
