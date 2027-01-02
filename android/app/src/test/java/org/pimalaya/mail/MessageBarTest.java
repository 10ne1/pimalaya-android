package org.pimalaya.mail;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Dialog;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.FakeAndroidKeyStore;
import org.pimalaya.MainActivity;
import org.pimalaya.R;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.client.Mailbox;
import org.pimalaya.pimdir.ItemFixtures;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowDialog;

/** The reader's one bar: its five actions, what More holds, the outbox's. */
@RunWith(RobolectricTestRunner.class)
public class MessageBarTest {
    private static final String EMAIL = "jane@example.com";
    private static final String SOURCE =
            "From: a@example.org\r\nTo: jane@example.com\r\nSubject: Hello\r\n"
                    + "Message-ID: <42@example.org>\r\n\r\nThe body\r\n";

    private MainActivity host;
    private MailStore store;
    private MessageView reader;
    private String inbox;

    @Before
    public void setUp() throws Exception {
        FakeAndroidKeyStore.install();
        Context context = RuntimeEnvironment.getApplication();
        new SecureStore(context)
                .connect(
                        EMAIL, PimDomain.MAIL, "imaps://imap.example.com", null,
                        AccountCredential.password(EMAIL, "secret"));
        host = Robolectric.buildActivity(MainActivity.class).create().get();
        PimdirDb pimdir = (PimdirDb) held("pimdir");
        store = new MailStore(context, pimdir);
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Archive", "")));
        inbox = store.collectionOf(EMAIL, "INBOX");
        String date = "2026-10-07T08:00:00Z";
        new ItemFixtures(pimdir)
                .put(
                        pimdir.getWritableDatabase(),
                        inbox,
                        new ItemFixtures.Row(
                                "42",
                                SOURCE,
                                PimdirSummary.mail(
                                        "42@example.org", "Hello", "", "a@example.org", null, date,
                                        0, false),
                                PimdirSummary.mailSortKey(date)));

        reader = (MessageView) held("messageView");
        settle();
    }

    @Test
    public void theBarHoldsFiveActionsAndNothingStandsAtTheTop() throws Exception {
        open();

        assertEquals(
                List.of("More", "Important", "Unread", "Forward", "Reply"), labels());
        ViewGroup top = host.findViewById(R.id.message_bar);
        List<View> pressed = new ArrayList<>();
        clickables(top, pressed);
        assertEquals("the back arrow alone", 1, pressed.size());
    }

    @Test
    public void importantTurnsTheStarAndSaysSo() throws Exception {
        open();
        assertEquals("Mark important", bar().getChildAt(1).getContentDescription());

        press("Important");
        assertTrue(message().flagged());
        assertEquals("the label stays", "Important", labels().get(1));
        assertEquals("Unmark important", bar().getChildAt(1).getContentDescription());

        press("Important");
        assertFalse(message().flagged());
        assertEquals("Mark important", bar().getChildAt(1).getContentDescription());
    }

    @Test
    public void unreadLeavesTheMessageUnreadAndGoesBack() throws Exception {
        open();
        assertTrue("opening it marked it read", message().seen());

        press("Unread");

        assertFalse(message().seen());
        assertEquals(Panels.MAIL, host.screen);
    }

    /** From a thread, back to it; from Deleted items, back there. */
    @Test
    public void unreadGoesBackToWhatTheReaderWasOpenedFrom() throws Exception {
        reader.openFromThread(message());
        settle();
        press("Unread");
        assertEquals(Panels.THREAD, host.screen);

        boolean[] back = {false};
        reader.open(message(), () -> back[0] = true);
        settle();
        press("Unread");
        assertTrue("raised again", back[0]);
    }

    /** The body lands after Unread was pressed, and would mark it read. */
    @Test
    public void aBodyComingInAfterUnreadLeavesItSo() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        host.interactive.execute(
                () -> {
                    try {
                        held.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                    }
                });
        reader.open(message());
        idle();
        action("Unread").performClick();
        host.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
        idle();
        held.countDown();
        settle();

        assertFalse(message().seen());
    }

    @Test
    public void moreHoldsTheOtherActionsDeleteFurthestFromTheBar() throws Exception {
        open();
        press("More");

        Dialog sheet = ShadowDialog.getLatestDialog();
        List<View> rows = new ArrayList<>();
        clickables(sheet.getWindow().getDecorView(), rows);
        List<String> labels = new ArrayList<>();
        for (View row : rows) {
            labels.add(text(row));
        }
        assertEquals(
                List.of("Delete", "Move", "Copy to another mailbox", "Add to tasks"), labels);

        rows.get(0).performClick();
        settle();
        assertFalse("the sheet leaves first", sheet.isShowing());
        assertTrue("then it asks", ShadowAlertDialog.getLatestAlertDialog().isShowing());
        assertEquals(Panels.MESSAGE, host.screen);
    }

    @Test
    public void aMessageInTheOutboxShowsItsOwnActions() throws Exception {
        MailFixtures.queue(store, EMAIL, "q@example.org", "Later", null);
        reader.open(store.outbox().outgoing().get(0));
        settle();
        assertEquals(List.of("Delete"), labels());

        store.outbox()
                .parkUncertain(store.outbox().outgoing(EMAIL).get(0).id, "the connection died");
        reader.open(store.outbox().outgoing().get(0));
        settle();
        assertEquals(List.of("Delete", "Send again"), labels());
    }

    /** What the activity holds under {@code name}. */
    private Object held(String name) throws Exception {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(host);
    }

    private MailStore.StoredMessage message() {
        return store.message(inbox, "42");
    }

    private void open() throws Exception {
        reader.open(message());
        settle();
    }

    private LinearLayout bar() {
        return host.findViewById(R.id.message_bottom);
    }

    private List<String> labels() {
        List<String> labels = new ArrayList<>();
        for (int index = 0; index < bar().getChildCount(); index++) {
            labels.add(text(bar().getChildAt(index)));
        }
        return labels;
    }

    private View action(String label) {
        return bar().getChildAt(labels().indexOf(label));
    }

    private void press(String label) throws Exception {
        action(label).performClick();
        settle();
    }

    private static void clickables(View view, List<View> found) {
        if (view.hasOnClickListeners() && view.getVisibility() == View.VISIBLE) {
            found.add(view);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                clickables(group.getChildAt(index), found);
            }
        }
    }

    /** The one text under a view. */
    private static String text(View view) {
        if (view instanceof TextView) {
            return ((TextView) view).getText().toString();
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                String found = text(group.getChildAt(index));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Lets the reads, the writes and what they post run out. */
    private void settle() throws Exception {
        for (int round = 0; round < 4; round++) {
            host.interactive.submit(() -> {}).get(15, TimeUnit.SECONDS);
            host.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            idle();
        }
    }
}
