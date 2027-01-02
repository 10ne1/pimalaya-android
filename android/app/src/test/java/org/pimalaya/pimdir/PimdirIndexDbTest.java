package org.pimalaya.pimdir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.client.Mailbox;
import org.pimalaya.mail.MailStore;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * index.db's handle on the platform's classes over SQLite 3.18.2: rollback
 * journal mode with the store attached, and a run that leaves the store's
 * writer free.
 */
@RunWith(RobolectricTestRunner.class)
public class PimdirIndexDbTest {
    private PimdirDb store;
    private PimdirIndexDb index;

    @Before
    public void setUp() {
        store = new PimdirDb(RuntimeEnvironment.getApplication());
        index = new PimdirIndexDb(store);
    }

    private static String scalar(SQLiteDatabase db, String sql) {
        try (Cursor cursor = PimdirDb.typed(db, sql, new Object[0])) {
            assertTrue(cursor.moveToFirst());
            return cursor.getString(0);
        }
    }

    @Test
    public void indexDbKeepsARollbackJournalWithTheStoreAttached() {
        String mode = index.run(handle -> scalar(handle, "PRAGMA main.journal_mode"));
        assertNotEquals("wal", mode);
        assertEquals(
                "the store, attached, keeps its own",
                "wal",
                index.run(handle -> scalar(handle, "PRAGMA store.journal_mode")));
        assertEquals(
                "pimalaya-android",
                index.run(handle -> scalar(handle, "SELECT shape FROM index_meta")));
    }

    @Test
    public void aFreshStoreIsCreatedBeforeItsIndexReadsIt() {
        // NOTE: what App.pimdir does on a fresh install: the helper has not
        // opened pimdir.db yet, so the store has no schema when the index's
        // first refresh attaches it (on the API 26 emulator, 2026-11-01: no
        // such table: store.store_meta).
        PimdirIndexDb first = store.startIndex();
        org.json.JSONObject report = first.refresh();
        assertNotNull("the index answered", report);
        assertTrue(report.optBoolean("exhausted"));
        assertEquals(
                "pimalaya-android",
                first.run(handle -> scalar(handle, "SELECT shape FROM index_meta")));
    }

    @Test
    public void aRunReadingTheStoreLeavesItsWriterFree() {
        // NOTE: the platform's own transactions below API 35 are immediate or
        // exclusive, and one on index.db would take the attached store's
        // write lock: this write would wait, then fail as locked.
        int wrote =
                index.run(
                        handle -> {
                            scalar(handle, "SELECT count(*) FROM store.items");
                            return PimdirDb.exec(
                                    store.getWritableDatabase(),
                                    "SET_COLLECTION_ROLE",
                                    Map.of("collection", "none", "role", "none"));
                        });
        assertEquals(0, wrote);
    }

    @Test
    public void aRemovedFoldedListenerLeavesAnotherAlive() {
        PimdirIndexDb started = store.startIndex();
        AtomicInteger first = new AtomicInteger();
        AtomicInteger second = new AtomicInteger();
        Runnable firstListener = first::incrementAndGet;
        Runnable secondListener = second::incrementAndGet;
        started.onFolded.add(firstListener);
        started.onFolded.add(secondListener);
        started.onFolded.remove(secondListener);

        ItemFixtures fixtures = new ItemFixtures(store);
        MailStore mail = new MailStore(RuntimeEnvironment.getApplication(), store);
        mail.replaceMailboxes("a@example.org", List.of(new Mailbox("INBOX", "")));
        String collection = mail.collectionOf("a@example.org", "INBOX");
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            fixtures.put(
                    db,
                    collection,
                    new ItemFixtures.Row(
                            "1",
                            null,
                            PimdirSummary.mail(
                                    "<1@x>", "One", "Ann", "ann@example.org", null,
                                    "Mon, 5 Jan 2026 09:00:00 +0000", 0, false),
                            PimdirSummary.mailSortKey("Mon, 5 Jan 2026 09:00:00 +0000"),
                            "[]",
                            null));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        started.refresh();
        assertEquals(1, first.get());
        assertEquals(0, second.get());

        started.onFolded.remove(firstListener);
        db.beginTransaction();
        try {
            fixtures.put(
                    db,
                    collection,
                    new ItemFixtures.Row(
                            "2",
                            null,
                            PimdirSummary.mail(
                                    "<2@x>", "Two", "Ann", "ann@example.org", null,
                                    "Mon, 5 Jan 2026 10:00:00 +0000", 0, false),
                            PimdirSummary.mailSortKey("Mon, 5 Jan 2026 10:00:00 +0000"),
                            "[]",
                            null));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        started.refresh();
        assertEquals(1, first.get());
        assertEquals(0, second.get());
    }

    /** A refresh failing between two of its runs leaves the threads answering. */
    @Test
    public void conversationsRecoversWhenMultiBatchRefreshFails() throws Exception {
        ItemFixtures fixtures = new ItemFixtures(store);
        MailStore mail = new MailStore(RuntimeEnvironment.getApplication(), store);
        mail.replaceMailboxes("a@example.org", List.of(new Mailbox("INBOX", "inbox")));
        String collection = mail.collectionOf("a@example.org", "INBOX");
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < 210; i++) {
                String id = "m" + i + "@x";
                fixtures.put(
                        db,
                        collection,
                        new ItemFixtures.Row(
                                id,
                                null,
                                PimdirSummary.mail(
                                        "<" + id + ">",
                                        "S" + i,
                                        "Ann",
                                        "ann@example.org",
                                        null,
                                        "Mon, 5 Jan 2026 09:00:00 +0000",
                                        0,
                                        false),
                                PimdirSummary.mailSortKey("Mon, 5 Jan 2026 09:00:00 +0000"),
                                "[]",
                                null));
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }

        PimdirIndexDb started = store.startIndex();
        started.refresh();
        assertNotNull(started.conversations());

        db.beginTransaction();
        try {
            for (int i = 210; i < 420; i++) {
                String id = "m" + i + "@x";
                fixtures.put(
                        db,
                        collection,
                        new ItemFixtures.Row(
                                id,
                                null,
                                PimdirSummary.mail(
                                        "<" + id + ">",
                                        "S" + i,
                                        "Ann",
                                        "ann@example.org",
                                        null,
                                        "Mon, 5 Jan 2026 09:00:00 +0000",
                                        0,
                                        false),
                                PimdirSummary.mailSortKey("Mon, 5 Jan 2026 09:00:00 +0000"),
                                "[]",
                                null));
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }

        long head =
                started.run(
                        handle -> Long.parseLong(scalar(handle, "SELECT next_change - 1 FROM store.store_meta")));
        started.run(
                handle -> {
                    handle.execSQL(
                            "CREATE TRIGGER fail_second_batch AFTER UPDATE OF store_change ON index_meta "
                                    + "WHEN NEW.store_change >= "
                                    + head
                                    + " BEGIN "
                                    + "SELECT RAISE(ABORT, 'simulated failure'); END");
                    return null;
                });
        try {
            started.refresh();
        } catch (RuntimeException expected) {
        }
        assertNotNull(
                "catchingUp stayed true after refresh failed, leaving conversations() null",
                started.conversations());
    }
}
