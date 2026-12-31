package org.pimalaya.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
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
import org.pimalaya.client.Clients;
import org.pimalaya.client.Mailbox;
import org.pimalaya.contact.CardStore;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailList;
import org.pimalaya.mail.MailStager;
import org.pimalaya.mail.MailStore;
import org.pimalaya.pimdir.PimdirDb;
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
