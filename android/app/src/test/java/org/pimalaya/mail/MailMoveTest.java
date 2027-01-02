package org.pimalaya.mail;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.calendar.CalendarEngine;
import org.pimalaya.calendar.RemoteAccount;
import org.pimalaya.client.Account;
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
import org.pimalaya.client.SyncReport;
import org.pimalaya.pimdir.HeldActions;
import org.pimalaya.pimdir.ItemFixtures;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirHash;
import org.pimalaya.pimdir.PimdirStorage;
import org.pimalaya.pimdir.PimdirSummary;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Every mail action is a pimdir mutation shown at once, synced as staged.
 *
 * <p>A move as a server move, a removal as a delete for good, a create as a
 * copy or an append, never one as the other (local-first-actions). The real
 * bridge, engine and store, the server's verbs recorded rather than sent.
 */
@RunWith(RobolectricTestRunner.class)
public class MailMoveTest {
    private static final String EMAIL = "jane@example.com";

    private Context context;
    private PimdirDb pimdir;
    private ItemFixtures fixtures;
    private MailStore store;
    private String accountId;
    private String inbox;
    private String trash;
    private String sent;

    /** A mail driver recording its server verbs, listing what it is told. */
    private class Server extends MailClient {
        final List<String> calls = new ArrayList<>();
        JSONArray listed = new JSONArray();

        /** The handles the server no longer holds: a write on one is a 404. */
        final Set<String> gone = new HashSet<>();

        /** The handles a write on which the server refuses as it stands. */
        final Set<String> refusing = new HashSet<>();

        /** The page a mailbox lists, by name, else {@link #listed} as a round. */
        final Map<String, JSONObject> pages = new HashMap<>();

        /** The UID a relocation of a handle states it took ({@code COPYUID}). */
        final Map<String, String> copyUids = new HashMap<>();

        /** The account's driver, on this server. */
        final MailEngine engine;

        Server() {
            this(null);
        }

        /** A server whose driver holds {@code session}, null for none. */
        Server(MailSession session) {
            this(session, accountId);
        }

        /** A server of {@code account}, its driver holding {@code session}. */
        Server(MailSession session, String account) {
            engine =
                    new MailEngine(
                            pimdir,
                            new Clients(
                                    new AccountClient(), new ContactClient(),
                                    new CalendarClient(), this, new OfflineClient()),
                            session,
                            account);
        }

        @Override
        public MailPage enumerateMailbox(MailSession session, String mailbox, MailRequest request) {
            if (pages.containsKey(mailbox)) {
                return MailWire.page(pages.get(mailbox));
            }
            try {
                return MailWire.page(new JSONObject()
                        .put("items", listed)
                        .put("vanished", new JSONArray())
                        .put("complete", true)
                        .put("last", true)
                        .put("checkpoint", "cp"));
            } catch (JSONException failure) {
                throw new AssertionError(failure);
            }
        }

        @Override
        public String relocate(MailSession session, MessageRef message, String target) {
            refuseGone(message.id());
            calls.add("relocate " + message.mailbox() + " " + message.id() + " " + target);
            return copyUids.get(message.id());
        }

        @Override
        public void copy(MailSession session, MessageRef message, String target) {
            refuseGone(message.id());
            calls.add("copy " + message.mailbox() + " " + message.id() + " " + target);
        }

        @Override
        public void destroy(MailSession session, MessageRef message) {
            refuseGone(message.id());
            calls.add("destroy " + message.mailbox() + " " + message.id());
        }

        @Override
        public void detach(MailSession session, MessageRef message) {
            refuseGone(message.id());
            calls.add("detach " + message.mailbox() + " " + message.id());
        }

        @Override
        public void append(MailSession session, String mailbox, byte[] source, Flags flags) {
            calls.add("append " + mailbox);
        }

        @Override
        public void fileDraft(MailSession session, String mailbox, byte[] source) {
            if (offline) {
                throw new PimalayaException("No route to host");
            }
            if (filing != null) {
                Runnable once = filing;
                filing = null;
                once.run();
            }
            String text = new String(source, StandardCharsets.UTF_8);
            calls.add("draft " + mailbox + " " + text.replaceAll("(?s).*Subject: (.*?)\r.*", "$1"));
        }

        /** Run once while a draft is being filed, null for nothing. */
        Runnable filing;

        /** Whether filing a draft meets no network. */
        boolean offline;

        @Override
        public void setFlag(
                MailSession session, MessageRef message, Flags.Marker flag, boolean add) {
            calls.add((add ? "add " : "remove ") + flag.wire() + " " + message.id());
        }

        private void refuseGone(String handle) {
            if (gone.contains(handle)) {
                throw new PimalayaException("Requested entity was not found.", 404);
            }
            if (refusing.contains(handle)) {
                throw new PimalayaException("NO [CANNOT] not in this mailbox", null, true);
            }
        }
    }

    @Before
    public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        pimdir = new PimdirDb(context);
        fixtures = new ItemFixtures(pimdir);
        store = new MailStore(context, pimdir);
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Archive", "")));
        accountId = new PimdirAccount(context).idOf(EMAIL);
        inbox = store.collectionOf(EMAIL, "INBOX");
        trash = store.collectionOf(EMAIL, "Trash");
        sent = store.collectionOf(EMAIL, "Sent");

        file(inbox, named("42", "Hello"));
        synced(trash);
        synced(sent);
    }

    /** Checkpoints a mailbox, as its first sync would (SYNC §7). */
    private void synced(String collection) throws JSONException {
        write(new JSONObject()
                .put("op", "setCheckpoint")
                .put("collection", collection)
                .put("checkpoint", "cp"));
    }

    /** One named member of a listed page, as a mail connector answers it. */
    private static JSONObject named(String handle, String subject) throws JSONException {
        String date = "2026-10-07T08:00:00Z";
        return new JSONObject()
                .put("handle", handle)
                .put("flags", new JSONArray())
                .put("linkId", handle)
                .put(
                        "summary",
                        PimdirSummary.mail(
                                handle + "@example.org", subject, "", "a@example.org", null,
                                date, 0, false))
                .put("sortKey", PimdirSummary.mailSortKey(date));
    }

    /** One listed message its server states the size of. */
    private static JSONObject sized(String handle, int size) throws JSONException {
        JSONObject member = named(handle, "Hello");
        member.getJSONObject("summary").put("size", size);
        return member;
    }

    /** Files one listed member as the sync would: bound, agreed, clean. */
    private void file(String collection, JSONObject member) throws JSONException {
        JSONArray flags = member.optJSONArray("flags");
        if (flags == null) {
            flags = new JSONArray();
        }
        JSONObject placement =
                new JSONObject()
                        .put("collection", collection)
                        .put("handle", member.getString("handle"))
                        .put("linkId", member.getString("linkId"))
                        .put("level", "meta")
                        .put("status", "clean")
                        .put("summary", member.getJSONObject("summary"))
                        .put("sortKey", member.getString("sortKey"))
                        .put("flags", flags)
                        .put("base", new JSONObject().put("flags", flags));
        write(new JSONObject().put("op", "upsert").put("placement", placement));
    }

    private void write(JSONObject... ops) throws JSONException {
        JSONArray writes = new JSONArray();
        for (JSONObject op : ops) {
            writes.put(op);
        }
        String reply =
                stager().serve(new JSONObject().put("op", "write").put("writes", writes).toString());
        assertEquals("{}", reply);
    }

    private MailStager stager() {
        return new MailStager(pimdir, Clients.real());
    }

    private String scalar(String sql, String... args) {
        try (Cursor cursor = pimdir.getReadableDatabase().rawQuery(sql, args)) {
            return cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getString(0) : null;
        }
    }

    private SyncReport sync(Server server, String collection) {
        return new OfflineClient().syncImmutable(server.engine, collection, null, false);
    }

    @Test
    public void aMoveShowsInTheTargetAtOnceAndPending() throws Exception {
        stager().mutateMove(inbox, "42", trash);

        assertEquals("the source is a tombstone", "1",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", inbox));
        assertEquals("the target holds it, live", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", trash));
        assertEquals("with the summary the store holds of it", "Hello",
                scalar("SELECT title FROM summary WHERE item = (SELECT id FROM items WHERE collection = ? AND link_id = '42')",
                        trash));

        List<MailStore.StoredMessage> rows = MailFixtures.merged(store, 10);
        assertEquals(1, rows.size());
        assertEquals("Trash", rows.get(0).mailbox);
    }

    /**
     * A move into a mailbox the roster declares and no pass listed is the
     * server's own (pimdir SYNC §7): the roster registers it as synced by the
     * server (STORAGE §15.6), so its create carries the origin a server move
     * needs, the message's body not held.
     */
    @Test
    public void aBodilessMoveIntoAMailboxNeverListedIsTheServersOwn() throws Exception {
        String archive = store.collectionOf(EMAIL, "Archive");
        stager().mutateMove(inbox, "42", archive);

        assertEquals("the target holds it, live", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'",
                        archive));
        JSONObject source =
                new JSONObject(
                                stager().serve(
                                        new JSONObject()
                                                .put("op", "load")
                                                .put("collection", inbox)
                                                .toString()))
                        .getJSONArray("placements")
                        .getJSONObject(0);
        assertEquals("tombstone", source.getString("status"));
        assertEquals(archive, source.getJSONObject("origin").getString("collection"));
    }

    /**
     * A mailbox gone from the roster stays while it holds the target of a
     * staged move: dropped with it, the source's removal went to the server
     * as a delete, and the message was in no mailbox at all.
     */
    @Test
    public void aMoveIntoAMailboxGoneFromTheRosterDeletesNothing() throws Exception {
        String archive = store.collectionOf(EMAIL, "Archive");
        stager().mutateMove(inbox, "42", archive);

        roster("Trash", "Old");
        assertEquals(List.of("relocate INBOX 42 Archive"), pushed());

        roster("Trash", "Old");
        assertEquals("it leaves once the server took the message", "0",
                scalar("SELECT count(*) FROM collections WHERE id = ?", archive));
    }

    /** The same for a delete, which is a move into the trash. */
    @Test
    public void aDeleteIntoATrashRenamedSinceDeletesNothing() throws Exception {
        stager().mutateMove(inbox, "42", trash);

        roster("Corbeille", "Archive");
        assertEquals(List.of("relocate INBOX 42 Trash"), pushed());
    }

    /** A removed account takes its mailboxes along, whatever they hold. */
    @Test
    public void aForgottenAccountDropsAStagedMove() throws Exception {
        stager().mutateMove(inbox, "42", trash);

        store.forget(EMAIL);
        assertEquals("0", scalar("SELECT count(*) FROM items"));
    }

    /** Reads the roster again, its trash and its last mailbox so named. */
    private void roster(String trash, String last) {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox(trash, "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox(last, "")));
    }

    /** Syncs the inbox, its message listed: what the server was asked. */
    private List<String> pushed() throws Exception {
        Server server = new Server();
        server.listed.put(named("42", "Hello"));
        sync(server, inbox);
        return server.calls;
    }

    /**
     * A move into a collection no source syncs is refused, staging nothing
     * (pimdir SYNC §7, vector 229): no source could push its create. A
     * mailbox no roster declared, as one a store held before its roster
     * registered it.
     */
    @Test
    public void aMoveIntoAMailboxNoSourceSyncsIsRefused() throws Exception {
        String elsewhere = PimdirAccount.collectionId(accountId, "Elsewhere");
        new PimdirCollections(pimdir, context)
                .ensure(elsewhere, EMAIL, PimdirSummary.MAIL, "Elsewhere");
        try {
            stager().mutateMove(inbox, "42", elsewhere);
            throw new AssertionError("a move no source could push stages");
        } catch (PimalayaException refused) {
            assertTrue(refused.getMessage(), refused.getMessage().contains("no source syncs"));
        }

        assertEquals("the source stays live", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", inbox));
        assertNull("nothing lands in the target",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'",
                        elsewhere));
    }

    /**
     * A delete into a trash the filter leaves unticked, which no pass ever
     * listed, is staged as a move and pushed as the server's relocation
     * (pimdir SYNC §7): the roster registers every mailbox its server
     * declares as synced by it (STORAGE §15.6), and listing the trash stays
     * the filter's choice.
     */
    @Test
    public void aDeleteIntoATrashNeverListedIsStagedAndPushed() throws Exception {
        String email = "joe@example.com";
        store.replaceMailboxes(
                email, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
        String account = new PimdirAccount(context).idOf(email);
        String joeInbox = store.collectionOf(email, "INBOX");
        String joeTrash = store.collectionOf(email, "Trash");
        file(joeInbox, named("9", "Bye"));
        assertFalse("the trash is unticked",
                MergedFilter.of(context, PimDomain.MAIL).chosen(joeTrash));

        MailStore.StoredMessage row = null;
        for (MailStore.StoredMessage message : MailFixtures.merged(store, 10)) {
            if (message.collection.equals(joeInbox)) {
                row = message;
            }
        }
        assertEquals(MailStager.Deletion.MOVED, stager().stageDelete(row));
        assertEquals("the trash shows it at once", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '9'",
                        joeTrash));

        Server server = new Server(null, account);
        server.listed = new JSONArray().put(named("9", "Bye"));
        sync(server, joeInbox);

        assertEquals(List.of("relocate INBOX 9 Trash"), server.calls);
        assertNull("the trash is still never listed",
                scalar("SELECT checkpoint FROM sources WHERE collection = ?", joeTrash));
    }

    /**
     * A move meeting a conflict is refused (pimdir SYNC §7, vectors 155 and
     * 156): it states no resolution, and its tombstone would leave the
     * conflict standing under a placement no listing shows. The refusal
     * crosses the bridge as any other, nothing staged in either mailbox,
     * which is what a delete into the trash stages too.
     */
    @Test
    public void aMoveOverAConflictIsRefusedAndStagesNothing() throws Exception {
        pimdir.getWritableDatabase()
                .execSQL(
                        "UPDATE bindings SET conflicted = 1, conflict_revision = 'r2'"
                                + " WHERE collection = ? AND handle = '42'",
                        new Object[] {inbox});

        try {
            stager().mutateMove(inbox, "42", trash);
            throw new AssertionError("a move over a conflict staged");
        } catch (PimalayaException refused) {
            assertTrue(refused.getMessage(), refused.getMessage().contains("conflict"));
        }
        MailStore.StoredMessage row = MailFixtures.merged(store, 10).get(0);
        try {
            stager().stageDelete(row);
            throw new AssertionError("a delete into the trash over a conflict staged");
        } catch (PimalayaException refused) {
            assertTrue(refused.getMessage(), refused.getMessage().contains("conflict"));
        }

        assertEquals("the source stays live", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", inbox));
        assertNull("nothing lands in the target",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", trash));
        assertEquals("the conflict stands", "1",
                scalar("SELECT conflicted FROM bindings WHERE collection = ? AND handle = '42'",
                        inbox));
    }

    /**
     * The schema takes a message's date as an instant in UTC at seconds
     * precision alone (pimdir STORAGE §13): a summary stating another shape,
     * an offset here, is written with no date, as io-pimdir stores it, the
     * write never refused.
     */
    @Test
    public void aSummaryDatedInAnotherShapeIsWrittenUndated() throws Exception {
        JSONObject summary =
                PimdirSummary.mail(
                        "m9@example.org", "Offset", "", "a@example.org", null,
                        "2026-10-07T08:00:00Z", 12, false);
        summary.put("date", "2026-10-07T10:00:00+02:00");

        stager().mutateAdd(
                sent,
                "m9@example.org",
                "Subject: Offset\r\n\r\nbody\r\n",
                Flags.none(),
                summary,
                "2026-10-07T08:00:00Z");

        String row =
                "FROM summary WHERE item = (SELECT id FROM items"
                        + " WHERE collection = ? AND link_id = 'm9@example.org')";
        assertEquals("Offset", scalar("SELECT title " + row, sent));
        assertNull("no date of another shape", scalar("SELECT date " + row, sent));
    }

    @Test
    public void theTombstoneOfAMoveNamesItsDestination() throws Exception {
        stager().mutateMove(inbox, "42", trash);

        JSONArray placements =
                new JSONObject(
                                stager().serve(
                                        new JSONObject()
                                                .put("op", "load")
                                                .put("collection", inbox)
                                                .toString()))
                        .getJSONArray("placements");

        JSONObject source = placements.getJSONObject(0);
        assertEquals("tombstone", source.getString("status"));
        assertEquals(trash, source.getJSONObject("origin").getString("collection"));
        assertEquals("under the pending create's handle", PimdirStorage.provisionalOf("42"),
                source.getJSONObject("origin").getString("handle"));
    }

    @Test
    public void aMoveIsPushedAsARelocationAndItsTargetWithdrawn() throws Exception {
        stager().mutateMove(inbox, "42", trash);

        Server server = new Server();
        server.listed = new JSONArray().put(named("42", "Hello"));
        sync(server, inbox);

        assertEquals(List.of("relocate INBOX 42 Trash"), server.calls);
        assertNull("the target's create is withdrawn, the arrival brings it",
                scalar("SELECT link_id FROM items WHERE collection = ?", trash));
        assertTrue(MailFixtures.merged(store, 10).isEmpty());
    }

    /**
     * A move whose server states the UID the message took in the target
     * ({@code COPYUID}, pimdir SYNC §4) lands the target's create on it in
     * the push's own write: bound there at once, never withdrawn for a later
     * listing to bring, which could land it on another message stating the
     * same Message-ID.
     */
    @Test
    public void aMoveStatingItsCopyUidLandsTheTargetCreateOnIt() throws Exception {
        stager().mutateMove(inbox, "42", trash);

        Server server = new Server();
        server.listed = new JSONArray().put(named("42", "Hello"));
        server.copyUids.put("42", "812");
        sync(server, inbox);

        assertEquals(List.of("relocate INBOX 42 Trash"), server.calls);
        assertEquals(
                "the target's create bound under the stated UID",
                "812",
                scalar("SELECT b.handle FROM bindings b JOIN items i ON i.id = b.item"
                        + " WHERE i.collection = ?", trash));
        assertEquals("and live", "0",
                scalar("SELECT deleted FROM items WHERE collection = ?", trash));
    }

    @Test
    public void aCopyKeepsItsSourceAndIsPushedAsAServerCopy() throws Exception {
        stager().mutateCopy(inbox, "42", sent);

        assertEquals("the source stays", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", inbox));
        assertEquals("the target holds it, live", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", sent));
        assertEquals(2, MailFixtures.merged(store, 10).size());

        Server server = new Server();
        sync(server, sent);

        assertEquals("no body uploaded", List.of("copy INBOX 42 Sent"), server.calls);
    }

    /** A copy comes from its own mailbox, whatever other reuses its UID. */
    @Test
    public void aCopyComesFromItsOwnMailboxWhereAnotherReusesItsUid() throws Exception {
        String archive = store.collectionOf(EMAIL, "Archive");
        file(archive, named("42", "Other").put("summary", PimdirSummary.mail(
                "other@example.org", "Other", "", "a@example.org", null,
                "2026-10-07T08:00:00Z", 0, false)));
        synced(archive);
        stager().mutateCopy(archive, "42", sent);

        Server server = new Server();
        sync(server, sent);

        assertEquals(List.of("copy Archive 42 Sent"), server.calls);
    }

    @Test
    public void aMoveTargetWaitsForItsSource() throws Exception {
        fixtures.putObject(inbox, "42", "Subject: Hello\r\n\r\nbody\r\n".getBytes(StandardCharsets.UTF_8));
        stager().mutateMove(inbox, "42", trash);

        Server server = new Server();
        SyncReport report = sync(server, trash);

        assertTrue("derived and rejected: " + report, report.rejected() == 1);
        assertTrue("no copy, no append: the source's removal delivers it", server.calls.isEmpty());
        assertEquals("still pending", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '42'", trash));
    }

    @Test
    public void aRemovalInTheTrashIsADeleteForGood() throws Exception {
        file(trash, named("7", "Old"));
        stager().mutateRemove(trash, "7");

        Server server = new Server();
        server.listed = new JSONArray().put(named("7", "Old"));
        sync(server, trash);

        assertEquals(List.of("destroy Trash 7"), server.calls);
    }

    /** The first listed row of one mailbox, null when it lists none. */
    private MailStore.StoredMessage rowIn(String mailbox) {
        for (MailStore.StoredMessage row : MailFixtures.merged(store, 10)) {
            if (row.mailbox.equals(mailbox)) {
                return row;
            }
        }
        return null;
    }

    @Test
    public void aTrashDeleteOnAServerErasingNoSingleMessageMarksIt() throws Exception {
        file(trash, named("7", "Old"));
        MailPolicy.markExpungesOne(context, accountId, false);

        assertEquals(MailStager.Deletion.MARKED, stager().stageDelete(rowIn("Trash")));

        // NOTE: no UIDPLUS: an EXPUNGE would take every marked message, so the
        // row stays, saying so, rather than leaving and coming back.
        MailStore.StoredMessage row = rowIn("Trash");
        assertTrue(row.deleted());
        assertEquals("not a tombstone", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '7'", trash));
    }

    @Test
    public void aTrashDeleteOnAServerErasingOneMessageRemovesIt() throws Exception {
        file(trash, named("7", "Old"));
        MailPolicy.markExpungesOne(context, accountId, true);

        assertEquals(MailStager.Deletion.ERASED, stager().stageDelete(rowIn("Trash")));
        assertNull(rowIn("Trash"));
    }

    @Test
    public void aSentCopyIsHiddenWhileItsSubmissionWaits() throws Exception {
        String date = "2026-10-08T09:00:00Z";
        String body = "Message-ID: <m2@example.com>\r\nFrom: " + EMAIL + "\r\n"
                + "To: bob@example.org\r\nSubject: Hi\r\n\r\nbody\r\n";
        store.outbox().queueSubmission(EMAIL, body.getBytes(StandardCharsets.UTF_8));
        stager().mutateAdd(
                sent,
                "m2@example.com",
                body,
                Flags.of(Flags.Marker.SEEN),
                PimdirSummary.mail("m2@example.com", "Hi", null, EMAIL, "bob@example.org",
                        date, body.length(), false),
                PimdirSummary.mailSortKey(date));

        MailStore.Query everything = store.query((account, mailbox) -> true, false, false, "");
        assertNull("the outbox row stands for it", rowIn("Sent"));
        assertEquals("the inbox's message alone", 1, store.count(everything));
        assertEquals("a whole page past the hidden newer row", "INBOX",
                store.page(everything, null, 0, 1).get(0).mailbox);
        assertEquals("Sent alone, no outbox row stands for it", 1,
                store.count(store.query(
                        (account, collection) ->
                                collection.equals(store.collectionOf(EMAIL, "Sent")),
                        false,
                        false,
                        "")));

        store.outbox().acknowledge(store.outbox().outgoing().get(0).queued.id());

        assertNotNull("shown once the submission went", rowIn("Sent"));
        assertEquals(2, store.count(store.query((account, mailbox) -> true, false, false, "")));
    }

    @Test
    public void aDeleteOfAMessageGoneIsAcceptedAndThePageStillLands() throws Exception {
        file(trash, named("7", "Old"));
        stager().mutateRemove(trash, "7");

        Server server = new Server();
        server.gone.add("7");
        server.listed = new JSONArray().put(named("7", "Old")).put(named("8", "New"));
        SyncReport report = sync(server, trash);

        assertFalse("no failure: " + report, String.valueOf(report).contains("error"));
        assertTrue("accepted: " + report, report.pushed() == 1);
        assertEquals("the page landed", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '8'", trash));
        assertNull("the removal converged",
                scalar("SELECT handle FROM bindings WHERE item = (SELECT id FROM items WHERE collection = ? AND link_id = '7')",
                        trash));
    }

    /**
     * A delete the server refuses as it stands is answered refused: the
     * refusal is recorded on the binding and reported, and the next sync
     * holds the same change rather than pushing it again (pimdir SYNC §4,
     * §5).
     */
    @Test
    public void aDeleteRefusedAsItStandsIsHeldAndReported() throws Exception {
        file(trash, named("7", "Old"));
        stager().mutateRemove(trash, "7");

        Server server = new Server();
        server.refusing.add("7");
        server.listed = new JSONArray().put(named("7", "Old")).put(named("8", "New"));
        SyncReport report = sync(server, trash);

        assertEquals("nothing accepted: " + report, 0, report.pushed());
        assertEquals(1, report.refusals().size());
        assertEquals("7", report.refusals().get(0).handle());
        assertTrue(report.refusals().get(0).reason().contains("CANNOT"));
        assertEquals("the page landed", "0",
                scalar("SELECT deleted FROM items WHERE collection = ? AND link_id = '8'", trash));
        assertNotNull("recorded on the binding",
                scalar("SELECT refusal FROM bindings WHERE handle = '7' AND collection = ?",
                        trash));

        server.calls.clear();
        report = sync(server, trash);
        assertTrue("held: " + server.calls, server.calls.isEmpty());
        assertEquals("reported again", 1, report.refusals().size());
    }

    @Test
    public void aMoveOfAMessageGoneIsAcceptedAndItsTargetWithdrawn() throws Exception {
        stager().mutateMove(inbox, "42", trash);

        Server server = new Server();
        server.gone.add("42");
        server.listed = new JSONArray().put(named("42", "Hello"));
        SyncReport report = sync(server, inbox);

        assertTrue("accepted: " + report, report.pushed() == 1);
        assertNull("nothing moves into the target",
                scalar("SELECT link_id FROM items WHERE collection = ?", trash));
    }

    /** A round's only page, closed on {@code checkpoint}. */
    private static JSONObject round(JSONArray items, String checkpoint) throws JSONException {
        return new JSONObject()
                .put("items", items)
                .put("vanished", new JSONArray())
                .put("complete", true)
                .put("last", true)
                .put("checkpoint", checkpoint);
    }

    /** A delta page: what the history since the checkpoint names, and went. */
    private static JSONObject delta(JSONArray items, String checkpoint, String... vanished)
            throws JSONException {
        return new JSONObject()
                .put("items", items)
                .put("vanished", new JSONArray(List.of(vanished)))
                .put("complete", false)
                .put("last", true)
                .put("checkpoint", checkpoint);
    }

    /** The body of message 42, stored by opening it. */
    private static final String OPENED =
            "Message-ID: <42@example.org>\r\nFrom: a@example.org\r\nSubject: Hello\r\n\r\nbody\r\n";

    /** Marks the account as the roster of a Gmail one does. */
    private void onGmail() {
        MailPolicy.markAccountWide(context, accountId, true);
        MailPolicy.markAllMail(context, accountId, true);
    }

    /**
     * A Gmail inbox message opened, then deleted: its server, on a session.
     *
     * <p>Both mailboxes closed a round first, so every pass after lists a
     * delta; the body stored and read staged, as the reader leaves them.
     */
    private Server openedThenDeletedOnGmail() throws Exception {
        onGmail();
        Server server =
                new Server(MailWire.session(new Account("google://jane@gmail.com", "", "t", null)));
        server.pages.put("INBOX", round(new JSONArray().put(named("42", "Hello")), "h0"));
        server.pages.put("Trash", round(new JSONArray(), "h0"));
        pass(server);

        // NOTE: filed as a fetch lands it, its base moved to it, else the
        // body reads as a local edit the move would wait on.
        String hash = PimdirHash.of(OPENED);
        JSONObject member = named("42", "Hello");
        write(
                new JSONObject().put("op", "storeObject").put("hash", hash).put("body", OPENED),
                new JSONObject()
                        .put("op", "upsert")
                        .put("placement", new JSONObject()
                                .put("collection", inbox)
                                .put("handle", "42")
                                .put("linkId", "42")
                                .put("level", "full")
                                .put("status", "clean")
                                .put("object", hash)
                                .put("summary", member.getJSONObject("summary"))
                                .put("sortKey", member.getString("sortKey"))
                                .put("flags", new JSONArray())
                                .put("base", new JSONObject()
                                        .put("flags", new JSONArray())
                                        .put("object", hash))));
        stager().mutateFlags(inbox, "42", Flags.of(Flags.Marker.SEEN));
        stager().mutateMove(inbox, "42", trash);
        return server;
    }

    /** A pass over the inbox, then the trash, as a Gmail pass orders them. */
    private void pass(Server server) {
        sync(server, inbox);
        sync(server, trash);
    }

    /**
     * An ordinary Gmail delete whose trash listing predates the move: its
     * create waits with nothing staged on it, which tells nobody anything.
     */
    @Test
    public void anOrdinaryGmailDeleteTellsNothingWaiting() throws Exception {
        Server server = openedThenDeletedOnGmail();
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        pass(server);

        assertEquals("nothing the user did waits", List.of(), pimdir.heldActions().untold());
    }

    /** A delete for good held on the trash row is told once, a restart too. */
    @Test
    public void aDeleteForGoodHeldOnTheTrashIsToldOnceAcrossARestart() throws Exception {
        Server server = deletedNotLandedOnGmail();
        assertEquals("an ordinary delete", List.of(), pimdir.heldActions().untold());

        stager().stageDelete(rowIn("Trash"));
        assertEquals(List.of(new HeldActions.Held(trash, 1)), pimdir.heldActions().untold());
        assertEquals("told once", List.of(), pimdir.heldActions().untold());
        assertEquals("a restart tells it no second time",
                List.of(), new PimdirDb(context).heldActions().untold());

        passAfterTheTrash(server);
        assertTrue("pushed: " + server.calls, server.calls.contains("destroy Trash 42"));
        assertEquals("nothing held any more", List.of(), pimdir.heldActions().untold());
    }

    /** A Gmail delete stays in the trash whole through the pass pushing it. */
    @Test
    public void aGmailDeleteStaysInTheTrashThroughThePassPushingIt() throws Exception {
        Server server = openedThenDeletedOnGmail();

        // NOTE: a Gmail pass replays the account's history once, read by
        // the inbox's listing before its push: no delta names the move.
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        pass(server);

        assertEquals("the trash pushed nothing of it", List.of("relocate INBOX 42 Trash"),
                server.calls);
        assertNotNull("still in the trash", rowIn("Trash"));
        assertEquals("with its body", PimdirHash.of(OPENED),
                scalar("SELECT (SELECT o.hash FROM objects o WHERE o.id = items.object) FROM items WHERE collection = ? AND link_id = '42'",
                        trash));
    }

    /** The next pass's arrival lands the delete, its body kept. */
    @Test
    public void aGmailDeleteLandsOnItsArrivalWhole() throws Exception {
        Server server = openedThenDeletedOnGmail();
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        pass(server);

        server.pages.put("INBOX", delta(new JSONArray(), "h2", "42"));
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        pass(server);

        assertEquals("one message in the trash", "1",
                scalar("SELECT count(*) FROM items WHERE collection = ?", trash));
        assertEquals("bound to the message", "42",
                scalar("SELECT handle FROM bindings WHERE item = (SELECT id FROM items WHERE collection = ? AND link_id = '42')",
                        trash));
        assertEquals("with its body", PimdirHash.of(OPENED),
                scalar("SELECT (SELECT o.hash FROM objects o WHERE o.id = items.object) FROM items WHERE collection = ? AND link_id = '42'",
                        trash));
        assertEquals("relocate INBOX 42 Trash", server.calls.get(0));
        for (String call : server.calls) {
            assertFalse("never copied nor appended: " + call,
                    call.startsWith("copy") || call.startsWith("append"));
        }
    }

    /**
     * A Gmail delete the trash's listing landed before the inbox pushed the
     * move: the inbox's removal never destroys what the trash holds.
     */
    @Test
    public void aGmailDeleteLandedInTheTrashFirstIsNeverDestroyed() throws Exception {
        Server server = openedThenDeletedOnGmail();
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h1"));
        sync(server, trash);
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        sync(server, inbox);

        assertFalse("destroyed: " + server.calls, server.calls.contains("destroy INBOX 42"));
        assertTrue("left the inbox: " + server.calls, server.calls.contains("detach INBOX 42"));
        assertNotNull("still in the trash", rowIn("Trash"));
    }

    /** A Gmail delete for good from the trash, held nowhere else, destroys. */
    @Test
    public void aGmailDeleteForGoodFromTheTrashDestroys() throws Exception {
        onGmail();
        file(trash, named("7", "Old"));
        stager().stageDelete(rowIn("Trash"));

        Server server = new Server();
        server.listed = new JSONArray().put(named("7", "Old"));
        sync(server, trash);

        assertEquals(List.of("destroy Trash 7"), server.calls);
    }

    /**
     * A Gmail delete for good from the trash beside another message sharing
     * its Message-ID in the inbox: that one is not this message, which goes.
     */
    @Test
    public void aGmailDeleteForGoodBesideAnotherMessageOfItsIdDestroys() throws Exception {
        onGmail();
        file(inbox, named("8", "Other").put("linkId", "m@example.org"));
        file(trash, named("7", "Old").put("linkId", "m@example.org"));
        stager().stageDelete(rowIn("Trash"));

        Server server = new Server();
        server.listed = new JSONArray().put(named("7", "Old").put("linkId", "m@example.org"));
        sync(server, trash);

        assertEquals(List.of("destroy Trash 7"), server.calls);
    }

    /**
     * A Gmail removal from one mailbox of a message another holds under
     * another key: one id is one message, which only leaves that mailbox.
     */
    @Test
    public void aGmailRemovalOfAMessageHeldElsewhereUnderAnotherKeyLeaves() throws Exception {
        onGmail();
        String archive = store.collectionOf(EMAIL, "Archive");
        file(inbox, named("7", "Old").put("linkId", "dup:m@example.org#7"));
        file(archive, named("7", "Old").put("linkId", "m@example.org"));
        synced(archive);
        stager().mutateRemove(archive, "7");

        Server server = new Server();
        server.listed = new JSONArray().put(named("7", "Old").put("linkId", "m@example.org"));
        sync(server, archive);

        assertEquals(List.of("detach Archive 7"), server.calls);
    }

    /**
     * One message in two mailboxes of an account-wide source has one set of
     * markers: both copies take one, and both moved to the trash it is read
     * there. On another source they are two messages.
     */
    @Test
    public void aMarkerGoesOnEveryCopyOfAMessage() throws Exception {
        String archive = store.collectionOf(EMAIL, "Archive");
        String marks = "SELECT marks & 1 FROM items WHERE collection = ? AND link_id = '42'";
        file(archive, named("42", "Hello"));

        stager().stageFlag(store.message(inbox, "42"), Flags.Marker.SEEN, true);
        assertEquals("1", scalar(marks, inbox));
        assertEquals("another message elsewhere", "0", scalar(marks, archive));
        stager().stageFlag(store.message(inbox, "42"), Flags.Marker.SEEN, false);

        MailPolicy.markAccountWide(context, accountId, true);
        stager().stageFlag(store.message(inbox, "42"), Flags.Marker.SEEN, true);
        assertEquals("1", scalar(marks, inbox));
        assertEquals("1", scalar(marks, archive));

        stager().stageDelete(store.message(inbox, "42"));
        stager().stageDelete(store.message(archive, "42"));
        assertEquals("1", scalar(marks, trash));
        assertNull(store.message(inbox, "42"));
        assertNull(store.message(archive, "42"));
        assertEquals("the first move stands", inbox,
                new PimdirStorage(pimdir).moveSourceOf(trash, "42")[0]);
    }

    /**
     * Both copies of one message deleted, the mailbox it only left synced
     * before the one its move waits in: nothing destroys it on the way.
     */
    @Test
    public void aMessageDeletedFromTwoMailboxesIsNeverDestroyed() throws Exception {
        String archive = store.collectionOf(EMAIL, "Archive");
        for (boolean first : new boolean[] {true, false}) {
            String id = first ? "50" : "51";
            file(inbox, named(id, "Twice"));
            file(archive, named(id, "Twice"));
            synced(archive);
            MailPolicy.markAccountWide(context, accountId, true);
            stager().stageDelete(store.message(inbox, id));
            stager().stageDelete(store.message(archive, id));

            Server server = new Server();
            server.listed = new JSONArray().put(named(id, "Twice"));
            sync(server, first ? archive : inbox);
            sync(server, first ? inbox : archive);

            assertFalse("destroyed: " + server.calls,
                    server.calls.toString().contains("destroy"));
            assertTrue("moved: " + server.calls,
                    server.calls.contains("relocate INBOX " + id + " Trash"));
        }
    }

    /**
     * A message deleted from two mailboxes and restored before any sync is back
     * in both, one a view of the whole account: nothing of it is pushed.
     */
    @Test
    public void aMessageDeletedFromTwoMailboxesIsRestoredInBoth() throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Archive", "all")));
        String all = store.collectionOf(EMAIL, "Archive");
        MailPolicy.markAccountWide(context, accountId, true);
        for (boolean first : new boolean[] {true, false}) {
            String id = first ? "50" : "51";
            file(first ? all : inbox, named(id, "Twice"));
            file(first ? inbox : all, named(id, "Twice"));
            synced(all);
            stager().stageDelete(store.message(first ? all : inbox, id));
            stager().stageDelete(store.message(first ? inbox : all, id));

            MailStore.StoredMessage trashed = store.message(trash, id);
            stager().stageMove(trashed, store.restoresTo(trashed));
            assertNotNull(store.message(inbox, id));
            assertNotNull(store.message(all, id));
            assertNull(store.message(trash, id));

            Server server = new Server();
            server.listed = new JSONArray().put(named(id, "Twice"));
            sync(server, inbox);
            sync(server, all);
            assertEquals(List.of(), server.calls);
        }
    }

    /**
     * One message in two accounts, deleted in both before a sync: each moves to
     * its own trash, and is restored in its own.
     */
    @Test
    public void aMessageDeletedInTwoAccountsIsMovedInEach() throws Exception {
        String email = "joe@example.com";
        store.replaceMailboxes(
                email, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
        String joeInbox = store.collectionOf(email, "INBOX");
        String joeTrash = store.collectionOf(email, "Trash");
        file(joeInbox, named("42", "Hello"));
        MailPolicy.markAccountWide(context, accountId, true);
        MailPolicy.markAccountWide(context, new PimdirAccount(context).idOf(email), true);

        for (boolean first : new boolean[] {true, false}) {
            stager().stageDelete(store.message(first ? inbox : joeInbox, "42"));
            stager().stageDelete(store.message(first ? joeInbox : inbox, "42"));
            assertNotNull(store.message(trash, "42"));
            assertNotNull(store.message(joeTrash, "42"));

            for (String own : List.of(trash, joeTrash)) {
                MailStore.StoredMessage trashed = store.message(own, "42");
                stager().stageMove(trashed, store.restoresTo(trashed));
                assertNull(store.message(own, "42"));
                assertNotNull(store.message(own.equals(trash) ? inbox : joeInbox, "42"));
                assertEquals("the other account's stays deleted", own.equals(trash),
                        store.message(joeTrash, "42") != null);
            }
        }
    }

    /**
     * One message deleted in two accounts, then for good in one: that one goes
     * from its server without waiting for the other account.
     */
    @Test
    public void aDeleteForGoodWaitsForNoOtherAccount() throws Exception {
        String email = "amy@example.com";
        store.replaceMailboxes(
                email, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
        String amyInbox = store.collectionOf(email, "INBOX");
        MailPolicy.markAccountWide(context, accountId, true);
        MailPolicy.markAccountWide(context, new PimdirAccount(context).idOf(email), true);
        file(amyInbox, named("42", "Hello"));
        file(trash, named("50", "Old"));
        file(amyInbox, named("50", "Old"));

        stager().stageDelete(store.message(inbox, "42"));
        stager().stageDelete(store.message(amyInbox, "42"));
        stager().stageDelete(store.message(amyInbox, "50"));
        assertEquals(MailStager.Deletion.ERASED,
                stager().stageDelete(store.message(trash, "50")));

        Server server = new Server();
        server.listed = new JSONArray().put(named("42", "Hello"));
        sync(server, inbox);
        server.listed = new JSONArray().put(named("50", "Old"));
        sync(server, trash);
        assertEquals(List.of("relocate INBOX 42 Trash", "destroy Trash 50"), server.calls);
    }

    /**
     * A removal from one mailbox of a message the phone shows in another, if
     * only in a view of the account or on its way there, never destroys it.
     */
    @Test
    public void aRemovalOfAMessageShownElsewhereNeverDestroysIt() throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Archive", "all")));
        MailPolicy.markAccountWide(context, accountId, true);
        file(store.collectionOf(EMAIL, "Archive"), named("42", "Hello"));
        stager().mutateRemove(inbox, "42");

        Server server = new Server();
        server.listed = new JSONArray().put(named("42", "Hello"));
        sync(server, inbox);
        assertEquals(List.of("detach INBOX 42"), server.calls);
    }

    /**
     * The second copy deleted once the first one's move went out, the trash not
     * listed since: it only leaves its mailbox, and the trash holds one.
     */
    @Test
    public void aSecondCopyDeletedAfterTheFirstWentOutIsOneInTheTrash() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        String archive = store.collectionOf(EMAIL, "Archive");
        file(inbox, sized("42", 1200));
        file(archive, sized("42", 1200));
        synced(archive);
        synced(trash);
        stager().stageFlag(store.message(inbox, "42"), Flags.Marker.SEEN, true);

        stager().stageDelete(store.message(inbox, "42"));
        Server server = new Server();
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        pass(server);

        stager().stageDelete(store.message(archive, "42"));
        server.pages.put("INBOX", delta(new JSONArray(), "h2", "42"));
        server.pages.put("Archive", delta(new JSONArray(), "h2"));
        server.pages.put("Trash", delta(new JSONArray().put(sized("42", 1200)), "h2"));
        sync(server, archive);
        sync(server, trash);
        assertEquals(
                "one copy in trash after sync: " + server.calls + scalar(
                                "SELECT group_concat(i.link_id || ':' || coalesce(b.handle,'null') || ':' || coalesce(b.base_present,'null'), ', ') "
                                        + "FROM items i LEFT JOIN bindings b ON b.item = i.id "
                                        + "WHERE i.collection = ? AND i.deleted = 0",
                                trash),
                "1",
                scalar("SELECT count(*) FROM items WHERE collection = ? AND deleted = 0", trash));
        assertEquals(
                "read mark preserved in trash",
                "1",
                scalar("SELECT marks & 1 FROM items WHERE collection = ? AND deleted = 0", trash));
    }

    /** The read marker staged before a Gmail delete reaches the server. */
    @Test
    public void aGmailDeleteOfAnOpenedMessageLandsRead() throws Exception {
        Server server = openedThenDeletedOnGmail();
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        pass(server);
        server.pages.put("INBOX", delta(new JSONArray(), "h2", "42"));
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        pass(server);

        assertTrue("pushed: " + server.calls,
                server.calls.contains("add " + Flags.Marker.SEEN.wire() + " 42"));
        assertEquals("read", "1", scalar("SELECT marks & 1 FROM items WHERE collection = ?", trash));
    }

    /**
     * A move's target listed before its source pushed it (moved on another
     * client too) keeps the read marker staged before the move.
     */
    @Test
    public void aMoveTargetListedBeforeItsPushKeepsItsMarkers() throws Exception {
        Server server = openedThenDeletedOnGmail();
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h1"));
        sync(server, trash);

        assertTrue("pushed: " + server.calls,
                server.calls.contains("add " + Flags.Marker.SEEN.wire() + " 42"));
        assertEquals("read", "1", scalar("SELECT marks & 1 FROM items WHERE collection = ?", trash));
    }

    /**
     * A Gmail delete pushed by a pass not listing the trash, the inbox's
     * alone (a pull under the Inbox chip, or the trash unticked): the trash's
     * row is its pending create, not landed yet.
     */
    private Server deletedNotLandedOnGmail() throws Exception {
        Server server = openedThenDeletedOnGmail();
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        sync(server, inbox);
        assertEquals(List.of("relocate INBOX 42 Trash"), server.calls);
        assertNotNull(rowIn("Trash"));
        return server;
    }

    /** The next pass: the history names the message trashed since. */
    private void passAfterTheTrash(Server server) throws Exception {
        server.pages.put("INBOX", delta(new JSONArray(), "h2", "42"));
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        pass(server);
    }

    /** Deleting it for good from the trash before it lands is pushed. */
    @Test
    public void aGmailDeleteForGoodBeforeTheTrashLandsItIsPushed() throws Exception {
        Server server = deletedNotLandedOnGmail();

        assertEquals(MailStager.Deletion.ERASED, stager().stageDelete(rowIn("Trash")));
        assertNull("gone from the trash at once", rowIn("Trash"));
        passAfterTheTrash(server);

        assertTrue("deleted on the server: " + server.calls,
                server.calls.contains("destroy Trash 42"));
        assertNull("not back in the trash", rowIn("Trash"));
    }

    /**
     * Deleted, then deleted for good before any sync, while another label shows
     * it too: the delete the user confirmed is pushed as one from each, never
     * as leaving them, which keeps the message in All Mail.
     */
    @Test
    public void aGmailEraseOfAMoveNotSentDestroysItFromEveryLabel() throws Exception {
        file(sent, named("42", "Hello"));
        Server server = openedThenDeletedOnGmail();

        assertEquals(MailStager.Deletion.ERASED, stager().stageDelete(rowIn("Trash")));
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        server.pages.put("Sent", round(new JSONArray().put(named("42", "Hello")), "h1"));
        pass(server);
        sync(server, sent);

        assertEquals(List.of("destroy INBOX 42", "destroy Sent 42"), server.calls);
    }

    /**
     * Deleted from two labels before a sync, a thread being so at once, then
     * for good: each is pushed as an erase. Sent's removal alone would put the
     * message in Gmail's trash, where the other's erase lets it be.
     */
    @Test
    public void aGmailEraseAfterDeletingTwoLabelsBeforeSyncDestroysBoth() throws Exception {
        onGmail();
        String work = store.collectionOf(EMAIL, "Archive");
        file(work, named("42", "Hello"));
        file(sent, named("42", "Hello"));
        synced(work);
        synced(sent);
        synced(trash);

        assertEquals(MailStager.Deletion.MOVED, stager().stageDelete(store.message(work, "42")));
        assertEquals(MailStager.Deletion.MOVED, stager().stageDelete(store.message(sent, "42")));
        assertEquals(MailStager.Deletion.ERASED, stager().stageDelete(rowIn("Trash")));

        Server server = new Server();
        server.pages.put("Sent", round(new JSONArray().put(named("42", "Hello")), "h1"));
        server.pages.put("Archive", round(new JSONArray().put(named("42", "Hello")), "h1"));
        sync(server, sent);
        sync(server, work);

        assertEquals(List.of("destroy Sent 42", "destroy Archive 42"), server.calls);
    }

    /** Restoring it from the trash before it lands is pushed. */
    @Test
    public void aGmailRestoreBeforeTheTrashLandsItIsPushed() throws Exception {
        Server server = deletedNotLandedOnGmail();

        stager().stageMove(rowIn("Trash"), inbox);
        assertNotNull("back in the inbox at once", rowIn("INBOX"));
        passAfterTheTrash(server);

        assertTrue("restored on the server: " + server.calls,
                server.calls.contains("relocate Trash 42 INBOX"));
        assertNull("not back in the trash", rowIn("Trash"));
    }

    /**
     * A restore held on the trash row whose target another client restored
     * first: the trash's removal leaves the trash, never destroying it.
     */
    @Test
    public void aGmailRestoreWhoseTargetLandedFirstIsNeverDestroyed() throws Exception {
        Server server = deletedNotLandedOnGmail();
        stager().stageMove(rowIn("Trash"), inbox);
        server.pages.put("INBOX", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        sync(server, inbox);
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        sync(server, trash);

        assertFalse("destroyed: " + server.calls, server.calls.contains("destroy Trash 42"));
        assertTrue("left the trash: " + server.calls, server.calls.contains("detach Trash 42"));
        assertNotNull("in the inbox", rowIn("INBOX"));
    }

    /**
     * A message erased from Gmail's trash while the store still holds it in
     * the sent mail, a row no pass refreshed since the trash took it out of
     * there: the delete for good the user confirmed, whatever that row says.
     */
    @Test
    public void aGmailEraseBesideAStaleRowDestroys() throws Exception {
        onGmail();
        file(sent, named("7", "Old"));
        file(trash, named("7", "Old"));
        assertEquals(MailStager.Deletion.ERASED, stager().stageDelete(rowIn("Trash")));

        Server server = new Server();
        server.listed = new JSONArray().put(named("7", "Old"));
        sync(server, trash);

        assertEquals(List.of("destroy Trash 7"), server.calls);
    }

    /** The same erase staged before the trash's listing lands the row. */
    @Test
    public void aGmailEraseBesideAStaleRowBeforeTheTrashLandsItDestroys() throws Exception {
        file(sent, named("42", "Hello"));
        Server server = deletedNotLandedOnGmail();

        assertEquals(MailStager.Deletion.ERASED, stager().stageDelete(rowIn("Trash")));
        passAfterTheTrash(server);

        assertTrue("deleted on the server: " + server.calls,
                server.calls.contains("destroy Trash 42"));
        assertFalse("taken out of the trash: " + server.calls,
                server.calls.contains("detach Trash 42"));
    }

    /**
     * A restore whose target landed first, the message trashed again on
     * another client before the trash's pass: no row holds it elsewhere any
     * more, and the restore is still no delete for good.
     */
    @Test
    public void aGmailRestoreTrashedAgainElsewhereIsNeverDestroyed() throws Exception {
        Server server = deletedNotLandedOnGmail();
        stager().stageMove(rowIn("Trash"), inbox);
        server.pages.put("INBOX", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        sync(server, inbox);
        server.pages.put("INBOX", delta(new JSONArray(), "h3", "42"));
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h3"));
        pass(server);

        assertFalse("destroyed: " + server.calls, server.calls.contains("destroy Trash 42"));
        assertTrue("left the trash: " + server.calls, server.calls.contains("detach Trash 42"));
    }

    /** A delete for good staged while the move into the trash is in flight. */
    @Test
    public void aGmailDeleteForGoodDuringTheRelocationIsPushed() throws Exception {
        openedThenDeletedOnGmail();
        boolean[] staged = {false};
        Server server =
                new Server(MailWire.session(new Account("google://jane@gmail.com", "", "t", null))) {
                    @Override
                    public String relocate(MailSession session, MessageRef message, String target) {
                        String moved = super.relocate(session, message, target);
                        if (staged[0]) {
                            return moved;
                        }
                        staged[0] = true;
                        try {
                            assertEquals(MailStager.Deletion.ERASED,
                                    stager().stageDelete(rowIn("Trash")));
                        } catch (JSONException failure) {
                            throw new AssertionError(failure);
                        }
                        return moved;
                    }
                };
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        sync(server, inbox);
        assertNull("gone from the trash at once", rowIn("Trash"));

        server.pages.put("INBOX", delta(new JSONArray(), "h2", "42"));
        server.pages.put("Trash", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        sync(server, inbox);
        sync(server, trash);

        assertTrue("deleted on the server: " + server.calls,
                server.calls.contains("destroy Trash 42"));
        assertNull("not back in the trash", rowIn("Trash"));
    }

    @Test
    public void aSentCopyLandsOnTheArrivalCarryingItsMessageId() throws Exception {
        String date = "2026-10-08T09:00:00Z";
        String body = "Message-ID: <m1@example.com>\r\nSubject: Hi\r\n\r\nbody\r\n";
        stager().mutateAdd(
                sent,
                "m1@example.com",
                body,
                Flags.of(Flags.Marker.SEEN),
                PimdirSummary.mail("m1@example.com", "Hi", null, EMAIL, "bob@example.org",
                        date, body.length(), false),
                PimdirSummary.mailSortKey(date));

        JSONObject arrival =
                new JSONObject()
                        .put("handle", "900")
                        .put("flags", new JSONArray().put(Flags.Marker.SEEN.wire()))
                        .put("linkId", "m1@example.com")
                        .put(
                                "summary",
                                PimdirSummary.mail("m1@example.com", "Hi", null, EMAIL,
                                        "bob@example.org", date, body.length(), false))
                        .put("sortKey", PimdirSummary.mailSortKey(date));
        Server server = new Server();
        server.listed = new JSONArray().put(arrival);
        sync(server, sent);

        assertTrue("landed, not appended", server.calls.isEmpty());
        assertEquals("filed under the create's key", "m1@example.com",
                scalar("SELECT link_id FROM items WHERE collection = ?", sent));
        assertEquals("1", scalar("SELECT count(*) FROM items WHERE collection = ?", sent));
        assertEquals("Hi",
                scalar("SELECT title FROM summary WHERE item IN (SELECT id FROM items WHERE collection = ?)", sent));
    }

    /** A self-send Gmail delivers unread stays unread, nothing pushed. */
    @Test
    public void aSentCopyTakesTheFlagsOfTheProvidersOwnCopy() throws Exception {
        String date = "2026-10-08T09:00:00Z";
        String body = "Message-ID: <m1@example.com>\r\nSubject: Hi\r\n\r\nbody\r\n";
        stager().mutateAdd(
                sent,
                "m1@example.com",
                body,
                Flags.of(Flags.Marker.SEEN),
                PimdirSummary.mail("m1@example.com", "Hi", null, EMAIL, EMAIL,
                        date, body.length(), false),
                PimdirSummary.mailSortKey(date));

        JSONObject arrival =
                new JSONObject()
                        .put("handle", "900")
                        .put("flags", new JSONArray())
                        .put("linkId", "m1@example.com")
                        .put(
                                "summary",
                                PimdirSummary.mail("m1@example.com", "Hi", null, EMAIL,
                                        EMAIL, date, body.length(), false))
                        .put("sortKey", PimdirSummary.mailSortKey(date));
        Server server = new Server();
        server.listed = new JSONArray().put(arrival);
        sync(server, sent);
        sync(server, sent);

        assertEquals("nothing pushed", List.of(), server.calls);
        assertEquals("unread, as the provider has it", "0",
                scalar("SELECT marks & 1 FROM items WHERE collection = ?", sent));
    }

    @Test
    public void aCalendarRefusesARelocation() throws Exception {
        String calendar = PimdirAccount.collectionId(accountId, "https://dav.example.org/cal/");
        CalendarEngine engine =
                new CalendarEngine(
                        pimdir, Clients.real(), new RemoteAccount(null, null, accountId));
        JSONObject change =
                new JSONObject()
                        .put("op", "remove")
                        .put("key", "k")
                        .put("handle", "a.ics")
                        .put("to", "elsewhere")
                        .put("linkId", "a.ics");
        JSONObject reply =
                new JSONObject(
                        engine.serve(
                                new JSONObject()
                                        .put("op", "push")
                                        .put("collection", calendar)
                                        .put("changes", new JSONArray().put(change))
                                        .toString()));

        JSONObject result = reply.getJSONArray("results").getJSONObject(0);
        assertFalse("refused rather than deleted", result.getBoolean("accepted"));
    }

    private String drafts;

    /** Adds a Drafts mailbox, synced, holding {@code members}. */
    private void drafts(JSONObject... members) throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("all", "")));
        drafts = store.collectionOf(EMAIL, "Drafts");
        for (JSONObject member : members) {
            file(drafts, member);
        }
        synced(drafts);
    }

    /** What the composer saves, over the draft {@code replaced}, null for none. */
    private MessageCompose.Prefill saved(String subject, String replaced) throws Exception {
        MessageCompose.Prefill message = new MessageCompose.Prefill();
        message.from = EMAIL;
        message.subject = subject;
        message.body = "Hi";
        message.rich = false;
        if (replaced != null) {
            message.draftCollection = drafts;
            message.draftId = replaced;
        }
        save(message);
        return message;
    }

    private void save(MessageCompose.Prefill message) throws Exception {
        new MailDrafts(
                        context,
                        new MailParts(pimdir, Clients.real(), store, null, null, null))
                .save(message);
    }

    private void removeDraft(MessageCompose.Prefill message) {
        new MailDrafts(
                        context,
                        new MailParts(pimdir, Clients.real(), store, null, null, null))
                .remove(message);
    }

    private Server serverOf(String url) {
        return new Server(MailWire.session(new Account(url, "", "t", null)));
    }

    /** The page listing what a server took: nothing gone but {@code vanished}. */
    private JSONObject arrival(String handle, MessageCompose.Prefill message, String... vanished)
            throws Exception {
        MailStore.StoredMessage held = store.message(drafts, message.draftId);
        String date = java.time.Instant.ofEpochMilli(held.stamp).toString();
        JSONObject item =
                new JSONObject()
                        .put("handle", handle)
                        .put("flags", new JSONArray().put(Flags.Marker.SEEN.wire()))
                        .put("linkId", message.draftId)
                        .put(
                                "summary",
                                PimdirSummary.mail(message.draftId, message.subject, null, EMAIL,
                                        null, date, 0, false))
                        .put("sortKey", PimdirSummary.mailSortKey(date));
        return delta(new JSONArray().put(item), "h2", vanished);
    }

    private List<String> draftSubjects() {
        List<String> subjects = new ArrayList<>();
        for (MailStore.StoredMessage message : MailFixtures.merged(store, 10)) {
            if (message.collection.equals(drafts)) {
                subjects.add(message.subject);
            }
        }
        return subjects;
    }

    @Test
    public void aDraftIsFiledWhereTheAccountCan() throws Exception {
        drafts();
        saved("Lunch", null);
        assertEquals("listed at once", List.of("Lunch"), draftSubjects());

        Server graph = serverOf("msgraph://jane@outlook.com");
        sync(graph, drafts);
        assertEquals("it stays on the phone", List.of(), graph.calls);
        assertEquals(List.of("Lunch"), draftSubjects());

        Server jmap = serverOf("jmap://api.example.org");
        sync(jmap, drafts);
        assertEquals(List.of("draft Drafts Lunch"), jmap.calls);
        assertEquals(List.of("Lunch"), draftSubjects());
    }

    /** JMAP's all mail lists a draft too, a message sent beside it. */
    @Test
    public void aDraftIsToldInEveryMailboxListingIt() throws Exception {
        drafts(named("7", "Lunch"));
        String all = store.collectionOf(EMAIL, "all");
        file(all, named("7", "Lunch"));
        file(all, named("8", "Dinner"));
        java.util.Map<String, Boolean> told = new java.util.TreeMap<>();
        for (MailStore.StoredMessage message : MailFixtures.merged(store, 10)) {
            told.put(message.mailbox + " " + message.subject, message.recipients != null);
        }
        assertEquals(
                java.util.Map.of(
                        "INBOX Hello", false,
                        "Drafts Lunch", true,
                        "all Lunch", true,
                        "all Dinner", false),
                told);
    }

    /** The new version goes first: cut short, the server holds both. */
    @Test
    public void aDraftSavedAgainReplacesTheVersionBefore() throws Exception {
        drafts(named("7", "Lunch"));
        MessageCompose.Prefill dinner = saved("Dinner", "7");
        assertEquals(List.of("Dinner"), draftSubjects());

        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.offline = true;
        try {
            sync(server, drafts);
        } catch (PimalayaException expected) {
            assertEquals("No route to host", expected.getMessage());
        }
        assertEquals("nothing removed", List.of(), server.calls);
        assertEquals(List.of("Dinner"), draftSubjects());

        server.offline = false;
        sync(server, drafts);
        assertEquals(List.of("draft Drafts Dinner", "destroy Drafts 7"), server.calls);

        server.pages.put("Drafts", arrival("8", dinner, "7"));
        sync(server, drafts);
        assertEquals("landed, filed once", 2, server.calls.size());
        assertEquals(List.of("Dinner"), draftSubjects());
    }

    /** Saved twice between two listings: the first version goes too. */
    @Test
    public void aDraftSavedAgainBeforeItsArrivalLeavesOne() throws Exception {
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        sync(server, drafts);
        JSONObject arrival = arrival("8", lunch);

        saved("Dinner", lunch.draftId);
        assertEquals(List.of("Dinner"), draftSubjects());
        server.pages.put("Drafts", arrival);
        sync(server, drafts);
        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        sync(server, drafts);
        assertEquals(
                List.of("draft Drafts Lunch", "draft Drafts Dinner", "destroy Drafts 8"),
                server.calls);
        assertEquals(List.of("Dinner"), draftSubjects());
    }

    /** Changed in another client meanwhile, both versions stay. */
    @Test
    public void aDraftChangedElsewhereKeepsBothVersions() throws Exception {
        drafts(named("7", "Lunch"));
        Server server = serverOf("jmap://api.example.org");
        server.pages.put(
                "Drafts", delta(new JSONArray().put(named("9", "Brunch")), "h1", "7"));
        server.gone.add("7");
        saved("Dinner", "7");
        sync(server, drafts);
        assertEquals(Set.of("Dinner", "Brunch"), Set.copyOf(draftSubjects()));

        saved("Supper", "7");
        assertEquals("the version it was opened from is gone",
                Set.of("Dinner", "Brunch", "Supper"), Set.copyOf(draftSubjects()));
    }

    /** A view of the whole account lists every draft: a replaced one goes from it too. */
    @Test
    public void aReplacedDraftGoesFromTheAccount() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts(named("7", "Lunch"));
        String all = store.collectionOf(EMAIL, "all");
        file(all, named("7", "Lunch"));
        MailStore.StoredMessage viewed = store.message(all, "7");
        assertEquals("opened as the draft it is", drafts, store.draftOf(viewed).collection);

        saved("Dinner", "7");
        assertNull("replaced, it is no draft", store.draftOf(viewed));
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        sync(server, drafts);
        assertEquals(List.of("draft Drafts Dinner", "destroy Drafts 7"), server.calls);
    }

    /** Sent by another client meanwhile, the message is no draft to destroy. */
    @Test
    public void aDraftSentElsewhereIsNotDestroyed() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts(named("7", "Lunch"));
        file(sent, named("7", "Lunch"));
        saved("Dinner", "7");
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        sync(server, drafts);
        assertEquals(List.of("draft Drafts Dinner", "detach Drafts 7"), server.calls);
    }

    /** A JMAP account, its mailboxes listed whole once, then unchanged. */
    private Server jmap() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("INBOX", round(new JSONArray().put(named("42", "Hello")), "h0"));
        server.pages.put(
                "Trash",
                round(new JSONArray().put(named("7", "Old")).put(named("8", "Older")), "h0"));
        server.pages.put("Sent", round(new JSONArray(), "h0"));
        for (String mailbox : new String[] {inbox, trash, sent}) {
            sync(server, mailbox);
        }
        for (String mailbox : new String[] {"INBOX", "Trash", "Sent"}) {
            server.pages.put(mailbox, delta(new JSONArray(), "h1"));
        }
        return server;
    }

    /**
     * Deleted, then deleted for good from the trash before any sync: a JMAP
     * server may destroy nothing outside its trash, so it goes by way of it.
     */
    @Test
    public void aJmapDeleteTwiceBeforeASyncGoesByWayOfTheTrash() throws Exception {
        Server server = jmap();
        stager().stageDelete(store.message(inbox, "42"));
        assertEquals(
                MailStager.Deletion.ERASED, stager().stageDelete(store.message(trash, "42")));
        assertEquals("deleted", state(inbox, "42"));

        sync(server, inbox);
        assertEquals(List.of("relocate INBOX 42 Trash", "destroy Trash 42"), server.calls);
        sync(server, trash);
        sync(server, inbox);
        assertEquals("once", 2, server.calls.size());
        assertEquals("gone", state(inbox, "42"));
        assertEquals("gone", state(trash, "42"));
    }

    /** What a mailbox holds under an id: live, deleted, or nothing kept. */
    private String state(String collection, String id) {
        String deleted =
                scalar(
                        "SELECT deleted FROM items WHERE collection = ? AND link_id = ?"
                                + " AND retained_at IS NULL",
                        collection,
                        id);
        return deleted == null ? "gone" : "0".equals(deleted) ? "live" : "deleted";
    }

    /**
     * Restored into the inbox, but filed elsewhere by its server: the row
     * staged in the inbox goes once a listing made after the move lacks it.
     */
    @Test
    public void aJmapRestoreItsServerFilesElsewhereLeavesNoRowBehind() throws Exception {
        Server server = jmap();
        stager().stageMove(store.message(trash, "7"), inbox);

        server.engine.sync(inbox);
        assertEquals("not moved yet", "live", state(inbox, "7"));
        server.engine.sync(trash);
        assertEquals(List.of("relocate Trash 7 INBOX"), server.calls);
        assertEquals("moved, its listing to come", "live", state(inbox, "7"));
        assertEquals(List.of("7"), server.engine.awaited(inbox));
        server.engine.sync(inbox);
        assertEquals("not in the inbox after all", "gone", state(inbox, "7"));
        assertEquals("live", state(inbox, "42"));
        assertEquals("gone", state(trash, "7"));
        assertEquals("live", state(trash, "8"));
    }

    @Test
    public void aJmapRestoreItsServerFilesAsAskedLands() throws Exception {
        Server server = jmap();
        stager().stageMove(store.message(trash, "7"), inbox);
        server.engine.sync(trash);
        server.pages.put("INBOX", delta(new JSONArray().put(named("7", "Old")), "h2"));
        server.engine.sync(inbox);
        assertEquals("live", state(inbox, "7"));
        assertEquals(List.of(), server.engine.awaited(inbox));
        server.engine.sync(inbox);
        assertEquals("live", state(inbox, "7"));
    }

    /** Listed down to a floor, a mailbox says nothing of an older message. */
    @Test
    public void aJmapRestoreOlderThanTheInboxListsStays() throws Exception {
        Server server = jmap();
        pimdir.getWritableDatabase()
                .execSQL(
                        "UPDATE sources SET covered_since = '2026-11-01T00:00:00Z'"
                                + " WHERE collection = ?",
                        new Object[] {inbox});
        stager().stageMove(store.message(trash, "7"), inbox);
        server.engine.sync(trash);
        assertEquals(List.of(), server.engine.awaited(inbox));
        server.engine.sync(inbox);
        assertEquals("live", state(inbox, "7"));
    }

    /** Before any sync: back where it was, and nothing said to the server. */
    @Test
    public void aRestoreTakesBackADeleteNotSentYet() throws Exception {
        Server server = jmap();
        stager().stageDelete(store.message(inbox, "42"));
        MailStore.StoredMessage trashed = store.message(trash, "42");
        assertEquals(inbox, store.restoresTo(trashed));
        stager().stageMove(trashed, store.restoresTo(trashed));
        assertEquals("live", state(inbox, "42"));
        assertEquals("gone", state(trash, "42"));
        for (String mailbox : new String[] {inbox, trash}) {
            sync(server, mailbox);
        }
        assertEquals(List.of(), server.calls);
        assertEquals("live", state(inbox, "42"));
    }

    /** Restored, then deleted again before any sync: it stays in the trash. */
    @Test
    public void aRestoreTakenBackLeavesTheTrashAsItWas() throws Exception {
        Server server = jmap();
        stager().stageMove(store.message(trash, "7"), inbox);
        stager().stageDelete(store.message(inbox, "7"));
        assertEquals("live", state(trash, "7"));
        assertEquals("gone", state(inbox, "7"));
        sync(server, trash);
        sync(server, inbox);
        assertEquals(List.of(), server.calls);
    }

    @Test
    public void aRestoreGoesToTheInboxOrToTheSentMail() throws Exception {
        jmap();
        assertEquals(inbox, store.restoresTo(store.message(trash, "7")));
        JSONObject own = named("9", "Mine");
        own.put(
                "summary",
                PimdirSummary.mail(
                        "9@example.org", "Mine", "", EMAIL, null, "2026-10-07T08:00:00Z", 0,
                        false));
        file(trash, own);
        assertEquals(sent, store.restoresTo(store.message(trash, "9")));
        assertEquals("the trash of every account", 3, store.trashed(10).size());
    }

    /** A view of the account lists the trash too: it holds no message. */
    @Test
    public void aJmapDeleteForGoodIsNotHeldBackByAView() throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Clients", ""),
                        new Mailbox("all", "all")));
        Server server = jmap();
        file(store.collectionOf(EMAIL, "all"), named("7", "Old"));
        file(store.collectionOf(EMAIL, "Clients"), named("8", "Older"));
        stager().stageDelete(store.message(trash, "7"));
        stager().stageDelete(store.message(trash, "8"));
        assertEquals(
                List.of(store.collectionOf(EMAIL, "Clients")), server.engine.holders(trash, "8"));
        sync(server, trash);
        assertEquals(List.of("destroy Trash 7", "detach Trash 8"), server.calls);
    }

    /** Listed in a view too, a message is restored out of the trash all the same. */
    @Test
    public void aJmapRestoreOfAMessageAViewListsLeavesTheTrash() throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("all", "all")));
        Server server = jmap();
        String all = store.collectionOf(EMAIL, "all");
        file(all, named("7", "Old"));
        stager().stageMove(store.message(trash, "7"), inbox);
        assertEquals("deleted", state(trash, "7"));
        assertEquals("live", state(all, "7"));
        sync(server, trash);
        sync(server, inbox);
        assertEquals(List.of("relocate Trash 7 INBOX"), server.calls);
    }

    /** Files the body of a message as opening it does, none being held. */
    private void opened(String collection, String id) throws Exception {
        java.io.File file = java.io.File.createTempFile("opened", null);
        java.nio.file.Files.write(file.toPath(), OPENED.getBytes());
        store.saveSource(collection, id, PimdirHash.of(OPENED), file);
    }

    /** A body fetched to be read is no edit the move would wait on. */
    @Test
    public void aMessageOpenedInTheTrashIsRestored() throws Exception {
        Server server = jmap();
        opened(trash, "7");
        stager().stageMove(store.message(trash, "7"), inbox);
        sync(server, trash);
        assertEquals(List.of("relocate Trash 7 INBOX"), server.calls);
        assertEquals("gone", state(trash, "7"));
    }

    /** One opened by an earlier version, its base left without the body. */
    @Test
    public void aMessageOpenedBeforeTheUpdateIsDeleted() throws Exception {
        Server server = jmap();
        opened(inbox, "42");
        pimdir.getWritableDatabase()
                .execSQL(
                        "UPDATE bindings SET base_object = NULL WHERE collection = ?",
                        new Object[] {inbox});
        stager().stageDelete(store.message(inbox, "42"));
        sync(server, inbox);
        assertEquals(List.of("relocate INBOX 42 Trash"), server.calls);
    }

    @Test
    public void aDraftSavedAgainDuringItsUploadIsDestroyedOnTheNextSync() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        JSONObject arrival = arrival("8", lunch);
        server.filing =
                () -> {
                    try {
                        saved("Dinner", lunch.draftId);
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                };
        sync(server, drafts);
        assertEquals(List.of("Dinner"), draftSubjects());
        assertTrue(new PimdirStorage(pimdir).pending(drafts));

        server.pages.put("Drafts", arrival);
        sync(server, drafts);
        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        sync(server, drafts);
        assertEquals(
                List.of("draft Drafts Lunch", "draft Drafts Dinner", "destroy Drafts 8"),
                server.calls);
        assertEquals(List.of("Dinner"), draftSubjects());
    }

    @Test
    public void anImapDraftSavedAgainDuringItsUploadIsDestroyedOnTheNextSync() throws Exception {
        MailPolicy.markAccountWide(context, accountId, false);
        drafts();
        Server server = serverOf("imaps://imap.example.org:993");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        JSONObject arrival = arrival("8", lunch);
        server.filing =
                () -> {
                    try {
                        saved("Dinner", lunch.draftId);
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                };
        sync(server, drafts);
        assertEquals(List.of("Dinner"), draftSubjects());
        assertTrue(new PimdirStorage(pimdir).pending(drafts));

        server.pages.put("Drafts", arrival);
        sync(server, drafts);
        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        sync(server, drafts);
        assertEquals(
                List.of("draft Drafts Lunch", "draft Drafts Dinner", "destroy Drafts 8"),
                server.calls);
        assertEquals(List.of("Dinner"), draftSubjects());
    }

    @Test
    public void aDraftSentDuringItsUploadIsDestroyedOnTheNextSync() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        JSONObject arrival = arrival("8", lunch);
        server.filing = () -> removeDraft(lunch);
        sync(server, drafts);
        assertEquals(List.of(), draftSubjects());
        assertTrue(new PimdirStorage(pimdir).pending(drafts));

        server.pages.put("Drafts", arrival);
        sync(server, drafts);
        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        sync(server, drafts);
        assertEquals(List.of("draft Drafts Lunch", "destroy Drafts 8"), server.calls);
        assertEquals(List.of(), draftSubjects());
    }

    @Test
    public void aDraftDiscardedDuringItsUploadMovesToTrashOnTheNextSync() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        JSONObject arrival = arrival("8", lunch);
        server.filing =
                () -> {
                    try {
                        stager().stageDelete(store.message(drafts, lunch.draftId));
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                };
        sync(server, drafts);
        assertEquals(List.of(), draftSubjects());
        assertNotNull(store.message(trash, lunch.draftId));
        assertTrue(new PimdirStorage(pimdir).pending(drafts));

        server.pages.put("Drafts", arrival);
        sync(server, drafts);
        server.pages.put("Drafts", delta(new JSONArray(), "h3", "8"));
        JSONObject trashed = new JSONObject(arrival.toString());
        trashed.getJSONArray("items")
                .getJSONObject(0)
                .put(
                        "flags",
                        new JSONArray()
                                .put(Flags.Marker.SEEN.wire())
                                .put(Flags.Marker.DRAFT.wire()));
        server.pages.put("Trash", trashed);
        sync(server, drafts);
        sync(server, trash);
        assertEquals(List.of("draft Drafts Lunch", "relocate Drafts 8 Trash"), server.calls);
        assertEquals(List.of(), draftSubjects());
        assertEquals("Lunch", store.message(trash, lunch.draftId).subject);
    }

    @Test
    public void aDraftSavedAfterItsUploadReturnsBeforeTheOutcomeWritesIsDestroyed()
            throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        MessageCompose.Prefill brunch = saved("Brunch", null);
        Map<String, MessageCompose.Prefill> bySubject = Map.of("Lunch", lunch, "Brunch", brunch);
        Map<String, JSONObject> arrivals =
                Map.of("Lunch", arrival("8", lunch), "Brunch", arrival("9", brunch));
        Map<String, String> handles = Map.of("Lunch", "8", "Brunch", "9");
        String[] replaced = new String[1];
        Runnable onSecond =
                () -> {
                    String first = server.calls.get(0).substring("draft Drafts ".length());
                    replaced[0] = first;
                    try {
                        saved("Dinner", bySubject.get(first).draftId);
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                };
        server.filing = () -> server.filing = onSecond;
        sync(server, drafts);
        assertNotNull(replaced[0]);
        String kept = "Lunch".equals(replaced[0]) ? "Brunch" : "Lunch";
        assertEquals(Set.of("Dinner", kept), Set.copyOf(draftSubjects()));

        server.pages.put("Drafts", arrivals.get(replaced[0]));
        sync(server, drafts);
        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        sync(server, drafts);
        assertTrue(server.calls.contains("destroy Drafts " + handles.get(replaced[0])));
        assertEquals(Set.of("Dinner", kept), Set.copyOf(draftSubjects()));
    }

    @Test
    public void aDraftWhoseUploadFailsOnceIsFiledOnTheNextTry() throws Exception {
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        saved("Lunch", null);
        server.offline = true;
        try {
            sync(server, drafts);
            throw new AssertionError("expected failure");
        } catch (PimalayaException expected) {
            assertEquals("No route to host", expected.getMessage());
        }
        assertEquals(List.of(), server.calls);

        server.offline = false;
        sync(server, drafts);
        assertEquals(List.of("draft Drafts Lunch"), server.calls);
        assertEquals(List.of("Lunch"), draftSubjects());
    }

    @Test
    public void aDraftLandedDuringItsUploadStaysLive() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        Server other = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        JSONObject arrival = arrival("8", lunch);
        arrival.getJSONArray("items")
                .getJSONObject(0)
                .put(
                        "flags",
                        new JSONArray()
                                .put(Flags.Marker.SEEN.wire())
                                .put(Flags.Marker.DRAFT.wire()));
        other.pages.put("Drafts", arrival);
        server.filing =
                () -> {
                    try {
                        sync(other, drafts);
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                };
        sync(server, drafts);
        assertEquals(List.of("Lunch"), draftSubjects());

        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        sync(server, drafts);
        assertEquals(List.of("draft Drafts Lunch"), server.calls);
        assertEquals(List.of(), other.calls);
        assertEquals(List.of("Lunch"), draftSubjects());
    }

    @Test
    public void aDiscardedUploadedDraftRestoresToDraftsOnJmap() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        JSONObject own = named("9", "Mine");
        own.put(
                "flags",
                new JSONArray()
                        .put(Flags.Marker.SEEN.wire())
                        .put(Flags.Marker.DRAFT.wire()));
        own.put(
                "summary",
                PimdirSummary.mail(
                        "9@example.org", "Mine", "", EMAIL, null, "2026-10-07T08:00:00Z", 0,
                        false));
        file(trash, own);

        MailStore.StoredMessage trashed = store.message(trash, "9");
        assertEquals(drafts, store.restoresTo(trashed));
        stager().stageMove(trashed, store.restoresTo(trashed));
        assertEquals("live", state(drafts, "9"));
        assertEquals("deleted", state(trash, "9"));

        sync(server, trash);
        assertEquals(List.of("relocate Trash 9 Drafts"), server.calls);
        server.pages.put("Drafts", delta(new JSONArray().put(own), "h2"));
        sync(server, drafts);
        assertEquals(List.of("Mine"), draftSubjects());
        assertEquals("gone", state(sent, "9"));
        assertEquals("gone", state(trash, "9"));
    }

    @Test
    public void aDiscardedUploadedDraftRestoresToDraftsOnImap() throws Exception {
        MailPolicy.markAccountWide(context, accountId, false);
        drafts();
        Server server = serverOf("imaps://imap.example.org:993");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        JSONObject own = named("9", "Mine");
        own.put(
                "flags",
                new JSONArray()
                        .put(Flags.Marker.SEEN.wire())
                        .put(Flags.Marker.DRAFT.wire()));
        own.put(
                "summary",
                PimdirSummary.mail(
                        "9@example.org", "Mine", "", EMAIL, null, "2026-10-07T08:00:00Z", 0,
                        false));
        file(trash, own);

        MailStore.StoredMessage trashed = store.message(trash, "9");
        assertEquals(drafts, store.restoresTo(trashed));
        stager().stageMove(trashed, store.restoresTo(trashed));
        sync(server, trash);
        assertEquals(List.of("relocate Trash 9 Drafts"), server.calls);
        server.pages.put("Drafts", delta(new JSONArray().put(own), "h2"));
        sync(server, drafts);
        assertEquals(List.of("Mine"), draftSubjects());
        assertEquals("gone", state(sent, "9"));
        assertEquals("gone", state(trash, "9"));
    }

    @Test
    public void aDiscardedUnuploadedDraftRestoresToDraftsAndIsFiledOnJmap() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        stager().stageDelete(store.message(drafts, lunch.draftId));

        MailStore.StoredMessage trashed = store.message(trash, lunch.draftId);
        assertNotNull(trashed);
        assertEquals(drafts, store.restoresTo(trashed));
        stager().stageMove(trashed, store.restoresTo(trashed));
        assertEquals(List.of("Lunch"), draftSubjects());

        sync(server, drafts);
        sync(server, trash);
        assertEquals(List.of("draft Drafts Lunch"), server.calls);
        assertEquals(List.of("Lunch"), draftSubjects());
        assertEquals("gone", state(trash, lunch.draftId));
        assertEquals("gone", state(sent, lunch.draftId));
    }

    @Test
    public void aDiscardedUnuploadedDraftRestoresToDraftsAndIsFiledOnImap() throws Exception {
        MailPolicy.markAccountWide(context, accountId, false);
        drafts();
        Server server = serverOf("imaps://imap.example.org:993");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        stager().stageDelete(store.message(drafts, lunch.draftId));

        MailStore.StoredMessage trashed = store.message(trash, lunch.draftId);
        assertNotNull(trashed);
        assertEquals(drafts, store.restoresTo(trashed));
        stager().stageMove(trashed, store.restoresTo(trashed));
        assertEquals(List.of("Lunch"), draftSubjects());

        sync(server, drafts);
        sync(server, trash);
        assertEquals(List.of("draft Drafts Lunch"), server.calls);
        assertEquals(List.of("Lunch"), draftSubjects());
        assertEquals("gone", state(trash, lunch.draftId));
        assertEquals("gone", state(sent, lunch.draftId));
    }

    @Test
    public void aJmapDeleteTwiceBeforeASyncInTwoMailboxesDestroysIt() throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Work", ""),
                        new Mailbox("all", "all")));
        Server server = jmap();
        String work = store.collectionOf(EMAIL, "Work");
        String all = store.collectionOf(EMAIL, "all");
        synced(work);
        synced(all);
        server.pages.put("Work", delta(new JSONArray(), "h1"));
        server.pages.put("all", delta(new JSONArray(), "h1"));
        file(work, named("42", "Hello"));
        file(all, named("42", "Hello"));

        stager().stageDelete(store.message(inbox, "42"));
        assertEquals(
                MailStager.Deletion.ERASED, stager().stageDelete(store.message(trash, "42")));
        assertEquals("gone", state(trash, "42"));
        assertEquals("deleted", state(inbox, "42"));
        assertEquals("deleted", state(work, "42"));
        assertEquals("deleted", state(all, "42"));

        sync(server, inbox);
        assertEquals(List.of("relocate INBOX 42 Trash", "destroy Trash 42"), server.calls);
        server.gone.add("42");
        sync(server, work);
        sync(server, all);
        sync(server, trash);
        assertEquals("gone", state(inbox, "42"));
        assertEquals("gone", state(work, "42"));
        assertEquals("gone", state(all, "42"));
        assertEquals("gone", state(trash, "42"));
    }

    @Test
    public void aGmailDeleteTwiceBeforeASyncWithAStarDestroysIt() throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("STARRED", "flagged"),
                        new Mailbox("Work", "")));
        MailPolicy.markAccountWide(context, accountId, true);
        MailPolicy.markAllMail(context, accountId, true);
        String starred = store.collectionOf(EMAIL, "STARRED");
        String work = store.collectionOf(EMAIL, "Work");
        synced(inbox);
        synced(trash);
        synced(starred);
        synced(work);
        file(starred, named("42", "Hello"));
        file(work, named("42", "Hello"));
        Server server = serverOf("google://jane@gmail.com");
        for (String mailbox : new String[] {"INBOX", "Trash", "STARRED", "Work"}) {
            server.pages.put(mailbox, delta(new JSONArray(), "h1"));
        }

        stager().stageDelete(store.message(inbox, "42"));
        assertEquals(
                MailStager.Deletion.ERASED, stager().stageDelete(store.message(trash, "42")));
        assertEquals("gone", state(trash, "42"));
        assertEquals("deleted", state(inbox, "42"));
        assertEquals("deleted", state(starred, "42"));
        assertEquals("deleted", state(work, "42"));

        sync(server, inbox);
        assertEquals(List.of("destroy INBOX 42"), server.calls);
        server.gone.add("42");
        sync(server, starred);
        sync(server, work);
        sync(server, trash);
        assertEquals("gone", state(inbox, "42"));
        assertEquals("gone", state(starred, "42"));
        assertEquals("gone", state(work, "42"));
        assertEquals("gone", state(trash, "42"));
    }

    @Test
    public void anImapDeleteTwiceBeforeASyncLeavesACopyElsewhereAlone() throws Exception {
        MailPolicy.markAccountWide(context, accountId, false);
        String archive = store.collectionOf(EMAIL, "Archive");
        synced(inbox);
        synced(archive);
        file(archive, named("42", "Hello"));
        Server server = serverOf("imaps://imap.example.org:993");
        for (String mailbox : new String[] {"INBOX", "Trash", "Archive"}) {
            server.pages.put(mailbox, delta(new JSONArray(), "h1"));
        }

        stager().stageDelete(store.message(inbox, "42"));
        assertEquals(
                MailStager.Deletion.ERASED, stager().stageDelete(store.message(trash, "42")));
        assertEquals("live", state(archive, "42"));

        sync(server, inbox);
        sync(server, archive);
        sync(server, trash);
        assertEquals(List.of("destroy INBOX 42"), server.calls);
        assertEquals("gone", state(inbox, "42"));
        assertEquals("live", state(archive, "42"));
    }

    @Test
    public void aJmapMoveWhoseTargetLandedFirstStillDetaches() throws Exception {
        store.replaceMailboxes(
                EMAIL,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Work", "")));
        Server server = jmap();
        String work = store.collectionOf(EMAIL, "Work");
        synced(work);
        stager().stageMove(store.message(inbox, "42"), work);
        server.pages.put("Work", delta(new JSONArray().put(named("42", "Hello")), "h2"));
        sync(server, work);
        sync(server, inbox);

        assertEquals(List.of("detach INBOX 42"), server.calls);
        assertEquals("live", state(work, "42"));
        assertEquals("gone", state(inbox, "42"));
    }

    @Test
    public void twoEnginesOnOneMailboxDoNotOverlapAndPushACreateOnce() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server setup = serverOf("jmap://api.example.org");
        setup.pages.put("Drafts", round(new JSONArray(), "h0"));
        sync(setup, drafts);
        saved("Lunch", null);
        AtomicInteger active = new AtomicInteger();
        AtomicBoolean overlapped = new AtomicBoolean();
        CountDownLatch firstListing = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        List<String> pushed = Collections.synchronizedList(new ArrayList<>());

        Server first =
                new Server(MailWire.session(new Account("jmap://api.example.org", "", "t", null))) {
                    @Override
                    public MailPage enumerateMailbox(
                            MailSession session, String mailbox, MailRequest request) {
                        if (active.incrementAndGet() > 1) {
                            overlapped.set(true);
                        }
                        firstListing.countDown();
                        try {
                            assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            throw new AssertionError(interrupted);
                        } finally {
                            active.decrementAndGet();
                        }
                        return super.enumerateMailbox(session, mailbox, request);
                    }

                    @Override
                    public void fileDraft(MailSession session, String mailbox, byte[] source) {
                        super.fileDraft(session, mailbox, source);
                        pushed.add(calls.get(calls.size() - 1));
                    }
                };
        Server second =
                new Server(MailWire.session(new Account("jmap://api.example.org", "", "t", null))) {
                    @Override
                    public MailPage enumerateMailbox(
                            MailSession session, String mailbox, MailRequest request) {
                        if (active.incrementAndGet() > 1) {
                            overlapped.set(true);
                        }
                        releaseFirst.countDown();
                        active.decrementAndGet();
                        return super.enumerateMailbox(session, mailbox, request);
                    }

                    @Override
                    public void fileDraft(MailSession session, String mailbox, byte[] source) {
                        super.fileDraft(session, mailbox, source);
                        pushed.add(calls.get(calls.size() - 1));
                    }
                };
        first.pages.put("Drafts", delta(new JSONArray(), "h1"));
        second.pages.put("Drafts", delta(new JSONArray(), "h1"));

        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread one =
                new Thread(
                        () -> {
                            try {
                                first.engine.sync(drafts);
                            } catch (Throwable error) {
                                failure.compareAndSet(null, error);
                            }
                        });
        Thread two =
                new Thread(
                        () -> {
                            try {
                                second.engine.sync(drafts);
                            } catch (Throwable error) {
                                failure.compareAndSet(null, error);
                            }
                        });
        one.start();
        assertTrue(firstListing.await(5, TimeUnit.SECONDS));
        two.start();
        ReentrantLock lock = pimdir.locks().collection(PimdirSummary.MAIL, drafts);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!lock.hasQueuedThread(two)
                && releaseFirst.getCount() > 0
                && System.nanoTime() < deadline) {
            Thread.yield();
        }
        releaseFirst.countDown();
        one.join(5000);
        two.join(5000);
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        assertFalse("two runs overlapped on one mailbox", overlapped.get());
        assertEquals(List.of("draft Drafts Lunch"), pushed);
    }

    @Test
    public void twoEnginesOnDifferentMailboxesRunSideBySide() throws Exception {
        jmap();
        CountDownLatch inboxEntered = new CountDownLatch(1);
        CountDownLatch sentEntered = new CountDownLatch(1);

        Server first =
                new Server(MailWire.session(new Account("jmap://api.example.org", "", "t", null))) {
                    @Override
                    public MailPage enumerateMailbox(
                            MailSession session, String mailbox, MailRequest request) {
                        inboxEntered.countDown();
                        try {
                            assertTrue(
                                    "sent ran beside inbox",
                                    sentEntered.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            throw new AssertionError(interrupted);
                        }
                        return super.enumerateMailbox(session, mailbox, request);
                    }
                };
        Server second =
                new Server(MailWire.session(new Account("jmap://api.example.org", "", "t", null))) {
                    @Override
                    public MailPage enumerateMailbox(
                            MailSession session, String mailbox, MailRequest request) {
                        sentEntered.countDown();
                        try {
                            assertTrue(
                                    "inbox ran beside sent",
                                    inboxEntered.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            throw new AssertionError(interrupted);
                        }
                        return super.enumerateMailbox(session, mailbox, request);
                    }
                };
        first.pages.put("INBOX", delta(new JSONArray(), "h1"));
        second.pages.put("Sent", delta(new JSONArray(), "h1"));

        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread one =
                new Thread(
                        () -> {
                            try {
                                first.engine.sync(inbox);
                            } catch (Throwable error) {
                                failure.compareAndSet(null, error);
                            }
                        });
        Thread two =
                new Thread(
                        () -> {
                            try {
                                second.engine.sync(sent);
                            } catch (Throwable error) {
                                failure.compareAndSet(null, error);
                            }
                        });
        one.start();
        two.start();
        one.join(5000);
        two.join(5000);
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        assertFalse(one.isAlive());
        assertFalse(two.isAlive());
    }

    @Test
    public void aJmapDraftDiscardedBeforeUploadFilesInDraftsAndMovesToTrash() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        JSONObject arrival = arrival("8", lunch);
        stager().stageDelete(store.message(drafts, lunch.draftId));

        sync(server, trash);
        assertEquals(List.of("draft Drafts Lunch"), server.calls);
        assertEquals("not shown in Drafts while moving", List.of(), draftSubjects());
        assertNotNull("shown once in Trash", store.message(trash, lunch.draftId));
        assertEquals("shown once in Trash", 1, store.trashed(10).size());
        assertTrue(new PimdirStorage(pimdir).pending(drafts));

        sync(server, trash);
        assertEquals("cut before move does not import again", List.of("draft Drafts Lunch"), server.calls);

        server.pages.put("Drafts", arrival);
        sync(server, drafts);
        assertEquals(List.of("draft Drafts Lunch", "relocate Drafts 8 Trash"), server.calls);
        assertEquals(List.of(), draftSubjects());
        assertEquals(1, store.trashed(10).size());

        server.pages.put("Drafts", delta(new JSONArray(), "h3", "8"));
        JSONObject trashed = new JSONObject(arrival.toString());
        trashed.getJSONArray("items")
                .getJSONObject(0)
                .put(
                        "flags",
                        new JSONArray()
                                .put(Flags.Marker.SEEN.wire())
                                .put(Flags.Marker.DRAFT.wire()));
        server.pages.put("Trash", trashed);
        sync(server, drafts);
        sync(server, trash);
        assertEquals(List.of("draft Drafts Lunch", "relocate Drafts 8 Trash"), server.calls);
        assertEquals(List.of(), draftSubjects());
        assertEquals("live", state(trash, lunch.draftId));
        assertEquals("gone", state(drafts, lunch.draftId));
        assertFalse(new PimdirStorage(pimdir).pending(drafts));
        assertFalse(new PimdirStorage(pimdir).pending(trash));
    }

    @Test
    public void aJmapDraftDiscardedBeforeUploadAndErasedBeforeOrDuringImportLeavesNothing()
            throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));

        MessageCompose.Prefill before = saved("Before", null);
        stager().stageDelete(store.message(drafts, before.draftId));
        stager().stageDelete(store.message(trash, before.draftId));
        sync(server, trash);
        sync(server, drafts);
        assertEquals("erased before upload sends nothing", List.of(), server.calls);
        assertEquals("gone", state(drafts, before.draftId));
        assertEquals("gone", state(trash, before.draftId));

        MessageCompose.Prefill during = saved("During", null);
        JSONObject duringArrival = arrival("8", during);
        stager().stageDelete(store.message(drafts, during.draftId));
        server.filing =
                () -> {
                    try {
                        stager().stageDelete(store.message(trash, during.draftId));
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                };
        sync(server, trash);
        assertEquals(List.of("draft Drafts During"), server.calls);
        assertEquals("gone", state(trash, during.draftId));
        server.pages.put("Drafts", duringArrival);
        sync(server, drafts);
        assertEquals(List.of("draft Drafts During", "destroy Drafts 8"), server.calls);
        assertEquals("gone", state(drafts, during.draftId));
        assertEquals("gone", state(trash, during.draftId));

        server.calls.clear();
        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        MessageCompose.Prefill after = saved("After", null);
        JSONObject afterArrival = arrival("9", after);
        stager().stageDelete(store.message(drafts, after.draftId));
        sync(server, trash);
        stager().stageDelete(store.message(trash, after.draftId));
        server.pages.put("Drafts", afterArrival);
        sync(server, drafts);
        assertEquals(List.of("draft Drafts After", "destroy Drafts 9"), server.calls);
        assertEquals("gone", state(drafts, after.draftId));
        assertEquals("gone", state(trash, after.draftId));
    }

    @Test
    public void aJmapDraftDiscardedBeforeUploadAndRestoredDuringOrAfterImportEndsInDrafts()
            throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        drafts();
        Server server = serverOf("jmap://api.example.org");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));

        MessageCompose.Prefill during = saved("During", null);
        JSONObject duringArrival = arrival("8", during);
        stager().stageDelete(store.message(drafts, during.draftId));
        server.filing =
                () -> {
                    try {
                        MailStore.StoredMessage trashed = store.message(trash, during.draftId);
                        stager().stageMove(trashed, store.restoresTo(trashed));
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                };
        sync(server, trash);
        assertEquals(List.of("draft Drafts During"), server.calls);
        assertNull(store.message(trash, during.draftId));
        assertEquals(List.of("During"), draftSubjects());
        server.pages.put("Drafts", duringArrival);
        sync(server, drafts);
        sync(server, trash);
        assertEquals(List.of("draft Drafts During"), server.calls);
        assertEquals("live", state(drafts, during.draftId));
        assertEquals("gone", state(trash, during.draftId));

        server.calls.clear();
        server.pages.put("Drafts", delta(new JSONArray(), "h3"));
        MessageCompose.Prefill after = saved("After", null);
        JSONObject afterArrival = arrival("9", after);
        stager().stageDelete(store.message(drafts, after.draftId));
        sync(server, trash);
        MailStore.StoredMessage trashed = store.message(trash, after.draftId);
        assertEquals(drafts, store.restoresTo(trashed));
        stager().stageMove(trashed, drafts);
        assertEquals("gone", state(trash, after.draftId));
        assertEquals(Set.of("During", "After"), Set.copyOf(draftSubjects()));
        server.pages.put("Drafts", afterArrival);
        sync(server, drafts);
        assertEquals(List.of("draft Drafts After"), server.calls);
        assertEquals("live", state(drafts, after.draftId));
        assertEquals("gone", state(trash, after.draftId));
    }

    @Test
    public void anImapDraftDiscardedBeforeUploadStillAppendsToTrash() throws Exception {
        MailPolicy.markAccountWide(context, accountId, false);
        drafts();
        Server server = serverOf("imaps://imap.example.org:993");
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        stager().stageDelete(store.message(drafts, lunch.draftId));
        sync(server, trash);
        assertEquals(List.of("append Trash"), server.calls);
    }

    @Test
    public void aGmailDraftDiscardedBeforeUploadStaysOnThePhone() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        MailPolicy.markAllMail(context, accountId, true);
        drafts();
        Server server = serverOf("google://" + EMAIL);
        server.pages.put("Drafts", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        MessageCompose.Prefill lunch = saved("Lunch", null);
        stager().stageDelete(store.message(drafts, lunch.draftId));
        sync(server, trash);
        sync(server, drafts);
        assertEquals(List.of(), server.calls);
        assertNotNull(store.message(trash, lunch.draftId));
    }

    /** Another account's move of the same message is no target of a delete for good. */
    @Test
    public void aDeleteForGoodHasNoOtherAccountAsRemovalTarget() throws Exception {
        String email = "amy@example.com";
        store.replaceMailboxes(
                email, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
        String amyInbox = store.collectionOf(email, "INBOX");
        MailPolicy.markAccountWide(context, accountId, true);
        MailPolicy.markAccountWide(context, new PimdirAccount(context).idOf(email), true);
        file(trash, named("50", "Old"));
        file(amyInbox, named("50", "Old"));

        stager().stageDelete(store.message(amyInbox, "50"));
        assertEquals(
                MailStager.Deletion.ERASED, stager().stageDelete(store.message(trash, "50")));

        PimdirStorage storage = new PimdirStorage(pimdir);
        List<PimdirStorage.Removal> removals = storage.removals(trash);
        assertEquals(1, removals.size());
        assertNull(removals.get(0).target);
        assertEquals(1, storage.revive(trash));
    }

    /** A message goes for good beside a sent copy sharing its Message-ID. */
    @Test
    public void aDeleteForGoodFromInboxBesideAnotherHandleWithSameMessageIdDestroys()
            throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        file(sent, named("8", "SameId").put("linkId", "m@example.org"));
        file(inbox, named("7", "SameId").put("linkId", "m@example.org"));

        stager().stageDelete(store.message(inbox, "m@example.org"));
        assertEquals(
                MailStager.Deletion.ERASED,
                stager().stageDelete(store.message(trash, "m@example.org")));

        Server server = new Server();
        server.listed = new JSONArray().put(named("7", "SameId").put("linkId", "m@example.org"));
        sync(server, inbox);

        assertEquals(List.of("relocate INBOX 7 Trash", "destroy Trash 7"), server.calls);
    }

    /** Of two messages sharing a Message-ID, the second moves to the trash too. */
    @Test
    public void deletingSecondMessageOfSameMessageIdWhileFirstIsDeliveredInTrashStillMovesToTrash()
            throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        file(inbox, twin("7"));
        file(sent, twin("8"));

        stager().stageDelete(store.message(inbox, "m@example.org"));
        Server server = new Server();
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        pass(server);
        assertEquals(List.of("relocate INBOX 7 Trash"), server.calls);
        server.calls.clear();

        stager().stageDelete(store.message(sent, "m@example.org"));
        server.pages.put(
                "Trash",
                delta(new JSONArray().put(twin("7")), "h2"));
        sync(server, trash);
        server.pages.put("Sent", delta(new JSONArray(), "h2"));
        sync(server, sent);

        assertEquals(List.of("relocate Sent 8 Trash"), server.calls);
    }

    /** Of two messages sharing a Message-ID, one deleted after the other went out. */
    @Test
    public void twoMessagesOfOneMessageIdDeletedInTurnAreTwoInTheTrash() throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        Server server = serverOf("jmap://api.example.org");
        file(inbox, sized("107", 1200).put("linkId", "m@example.org"));
        file(sent, sized("108", 1100).put("linkId", "m@example.org"));
        synced(trash);

        stager().stageDelete(store.message(inbox, "m@example.org"));
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        pass(server);
        assertEquals(List.of("relocate INBOX 107 Trash"), server.calls);
        server.calls.clear();

        stager().stageDelete(store.message(sent, "m@example.org"));
        server.pages.put("Sent", delta(new JSONArray(), "h2"));
        sync(server, sent);
        assertEquals(List.of("relocate Sent 108 Trash"), server.calls);
        server.calls.clear();

        server.pages.put(
                "Trash",
                round(
                        new JSONArray()
                                .put(sized("107", 1200).put("linkId", "m@example.org"))
                                .put(sized("108", 1100).put("linkId", "m@example.org")),
                        "h2"));
        sync(server, trash);
        assertEquals(List.of(), server.calls);
        assertEquals(
                "two messages in trash after both land: "
                        + scalar(
                                "SELECT group_concat(i.link_id || ':' || coalesce(b.handle,'null') || ':' || coalesce(b.base_present,'null'), ', ') "
                                        + "FROM items i LEFT JOIN bindings b ON b.item = i.id "
                                        + "WHERE i.collection = ? AND i.deleted = 0",
                                trash)
                        + " awaited=" + server.engine.awaited(trash),
                "2",
                scalar("SELECT count(*) FROM items WHERE collection = ? AND deleted = 0", trash));
        assertFalse(
                "no stale pending create left in trash",
                new PimdirStorage(pimdir).pending(trash));
    }

    /** A second copy deleted before the trash lists the first leaves one row there. */
    @Test
    public void aSecondCopyDeletedBeforeTheTrashIsListedIsOneThere() throws Exception {
        secondCopyDeletedBeforeTheTrashIsListed("jmap://api.example.org");
    }

    /** A second copy deleted before the trash lists the first leaves one row there, on Gmail. */
    @Test
    public void aSecondGmailCopyDeletedBeforeTheTrashIsListedIsOneThere() throws Exception {
        secondCopyDeletedBeforeTheTrashIsListed("google://jane@gmail.com");
    }

    private void secondCopyDeletedBeforeTheTrashIsListed(String url) throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        if (url.startsWith("google://")) {
            MailPolicy.markAllMail(context, accountId, true);
        }
        Server server = serverOf(url);
        String archive = store.collectionOf(EMAIL, "Archive");
        synced(archive);
        server.pages.put("INBOX", round(new JSONArray().put(sized("142", 1234)), "h0"));
        server.pages.put("Archive", round(new JSONArray().put(sized("142", 1200)), "h0"));
        server.pages.put("Trash", round(new JSONArray(), "h0"));
        sync(server, inbox);
        sync(server, archive);
        sync(server, trash);
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Trash", delta(new JSONArray(), "h1"));
        server.pages.put("Archive", delta(new JSONArray(), "h1"));

        stager().stageDelete(store.message(inbox, "142"));
        server.engine.sync(inbox);
        server.calls.clear();

        stager().stageDelete(store.message(archive, "142"));
        server.pages.put("Archive", delta(new JSONArray(), "h2"));
        server.engine.sync(archive);
        server.calls.clear();

        server.pages.put("Trash", delta(new JSONArray().put(sized("142", 1234)), "h2"));
        server.engine.sync(trash);
        server.pages.put("Trash", round(new JSONArray().put(sized("142", 1234)), "h3"));
        server.engine.sync(trash);
        assertEquals(
                url
                        + " one copy in trash after complete round: "
                        + scalar(
                                "SELECT group_concat(i.link_id || ':' || coalesce(b.handle,'null') || ':' || coalesce(b.base_present,'null'), ', ') "
                                        + "FROM items i LEFT JOIN bindings b ON b.item = i.id "
                                        + "WHERE i.collection = ? AND i.deleted = 0",
                                trash),
                "1",
                scalar(
                        "SELECT count(*) FROM items WHERE collection = ? AND deleted = 0",
                        trash));
        assertFalse(
                url + " no stale pending create left in trash",
                new PimdirStorage(pimdir).pending(trash));
    }

    /** Of two messages sharing a Message-ID, deleted offline, each has its row. */
    @Test
    public void twoMessagesOfOneMessageIdDeletedOfflineAreTwoInTheTrash() throws Exception {
        bothTwinsDeletedOffline("jmap://api.example.org");
    }

    /** Of two messages sharing a Message-ID, deleted offline, each has its row, on Gmail. */
    @Test
    public void twoGmailMessagesOfOneMessageIdDeletedOfflineAreTwoInTheTrash() throws Exception {
        bothTwinsDeletedOffline("google://jane@gmail.com");
    }

    private void bothTwinsDeletedOffline(String url) throws Exception {
        Server server = twins(url);
        stager().stageDelete(store.message(inbox, "m@example.org"));
        stager().stageDelete(store.message(sent, "m@example.org"));
        server.engine.sync(inbox);
        server.engine.sync(sent);
        assertEquals(
                url, List.of("relocate INBOX 107 Trash", "relocate Sent 108 Trash"), server.calls);
        server.pages.put("Trash", trashed("h2", "107", "108"));
        server.engine.sync(trash);
        server.pages.put("Trash", trashed("h3", "107", "108"));
        server.engine.sync(trash);
        assertEquals(url, "107,108", handles(trash));
    }

    /** The twin another client trashed is not taken for the one deleted here. */
    @Test
    public void aTwinTrashedElsewhereTakesNoPlaceInTheTrash() throws Exception {
        twinTrashedElsewhere("jmap://api.example.org");
    }

    /** The twin another client trashed is not taken for the one deleted here, on Gmail. */
    @Test
    public void aGmailTwinTrashedElsewhereTakesNoPlaceInTheTrash() throws Exception {
        twinTrashedElsewhere("google://jane@gmail.com");
    }

    private void twinTrashedElsewhere(String url) throws Exception {
        Server server = twins(url);
        stager().stageDelete(store.message(sent, "m@example.org"));
        server.pages.put("Trash", trashed("h2", "107"));
        server.engine.sync(trash);
        server.engine.sync(sent);
        assertEquals(url, List.of("relocate Sent 108 Trash"), server.calls);
        server.pages.put("Trash", trashed("h3", "107", "108"));
        server.engine.sync(trash);
        server.engine.sync(trash);
        assertEquals(url, "107,108", handles(trash));
    }

    /** A sent copy and the one a list sent back, each mailbox listed once. */
    private Server twins(String url) throws Exception {
        MailPolicy.markAccountWide(context, accountId, true);
        MailPolicy.markAllMail(context, accountId, url.startsWith("google://"));
        Server server = serverOf(url);
        server.pages.put("INBOX", round(new JSONArray().put(twin("107")), "h0"));
        server.pages.put("Sent", round(new JSONArray().put(twin("108")), "h0"));
        server.pages.put("Trash", round(new JSONArray(), "h0"));
        for (String mailbox : List.of(inbox, sent, trash)) {
            sync(server, mailbox);
        }
        server.pages.put("INBOX", delta(new JSONArray(), "h1"));
        server.pages.put("Sent", delta(new JSONArray(), "h1"));
        return server;
    }

    private static JSONObject twin(String handle) throws JSONException {
        JSONObject member = sized(handle, 1000 + Integer.parseInt(handle));
        member.getJSONObject("summary").put("uid", "m@example.org");
        return member.put("linkId", "m@example.org");
    }

    private static JSONObject trashed(String checkpoint, String... handles) throws JSONException {
        JSONArray members = new JSONArray();
        for (String handle : handles) {
            members.put(twin(handle));
        }
        return round(members, checkpoint);
    }

    /** The handles of a mailbox's live rows, one staged by its provisional one. */
    private String handles(String collection) {
        return scalar(
                "SELECT group_concat(handle) FROM (SELECT coalesce(b.handle, i.link_id) AS handle"
                        + " FROM items i LEFT JOIN bindings b ON b.item = i.id"
                        + " WHERE i.collection = ? AND i.deleted = 0 ORDER BY 1)",
                collection);
    }

    /** Nor is one left over when the trash is listed between the two moves. */
    @Test
    public void twoGmailMessagesOfOneMessageIdMovedAroundAListingAreTwoInTheTrash() throws Exception {
        Server server = twins("google://jane@gmail.com");
        stager().stageDelete(store.message(inbox, "m@example.org"));
        stager().stageDelete(store.message(sent, "m@example.org"));

        server.engine.sync(inbox);
        server.pages.put("Trash", trashed("h2", "107"));
        server.engine.sync(trash);
        server.engine.sync(sent);
        assertEquals(
                List.of("relocate INBOX 107 Trash", "relocate Sent 108 Trash"), server.calls);

        server.pages.put("Trash", trashed("h3", "107", "108"));
        server.engine.sync(trash);
        server.pages.put("Trash", trashed("h4", "107", "108"));
        server.engine.sync(trash);
        assertEquals("107,108", handles(trash));
        assertFalse(new PimdirStorage(pimdir).pending(trash));
    }
}
