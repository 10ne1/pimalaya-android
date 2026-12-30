package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.client.Mailbox;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.pimalaya.ui.ListFilter;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The drawer lists the mailboxes each account syncs, a tap opening one. */
@RunWith(RobolectricTestRunner.class)
public class DrawerFoldersTest {
    private static final String JANE = "jane@example.org";
    private static final String JOHN = "john@example.org";

    private Context context;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        for (String email : new String[] {JANE, JOHN}) {
            new SecureStore(context)
                    .connect(
                            email,
                            PimDomain.MAIL,
                            "imaps://imap.example.org:993",
                            "smtps://smtp.example.org:465",
                            AccountCredential.password(email, "secret"));
            store().replaceMailboxes(
                    email,
                    List.of(
                            new Mailbox("INBOX", "inbox"),
                            new Mailbox("Clients", ""),
                            new Mailbox("Drafts", "drafts"),
                            new Mailbox("Sent", "sent"),
                            new Mailbox("Trash", "trash")));
        }
    }

    private MailStore store() {
        return new MailStore(context, App.of(context).pimdir());
    }

    private void toggle(String email, String mailbox) {
        MergedFilter.of(context, PimDomain.MAIL)
                .toggleCollection(store().collectionOf(email, mailbox));
    }

    private MainActivity start() throws Exception {
        MainActivity host =
                Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN))
                        .setup()
                        .get();
        settled(host);
        return host;
    }

    /** Lets the list's reads end and show, the search's debounce included. */
    private static void settled(MainActivity host) throws Exception {
        for (int round = 0; round < 3; round++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            CountDownLatch read = new CountDownLatch(1);
            host.mailList.reads().execute(read::countDown);
            read.await(20, TimeUnit.SECONDS);
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static List<LinearLayout> opened(MainActivity host) {
        host.openAccountsDrawer();
        return rows(host);
    }

    /** The drawer's rows of folders, the accounts' cards left out. */
    private static List<LinearLayout> rows(MainActivity host) {
        List<LinearLayout> rows = new ArrayList<>();
        ViewGroup container = host.findViewById(R.id.home_container);
        for (int index = 0; index < container.getChildCount(); index++) {
            LinearLayout row = (LinearLayout) container.getChildAt(index);
            if (row.getOrientation() == LinearLayout.HORIZONTAL) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static List<String> texts(List<LinearLayout> rows) {
        List<String> texts = new ArrayList<>();
        for (LinearLayout row : rows) {
            StringBuilder text = new StringBuilder();
            for (int index = 0; index < row.getChildCount(); index++) {
                View child = row.getChildAt(index);
                if (child instanceof TextView) {
                    text.append(text.length() > 0 ? " " : "").append(((TextView) child).getText());
                }
            }
            texts.add(text.toString());
        }
        return texts;
    }

    private static String meta(MainActivity host) {
        return ((TextView) header(host).findViewById(R.id.header_meta)).getText().toString();
    }

    private static View header(MainActivity host) {
        ListView list = host.findViewById(R.id.mail_list);
        return list.getAdapter().getView(0, null, list);
    }

    private static Set<String> kept(MainActivity host, String section) {
        return new ListFilter(host, "mail", section).applied().set(section);
    }

    @Test
    public void onlyWhatSyncsIsListedUnderItsAccount() throws Exception {
        assertEquals(List.of("Inbox", "Inbox"), texts(opened(start())));

        toggle(JANE, "Drafts");
        toggle(JANE, "Clients");
        toggle(JANE, "Trash");
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Lunch");
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Dinner");
        assertEquals(
                List.of("Inbox", "Drafts 2", "Clients", "Trash", "Inbox"), texts(opened(start())));
    }

    private void received(String email, String mailbox, String handle, boolean seen)
            throws Exception {
        MailFixtures.received(
                App.of(context).pimdir(), store().collectionOf(email, mailbox), handle, seen);
    }

    /** Each account's own, and no other mailbox's. */
    @Test
    public void theInboxesCarryTheirUnread() throws Exception {
        toggle(JANE, "Clients");
        received(JANE, "INBOX", "one", false);
        received(JANE, "INBOX", "two", false);
        received(JANE, "INBOX", "three", true);
        received(JANE, "Clients", "four", false);
        received(JOHN, "INBOX", "five", false);
        MainActivity host = start();
        assertEquals(List.of("Inbox 2", "Clients", "Inbox 1"), texts(opened(host)));

        received(JANE, "INBOX", "one", true);
        received(JOHN, "INBOX", "five", true);
        host.mailList.reload();
        settled(host);
        assertEquals(List.of("Inbox 1", "Clients", "Inbox"), texts(rows(host)));
    }

    @Test
    public void aTapShowsThatFolderAlone() throws Exception {
        toggle(JANE, "Drafts");
        toggle(JOHN, "Drafts");
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Lunch");
        MailFixtures.draft(context, App.of(context).pimdir(), JOHN, "Dinner");
        MainActivity host = start();
        assertEquals("2 messages", meta(host));
        ((EditText) header(host).findViewById(R.id.header_search_input)).setText("nothing like it");
        settled(host);
        assertEquals("0 messages", meta(host));
        host.showInstant(Panels.CONTACTS);

        opened(host).get(1).performClick();
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals("1 message", meta(host));
        assertEquals(
                Set.of(store().collectionOf(JANE, "Drafts")), kept(host, "mailboxes_on"));

        List<LinearLayout> rows = opened(host);
        for (int index = 0; index < rows.size(); index++) {
            assertEquals(index == 1, rows.get(index).isSelected());
        }
    }

    /** With no pill to take it off by, it would leave an empty list. */
    @Test
    public void aFolderNoLongerSyncedNarrowsNothing() throws Exception {
        toggle(JANE, "Drafts");
        toggle(JOHN, "Drafts");
        MailFixtures.draft(context, App.of(context).pimdir(), JOHN, "Dinner");
        MainActivity host = start();
        opened(host).get(1).performClick();
        settled(host);
        assertEquals("0 messages", meta(host));

        toggle(JANE, "Drafts");
        host.filterChanged();
        settled(host);
        assertEquals("1 message", meta(host));
        assertFalse(texts(opened(host)).subList(0, 2).contains("Drafts"));
    }

    /** The drawer open while a write lands follows it. */
    @Test
    public void theCountFollowsWhileTheDrawerIsOpen() throws Exception {
        toggle(JANE, "Drafts");
        MainActivity host = start();
        assertEquals(List.of("Inbox", "Drafts", "Inbox"), texts(opened(host)));
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Lunch");
        host.mailList.reload();
        settled(host);
        assertEquals(List.of("Inbox", "Drafts 1", "Inbox"), texts(rows(host)));
    }
}
