package org.pimalaya.mail;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.client.Mailbox;
import org.pimalaya.pimdir.ItemFixtures;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirItems;
import org.pimalaya.pimdir.PimdirSummary;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** The mail list by thread and a thread's tree, over the real search index. */
@RunWith(RobolectricTestRunner.class)
public class MailThreadsTest {
    private static final String JANE = "jane@example.com";
    private static final String JOHN = "john@example.org";

    private PimdirDb pimdir;
    private PimdirItems items;
    private ItemFixtures fixtures;
    private MailStore store;

    @Before
    public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        pimdir = new PimdirDb(context);
        items = new PimdirItems(pimdir);
        fixtures = new ItemFixtures(pimdir);
        store = new MailStore(context, pimdir);
        for (String account : new String[] {JANE, JOHN}) {
            store.replaceMailboxes(
                    account,
                    List.of(
                            new Mailbox("INBOX", "inbox"),
                            new Mailbox("Sent", "sent"),
                            new Mailbox("Trash", "trash")));
        }
    }

    /** Files one message of January 2026 with its body, as a sync leaves it. */
    private void file(
            String account, String mailbox, String id, int day, String flags, String references)
            throws Exception {
        String collection = store.collectionOf(account, mailbox);
        String date = "Mon, " + day + " Jan 2026 09:00:00 +0000";
        String subject = (references.isEmpty() ? "" : "Re: ") + "[PATCH] threads";
        SQLiteDatabase db = items.writable();
        db.beginTransaction();
        try {
            fixtures.put(
                    db,
                    collection,
                    new ItemFixtures.Row(
                            id,
                            null,
                            PimdirSummary.mail(
                                    id, subject, "Sender", "sender@example.org", null, date, 0,
                                    false),
                            PimdirSummary.mailSortKey(date),
                            new JSONArray(flags).toString(),
                            null));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        String source =
                "Message-ID: <" + id + ">\r\nSubject: " + subject
                        + "\r\nFrom: Sender <sender@example.org>\r\nDate: " + date
                        + (references.isEmpty() ? "" : "\r\nReferences: " + references)
                        + "\r\n\r\nbody\r\n";
        fixtures.putObject(collection, id, source.getBytes(StandardCharsets.UTF_8));
    }

    private MailStore.Query all() {
        return store.query((account, collection) -> true, false, false, "");
    }

    private static List<String> ids(MailThreads.Group group) {
        return group.copies.stream().map(MailThreads.Copy::id).collect(Collectors.toList());
    }

    private static List<String> drawn(List<MailStore.Threaded> thread) {
        List<String> drawn = new ArrayList<>();
        for (MailStore.Threaded threaded : thread) {
            drawn.add(
                    threaded.depth()
                            + " "
                            + threaded.message().id
                            + " "
                            + threaded.message().mailboxLabel);
        }
        return drawn;
    }

    /** A list's thread: b is not on the phone, d is the account's own reply. */
    private void fileThread() throws Exception {
        file(JANE, "INBOX", "a@x", 5, "[\"\\\\Seen\"]", "");
        file(JANE, "INBOX", "c@x", 7, "[]", "<a@x> <b@x>");
        file(JANE, "Sent", "d@x", 8, "[\"\\\\Seen\"]", "<a@x> <b@x> <c@x>");
        file(JANE, "INBOX", "other@x", 6, "[\"\\\\Seen\", \"\\\\Flagged\"]", "");
        file(JOHN, "INBOX", "a@x", 5, "[\"\\\\Seen\"]", "");
    }

    @Test
    public void theListHasOneRowPerThreadAndAccount() throws Exception {
        fileThread();
        assertNull("no index, no threads", store.threads(all(), 0));
        pimdir.startIndex().refresh();

        List<MailThreads.Group> groups = store.threads(all(), 0);

        assertEquals(3, groups.size());
        assertEquals(List.of("d@x", "c@x", "a@x"), ids(groups.get(0)));
        assertEquals(3, groups.get(0).messages());
        assertTrue(groups.get(0).unread());
        assertFalse(groups.get(0).flagged());
        assertEquals("2026-01-08", groups.get(0).newest().day());
        assertEquals("other@x", groups.get(1).newest().id());
        assertTrue(groups.get(1).flagged());
        assertEquals(JOHN, groups.get(2).newest().account());

        List<MailStore.Day> days = MailThreads.days(groups);
        assertEquals(3, days.size());
        assertEquals("2026-01-08", days.get(0).day);
        assertEquals(1, days.get(0).count);

        String inbox = store.collectionOf(JANE, "INBOX");
        groups = store.threads(store.query((a, c) -> c.equals(inbox), false, false, ""), 0);
        assertEquals(List.of("c@x", "a@x"), ids(groups.get(0)));
    }

    @Test
    public void aThreadKnowsALaterMessageOnceIndexed() throws Exception {
        fileThread();
        pimdir.startIndex().refresh();
        assertEquals(3, store.threads(all(), 0).size());

        file(JANE, "INBOX", "e@x", 9, "[]", "<other@x> <b@x>");
        assertEquals("alone until indexed", 4, store.threads(all(), 0).size());
        pimdir.index().refresh();

        List<MailThreads.Group> groups = store.threads(all(), 0);
        assertEquals(2, groups.size());
        assertEquals(List.of("e@x", "d@x", "c@x", "other@x", "a@x"), ids(groups.get(0)));
    }

    @Test
    public void aThreadIsReadAsATreeOverTheMessagesMissing() throws Exception {
        fileThread();
        file(JANE, "Trash", "gone@x", 9, "[]", "<a@x>");
        file(JANE, "Sent", "c@x", 7, "[]", "<a@x> <b@x>");
        String inbox = store.collectionOf(JANE, "INBOX");
        assertEquals(1, store.thread(store.message(inbox, "a@x")).size());
        pimdir.startIndex().refresh();

        String sent = store.mailboxLabel(mailbox("Sent"));
        String received = store.mailboxLabel(mailbox("INBOX"));
        assertEquals(
                List.of("0 a@x " + received, "1 c@x " + received, "2 d@x " + sent),
                drawn(store.thread(store.message(inbox, "a@x"))));
        assertEquals(
                List.of("0 a@x " + received, "1 c@x " + sent, "2 d@x " + sent),
                drawn(store.thread(store.message(store.collectionOf(JANE, "Sent"), "d@x"))));
        assertEquals(
                "from the trash, what is there too",
                4,
                store.thread(store.message(store.collectionOf(JANE, "Trash"), "gone@x")).size());
        assertEquals(
                "another account's copy is another thread",
                1,
                store.thread(store.message(store.collectionOf(JOHN, "INBOX"), "a@x")).size());
    }

    private org.pimalaya.pimdir.PimdirCollections.Stored mailbox(String name) {
        for (org.pimalaya.pimdir.PimdirCollections.Stored stored :
                store.loadMailboxes(List.of(JANE))) {
            if (stored.id.equals(store.collectionOf(JANE, name))) {
                return stored;
            }
        }
        throw new AssertionError(name);
    }

    @Test
    public void aReplyCarriesTheReferencesOfWhatItAnswers() throws Exception {
        file(JANE, "INBOX", "c@x", 7, "[]", "<a@x> <b@x>");
        String inbox = store.collectionOf(JANE, "INBOX");
        assertEquals(List.of("<c@x>"), store.threadOf(inbox, "c@x"));

        JSONObject summary =
                PimdirSummary.mail("c@x", "Re: s", "", "s@example.org", null, null, 0, false);
        JSONArray values = summary.getJSONArray("values");
        value(values, "in-reply-to", 0, "b@x");
        value(values, "references", 0, "a@x");
        value(values, "references", 1, "b@x");
        store.restateFromBody(inbox, "c@x", summary);

        assertEquals(List.of("<a@x>", "<b@x>", "<c@x>"), store.threadOf(inbox, "c@x"));
    }

    private static void value(JSONArray values, String role, int position, String value)
            throws Exception {
        values.put(
                new JSONObject().put("role", role).put("position", position).put("value", value));
    }

    private static MailThreads.Node node(String id, long stamp, String... names) {
        return new MailThreads.Node(id, List.of(names), stamp);
    }

    private static List<String> places(MailThreads.Node... nodes) {
        return MailThreads.tree(List.of(nodes)).stream()
                .map(place -> place.depth() + place.node().id() + "<" + place.parent())
                .collect(Collectors.toList());
    }

    @Test
    public void repliesGoUnderTheNearestMessageHeldByDate() {
        assertEquals(
                List.of("0a<null", "1c<a", "2e<c", "1b<a", "0f<null"),
                places(
                        node("b", 9, "a"),
                        node("e", 5, "a", "c", "missing"),
                        node("f", 7, "missing"),
                        node("c", 3, "a"),
                        node("a", 1)));
    }

    @Test
    public void messagesNamingEachOtherAreAllShown() {
        assertEquals(
                List.of("0b<null", "1a<b"), places(node("a", 1, "b"), node("b", 2, "a")));
        assertEquals(
                3, places(node("a", 1, "c"), node("b", 2, "a"), node("c", 3, "b")).size());
        assertEquals(List.of("0a<null"), places(node("a", 1, "a")));
    }

    @Test
    public void aSubjectIsReadWithoutItsMarks() {
        assertEquals("[PATCH] x", MailThreads.bare("Re: RE: Fwd: [PATCH] x"));
        assertEquals("Regarding", MailThreads.bare("Regarding"));
        assertEquals("", MailThreads.bare("Re:"));
    }

    /**
     * What the trash holds is left out though a view of the account lists it,
     * and is there for a thread opened on a message of the trash.
     */
    @Test
    public void aTrashedMessageInAllMailIsLeftOutOfAnInboxThread() throws Exception {
        store.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("all", "all")));
        file(JANE, "INBOX", "a@x", 5, "[\"\\\\Seen\"]", "");
        file(JANE, "all", "a@x", 5, "[\"\\\\Seen\"]", "");
        file(JANE, "Trash", "gone@x", 9, "[]", "<a@x>");
        file(JANE, "all", "gone@x", 9, "[]", "<a@x>");
        pimdir.startIndex().refresh();

        String inbox = store.collectionOf(JANE, "INBOX");
        List<MailStore.Threaded> opened = store.thread(store.message(inbox, "a@x"));
        assertEquals(
                "trashed message must stay out of an inbox thread even when all mail lists it: "
                        + drawn(opened),
                1,
                opened.size());

        String all = store.collectionOf(JANE, "all");
        opened = store.thread(store.message(all, "gone@x"));
        assertEquals(drawn(opened).toString(), 2, opened.size());
    }

    @Test
    public void aTrashedMessageInImportantViewIsLeftOutOfAnInboxThread() throws Exception {
        store.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("IMPORTANT", "important")));
        file(JANE, "INBOX", "a@x", 5, "[\"\\\\Seen\"]", "");
        file(JANE, "Trash", "gone@x", 9, "[]", "<a@x>");
        file(JANE, "IMPORTANT", "gone@x", 9, "[]", "<a@x>");
        pimdir.startIndex().refresh();

        String inbox = store.collectionOf(JANE, "INBOX");
        List<MailStore.Threaded> opened = store.thread(store.message(inbox, "a@x"));
        assertEquals(
                "trashed message in important view must stay out of an inbox thread: "
                        + drawn(opened),
                1,
                opened.size());
    }
}
