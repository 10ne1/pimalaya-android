package org.pimalaya.mail;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.Flags;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.MailPage;
import org.pimalaya.client.MailRequest;
import org.pimalaya.client.MailSession;
import org.pimalaya.client.MailWire;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.MessageRef;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.client.PimalayaException;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * An IMAP mailbox the server renumbered (UIDVALIDITY) under staged actions.
 *
 * <p>Each UID names another message then: an action reaches the message it was
 * made on by its new UID, or waits, and never reaches another. The real
 * bridge, engine and store over a server holding its mailboxes, which compares
 * the UIDVALIDITY of a listing and of a write as the IMAP bridge does.
 */
@RunWith(RobolectricTestRunner.class)
public class MailRenumberTest {
    private static final String EMAIL = "jane@example.com";

    private static final String RECENT = "2026-10-07T08:00:00Z";

    private static final String OLD = "2019-03-01T08:00:00Z";

    private PimdirDb pimdir;
    private Server server;
    private MailEngine engine;
    private String accountId;
    private String inbox;
    private String archive;

    /** One mailbox of the server: its UIDVALIDITY, and a message per UID. */
    private static final class Box {
        int validity = 1;
        final Map<String, String> messages = new TreeMap<>();

        /** The UIDs the next delta says arrived. */
        final List<String> arrived = new ArrayList<>();

        /** Renumbers the mailbox, its messages in the order given. */
        void renumber(String... subjects) {
            validity += 1;
            messages.clear();
            for (String subject : subjects) {
                messages.put(String.valueOf(messages.size() + 1), subject);
            }
        }

        /** The messages a round over its scope lists, or a delta's arrivals. */
        JSONArray list(MailRequest request) throws JSONException {
            String since = request.scope().since();
            JSONArray items = new JSONArray();
            for (Map.Entry<String, String> message : messages.entrySet()) {
                JSONObject item = named(message.getKey(), message.getValue());
                String date = item.getJSONObject("summary").getString("date");
                boolean listed =
                        request.listing().round()
                                ? since == null || date.compareTo(since) >= 0
                                : arrived.contains(message.getKey());
                if (listed) {
                    items.put(item);
                }
            }
            arrived.clear();
            return items;
        }

        /** Whether UIDs listed under {@code checkpoint} name others now. */
        boolean renumbered(String checkpoint) {
            return checkpoint != null && !checkpoint.startsWith(validity + ":");
        }
    }

    /** A server of mailboxes, recording each write by the message it hit. */
    private static final class Server extends MailClient {
        final Map<String, Box> boxes = new HashMap<>();
        final List<String> writes = new ArrayList<>();

        /** What happens on the server once a listing was answered. */
        Runnable listed = () -> {};

        /** What happens on the server once a copy was made. */
        Runnable copied = () -> {};

        @Override
        public MailPage enumerateMailbox(MailSession session, String mailbox, MailRequest request) {
            Box box = boxes.get(mailbox);
            MailRequest.Listing listing = request.listing();
            String held = listing.round() ? request.held() : listing.checkpoint();
            try {
                JSONObject page = new JSONObject();
                if (box.renumbered(held)) {
                    page.put("renumbered", true);
                } else {
                    page.put("items", box.list(request))
                            .put("complete", listing.round())
                            .put("last", true)
                            .put("checkpoint", box.validity + ":1");
                }
                listed.run();
                return MailWire.page(page);
            } catch (JSONException failure) {
                throw new AssertionError(failure);
            }
        }

        @Override
        public void destroy(MailSession session, MessageRef message) {
            writes.add("destroy " + written(message));
        }

        @Override
        public void copy(MailSession session, MessageRef message, String target) {
            writes.add("copy " + written(message) + " to " + target);
            copied.run();
        }

        @Override
        public void setFlag(
                MailSession session, MessageRef message, Flags.Marker flag, boolean add) {
            writes.add("flag " + written(message));
        }

        /** The message a write reaches, refused once its mailbox renumbered. */
        private String written(MessageRef message) {
            Box box = boxes.get(message.mailbox());
            if (box.renumbered(message.listed())) {
                throw new PimalayaException("IMAP mailbox was renumbered since it was listed");
            }
            return box.messages.get(message.id());
        }
    }

    /** The message {@code subject} listed at {@code handle}, "old" long ago. */
    private static JSONObject named(String handle, String subject) throws JSONException {
        String date = subject.startsWith("old") ? OLD : RECENT;
        String id = subject + "@example.org";
        return new JSONObject()
                .put("handle", handle)
                .put("flags", new JSONArray())
                .put("linkId", id)
                .put(
                        "summary",
                        PimdirSummary.mail(
                                id, subject, "", "a@example.org", null, date, 0, false))
                .put("sortKey", PimdirSummary.mailSortKey(date));
    }

    @Before
    public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        pimdir = new PimdirDb(context);
        MailStore store = new MailStore(context, pimdir);
        store.replaceMailboxes(
                EMAIL, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Archive", "")));
        inbox = store.collectionOf(EMAIL, "INBOX");
        archive = store.collectionOf(EMAIL, "Archive");

        server = new Server();
        server.boxes.put("INBOX", new Box());
        server.boxes.put("Archive", new Box());
        accountId = new PimdirAccount(context).idOf(EMAIL);
        engine = engine();
    }

    /** A driver of the account on the server. */
    private MailEngine engine() {
        return new MailEngine(
                pimdir,
                new Clients(
                        new AccountClient(), new ContactClient(), new CalendarClient(),
                        server, new OfflineClient()),
                null,
                accountId);
    }

    private void sync(String collection, String since) {
        new OfflineClient().syncImmutable(engine, collection, since, false);
    }

    /** The store's live messages of a mailbox: each UID, and what it names. */
    private Map<String, String> held(String collection) {
        Map<String, String> held = new TreeMap<>();
        try (Cursor cursor =
                pimdir.getReadableDatabase()
                        .rawQuery(
                                "SELECT b.handle, i.link_id, s.title FROM bindings b"
                                        + " JOIN items i ON i.id = b.item"
                                        + " JOIN summary s ON s.item = i.id"
                                        + " WHERE i.collection = ? AND i.deleted = 0"
                                        + " AND i.retained_at IS NULL",
                                new String[] {collection})) {
            while (cursor.moveToNext()) {
                String subject = cursor.getString(2);
                assertEquals("its own summary", subject + "@example.org", cursor.getString(1));
                held.put(cursor.getString(0), subject);
            }
        }
        return held;
    }

    /**
     * Actions staged before the server renumbered the mailbox reach the
     * messages they were made on, and no message takes another's row.
     */
    @Test
    public void aStagedActionFollowsItsMessageAcrossARenumbering() throws Exception {
        Box box = server.boxes.get("INBOX");
        box.messages.putAll(Map.of("1", "one", "2", "two", "3", "three"));
        sync(inbox, null);
        engine.mutateRemove(inbox, "1");
        engine.mutateFlags(inbox, "2", Flags.of(Flags.Marker.SEEN));

        box.renumber("three", "one", "two");
        sync(inbox, null);

        server.writes.sort(null);
        assertEquals(List.of("destroy one", "flag two"), server.writes);
        assertEquals(Map.of("1", "three", "3", "two"), held(inbox));
        assertFalse("nothing waits", engine.offline.pending(inbox));
    }

    /**
     * A mailbox renumbered between a pass's listing and its writes is written
     * nothing: the action stays staged, and the next pass carries it out.
     */
    @Test
    public void aWriteRefusedByARenumberingWaitsForTheNextListing() throws Exception {
        Box box = server.boxes.get("INBOX");
        box.messages.putAll(Map.of("1", "one", "2", "two"));
        sync(inbox, null);
        engine.mutateRemove(inbox, "1");

        server.listed = () -> box.renumber("two", "one");
        assertThrows(PimalayaException.class, () -> sync(inbox, null));
        assertEquals(List.of(), server.writes);
        assertTrue("still staged", engine.offline.pending(inbox));

        server.listed = () -> {};
        sync(inbox, null);
        assertEquals(List.of("destroy one"), server.writes);
        assertEquals(Map.of("1", "two"), held(inbox));
    }

    /**
     * A copy names its message by the UID another mailbox's listing gave it:
     * that mailbox renumbered, the copy waits for its next listing.
     */
    @Test
    public void aCopyOutOfARenumberedMailboxTakesItsMessage() throws Exception {
        Box box = server.boxes.get("INBOX");
        box.messages.putAll(Map.of("1", "one", "2", "two"));
        sync(inbox, null);
        sync(archive, null);
        engine.mutateCopy(inbox, "1", archive);

        box.renumber("two", "one");
        assertThrows(PimalayaException.class, () -> sync(archive, null));
        assertEquals(List.of(), server.writes);

        sync(inbox, null);
        sync(archive, null);
        assertEquals(List.of("copy one to Archive"), server.writes);
    }

    /**
     * Mailboxes sync side by side: one rebuilt while the copies out of it are
     * pushed, the next copy waits rather than take the message its UID names
     * now.
     */
    @Test
    public void aCopyWhoseMailboxIsRebuiltMeanwhileWaits() throws Exception {
        Box box = server.boxes.get("INBOX");
        box.messages.putAll(Map.of("1", "one", "2", "two"));
        sync(inbox, null);
        sync(archive, null);
        engine.mutateCopy(inbox, "1", archive);
        engine.mutateCopy(inbox, "2", archive);

        server.copied =
                () -> {
                    server.copied = () -> {};
                    box.renumber("two", "one");
                    new OfflineClient().syncImmutable(engine(), inbox, null, false);
                };
        sync(archive, null);
        sync(archive, null);

        server.writes.sort(null);
        assertEquals(List.of("copy one to Archive", "copy two to Archive"), server.writes);
    }

    /**
     * A rebuild lists the mailbox whole, and brings in no mail older than what
     * the mailbox keeps, but the older message the store holds already.
     */
    @Test
    public void aRebuildLeavesOutTheMailBelowTheFloor() throws Exception {
        Box box = server.boxes.get("INBOX");
        box.messages.putAll(Map.of("1", "one", "2", "old-held"));
        sync(inbox, "2026-01-01T00:00:00Z");
        box.arrived.add("2");
        sync(inbox, "2026-01-01T00:00:00Z");
        assertEquals(Map.of("1", "one", "2", "old-held"), held(inbox));

        box.renumber("old-held", "old-unheld", "one", "two");
        sync(inbox, "2026-01-01T00:00:00Z");

        Map<String, String> held = held(inbox);
        assertEquals(Map.of("1", "old-held", "3", "one", "4", "two"), held);
    }
}
