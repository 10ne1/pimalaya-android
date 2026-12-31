package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/**
 * The five lists' rows run edge to edge and start on one line, the unread
 * mark sitting on the avatar rather than in a column of its own.
 */
@RunWith(RobolectricTestRunner.class)
public class ListRowTest {
    private static final int WIDTH = 360;

    @Test
    public void everyRowStartsItsAvatarAndItsTextOnTheSameLines() {
        assertStarts("mail", R.layout.item_message, R.id.message_subject);
        assertStarts("contacts", R.layout.item_contact, R.id.contact_name);
        assertStarts("agenda and files", R.layout.item_event, R.id.event_summary);
        assertStarts("tasks", R.layout.item_task, R.id.task_summary);
    }

    @Test
    public void aHairlineRunsToTheScreensEdge() {
        assertRuns("mail", R.layout.item_message, R.id.message_divider);
        assertRuns("contacts", R.layout.item_contact, R.id.contact_divider);
        assertRuns("agenda and files", R.layout.item_event, R.id.event_divider);
        assertRuns("tasks", R.layout.item_task, R.id.task_divider);
    }

    @Test
    public void theUnreadBadgeSitsOnTheAvatarsCorner() {
        View row = row(R.layout.item_message);
        AvatarSlot.unread(row, true);
        lay(row);

        View badge = row.findViewById(R.id.avatar_unread);
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals("Unread", badge.getContentDescription());
        View slot = row.findViewById(R.id.avatar_slot);
        assertSame(slot, badge.getParent());
        assertEquals(slot.getWidth(), badge.getRight());
        assertEquals(0, badge.getTop());
        assertEquals(16, discLeft(row));
    }

    @Test
    public void aRowSteppingBackKeepsItsBadgeWhole() {
        View row = row(R.layout.item_message);

        AvatarSlot.back(row, true);

        assertEquals(1f, alpha(row.findViewById(R.id.avatar_unread)), 0f);
        assertEquals(0.7f, alpha(row.findViewById(R.id.avatar_disc)), 0f);
        assertEquals(1f, alpha(row.findViewById(R.id.avatar_check)), 0f);
    }

    @Test
    public void aPickedRowKeepsItsBadgeOverTheCheck() {
        View row = row(R.layout.item_message);
        Host host = Robolectric.buildActivity(StubHost.class).get();

        AvatarSlot.unread(row, true);
        AvatarSlot.bind(host, row, "L", "lea@example.org", null, true);

        View badge = row.findViewById(R.id.avatar_unread);
        View check = row.findViewById(R.id.avatar_check);
        assertEquals(View.VISIBLE, check.getVisibility());
        assertEquals(View.VISIBLE, badge.getVisibility());
        ViewGroup slot = row.findViewById(R.id.avatar_slot);
        assertTrue(slot.indexOfChild(badge) > slot.indexOfChild(check));
        assertTrue("its ring takes the picked row's grey", badge.isActivated());
    }

    @Test
    public void noRowIsMarkedUnlessItsListMarksIt() {
        for (int layout :
                new int[] {
                    R.layout.item_message,
                    R.layout.item_contact,
                    R.layout.item_event,
                    R.layout.item_task
                }) {
            assertEquals(View.GONE, row(layout).findViewById(R.id.avatar_unread).getVisibility());
        }
    }

    private static void assertStarts(String list, int layout, int text) {
        View row = row(layout);
        lay(row);
        assertEquals(list, 16, discLeft(row));
        assertEquals(list, 68, left(row.findViewById(text), row));
    }

    private static void assertRuns(String list, int layout, int divider) {
        View row = row(layout);
        lay(row);
        View line = row.findViewById(divider);
        assertEquals(list, 68, left(line, row));
        assertEquals(list, WIDTH, left(line, row) + line.getWidth());
    }

    /** Where the avatar's disc starts, drawn inset in its slot. */
    private static int discLeft(View row) {
        return left(row.findViewById(R.id.avatar_disc), row)
                + row.getResources().getDimensionPixelSize(R.dimen.item_avatar_inset);
    }

    private static View row(int layout) {
        FrameLayout list = new FrameLayout(RuntimeEnvironment.getApplication());
        return LayoutInflater.from(
                        new ContextThemeWrapper(
                                RuntimeEnvironment.getApplication(), R.style.AppTheme))
                .inflate(layout, list, false);
    }

    private static void lay(View row) {
        row.measure(
                View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, row.getMeasuredWidth(), row.getMeasuredHeight());
    }

    private static int left(View view, View row) {
        int left = 0;
        for (View at = view; at != row; at = (View) at.getParent()) {
            left += at.getLeft();
        }
        return left;
    }

    /** How much of a view its own alpha and its parents' leave. */
    private static float alpha(View view) {
        float alpha = view.getAlpha();
        for (View at = view; at.getParent() instanceof View; at = (View) at.getParent()) {
            alpha *= ((View) at.getParent()).getAlpha();
        }
        return alpha;
    }
}
