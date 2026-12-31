package org.pimalaya.pimdir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.client.Card;
import org.pimalaya.client.Clients;
import org.pimalaya.client.Mailbox;
import org.pimalaya.contact.ContactStager;
import org.pimalaya.contact.PimdirContacts;
import org.pimalaya.mail.MailStager;
import org.pimalaya.mail.MailStore;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

/**
 * Deleted items: what the store retains, restored or purged.
 *
 * <p>Restored as a local creation, through io-pimdir's canonical statements and
 * the real bridge and engine.
 */
@RunWith(RobolectricTestRunner.class)
public class DeletedItemsTest {
    private static final String BOOK = "https://dav.example.com/books/b1/";
    private static final String OTHER = "https://dav.example.com/books/b2/";
    private static final String EMAIL = "jane@example.com";

    private Context context;
    private PimdirDb pimdir;
    private ItemFixtures fixtures;
    private PimdirContacts contacts;
    private DeletedItems deleted;
    private SQLiteDatabase db;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        pimdir = new PimdirDb(context);
        fixtures = new ItemFixtures(pimdir);
        contacts = new PimdirContacts(pimdir);
        deleted = new DeletedItems(pimdir, context);
        db = pimdir.getWritableDatabase();
        for (String book : new String[] {BOOK, OTHER}) {
            db.execSQL(
                    "INSERT INTO collections(id, account, kind, name)"
                            + " VALUES(?, 'acct', 'text/vcard', ?)",
                    new Object[] {book, book});
        }
    }

    private ContactStager engine() {
        return new ContactStager(pimdir, Clients.real());
    }

    private static String vcard(String uid, String name) {
        return "BEGIN:VCARD\r\nVERSION:4.0\r\nUID:" + uid + "\r\nFN:" + name
                + "\r\nEMAIL:" + uid + "@example.org\r\nEND:VCARD\r\n";
    }

    /** A card created and deleted before any push: withdrawn, so retained. */
    private void retainedCard(String uid, String name) {
        contacts.save(BOOK, new Card(uid, null, null, vcard(uid, name)));
        contacts.stageDelete(BOOK, uid);
    }

    /** Pretends a sync confirmed the card, its base pinning the body. */
    private void bind(String collection, String linkId, String handle) {
        String object = string(
                "SELECT (SELECT o.hash FROM objects o WHERE o.id = items.object) FROM items WHERE collection = ? AND link_id = ?",
                collection, linkId);
        db.execSQL(
                "UPDATE bindings SET handle = ?, base_object = (SELECT id FROM objects WHERE hash = ?), base_revision = 'etag',"
                        + " base_present = 1"
                        + " WHERE item = (SELECT id FROM items WHERE collection = ? AND link_id = ?)"
                        + " AND source = 'server'",
                new Object[] {handle, object, collection, linkId});
        db.execSQL(
                "INSERT INTO bindings(item, collection, source, handle, base_object,"
                        + " base_revision, base_present) SELECT i.id, i.collection, 'server', ?,"
                        + " (SELECT id FROM objects WHERE hash = ?),"
                        + " 'etag', 1 FROM items i WHERE i.collection = ? AND i.link_id = ?"
                        + " AND NOT EXISTS (SELECT 1 FROM bindings b WHERE b.item = i.id"
                        + " AND b.source = 'server')",
                new Object[] {handle, object, collection, linkId});
        db.execSQL(
                "UPDATE objects SET refcount = refcount + 1 WHERE hash = ?",
                new Object[] {object});
    }

    private long scalar(String sql, String... args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : -1;
        }
    }

    private String string(String sql, String... args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            return cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getString(0) : null;
        }
    }

    private DeletedItems.Row only() {
        List<DeletedItems.Row> rows = deleted.list();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    @Test
    public void aRetentionCutoffIsStampedInUtcToTheMillisecond() {
        assertEquals("1970-01-01T00:00:00.000Z", DeletedItems.stamp(new Date(0)));
        assertEquals("2026-03-05T14:07:09.042Z", DeletedItems.stamp(new Date(1772719629042L)));
    }

    @Test
    public void aRetentionStampIsReadToTheMillisecond() {
        retainedCard("u1", "Jane Doe");
        db.execSQL("UPDATE items SET retained_at = '2026-03-05T14:07:09.042Z' WHERE link_id = 'u1'");

        assertEquals(1772719629042L, only().retainedAt);
    }

    @Test
    public void aRetainedCardIsListedWithItsSummary() {
        retainedCard("u1", "Jane Doe");

        DeletedItems.Row row = only();
        assertEquals("Jane Doe", row.title);
        assertEquals(BOOK, row.collection.id);
        assertFalse(row.waiting());
        assertTrue(row.stored());
        assertTrue("what a purge would release", deleted.retainedBytes() > 0);
    }

    @Test
    public void restoringIntoTheLastCollectionRevivesTheRow() throws Exception {
        retainedCard("u1", "Jane Doe");
        long seq = scalar("SELECT seq FROM items WHERE link_id = 'u1'");

        deleted.restore(engine(), only(), BOOK);

        // NOTE: the retained row comes back, its public id kept (STORAGE
        // §11.1), as a create the next sync uploads.
        assertEquals(1, scalar("SELECT count(*) FROM items WHERE link_id = 'u1'"));
        assertEquals(seq, scalar("SELECT seq FROM items WHERE link_id = 'u1'"));
        assertEquals(0, scalar("SELECT count(*) FROM items WHERE link_id = 'u1'"
                + " AND (deleted = 1 OR retained_at IS NOT NULL)"));
        assertEquals(PimdirStorage.provisionalOf("u1"),
                string("SELECT handle FROM bindings WHERE item IN (SELECT id FROM items WHERE link_id = 'u1')"));
        List<PimdirContacts.Indexed> listed = contacts.list(BOOK);
        assertEquals(1, listed.size());
        assertTrue(deleted.list().isEmpty());
    }

    @Test
    public void restoringElsewhereAddsANewPlacement() throws Exception {
        retainedCard("u2", "Bob");

        deleted.restore(engine(), only(), OTHER);

        assertEquals(1, contacts.list(OTHER).size());
        assertTrue("the last collection keeps none", contacts.list(BOOK).isEmpty());
        assertEquals("one identity, one public id",
                scalar("SELECT seq FROM items WHERE collection = ? AND link_id = 'u2'", BOOK),
                scalar("SELECT seq FROM items WHERE collection = ? AND link_id = 'u2'", OTHER));
        DeletedItems.Row row = only();
        assertEquals("still retained where it was deleted", BOOK, row.collection.id);
    }

    @Test
    public void restoringWhereTheItemLivesIsRefused() throws Exception {
        retainedCard("u3", "Carol");
        contacts.save(OTHER, new Card("u3", null, null, vcard("u3", "Carol")));

        try {
            deleted.restore(engine(), only(), OTHER);
            fail("restored over a live item");
        } catch (DeletedItems.RefusedException refused) {
            assertEquals(DeletedItems.Refusal.PRESENT, refused.refusal);
        }
    }

    @Test
    public void aWaitingRowIsUntouchedByThePurge() throws Exception {
        // NOTE: bound by its server, deleted locally: a tombstone the next sync
        // pushes, still bound, so waiting.
        contacts.save(BOOK, new Card("u4", null, null, vcard("u4", "Dan")));
        bind(BOOK, "u4", "c4.vcf");
        contacts.stageDelete(BOOK, "u4");
        retainedCard("u5", "Erin");
        String purgedObject = string("SELECT (SELECT o.hash FROM objects o WHERE o.id = items.object) FROM items WHERE link_id = 'u5'");

        List<DeletedItems.Row> rows = deleted.list();
        assertEquals(2, rows.size());
        assertTrue("the waiting row first", rows.get(0).waiting());
        assertEquals("u4", rows.get(0).linkId);
        try {
            deleted.restore(engine(), rows.get(0), BOOK);
            fail("restored a row a source binds");
        } catch (DeletedItems.RefusedException refused) {
            assertEquals(DeletedItems.Refusal.WAITING, refused.refusal);
        }

        assertEquals(1, deleted.purgeBefore("9999-12-31T00:00:00.000Z"));

        assertEquals(0, scalar("SELECT count(*) FROM items WHERE link_id = 'u5'"));
        assertEquals("its body collected", 0,
                scalar("SELECT count(*) FROM objects WHERE hash = ?", purgedObject));
        assertFalse(new PimdirBlobs(pimdir.blobs()).has(purgedObject));
        assertEquals("the waiting row stays, still bound", 1,
                scalar("SELECT count(*) FROM items i JOIN bindings b"
                        + " ON b.item = i.id"
                        + " WHERE i.link_id = 'u4' AND i.deleted = 1"));
        assertEquals(0, deleted.retainedBytes());
        assertTrue(only().waiting());
    }

    /** One mailbox account; returns its INBOX collection. */
    private String inbox() {
        MailStore store = new MailStore(context, pimdir);
        store.replaceMailboxes(EMAIL, List.of(new Mailbox("INBOX", "inbox")));
        return store.collectionOf(EMAIL, "INBOX");
    }

    private MailStager mailEngine() {
        return new MailStager(pimdir, Clients.real());
    }

    /** Files one message as a listing does, bound and agreed. */
    private void mail(String inbox, String handle) throws JSONException {
        String date = "2026-10-07T08:00:00Z";
        JSONObject placement =
                new JSONObject()
                        .put("collection", inbox)
                        .put("handle", handle)
                        .put("linkId", handle)
                        .put("level", "meta")
                        .put("status", "clean")
                        .put(
                                "summary",
                                PimdirSummary.mail(
                                        "<m" + handle + "@example.org>", "Hello", "Ann",
                                        "ann@example.org", null, date, 0, false))
                        .put("sortKey", PimdirSummary.mailSortKey(date))
                        .put("flags", new JSONArray())
                        .put("base", new JSONObject().put("flags", new JSONArray()));
        write(new JSONObject().put("op", "upsert").put("placement", placement));
    }

    private void drop(String inbox, String handle) throws JSONException {
        write(
                new JSONObject()
                        .put("op", "drop")
                        .put("collection", inbox)
                        .put("handle", handle)
                        .put("reason", "deleted"));
    }

    private void write(JSONObject op) throws JSONException {
        String reply =
                mailEngine()
                        .serve(
                                new JSONObject()
                                        .put("op", "write")
                                        .put("writes", new JSONArray().put(op))
                                        .toString());
        assertEquals("{}", reply);
    }

    /** A message gone from its server is kept by nothing, nor asked about. */
    @Test
    public void aRetainedMailIsPurgedUnaskedAndTheCardStays() throws Exception {
        String inbox = inbox();
        mail(inbox, "42");
        fixtures.putObject(
                inbox,
                "42",
                "Message-ID: <m42@example.org>\r\nSubject: Hello\r\n\r\nbody\r\n"
                        .getBytes(StandardCharsets.UTF_8));
        String body = string("SELECT hash FROM objects");
        drop(inbox, "42");
        assertTrue("not listed", deleted.list().isEmpty());
        assertEquals("nor weighed", 0, deleted.retainedBytes());

        retainedCard("u6", "Fay");
        assertEquals("freeing leaves mail alone", 0, deleted.purgeBefore("2001-01-01T00:00:00Z"));
        assertEquals(1, deleted.purgeMail());
        assertEquals(0, scalar("SELECT count(*) FROM items WHERE link_id = '42'"));
        assertFalse(new PimdirBlobs(pimdir.blobs()).has(body));
        assertEquals("u6", only().linkId);
        assertEquals(1, deleted.purgeBefore("9999-12-31T00:00:00.000Z"));
    }

    @Test
    public void freeingLeavesARetainedMail() throws Exception {
        String inbox = inbox();
        mail(inbox, "42");
        drop(inbox, "42");
        assertEquals(0, deleted.purgeBefore("9999-12-31T00:00:00.000Z"));
        assertEquals(1, deleted.purgeMail());
    }

    /**
     * The deletes waiting when the trash first syncs come back, once: the
     * refused ones too, but neither a move's nor a replaced draft's.
     */
    @Test
    public void theDeletesWaitingAreTakenBackOnce() throws Exception {
        MailStore store = new MailStore(context, pimdir);
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Trash", "trash")));
        String inbox = store.collectionOf(EMAIL, "INBOX");
        String trash = store.collectionOf(EMAIL, "Trash");
        String drafts = store.collectionOf(EMAIL, "Drafts");
        mail(inbox, "cancelled");
        mail(inbox, "moved");
        mail(trash, "gone");
        mail(drafts, "replaced");
        mailEngine().mutateRemove(inbox, "cancelled");
        mailEngine().mutateMove(inbox, "moved", trash);
        mailEngine().mutateRemove(trash, "gone");
        mailEngine().mutateRemove(drafts, "replaced");
        db.execSQL(
                "UPDATE bindings SET refusal = 'NO', refused_key = '0123456789abcdef',"
                        + " refused_at = '2026-01-01T00:00:00.000Z' WHERE handle = 'cancelled'");

        deleted.reviveMail();
        assertEquals("live", string(LIVE, inbox, "cancelled"));
        assertNull(string("SELECT refusal FROM bindings WHERE handle = 'cancelled'"));
        assertEquals("live", string(LIVE, trash, "gone"));
        assertEquals("its row is in the trash", "deleted", string(LIVE, inbox, "moved"));
        assertEquals("live", string(LIVE, trash, "moved"));
        assertEquals("deleted", string(LIVE, drafts, "replaced"));

        mailEngine().mutateRemove(trash, "gone");
        deleted.reviveMail();
        assertEquals("decided since", "deleted", string(LIVE, trash, "gone"));
    }

    private static final String LIVE =
            "SELECT CASE deleted WHEN 0 THEN 'live' ELSE 'deleted' END FROM items"
                    + " WHERE collection = ? AND link_id = ?";
}
