package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ListView;
import android.widget.TextView;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Calendar;
import org.pimalaya.ui.Panels;
import org.pimalaya.ui.SelectionBar;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The lists' bar: the button adding to each, and no title of its own. */
@RunWith(RobolectricTestRunner.class)
public class ListBarTest {
    /** The contacts' word, Contact, in dp: Roboto Medium at 15sp. */
    private static final int WORD = 53;

    private MainActivity host;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        // NOTE: shown, as a view animates only once in a window.
        host =
                Robolectric.buildActivity(MainActivity.class)
                        .create()
                        .start()
                        .resume()
                        .visible()
                        .get();
    }

    @Test
    public void everyListEndsItsBarWithWhatItAdds() throws Exception {
        int[][] lists = {
            {Panels.MAIL, R.string.bar_add_message, R.string.compose_new},
            {Panels.CONTACTS, R.string.bar_add_contact, R.string.contacts_new_short},
            {Panels.CALENDAR, R.string.bar_add_event, R.string.event_new},
            {Panels.TASKS, R.string.bar_add_task, R.string.task_new},
            {Panels.FILES, R.string.bar_add_folder, R.string.attachment_new_folder},
        };
        for (int[] list : lists) {
            show(list[0]);
            assertShown();
            assertEquals(host.getString(list[1]), add().getText().toString());
            assertEquals(host.getString(list[2]), add().getContentDescription());
            ViewGroup bar = (ViewGroup) add().getParent();
            assertEquals("last", bar.getChildCount() - 1, bar.indexOfChild(add()));
        }

        calendar();
        show(Panels.TASKS);
        add().performClick();
        settle();
        assertEquals(Panels.TASK, host.screen);
    }

    /** The narrowest phone it is meant for, on the list with most icons. */
    @Test
    @Config(qualifiers = "fr-w321dp-h780dp-xhdpi")
    public void theContactsBarFitsANarrowPhone() throws Exception {
        show(Panels.CONTACTS);
        assertEquals("Contact", add().getText().toString());
        // NOTE: these tests measure no real glyph, so the word's width is
        // given.
        int whole = dp(8 + 20 + 6 + WORD + 12);
        add().setMinWidth(whole);
        View bar = host.findViewById(R.id.app_bar);
        bar.measure(
                View.MeasureSpec.makeMeasureSpec(dp(321), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        bar.layout(0, 0, bar.getMeasuredWidth(), bar.getMeasuredHeight());

        assertTrue("whole", add().getWidth() >= whole);
        assertEquals("on the rows' margin", dp(321 - 16), add().getRight());
        int end = host.findViewById(R.id.bar_menu).getRight();
        for (int tool :
                new int[] {
                    R.id.contacts_birthdays, R.id.contacts_duplicates, R.id.contacts_transfer
                }) {
            View icon = host.findViewById(tool);
            assertEquals(dp(40), icon.getWidth());
            assertTrue("not over the one before", icon.getLeft() >= end);
            end = icon.getRight();
        }
        assertTrue(add().getLeft() >= end);
    }

    @Test
    public void theButtonIsGreyedOutWhileASyncOrTheFiltersShow() throws Exception {
        show(Panels.CONTACTS);
        host.dockShown = true;
        host.refreshAdd();
        idle();
        assertHeld();

        host.dockShown = false;
        host.refreshAdd();
        idle();
        assertShown();

        View filter = host.headerOf(Panels.CONTACTS).view.findViewById(R.id.header_search_filter);
        filter.performClick();
        idle();
        assertHeld();
        filter.performClick();
        idle();
        assertShown();
    }

    /** An import ending under a sync leaves the button to the sync. */
    @Test
    public void anImportAndASyncEachHoldTheButton() throws Exception {
        show(Panels.CONTACTS);
        host.setListBusy(true);
        idle();
        assertHeld();

        host.dockShown = true;
        host.refreshAdd();
        host.setListBusy(false);
        idle();
        assertHeld();

        host.dockShown = false;
        host.refreshAdd();
        idle();
        assertShown();
    }

    @Test
    public void aListOpenedDuringASyncShowsItsButtonGreyedOut() throws Exception {
        show(Panels.CONTACTS);
        host.dockShown = true;
        show(Panels.MAIL);
        assertHeld();
    }

    @Test
    public void theBarNamesNoListAndCountsASelection() throws Exception {
        show(Panels.CONTACTS);
        ListView list = host.findViewById(R.id.contacts_list);
        AbsListView.OnScrollListener scroll = shadowOf((AbsListView) list).getOnScrollListener();
        scroll.onScroll(list, 3, 4, 20);
        idle();
        assertTrue(host.headerOf(Panels.CONTACTS).scrolled());
        assertEquals("", title());

        SelectionBar.show(host, 2, false, List.of());
        assertEquals("2 selected", title());
        assertEquals(View.GONE, add().getVisibility());

        SelectionBar.ended(host, Panels.CONTACTS);
        settle();
        assertEquals("", title());
        assertShown();
    }

    @Test
    public void aPagesBarOnlyNamesItsAction() throws Exception {
        calendar();
        show(Panels.TASKS);
        host.taskPage.openNew(Panels.TASKS);
        settle();
        assertEquals("Save", texts(host.findViewById(R.id.task_bar)).trim());

        show(Panels.COMPOSE);
        assertEquals("Send", texts(host.findViewById(R.id.compose_bar)).trim());
    }

    /** Opened, the composer names what is written too, the one page that does. */
    @Test
    public void theComposersBarNamesTheMessageAndItsAction() throws Exception {
        new org.pimalaya.account.SecureStore(host)
                .connect(
                        "jane@example.com",
                        org.pimalaya.account.PimDomain.MAIL,
                        "imaps://imap.example.com:993",
                        "smtps://smtp.example.com:465",
                        org.pimalaya.account.AccountCredential.password(
                                "jane@example.com", "secret"));
        host.compose.open();
        settle();
        assertEquals(
                List.of("New message", "Send"),
                List.of(texts(host.findViewById(R.id.compose_bar)).trim().split("\\s*\n\\s*")));
    }

    /** A calendar a new task can go in. */
    private void calendar() {
        new EventStore(host, App.of(host).pimdir())
                .replaceCalendars(
                        "jane@example.com",
                        List.of(
                                new Calendar(
                                        "cal", "Home", "https://dav.example.com/cal/jane/", "",
                                        null, "", true, true)));
    }

    private TextView add() {
        return host.findViewById(R.id.bar_add);
    }

    private String title() {
        return ((TextView) host.findViewById(R.id.bar_title)).getText().toString();
    }

    private void assertShown() {
        assertButton(true, 1f);
    }

    /** In its place, greyed out and taking no tap. */
    private void assertHeld() {
        assertButton(false, 0.4f);
    }

    private void assertButton(boolean enabled, float alpha) {
        assertEquals(View.VISIBLE, add().getVisibility());
        assertEquals(1f, add().getScaleX(), 0f);
        assertEquals(alpha, add().getAlpha(), 0.001f);
        assertEquals(enabled, add().isEnabled());
        assertFalse(add().getText().length() == 0);
    }

    private static String texts(View view) {
        if (view instanceof TextView) {
            return ((TextView) view).getText().toString() + "\n";
        }
        StringBuilder texts = new StringBuilder();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                texts.append(texts(group.getChildAt(index)));
            }
        }
        return texts.toString();
    }

    private int dp(int dp) {
        return Math.round(dp * host.getResources().getDisplayMetrics().density);
    }

    private void show(int panel) throws Exception {
        host.show(panel);
        settle();
    }

    /** Lets the button's animation and the wait before it end. */
    private static void idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
    }

    private void settle() throws Exception {
        for (int round = 0; round < 3; round++) {
            host.interactive.submit(() -> {}).get(15, TimeUnit.SECONDS);
            host.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            idle();
        }
    }
}
