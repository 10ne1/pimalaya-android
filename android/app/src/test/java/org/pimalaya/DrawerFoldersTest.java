package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.client.Mailbox;
import org.pimalaya.mail.MailCounts;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.pimalaya.ui.ListFilter;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowAlertDialog;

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

    /** The account's settings say which rows carry a count. */
    @Test
    public void theCountsAreChosenPerMailbox() throws Exception {
        toggle(JANE, "Clients");
        toggle(JANE, "Drafts");
        received(JANE, "INBOX", "one", false);
        received(JANE, "Clients", "two", false);
        received(JANE, "Clients", "three", true);
        received(JOHN, "INBOX", "four", false);
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Lunch");
        MainActivity host = start();
        assertEquals(
                List.of("Inbox 1", "Drafts 1", "Clients", "Inbox 1"), texts(opened(host)));

        ((ViewGroup) host.findViewById(R.id.home_container)).getChildAt(0).performClick();
        settled(host);
        clickSetting(host, host.getString(R.string.mail_counts_title));
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        View root = dialog.getWindow().getDecorView();
        assertEquals(
                List.of(
                        "Inbox, Unread",
                        "Drafts, All",
                        "Clients, None"),
                picked(root));
        choice(root, "Inbox, None").performClick();
        choice(root, "Drafts, None").performClick();
        choice(root, "Clients, Unread").performClick();
        dialog.dismiss();
        settled(host);
        assertEquals(List.of("Inbox", "Drafts", "Clients 1", "Inbox 1"), texts(rows(host)));

        choice(root, "Clients, All").performClick();
        choice(root, "Inbox, All").performClick();
        assertEquals(List.of("Inbox, All", "Drafts, None", "Clients, All"), picked(root));
        settled(host);
        assertEquals(List.of("Inbox 1", "Drafts", "Clients 2", "Inbox 1"), texts(rows(host)));

        MailCounts.forget(context, List.of(store().collectionOf(JANE, "Clients")));
        host.mailList.reload();
        settled(host);
        assertEquals(List.of("Inbox 1", "Drafts", "Clients", "Inbox 1"), texts(rows(host)));
    }

    /** The choices of the counts' dialog ticked, by mailbox and kind. */
    private static List<String> picked(View root) {
        List<String> picked = new ArrayList<>();
        for (RadioButton choice : choices(root)) {
            if (choice.isChecked()) {
                picked.add(choice.getContentDescription().toString());
            }
        }
        return picked;
    }

    private static RadioButton choice(View root, String described) {
        for (RadioButton choice : choices(root)) {
            if (described.contentEquals(choice.getContentDescription())) {
                return choice;
            }
        }
        throw new AssertionError(described);
    }

    private static List<RadioButton> choices(View view) {
        List<RadioButton> choices = new ArrayList<>();
        if (view instanceof RadioButton) {
            choices.add((RadioButton) view);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                choices.addAll(choices(group.getChildAt(index)));
            }
        }
        return choices;
    }

    /** Clicks the account settings' row titled {@code text}, on screen or not. */
    private static void clickSetting(MainActivity host, String text) {
        ListView list = host.findViewById(R.id.account_list);
        ArrayList<View> found = new ArrayList<>();
        for (int index = 0; index < list.getAdapter().getCount(); index++) {
            list.getAdapter()
                    .getView(index, null, list)
                    .findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT);
        }
        assertEquals(1, found.size());
        View row = found.get(0);
        while (!row.hasOnClickListeners()) {
            row = (View) row.getParent();
        }
        row.performClick();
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
