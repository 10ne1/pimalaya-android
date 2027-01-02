package org.pimalaya.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.FakeAndroidKeyStore;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.account.SyncScope;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Account;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.ComposeDraft;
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
import org.pimalaya.client.PimdirSql;
import org.pimalaya.contact.CardStore;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailList;
import org.pimalaya.mail.MailStager;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MailSubmit;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.setup.WrongGrantTest;
import org.pimalaya.ui.Host;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/** What an upload takes: the mailboxes written here, and no other. */
@RunWith(RobolectricTestRunner.class)
public class MailUploadTest {
    private static final String JANE = "jane@example.org";
    private static final String DATE = "Mon, 5 Jan 2026 09:00:00 +0000";

    private Context context;
    private PimdirDb pimdir;
    private MailStore mail;
    private SecureStore store;
    private SyncPasses.Parts parts;
    private SyncPasses passes;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        pimdir = new PimdirDb(context);
        mail = new MailStore(context, pimdir);
        store = new SecureStore(context);
        parts =
                new SyncPasses.Parts(
                        pimdir,
                        new CardStore(context, pimdir),
                        store,
                        mail,
                        new EventStore(context, pimdir),
                        Clients.real());
        passes = new SyncPasses(context, parts, SyncPasses.HEADLESS);
    }

    /** Jane's account at {@code url}, a port of this machine nobody serves. */
    private AccountEntry connect(String url) {
        store.connect(
                JANE,
                PimDomain.MAIL,
                url,
                "smtp://127.0.0.1:1",
                AccountCredential.password(JANE, "secret"));
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent")));
        return store.accountsFor(PimDomain.MAIL).get(0);
    }

    private List<String> owing(AccountEntry account) {
        return passes.owing(account, SyncScope.all(context));
    }

    @Test
    public void onlyTheDraftsHoldingOneAreOwed() throws Exception {
        AccountEntry jane = connect("jmap://127.0.0.1:1");
        assertEquals(List.of(), owing(jane));
        MailFixtures.draft(context, pimdir, JANE, "Lunch");
        assertEquals(List.of(mail.draftsOf(JANE)), owing(jane));
        assertEquals(
                "none outside what a pass takes",
                List.of(),
                passes.owing(
                        jane,
                        new SyncScope() {
                            @Override
                            public boolean account(String email) {
                                return true;
                            }

                            @Override
                            public boolean collection(String email, String collection) {
                                return false;
                            }
                        }));

        String drafts = mail.draftsOf(JANE);
        MailStore.StoredMessage draft = MailFixtures.merged(mail, 10).get(0);
        MailStager stager = new MailStager(pimdir, Clients.real());
        stager.offline.deliver(drafts, org.pimalaya.pimdir.PimdirStorage.provisionalOf(draft.id));
        stager.mutateRemove(drafts, org.pimalaya.pimdir.PimdirStorage.provisionalOf(draft.id));
        assertEquals(List.of(), MailFixtures.merged(mail, 10));
        assertEquals(List.of(drafts), owing(jane));
        assertTrue(MailUpload.owed(context, passes));
    }

    /** Else each upload would sync a mailbox its server takes nothing in. */
    @Test
    public void draftsAProviderDoesNotTakeAreNotOwed() throws Exception {
        AccountEntry jane = connect("msgraph://" + JANE);
        MailFixtures.draft(context, pimdir, JANE, "Lunch");
        assertEquals(List.of(), owing(jane));
        assertFalse(MailUpload.run(context, passes));
    }

    /**
     * What is done in the trash goes at once, a delete into it with the next
     * sync, and what the server refused is asked no more.
     */
    @Test
    public void aTrashHoldingADeleteOrARestoreIsOwed() throws Exception {
        AccountEntry jane = connect("jmap://127.0.0.1:1");
        mail.replaceMailboxes(
                JANE, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
        String inbox = mail.collectionOf(JANE, "INBOX");
        String trash = mail.trashCollectionOf(JANE);
        assertFalse(MergedFilter.of(context, PimDomain.MAIL).chosen(trash));
        MailStager stager = new MailStager(pimdir, Clients.real());
        MailFixtures.received(pimdir, inbox, "1", true);
        MailFixtures.received(pimdir, trash, "2", true);
        MailFixtures.received(pimdir, trash, "3", true);

        stager.stageDelete(mail.message(inbox, "1"));
        assertEquals("a delete into the trash waits", List.of(), owing(jane));
        stager.stageDelete(mail.message(trash, "1"));
        assertEquals("deleted for good, it does not", List.of(inbox), owing(jane));

        stager.stageDelete(mail.message(trash, "2"));
        assertEquals(List.of(inbox, trash), owing(jane));
        assertEquals("by a pull too", List.of(inbox, trash), passes.owing(jane, SyncScope.mail(context)));
        pimdir.getWritableDatabase()
                .execSQL(
                        "UPDATE bindings SET refusal = 'NO', refused_key = '0123456789abcdef',"
                                + " refused_at = '2026-01-01T00:00:00.000Z' WHERE handle = '2'");
        assertEquals("refused", List.of(inbox), owing(jane));

        stager.stageMove(mail.message(trash, "3"), inbox);
        assertEquals("a restore", List.of(inbox, trash), owing(jane));
        assertTrue(MailUpload.owed(context, passes));
        assertTrue("tried again", MailUpload.run(context, passes));
    }

    /** Deleted items shows it: a sync takes the trash, ticked or not. */
    @Test
    public void theTrashSyncsUntickedButNotUnderAnotherChip() {
        connect("jmap://127.0.0.1:1");
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Junk", "junk"),
                        new Mailbox("Trash", "trash")));
        String trash = mail.trashCollectionOf(JANE);
        MergedFilter filter = MergedFilter.of(context, PimDomain.MAIL);
        for (SyncScope scope : List.of(filter, SyncScope.mail(context))) {
            assertFalse(scope.collection(JANE, trash));
            assertTrue(scope.mailbox(JANE, trash, "trash"));
            assertFalse(scope.mailbox(JANE, mail.collectionOf(JANE, "Junk"), "junk"));
        }
        assertFalse(
                MailList.narrowed(filter, "inbox", mail.roles()).mailbox(JANE, trash, "trash"));
        assertTrue(MailList.narrowed(filter, "trash", mail.roles()).mailbox(JANE, trash, "trash"));
    }

    @Test
    public void whatDidNotGoIsTriedAgain() throws Exception {
        connect("imap://127.0.0.1:1");
        assertFalse("nothing written", MailUpload.owed(context, passes));
        assertFalse("no server asked", MailUpload.run(context, passes));

        MailFixtures.draft(context, pimdir, JANE, "Lunch");
        assertFalse(
                "the drafts are not ticked to begin with",
                MergedFilter.of(context, PimDomain.MAIL).chosen(mail.draftsOf(JANE)));
        assertTrue("a draft all the same", MailUpload.owed(context, passes));
        assertTrue(MailUpload.run(context, passes));
        SyncPasses.MailPass pass = passes.mailPass(SyncScope.all(context), false);
        assertNotNull("on a metered network's pass too", pass.failure);
    }

    @Test
    public void aMessageWaitingIsTriedAgain() {
        connect("imap://127.0.0.1:1");
        MailFixtures.queue(mail, JANE, "m1@example.org", "Hello", DATE);
        assertTrue(MailUpload.run(context, passes));
        assertEquals("still waiting", 1, mail.outbox().outgoing().size());
    }

    /** No server is asked for a message that no upload hands over. */
    @Test
    public void aMessageParkedOrInAnOutboxUntickedIsNotOwed() {
        connect("imap://127.0.0.1:1");
        MailFixtures.queue(mail, JANE, "m1@example.org", "Hello", DATE);
        assertTrue(MailUpload.owed(context, passes));
        MergedFilter filter = MergedFilter.of(context, PimDomain.MAIL);
        filter.toggleCollection(mail.outbox().outboxOf(JANE));
        assertFalse("unticked", MailUpload.owed(context, passes));
        assertNull(passes.mailPass(filter, false).failure);
        filter.toggleCollection(mail.outbox().outboxOf(JANE));
        assertTrue(MailUpload.owed(context, passes));

        mail.outbox().parkOutgoing(mail.outbox().outgoing(JANE).get(0).id, "550 no");
        assertFalse("refused", MailUpload.owed(context, passes));
    }

    /** Nor for its copy in the sent mailbox, which waits for it. */
    @Test
    public void theCopyOfAMessageNotSentIsNotOwed() throws Exception {
        connect("imap://127.0.0.1:1");
        new MailSubmit(Clients.real().mail(), mail, new MailStager(pimdir, Clients.real()))
                .queue(
                        new ComposeDraft(
                                JANE,
                                "",
                                "bob@example.org",
                                "",
                                "",
                                "Hello",
                                "the body",
                                false,
                                DATE,
                                "<m1@example.org>",
                                "",
                                ""));
        assertTrue(MailUpload.owed(context, passes));
        MergedFilter filter = MergedFilter.of(context, PimDomain.MAIL);
        filter.toggleCollection(mail.outbox().outboxOf(JANE));
        assertFalse("unticked", MailUpload.owed(context, passes));
        assertNull(passes.mailPass(filter, false).failure);
        filter.toggleCollection(mail.outbox().outboxOf(JANE));
        assertTrue(MailUpload.owed(context, passes));

        long queued = mail.outbox().outgoing(JANE).get(0).id;
        mail.outbox().parkOutgoing(queued, "550 no");
        assertFalse("refused", MailUpload.owed(context, passes));
        assertNull(passes.mailPass(filter, false).failure);
        mail.outbox().acknowledge(queued);
        assertTrue("sent, its copy to file", MailUpload.owed(context, passes));
    }

    /** A sent copy the server refused for good is pushed by no upload. */
    @Test
    public void aSentCopyTheServerRefusedIsNotOwed() throws Exception {
        connect("imap://127.0.0.1:1");
        new MailSubmit(Clients.real().mail(), mail, new MailStager(pimdir, Clients.real()))
                .queue(
                        new ComposeDraft(
                                JANE,
                                "",
                                "bob@example.org",
                                "",
                                "",
                                "Hello",
                                "the body",
                                false,
                                DATE,
                                "<m1@example.org>",
                                "",
                                ""));
        mail.outbox().acknowledge(mail.outbox().outgoing(JANE).get(0).id);
        assertTrue(MailUpload.owed(context, passes));

        pimdir.getWritableDatabase()
                .execSQL(
                        "UPDATE bindings SET refusal = 'NO', refused_key = '0123456789abcdef',"
                                + " refused_at = '2026-01-01T00:00:00.000Z'"
                                + " WHERE handle = '\u0001m1@example.org'");
        assertFalse(MailUpload.owed(context, passes));
    }

    /** The first sync is the app's, an upload never begins it. */
    @Test
    public void anAccountOwingItsFirstSyncIsLeftAlone() throws Exception {
        connect("imap://127.0.0.1:1");
        MailFixtures.draft(context, pimdir, JANE, "Lunch");
        FirstSync.owe(context, JANE, PimDomain.MAIL);
        assertFalse(MailUpload.run(context, passes));
    }

    @Test
    public void aPullDuringAnUploadRunsAfterIt() throws Exception {
        UploadingHost host = Robolectric.buildActivity(UploadingHost.class).get();
        Counted io = new Counted();
        java.lang.reflect.Field field = Host.class.getField("io");
        field.setAccessible(true);
        field.set(host, io);
        SyncCoordinator sync = new SyncCoordinator(host, parts, host);

        assertTrue(pimdir.locks().takeSync());
        host.uploading = true;
        sync.syncMail(null);
        assertFalse(sync.isSyncing());
        assertEquals(0, io.tasks);

        pimdir.locks().releaseSync();
        host.uploading = false;
        sync.uploadEnded();
        assertTrue(sync.isSyncing());
        assertEquals(1, io.tasks);
        sync.uploadEnded();
        assertEquals("once", 1, io.tasks);
    }

    @Test
    public void aJmapDraftDiscardedBeforeUploadGoesOutByUploadAndSettles() throws Exception {
        FakeJmap fake = new FakeJmap();
        Clients fakeClients =
                new Clients(
                        new AccountClient(),
                        new ContactClient(),
                        new CalendarClient(),
                        fake,
                        new OfflineClient());
        SyncPasses.Parts fakeParts =
                new SyncPasses.Parts(
                        pimdir,
                        new CardStore(context, pimdir),
                        store,
                        mail,
                        new EventStore(context, pimdir),
                        fakeClients);
        SyncPasses fakePasses = new SyncPasses(context, fakeParts, SyncPasses.HEADLESS);

        AccountEntry jane = connect("jmap://api.example.org");
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Trash", "trash")));
        String drafts = mail.draftsOf(JANE);
        String trash = mail.trashCollectionOf(JANE);
        cover(drafts);
        cover(trash);

        MailFixtures.draft(context, pimdir, JANE, "Lunch");
        MailStore.StoredMessage draft = MailFixtures.merged(mail, 10).get(0);
        new MailStager(pimdir, fakeClients).stageDelete(draft);

        assertEquals(List.of(trash, drafts), fakePasses.owing(jane, SyncScope.all(context)));
        assertTrue(MailUpload.owed(context, fakePasses));

        fake.failRelocateOnce = true;
        assertTrue("cut after import asks for retry", MailUpload.run(context, fakePasses));
        assertEquals(
                List.of("draft Drafts Lunch", "relocate Drafts 8 Trash"),
                fake.calls);
        assertEquals(List.of(drafts), fakePasses.owing(jane, SyncScope.all(context)));

        assertFalse("retry finishes move without re-importing", MailUpload.run(context, fakePasses));
        assertEquals(
                List.of("draft Drafts Lunch", "relocate Drafts 8 Trash", "relocate Drafts 8 Trash"),
                fake.calls);
        assertEquals(List.of(), fakePasses.owing(jane, SyncScope.all(context)));
        assertFalse(MailUpload.owed(context, fakePasses));
        assertNotNull(mail.message(trash, draft.id));
        assertEquals(List.of(), mail.all(new MailStore.Query(List.of(drafts), null, null, null, List.of())));
    }

    @Test
    public void aRefusedJmapDiscardedDraftDoesNotKeepUploadTrying() throws Exception {
        FakeJmap fake = new FakeJmap();
        fake.refuseImport = true;
        Clients fakeClients =
                new Clients(
                        new AccountClient(),
                        new ContactClient(),
                        new CalendarClient(),
                        fake,
                        new OfflineClient());
        SyncPasses.Parts fakeParts =
                new SyncPasses.Parts(
                        pimdir,
                        new CardStore(context, pimdir),
                        store,
                        mail,
                        new EventStore(context, pimdir),
                        fakeClients);
        SyncPasses fakePasses = new SyncPasses(context, fakeParts, SyncPasses.HEADLESS);

        AccountEntry jane = connect("jmap://api.example.org");
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Trash", "trash")));
        String drafts = mail.draftsOf(JANE);
        String trash = mail.trashCollectionOf(JANE);
        cover(drafts);
        cover(trash);

        MailFixtures.draft(context, pimdir, JANE, "Lunch");
        MailStore.StoredMessage draft = MailFixtures.merged(mail, 10).get(0);
        new MailStager(pimdir, fakeClients).stageDelete(draft);

        assertFalse(MailUpload.run(context, fakePasses));
        assertEquals(List.of(), fakePasses.owing(jane, SyncScope.all(context)));
        assertFalse(MailUpload.owed(context, fakePasses));
    }

    @Test
    public void aGraphDiscardedDraftIsNotOwed() throws Exception {
        AccountEntry jane = connect("msgraph://" + JANE);
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Trash", "trash")));
        MailFixtures.draft(context, pimdir, JANE, "Lunch");
        MailStore.StoredMessage draft = MailFixtures.merged(mail, 10).get(0);
        new MailStager(pimdir, Clients.real()).stageDelete(draft);
        assertEquals(List.of(), owing(jane));
        assertFalse(MailUpload.owed(context, passes));
    }

    @Test
    public void aDeleteForGoodInOneAccountIsStillOwedWhenAnotherAccountMovesTheSameMessage()
            throws Exception {
        AccountEntry jane = connect("jmap://api.example.org");
        String amy = "amy@example.org";
        store.connect(
                amy,
                PimDomain.MAIL,
                "jmap://api.example.org",
                "smtp://127.0.0.1:1",
                AccountCredential.password(amy, "secret"));
        mail.replaceMailboxes(
                JANE,
                List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
        mail.replaceMailboxes(
                amy,
                List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
        String janeInbox = mail.collectionOf(JANE, "INBOX");
        String janeTrash = mail.collectionOf(JANE, "Trash");
        String amyInbox = mail.collectionOf(amy, "INBOX");
        String amyTrash = mail.collectionOf(amy, "Trash");
        cover(janeInbox);
        cover(janeTrash);
        cover(amyInbox);
        cover(amyTrash);

        MailFixtures.received(pimdir, janeInbox, "same-msg", false);
        MailFixtures.received(pimdir, amyInbox, "same-msg", false);

        MailStager stager = new MailStager(pimdir, Clients.real());
        stager.stageDelete(mail.message(amyInbox, "same-msg"));
        stager.stageDelete(mail.message(janeInbox, "same-msg"));
        assertEquals(
                MailStager.Deletion.ERASED,
                stager.stageDelete(mail.message(janeTrash, "same-msg")));

        assertEquals(List.of(janeInbox), owing(jane));
        assertTrue(MailUpload.owed(context, passes));
    }

    private void cover(String collection) throws JSONException {
        JSONObject scope = new JSONObject().put("since", "2026-01-01T00:00:00Z");
        JSONArray writes =
                new JSONArray()
                        .put(
                                new JSONObject()
                                        .put("op", "setCheckpoint")
                                        .put("collection", collection)
                                        .put("checkpoint", "cp-0"))
                        .put(
                                new JSONObject()
                                        .put("op", "openRound")
                                        .put("collection", collection)
                                        .put("scope", scope))
                        .put(
                                new JSONObject()
                                        .put("op", "closeRound")
                                        .put("collection", collection)
                                        .put("coverage", scope));
        assertEquals(
                "{}",
                new MailStager(pimdir, Clients.real())
                        .serve(new JSONObject().put("op", "write").put("writes", writes).toString()));
    }

    private static final class FakeJmap extends MailClient {
        final List<String> calls = new ArrayList<>();
        final Map<String, JSONObject> inDrafts = new HashMap<>();
        final Map<String, JSONObject> inTrash = new HashMap<>();
        boolean failRelocateOnce;
        boolean refuseImport;
        int checkpoint;

        @Override
        public MailSession open(Account account) {
            return MailWire.session(account);
        }

        @Override
        public void fileDraft(MailSession session, String mailbox, byte[] source) {
            if (refuseImport) {
                throw new PimalayaException("The server refused the message: forbidden", null, true);
            }
            String text = new String(source, StandardCharsets.UTF_8);
            String subject = text.replaceAll("(?s).*Subject: (.*?)\r.*", "$1");
            String messageId = text.replaceAll("(?s).*Message-ID: <(.*?)>\r.*", "$1");
            calls.add("draft " + mailbox + " " + subject);
            try {
                org.pimalaya.client.Derived derived =
                        PimdirSql.derive(PimdirSummary.MAIL, source);
                JSONObject item =
                        new JSONObject()
                                .put("handle", "8")
                                .put("linkId", messageId)
                                .put(
                                        "flags",
                                        new JSONArray()
                                                .put(Flags.Marker.SEEN.wire())
                                                .put(Flags.Marker.DRAFT.wire()))
                                .put("summary", derived.summary())
                                .put("sortKey", derived.sortKey());
                inDrafts.put("8", item);
            } catch (JSONException failure) {
                throw new AssertionError(failure);
            }
        }

        @Override
        public String relocate(MailSession session, MessageRef message, String target) {
            calls.add("relocate " + message.mailbox() + " " + message.id() + " " + target);
            if (failRelocateOnce) {
                failRelocateOnce = false;
                throw new PimalayaException("No route to host");
            }
            JSONObject moved = inDrafts.remove(message.id());
            if (moved != null && "Trash".equals(target)) {
                inTrash.put(message.id(), moved);
            }
            return null;
        }

        @Override
        public MailPage enumerateMailbox(MailSession session, String mailbox, MailRequest request) {
            Map<String, JSONObject> held =
                    "Drafts".equals(mailbox)
                            ? inDrafts
                            : "Trash".equals(mailbox) ? inTrash : Map.of();
            JSONArray items = new JSONArray();
            for (JSONObject item : held.values()) {
                items.put(item);
            }
            try {
                return MailWire.page(
                        new JSONObject()
                                .put("items", items)
                                .put("vanished", new JSONArray())
                                .put("complete", false)
                                .put("last", true)
                                .put("checkpoint", "cp-" + (++checkpoint)));
            } catch (JSONException failure) {
                throw new AssertionError(failure);
            }
        }
    }

    /** The coordinator's host, an upload running while told so. */
    public static class UploadingHost extends WrongGrantTest.FlowHost {
        boolean uploading;

        @Override
        public boolean uploading() {
            return uploading;
        }
    }

    /** An executor counting its tasks, so nothing reaches the network. */
    private static final class Counted extends AbstractExecutorService {
        int tasks;

        @Override
        public void execute(Runnable task) {
            tasks++;
        }

        @Override
        public void shutdown() {}

        @Override
        public List<Runnable> shutdownNow() {
            return new ArrayList<>();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }
}
