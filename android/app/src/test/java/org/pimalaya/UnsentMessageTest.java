package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.mail.KeptMessage;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MarkdownField;
import org.pimalaya.mail.SenderName;
import org.pimalaya.client.Mailbox;
import org.pimalaya.sync.MailUpload;
import org.pimalaya.ui.ChipField;
import org.pimalaya.ui.Dates;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.shadows.ShadowToast;

import java.io.File;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A message being written outlives the app, and is saved, sent or discarded. */
@RunWith(RobolectricTestRunner.class)
public class UnsentMessageTest {
    private static final String JANE = "jane@example.org";

    /** For {@link #assertBar}: saved within the last minute. */
    private static final String SAVED = "saved just now";

    private Context context;
    private File file;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        file = new File(context.getFilesDir(), "unsent-message.json");
        new SecureStore(context)
                .connect(
                        JANE,
                        PimDomain.MAIL,
                        "imaps://imap.example.org:993",
                        "smtps://smtp.example.org:465",
                        AccountCredential.password(JANE, "secret"));
        mailboxes(
                new Mailbox("INBOX", "inbox"),
                new Mailbox("Drafts", "drafts"),
                new Mailbox("Sent", "sent"),
                new Mailbox("Trash", "trash"));
    }

    private void mailboxes(Mailbox... mailboxes) {
        store().replaceMailboxes(JANE, List.of(mailboxes));
    }

    private MailStore store() {
        return new MailStore(context, App.of(context).pimdir());
    }

    /** What a mailbox lists. */
    private List<MailStore.StoredMessage> listed(String mailbox) {
        String collection = store().collectionOf(JANE, mailbox);
        List<MailStore.StoredMessage> messages = new ArrayList<>();
        for (MailStore.StoredMessage message : MailFixtures.merged(store(), 50)) {
            if (message.collection.equals(collection)) {
                messages.add(message);
            }
        }
        return messages;
    }

    /** Lets what runs beside the main thread end, and its outcome show. */
    private static void settled(MainActivity host) {
        for (int round = 0; round < 2; round++) {
            saved();
            try {
                host.interactive.submit(() -> {}).get(20, TimeUnit.SECONDS);
                host.io.submit(() -> {}).get(20, TimeUnit.SECONDS);
            } catch (Exception error) {
                throw new AssertionError(error);
            }
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    /** Lets the drafts being saved be so. */
    private static void saved() {
        try {
            saves().submit(() -> {}).get(20, TimeUnit.SECONDS);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    /** The thread drafts are saved and messages sent on. */
    static java.util.concurrent.ExecutorService saves() throws Exception {
        java.lang.reflect.Field saves =
                org.pimalaya.mail.MessageCompose.class.getDeclaredField("SAVES");
        saves.setAccessible(true);
        return (java.util.concurrent.ExecutorService) saves.get(null);
    }

    private static void openDraft(MainActivity host, MailStore.StoredMessage draft) {
        host.compose.openDraft(draft);
        settled(host);
    }

    private static void subject(MainActivity host, String subject) {
        ((EditText) host.findViewById(R.id.compose_subject)).setText(subject);
    }

    private static ActivityController<MainActivity> start() {
        ActivityController<MainActivity> controller =
                Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN));
        controller.setup();
        return controller;
    }

    /** Starts the app as after a crash, which stops nothing in order. */
    private ActivityController<MainActivity> startAgain() {
        App.of(context).state.writers.clear();
        ShadowDialog.reset();
        ActivityController<MainActivity> again = start();
        passing();
        return again;
    }

    private static void type(MainActivity host) {
        host.compose.open();
        ((ChipField) host.findViewById(R.id.compose_to)).set("ann@example.org, bob@example.org");
        ((ChipField) host.findViewById(R.id.compose_cc)).set("carl@example.org");
        ((ChipField) host.findViewById(R.id.compose_bcc)).set("dora@example.org");
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        body(host).open("Come at **noon**", true);
    }

    private static MarkdownField body(MainActivity host) {
        return host.findViewById(R.id.compose_body);
    }

    private static String chips(MainActivity host, int id) {
        return ((ChipField) host.findViewById(id)).value();
    }

    private static void assertTyped(MainActivity host) {
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals("ann@example.org, bob@example.org", chips(host, R.id.compose_to));
        assertEquals("carl@example.org", chips(host, R.id.compose_cc));
        assertEquals("dora@example.org", chips(host, R.id.compose_bcc));
        assertEquals(
                "Lunch",
                ((EditText) host.findViewById(R.id.compose_subject)).getText().toString());
        assertEquals("Come at **noon**", body(host).markdown());
        assertTrue(body(host).isRich());
    }

    /** Lets the seconds between two keeps pass, then the disk catch up. */
    private void passing() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
        saved();
        KeptMessage.forget(context, "nobody@example.org");
    }

    private static void press(int button) {
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("a dialog asks", dialog);
        dialog.getButton(button).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void aCrashWhileTypingLosesNothing() {
        type(start().get());
        assertFalse(file.exists());
        passing();
        assertTrue("kept without leaving the composer", file.exists());

        MainActivity again = startAgain().get();
        assertNull("nothing asked", ShadowDialog.getLatestDialog());
        assertEquals(Panels.MAIL, again.screen);
        assertFalse("in one place", file.exists());
        assertEquals(1, listed("Drafts").size());
        openDraft(again, listed("Drafts").get(0));
        assertTyped(again);
    }

    @Test
    public void leavingTheAppKeepsAtOnce() {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.pause();
        assertTrue(file.exists());
    }

    @Test
    public void aRotationOpensTheMessageAgain() {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.recreate();
        assertTyped(controller.get());
        assertNull("nothing asked", ShadowDialog.getLatestDialog());
    }

    /** Nothing typed, nothing kept: the composer stays open all the same. */
    @Test
    public void aRotationLeavesAnUntouchedComposerOpen() {
        ActivityController<MainActivity> controller = start();
        controller.get().compose.open();
        for (int turn = 0; turn < 2; turn++) {
            controller.recreate();
            assertEquals(Panels.COMPOSE, controller.get().screen);
        }
        assertFalse(file.exists());

        ShadowDialog.reset();
        controller.get().compose.close();
        assertNull("nothing to lose, nothing asked", ShadowDialog.getLatestDialog());
        assertEquals(Panels.MAIL, controller.get().screen);
    }

    @Test
    public void aMessageNobodyTypedInIsNotKept() {
        MainActivity host = start().get();
        host.compose.open();
        passing();
        assertFalse(file.exists());

        EditText subject = host.findViewById(R.id.compose_subject);
        subject.setText("Lunch");
        passing();
        assertTrue(file.exists());

        subject.setText("");
        passing();
        assertFalse("erased, there is nothing to lose", file.exists());
    }

    @Test
    public void sendingForgetsTheMessage() throws Exception {
        MainActivity host = start().get();
        type(host);
        passing();
        host.compose.send();
        host.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
        passing();
        assertEquals(
                1, new MailStore(context, App.of(context).pimdir()).outbox().outgoing(JANE).size());
        assertFalse(file.exists());
    }

    @Test
    public void aDamagedFileStopsNothing() throws Exception {
        Files.write(file.toPath(), "{\"from\":".getBytes());
        MainActivity host = start().get();
        assertNull(ShadowDialog.getLatestDialog());
        type(host);
        passing();
        assertTrue(new String(Files.readAllBytes(file.toPath())).contains("Lunch"));
    }

    @Test
    public void removingTheAccountForgetsItsMessage() {
        type(start().get());
        passing();
        KeptMessage.forget(context, "bob@example.org");
        passing();
        assertTrue("another account's removal keeps it", file.exists());
        KeptMessage.forget(context, JANE);
        passing();
        assertFalse(file.exists());
    }

    /** With no Drafts mailbox to move it to, the message is opened instead. */
    @Test
    public void aCrashWithNoDraftsMailboxOpensTheMessage() {
        mailboxes(new Mailbox("INBOX", "inbox"));
        type(start().get());
        passing();
        MainActivity again = startAgain().get();
        assertTyped(again);
        assertTrue(file.exists());
    }

    @Test
    public void leavingSavesToTheDraftsOnYes() {
        MainActivity host = start().get();
        type(host);
        host.compose.close();
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        passing();

        assertEquals(Panels.MAIL, host.screen);
        assertEquals("Lunch", listed("Drafts").get(0).subject);
        assertFalse(file.exists());
        openDraft(host, listed("Drafts").get(0));
        assertTyped(host);
        ShadowDialog.reset();
        host.compose.close();
        assertNull("nothing changed, nothing asked", ShadowDialog.getLatestDialog());
        assertEquals(1, listed("Drafts").size());
    }

    @Test
    public void leavingSavesNothingOnNo() {
        MainActivity host = start().get();
        type(host);
        passing();
        host.compose.close();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        passing();
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(List.of(), listed("Drafts"));
        assertFalse(file.exists());
    }

    @Test
    public void cancelGoesOnWriting() {
        MainActivity host = start().get();
        type(host);
        host.compose.close();
        press(DialogInterface.BUTTON_NEGATIVE);
        settled(host);
        assertTyped(host);
        assertEquals(List.of(), listed("Drafts"));
        passing();
        assertTrue("still kept for a crash", file.exists());
    }

    @Test
    public void aNewMessageIsBlankWhateverTheDrafts() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        host.compose.close();
        ShadowDialog.reset();

        host.compose.open();
        assertNull(ShadowDialog.getLatestDialog());
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals("", body(host).markdown());
        assertEquals("", chips(host, R.id.compose_to));
    }

    @Test
    public void savingStaysOnTheMessageAndKeepsOneDraft() {
        MainActivity host = start().get();
        type(host);
        host.findViewById(R.id.bar_draft).performClick();
        settled(host);
        assertTyped(host);
        assertEquals(1, listed("Drafts").size());
        passing();
        assertFalse("saved, there is nothing to lose", file.exists());

        subject(host, "Dinner");
        host.findViewById(R.id.bar_draft).performClick();
        settled(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals("Dinner", listed("Drafts").get(0).subject);

        subject(host, "Breakfast");
        host.compose.close();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals("No keeps it as last saved", "Dinner", listed("Drafts").get(0).subject);
    }

    @Test
    public void savingABlankMessageSavesNothing() {
        MainActivity host = start().get();
        host.compose.open();
        host.compose.saveDraft();
        settled(host);
        assertEquals(List.of(), listed("Drafts"));
    }

    @Test
    public void sendingADraftLeavesNoDraft() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        host.compose.send();
        settled(host);
        assertEquals(List.of(), listed("Drafts"));
        assertEquals(1, store().outbox().outgoing(JANE).size());
    }

    /** Picks Delete draft in the composer's menu, its last entry over a saved one. */
    private static void discard(MainActivity host) {
        pick(host, R.string.compose_draft_delete);
    }

    private static void pick(MainActivity host, int title) {
        host.findViewById(R.id.bar_more).performClick();
        android.view.Menu menu =
                org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu().getMenu();
        assertEquals(2, menu.size());
        assertEquals(host.getString(R.string.compose_send_wait), menu.getItem(0).getTitle());
        assertEquals(host.getString(title), menu.getItem(1).getTitle());
        // The entries have no id to be told apart by.
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(menu.getItem(1), "invoke");
    }

    /** The dialog asks {@code question}, its button saying {@code answer}. */
    private static void assertAsks(MainActivity host, String question, int answer) {
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("a dialog asks", dialog);
        assertEquals(question, shadowOf(dialog).getMessage().toString());
        assertEquals(
                host.getString(answer),
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).getText().toString());
    }

    /** What was never saved is discarded, a draft is deleted. */
    @Test
    public void theMenuSaysDiscardThenDeleteDraftOnceSaved() {
        MainActivity host = start().get();
        type(host);
        pick(host, R.string.compose_discard);
        assertAsks(host, "Discard this message?", R.string.compose_discard);
        press(DialogInterface.BUTTON_NEGATIVE);

        host.compose.saveDraft();
        settled(host);
        pick(host, R.string.compose_draft_delete);
        assertAsks(host, "Delete this draft?", R.string.message_delete);
        press(DialogInterface.BUTTON_NEGATIVE);
        assertEquals(1, listed("Drafts").size());
    }

    /** Deleted from the list, a draft goes out at once, as from the composer. */
    @Test
    public void aDraftDeletedFromTheListIsUploaded() throws Exception {
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Lunch");
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Dinner");
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Supper");
        MainActivity host = start().get();
        upload();

        delete(host, listed("Drafts").subList(0, 1));
        assertAsks(host, "Delete this draft?", R.string.message_delete);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(2, listed("Drafts").size());
        assertEquals(1, listed("Trash").size());
        assertNotNull("deleted", upload());

        delete(host, listed("Drafts"));
        assertAsks(host, "Delete these 2 drafts?", R.string.message_delete);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(3, listed("Trash").size());
        assertNotNull("both deleted", upload());
    }

    /** Any other message deleted waits for the next sync, and is no draft. */
    @Test
    public void aMessageDeletedFromTheListWaitsForTheSync() throws Exception {
        received();
        MainActivity host = start().get();
        upload();
        delete(host, listed("INBOX"));
        assertAsks(host, "Delete this message?", R.string.message_delete);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(List.of(), listed("INBOX"));
        assertNull(upload());
    }

    /** Draft and message together are asked about as messages, the draft named. */
    @Test
    public void aDraftAmongMessagesIsAskedAboutAsAMessage() throws Exception {
        received();
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Lunch");
        MainActivity host = start().get();
        upload();
        List<MailStore.StoredMessage> both = new ArrayList<>(listed("INBOX"));
        both.addAll(listed("Drafts"));
        delete(host, both);
        assertAsks(
                host,
                "Delete these 2 messages?\n\n1 of them is a draft.",
                R.string.message_delete);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertNotNull("the draft", upload());
    }

    private void received() throws Exception {
        MailFixtures.received(
                App.of(context).pimdir(), store().collectionOf(JANE, "INBOX"), "one", false);
    }

    private static void delete(MainActivity host, List<MailStore.StoredMessage> messages) {
        host.messageView.confirmDelete(messages, () -> {});
        settled(host);
    }

    @Test
    public void discardingADraftDeletesIt() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        discard(host);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(List.of(), listed("Drafts"));
    }

    /** The upload asked of Android, null for none, taken. */
    private JobInfo upload() {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        JobInfo upload = jobs.getPendingJob(MailUpload.JOB);
        jobs.cancel(MailUpload.JOB);
        return upload;
    }

    @Test
    public void aDraftIsUploadedOnceTheComposerIsLeft() {
        MainActivity host = start().get();
        upload();
        type(host);
        host.compose.saveDraft();
        settled(host);
        assertNull("still writing", upload());

        host.compose.close();
        JobInfo upload = upload();
        assertNotNull("left", upload);
        assertEquals("on mobile data too", JobInfo.NETWORK_TYPE_ANY, upload.getNetworkType());
        assertTrue("a reboot included", upload.isPersisted());

        openDraft(host, listed("Drafts").get(0));
        host.compose.close();
        assertNull("nothing changed", upload());

        openDraft(host, listed("Drafts").get(0));
        subject(host, "Dinner");
        host.compose.close();
        press(DialogInterface.BUTTON_NEUTRAL);
        assertNull("not saved", upload());
    }

    @Test
    public void aDraftIsUploadedOnceTheAppIsLeft() {
        ActivityController<MainActivity> controller = start();
        upload();
        type(controller.get());
        controller.get().compose.saveDraft();
        settled(controller.get());
        controller.pause();
        assertNotNull(upload());
    }

    @Test
    public void aMessageSentOrADraftDeletedIsUploaded() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        host.compose.send();
        upload();
        settled(host);
        assertNotNull("sent", upload());

        type(host);
        host.compose.saveDraft();
        settled(host);
        discard(host);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertNotNull("deleted", upload());
    }

    /** A stop by force drops what Android was asked. */
    @Test
    public void startingTheAppAsksAgain() {
        start();
        assertNotNull(upload());
    }

    /** Killed while changing a draft: the change replaces it, once. */
    @Test
    public void aCrashOverADraftLeavesOneWithTheChange() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        subject(host, "Dinner");
        passing();
        startAgain();
        assertEquals(1, listed("Drafts").size());
        assertEquals("Dinner", listed("Drafts").get(0).subject);
    }

    /** A second screen over a live composer leaves its unsent message alone. */
    @Test
    public void aSecondScreenLeavesTheMessageBeingWrittenAlone() {
        ActivityController<MainActivity> first = start();
        type(first.get());
        first.pause();

        ActivityController<MainActivity> second = start();
        passing();
        settled(second.get());
        assertEquals(List.of(), listed("Drafts"));
        assertTrue(file.exists());
        second.pause().stop().destroy();

        first.resume();
        assertTrue(first.get().compose.isWriting());
        first.get().compose.send();
        settled(first.get());
        passing();
        assertEquals(List.of(), listed("Drafts"));
        assertEquals(1, store().outbox().outgoing(JANE).size());
        assertFalse(file.exists());
        assertTrue(App.of(context).state.writers.isEmpty());
    }

    /** A second screen destroying removes only its own listeners. */
    @Test
    public void aSecondScreenClosingKeepsTheFirstScreensCallbacks() {
        AppState state = App.of(context).state;
        ActivityController<MainActivity> first = start();
        ActivityController<MainActivity> second = start();
        assertEquals(2, state.onBackgroundEnd.size());
        assertEquals(2, state.onUploadEnd.size());
        assertEquals(2, App.of(context).pimdir().index().onFolded.size());

        second.pause().stop().destroy();
        assertEquals(1, state.onBackgroundEnd.size());
        assertEquals(1, state.onUploadEnd.size());
        assertEquals(1, App.of(context).pimdir().index().onFolded.size());

        first.pause().stop().destroy();
        assertTrue(state.onBackgroundEnd.isEmpty());
        assertTrue(state.onUploadEnd.isEmpty());
        assertTrue(App.of(context).pimdir().index().onFolded.isEmpty());
    }

    /** A screen destroyed while writing still has its message recovered next start. */
    @Test
    public void aSwipedScreenRecoversItsMessageOnTheNextStart() {
        ActivityController<MainActivity> first = start();
        type(first.get());
        first.pause().stop().destroy();
        assertTrue(file.exists());

        MainActivity next = start().get();
        passing();
        settled(next);
        assertFalse(file.exists());
        assertEquals(1, listed("Drafts").size());
        assertEquals("Lunch", listed("Drafts").get(0).subject);
    }

    /** Discarding holds Save, Send and Close while the delete waits on io. */
    @Test
    public void discardingADraftHoldsSaveSendAndCloseUntilTheDeleteEnds() throws Exception {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        host.io.execute(
                () -> {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        try {
            discard(host);
            press(DialogInterface.BUTTON_POSITIVE);

            assertFalse("Save disabled while deleting", host.findViewById(R.id.bar_draft).isEnabled());
            assertFalse("Send disabled while deleting", host.findViewById(R.id.bar_send).isEnabled());
            assertFalse(
                    "Discard disabled while deleting",
                    host.findViewById(R.id.bar_more).isEnabled());

            subject(host, "Dinner");
            host.compose.saveDraft();
            host.compose.send();
            host.compose.close();
            host.interactive.submit(() -> {}).get(5, TimeUnit.SECONDS);
            shadowOf(Looper.getMainLooper()).idle();

            assertEquals("still on composer while deleting", Panels.COMPOSE, host.screen);
            assertTrue("still writing while deleting", host.compose.isWriting());
        } finally {
            release.countDown();
        }
        settled(host);

        assertEquals("left composer once delete ended", Panels.MAIL, host.screen);
        assertEquals("draft gone from Drafts", List.of(), listed("Drafts"));
        assertEquals("draft moved to Trash once", 1, listed("Trash").size());
        assertEquals("Lunch", listed("Trash").get(0).subject);
        assertEquals("nothing queued", 0, store().outbox().outgoing(JANE).size());
    }

    /** A failing delete reports the error and leaves the composer answering. */
    @Test
    public void aFailingDraftDeleteShowsTheErrorAndLeavesTheComposerUsable() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);

        String trash = store().collectionOf(JANE, "Trash");
        App.of(context)
                .pimdir()
                .getWritableDatabase()
                .execSQL("DELETE FROM collections WHERE id = ?", new Object[] {trash});

        ShadowDialog.reset();
        discard(host);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);

        AlertDialog error = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("error dialog shown", error);
        assertTrue("error dialog showing", error.isShowing());
        error.dismiss();

        assertEquals("still on composer", Panels.COMPOSE, host.screen);
        assertTrue("still writing", host.compose.isWriting());
        assertTrue("Send re-enabled", host.findViewById(R.id.bar_send).isEnabled());

        subject(host, "After failure");
        assertBar(host, R.string.message_draft, "Not saved", true);
        host.compose.saveDraft();
        settled(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals("After failure", listed("Drafts").get(0).subject);
    }

    /** Refusing a delete for lack of a trash leaves the composer answering. */
    @Test
    public void aDraftDeleteWithNoTrashShowsTheNoticeAndLeavesTheComposerUsable() {
        new SecureStore(context)
                .connect(
                        JANE,
                        PimDomain.MAIL,
                        "jmap://127.0.0.1:1",
                        "smtps://smtp.example.org:465",
                        AccountCredential.password(JANE, "secret"));
        mailboxes(
                new Mailbox("INBOX", "inbox"),
                new Mailbox("Drafts", "drafts"),
                new Mailbox("Sent", "sent"));

        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);

        discard(host);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);

        assertEquals(
                host.getString(R.string.message_delete_no_trash),
                ShadowToast.getTextOfLatestToast());
        assertEquals("still on composer", Panels.COMPOSE, host.screen);
        assertTrue("still writing", host.compose.isWriting());
        assertTrue("Send re-enabled", host.findViewById(R.id.bar_send).isEnabled());

        subject(host, "Saved without trash");
        assertBar(host, R.string.message_draft, "Not saved", true);
        host.compose.saveDraft();
        settled(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals("Saved without trash", listed("Drafts").get(0).subject);
    }

    /** Sending with an unparsed recipient refuses before queuing and stays open. */
    @Test
    public void sendingToAnUnparsedRecipientRefusesBeforeQueuingAndLeavesComposerOpen() {
        MainActivity host = start().get();
        type(host);
        ((ChipField) host.findViewById(R.id.compose_to))
                .set("ann@example.com, jösé@example.com");

        ShadowDialog.reset();
        host.compose.send();
        settled(host);

        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("error dialog shown", dialog);
        assertTrue("error dialog showing", dialog.isShowing());
        CharSequence message =
                ((android.widget.TextView) dialog.findViewById(android.R.id.message)).getText();
        assertTrue("error names recipient: " + message, message.toString().contains("jösé@example.com"));
        dialog.dismiss();

        assertEquals("nothing queued", 0, store().outbox().outgoing(JANE).size());
        assertEquals("no sent copy staged", List.of(), listed("Sent"));
        assertEquals("still on composer", Panels.COMPOSE, host.screen);
        assertTrue("still writing", host.compose.isWriting());

        host.compose.saveDraft();
        settled(host);
        assertEquals("draft still saves", 1, listed("Drafts").size());
    }

    private static void awaitBlockedOnStore() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                String name = thread.getName();
                if (("pimalaya-draft-save".equals(name) || "pimalaya-interactive".equals(name))
                        && thread.getState() == Thread.State.BLOCKED) {
                    return;
                }
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("save thread did not block on store lock");
    }

    /** Rotating mid-save hands the new draft id to the new screen without losing edits. */
    @Test
    public void aRotationMidSaveKeepsOneDraftWithTheLastText() throws Exception {
        ActivityController<MainActivity> controller = start();
        type(controller.get());

        Object storeLock = App.of(context).pimdir().locks().store;
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder =
                new Thread(
                        () -> {
                            synchronized (storeLock) {
                                holding.countDown();
                                try {
                                    release.await(10, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                            }
                        },
                        "hold-store-save");
        holder.start();
        assertTrue(holding.await(5, TimeUnit.SECONDS));

        MainActivity again;
        try {
            controller.get().compose.saveDraft();
            awaitBlockedOnStore();

            controller.recreate();
            again = controller.get();
            assertEquals(Panels.COMPOSE, again.screen);
            assertTrue(again.compose.isWriting());
            subject(again, "Dinner");
        } finally {
            release.countDown();
        }
        holder.join(5000);
        settled(again);

        assertEquals(
                "edit typed during save kept",
                "Dinner",
                ((EditText) again.findViewById(R.id.compose_subject)).getText().toString());
        assertTrue("Save re-enabled", again.findViewById(R.id.bar_draft).isEnabled());

        again.compose.saveDraft();
        settled(again);

        assertEquals("exactly one draft", 1, listed("Drafts").size());
        assertEquals("Dinner", listed("Drafts").get(0).subject);
    }

    /** What is typed during an autosave outlives the phone turned before it ends. */
    @Test
    public void whatIsTypedDuringAnAutosaveOutlivesARotation() throws Exception {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        passing();
        synchronized (App.of(context).pimdir().locks().store) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            awaitBlockedOnStore();
            subject(controller.get(), "Dinner");
            controller.recreate();
        }
        MainActivity again = controller.get();
        settled(again);
        assertEquals(
                "Dinner",
                ((EditText) again.findViewById(R.id.compose_subject)).getText().toString());
        assertEquals("Lunch", listed("Drafts").get(0).subject);
        pausing(again);
        assertEquals(1, listed("Drafts").size());
        assertEquals("Dinner", listed("Drafts").get(0).subject);
    }

    /** The same, the app stopped right after the autosave. */
    @Test
    public void whatIsTypedDuringAnAutosaveOutlivesACrash() throws Exception {
        MainActivity host = start().get();
        type(host);
        passing();
        synchronized (App.of(context).pimdir().locks().store) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            awaitBlockedOnStore();
            subject(host, "Dinner");
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
        }
        saved();
        KeptMessage.forget(context, "nobody@example.org");
        startAgain();
        assertEquals(1, listed("Drafts").size());
        assertEquals("Dinner", listed("Drafts").get(0).subject);
    }

    /** A failing save across a rotation reports the error and keeps the old draft id. */
    @Test
    public void aFailingSaveMidRotationLeavesTheMessageOpenWithItsOldDraftId() throws Exception {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.get().compose.saveDraft();
        settled(controller.get());
        assertEquals(1, listed("Drafts").size());
        String oldId = listed("Drafts").get(0).id;

        subject(controller.get(), "Dinner");

        Object storeLock = App.of(context).pimdir().locks().store;
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder =
                new Thread(
                        () -> {
                            synchronized (storeLock) {
                                holding.countDown();
                                try {
                                    release.await(10, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                                App.of(context)
                                        .pimdir()
                                        .getWritableDatabase()
                                        .execSQL(
                                                "CREATE TRIGGER fail_draft_insert"
                                                        + " BEFORE INSERT ON items"
                                                        + " BEGIN SELECT RAISE(ABORT, 'disk full'); END");
                            }
                        },
                        "hold-store-fail");
        holder.start();
        assertTrue(holding.await(5, TimeUnit.SECONDS));

        MainActivity again;
        try {
            controller.get().compose.saveDraft();
            awaitBlockedOnStore();

            ShadowDialog.reset();
            controller.recreate();
            again = controller.get();
            assertEquals(Panels.COMPOSE, again.screen);
            assertTrue(again.compose.isWriting());
        } finally {
            release.countDown();
        }
        holder.join(5000);
        settled(again);
        App.of(context)
                .pimdir()
                .getWritableDatabase()
                .execSQL("DROP TRIGGER IF EXISTS fail_draft_insert");

        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("failure reported on new screen", dialog);
        assertTrue(dialog.isShowing());
        dialog.dismiss();

        assertEquals(Panels.COMPOSE, again.screen);
        assertTrue(again.compose.isWriting());
        assertTrue("Save re-enabled", again.findViewById(R.id.bar_draft).isEnabled());
        assertEquals(1, listed("Drafts").size());
        assertEquals("old draft intact", oldId, listed("Drafts").get(0).id);

        subject(again, "Supper");
        again.compose.saveDraft();
        settled(again);

        assertEquals("old draft replaced, still one", 1, listed("Drafts").size());
        assertEquals("Supper", listed("Drafts").get(0).subject);
    }

    /** After a rotation mid-save, the saved version is the untouched baseline. */
    @Test
    public void aRotationMidSaveUsesTheSavedTextAsItsBaseline() throws Exception {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.get().compose.saveDraft();
        settled(controller.get());

        subject(controller.get(), "Dinner");

        Object storeLock = App.of(context).pimdir().locks().store;
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder =
                new Thread(
                        () -> {
                            synchronized (storeLock) {
                                holding.countDown();
                                try {
                                    release.await(10, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                            }
                        },
                        "hold-store-baseline");
        holder.start();
        assertTrue(holding.await(5, TimeUnit.SECONDS));

        MainActivity again;
        try {
            controller.get().compose.saveDraft();
            awaitBlockedOnStore();

            controller.recreate();
            again = controller.get();
            subject(again, "Supper");
        } finally {
            release.countDown();
        }
        holder.join(5000);
        settled(again);

        ShadowDialog.reset();
        subject(again, "Lunch");
        again.compose.close();
        assertNotNull("reverting to pre-save text asks before leaving", ShadowDialog.getLatestDialog());
        press(DialogInterface.BUTTON_NEGATIVE);
        assertEquals(Panels.COMPOSE, again.screen);

        ShadowDialog.reset();
        subject(again, "Dinner");
        again.compose.close();
        assertNull("matching the saved draft leaves without asking", ShadowDialog.getLatestDialog());
        assertEquals(Panels.MAIL, again.screen);
    }

    /** What the composer's bar says once a change had the time to show. */
    private static void assertBar(MainActivity host, int title, String state, boolean savable) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
        View bar = host.findViewById(R.id.compose_bar);
        TextView line = bar.findViewById(R.id.page_state);
        assertEquals(
                host.getString(title),
                ((TextView) bar.findViewById(R.id.page_title)).getText().toString());
        if (state.equals(SAVED)) {
            long now = System.currentTimeMillis();
            List<String> justNow = new ArrayList<>();
            for (long moment : new long[] {now, now - 60_000}) {
                justNow.add(host.getString(R.string.compose_state_saved, Dates.brief(host, moment)));
            }
            assertTrue(line.getText().toString(), justNow.contains(line.getText().toString()));
        } else {
            assertEquals(state, line.getText().toString());
        }
        assertEquals(state.isEmpty() ? View.GONE : View.VISIBLE, line.getVisibility());
        assertEquals("Save", savable, host.findViewById(R.id.bar_draft).isEnabled());
    }

    @Test
    public void sendEndsTheBarAfterSaveAndTheMenu() {
        ViewGroup bar = start().get().findViewById(R.id.compose_bar);
        int count = bar.getChildCount();
        assertEquals(R.id.bar_draft, bar.getChildAt(count - 3).getId());
        assertEquals(R.id.bar_more, bar.getChildAt(count - 2).getId());
        assertEquals(R.id.bar_send, bar.getChildAt(count - 1).getId());
    }

    @Test
    public void theBarSaysWhetherANewMessageIsSaved() {
        MainActivity host = start().get();
        host.compose.open();
        assertBar(host, R.string.compose_new, "", false);

        subject(host, "Lunch");
        assertBar(host, R.string.compose_new, "Not saved", true);
        subject(host, "");
        assertBar(host, R.string.compose_new, "", false);

        subject(host, "Lunch");
        host.compose.saveDraft();
        settled(host);
        assertBar(host, R.string.message_draft, SAVED, false);

        host.compose.close();
        host.compose.open();
        assertBar(host, R.string.compose_new, "", false);
    }

    @Test
    public void everyFieldOfADraftCountsAsAChange() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        host.compose.close();
        openDraft(host, listed("Drafts").get(0));
        assertBar(host, R.string.message_draft, SAVED, false);

        ChipField to = host.findViewById(R.id.compose_to);
        to.getChildAt(1).performClick();
        assertEquals("ann@example.org", to.value());
        assertBar(host, R.string.message_draft, "Not saved", true);
        to.set("ann@example.org, bob@example.org");
        assertBar(host, R.string.message_draft, SAVED, false);

        body(host).append(" sharp");
        assertBar(host, R.string.message_draft, "Not saved", true);
        host.compose.saveDraft();
        settled(host);
        assertBar(host, R.string.message_draft, SAVED, false);

        body(host).setSelection(0, 4);
        body(host).toggle("emphasis");
        assertBar(host, R.string.message_draft, "Not saved", true);
    }

    @Test
    public void theBarSaysTheSameAfterARotation() {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.get().compose.saveDraft();
        settled(controller.get());
        controller.recreate();
        assertBar(controller.get(), R.string.message_draft, SAVED, false);

        subject(controller.get(), "Dinner");
        controller.recreate();
        assertBar(controller.get(), R.string.message_draft, "Not saved", true);
    }

    /** A draft of another day names the day, its time saying nothing. */
    @Test
    public void anOlderDraftNamesItsDay() {
        long now = System.currentTimeMillis();
        long before = now - Duration.ofDays(3).toMillis();
        assertEquals(Dates.time(context, now), Dates.brief(context, now));
        assertEquals(
                DateUtils.formatDateTime(
                        context,
                        before,
                        DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH),
                Dates.brief(context, before));
    }

    @Test
    public void theSaveButtonWaitsForTheSave() throws Exception {
        MainActivity host = start().get();
        type(host);
        Object storeLock = App.of(context).pimdir().locks().store;
        synchronized (storeLock) {
            host.compose.saveDraft();
            assertBar(host, R.string.compose_new, "Not saved", false);
        }
        settled(host);
        assertBar(host, R.string.message_draft, SAVED, false);
    }

    /** Lets the pause in the typing pass after which a message is autosaved. */
    private static void pausing(MainActivity host) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
        settled(host);
    }

    /** What Android shows of toasts since the last look. */
    private static String toast() {
        String said = ShadowToast.getTextOfLatestToast();
        ShadowToast.reset();
        return said;
    }

    @Test
    public void aPauseInTheTypingSavesOnce() {
        MainActivity host = start().get();
        type(host);
        upload();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20));
        subject(host, "Dinner");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20));
        settled(host);
        assertEquals("still typing", List.of(), listed("Drafts"));

        ShadowToast.reset();
        pausing(host);
        assertEquals("Dinner", listed("Drafts").get(0).subject);
        assertEquals("Draft auto-saved", toast());
        assertEquals(Panels.COMPOSE, host.screen);
        assertNull("still writing", upload());
        String id = listed("Drafts").get(0).id;

        pausing(host);
        pausing(host);
        assertEquals("nothing new", id, listed("Drafts").get(0).id);
        assertNull(toast());

        subject(host, "Supper");
        pausing(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals("Supper", listed("Drafts").get(0).subject);
    }

    @Test
    public void aBlankOrUnchangedMessageIsNotAutosaved() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.compose.open();
        pausing(host);
        subject(host, "L");
        subject(host, " ");
        pausing(host);
        ShadowToast.reset();
        controller.pause().stop();
        settled(host);
        assertEquals(List.of(), listed("Drafts"));
        controller.start().resume();
        assertNull(toast());
    }

    /** More typed since the autosave: leaving asks, and No lets that alone go. */
    @Test
    public void noKeepsTheAutosavedVersion() {
        MainActivity host = start().get();
        type(host);
        pausing(host);
        String id = listed("Drafts").get(0).id;
        upload();

        subject(host, "Dinner");
        host.compose.close();
        assertAsks(
                host,
                "If not, the draft stays as it was last saved.",
                R.string.compose_draft_yes);
        ShadowToast.reset();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(1, listed("Drafts").size());
        assertEquals(id, listed("Drafts").get(0).id);
        assertNull("nothing said", toast());
        assertNotNull("the autosaved one", upload());
        passing();
        assertFalse(file.exists());
        openDraft(host, listed("Drafts").get(0));
        assertTyped(host);
    }

    /** Nothing typed since an autosave, there is nothing to ask. */
    @Test
    public void leavingAfterAnAutosaveAsksNothingAndKeepsTheDraft() {
        MainActivity host = start().get();
        type(host);
        pausing(host);
        String id = listed("Drafts").get(0).id;
        upload();
        ShadowDialog.reset();
        ShadowToast.reset();
        host.compose.close();
        assertNull(ShadowDialog.getLatestDialog());
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals("one version for the server", id, listed("Drafts").get(0).id);
        assertEquals(1, listed("Drafts").size());
        assertNull("said already", toast());
        assertNotNull(upload());
        passing();
        assertFalse(file.exists());

        openDraft(host, listed("Drafts").get(0));
        assertTyped(host);
    }

    /** No is an answer on what was typed: no autosave runs ahead of it. */
    @Test
    public void nothingIsAutosavedUnderTheQuestion() {
        MainActivity host = start().get();
        type(host);
        host.compose.close();
        pausing(host);
        pausing(host);
        assertEquals(List.of(), listed("Drafts"));
        press(DialogInterface.BUTTON_NEGATIVE);
        pausing(host);
        assertEquals("cancelled, it goes on", 1, listed("Drafts").size());

        subject(host, "Dinner");
        host.compose.close();
        pausing(host);
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals("Lunch", listed("Drafts").get(0).subject);
    }

    /** The app left under the question, which may never be answered. */
    @Test
    public void leavingTheAppUnderTheQuestionSavesAndTakesItBack() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        type(host);
        host.compose.close();
        AlertDialog question = (AlertDialog) ShadowDialog.getLatestDialog();
        controller.pause().stop();
        settled(host);
        assertFalse(question.isShowing());
        assertEquals(1, listed("Drafts").size());
        controller.start().resume();
        assertTyped(host);
    }

    @Test
    public void cancelAfterAnAutosaveGoesOnWriting() {
        MainActivity host = start().get();
        type(host);
        subject(host, "Dinner");
        pausing(host);
        subject(host, "Lunch");
        host.compose.close();
        press(DialogInterface.BUTTON_NEGATIVE);
        settled(host);
        assertTyped(host);
        assertEquals(1, listed("Drafts").size());
        ShadowDialog.reset();
        host.compose.close();
        assertNotNull("asked again", ShadowDialog.getLatestDialog());
    }

    /** What was autosaved, then sent or deleted elsewhere, is not saved again. */
    @Test
    public void aDraftGoneElsewhereIsNotBroughtBackByTheNextStart() {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        pausing(controller.get());
        passing();
        assertTrue(file.exists());
        delete(controller.get(), listed("Drafts"));
        press(DialogInterface.BUTTON_POSITIVE);
        settled(controller.get());
        ShadowToast.reset();
        startAgain();
        assertEquals(List.of(), listed("Drafts"));
        assertFalse(file.exists());
        assertNull("in no drafts, so not said to be", toast());
    }

    @Test
    public void leavingTheAppSavesAndUploadsAndSaysSoOnReturn() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        type(host);
        upload();
        ShadowToast.reset();
        controller.pause().stop();
        settled(host);
        assertEquals("Lunch", listed("Drafts").get(0).subject);
        assertNotNull("left", upload());
        assertNull("Android shows none now", toast());

        controller.start().resume();
        assertEquals("Draft auto-saved", toast());
        assertTyped(host);
        ShadowDialog.reset();
        host.compose.close();
        assertNull(ShadowDialog.getLatestDialog());
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(1, listed("Drafts").size());
    }

    @Test
    public void aRotationIsNoLeaving() {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.recreate();
        settled(controller.get());
        assertEquals(List.of(), listed("Drafts"));
    }

    /** A screen made anew, by a rotation or by Android, finds it autosaved. */
    @Test
    public void anAutosavedMessageOpensAgainAsOne() {
        for (boolean killed : new boolean[] {false, true}) {
            ActivityController<MainActivity> controller = start();
            type(controller.get());
            pausing(controller.get());
            passing();
            String id = listed("Drafts").get(0).id;
            if (killed) {
                App.of(context).state.untyped = null;
                android.os.Bundle state = new android.os.Bundle();
                controller.pause().stop().saveInstanceState(state);
                controller.destroy();
                App.of(context).state.untyped = null;
                controller =
                        Robolectric.buildActivity(
                                MainActivity.class, new Intent(Intent.ACTION_MAIN));
                controller.setup(state);
            } else {
                controller.recreate();
            }
            MainActivity host = controller.get();
            assertTyped(host);
            TextView line = host.findViewById(R.id.compose_bar).findViewById(R.id.page_state);
            assertTrue(
                    line.getText().toString(),
                    line.getText().toString().startsWith("Auto-saved "));
            assertFalse("nothing new to save", host.findViewById(R.id.bar_draft).isEnabled());
            pausing(host);
            assertEquals("nothing new", id, listed("Drafts").get(0).id);
            ShadowDialog.reset();
            host.compose.close();
            assertNull(ShadowDialog.getLatestDialog());
            assertEquals(Panels.MAIL, host.screen);
            delete(host, listed("Drafts"));
            press(DialogInterface.BUTTON_POSITIVE);
            settled(host);
            controller.pause().stop().destroy();
        }
    }

    /** Killed after an autosave, the message is in the drafts already. */
    @Test
    public void aCrashAfterAnAutosaveLeavesOneDraft() {
        MainActivity host = start().get();
        type(host);
        pausing(host);
        String id = listed("Drafts").get(0).id;
        passing();
        assertTrue(file.exists());
        startAgain();
        assertEquals(1, listed("Drafts").size());
        assertEquals(id, listed("Drafts").get(0).id);
        assertFalse(file.exists());
        assertEquals("The message you were writing is in Drafts", toast());
    }

    @Test
    public void theBarSaysWhatIsAutosaved() {
        MainActivity host = start().get();
        type(host);
        assertBar(host, R.string.compose_new, "Not saved", true);
        pausing(host);
        TextView line = host.findViewById(R.id.compose_bar).findViewById(R.id.page_state);
        assertTrue(line.getText().toString(), line.getText().toString().startsWith("Auto-saved "));
        assertFalse("nothing new to save", host.findViewById(R.id.bar_draft).isEnabled());

        subject(host, "Dinner");
        assertBar(host, R.string.message_draft, "Not saved", true);
        subject(host, "Lunch");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
        assertFalse("typed back", host.findViewById(R.id.bar_draft).isEnabled());

        subject(host, "Dinner");
        assertBar(host, R.string.message_draft, "Not saved", true);
        host.compose.saveDraft();
        settled(host);
        assertBar(host, R.string.message_draft, SAVED, false);
        ShadowDialog.reset();
        host.compose.close();
        assertNull("saved by hand", ShadowDialog.getLatestDialog());
    }

    /** A button pressed during an autosave answers once it ends. */
    @Test
    public void whatIsAskedDuringAnAutosaveIsDoneAfterIt() {
        MainActivity host = start().get();
        type(host);
        synchronized (App.of(context).pimdir().locks().store) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            assertTrue(host.findViewById(R.id.bar_send).isEnabled());
            host.findViewById(R.id.bar_send).performClick();
            assertEquals(Panels.COMPOSE, host.screen);
        }
        settled(host);
        settled(host);
        assertEquals(1, store().outbox().outgoing(JANE).size());
        assertEquals(List.of(), listed("Drafts"));
        assertEquals(Panels.MAIL, host.screen);
    }

    /** Send pressed during an autosave is done, whatever follows it. */
    @Test
    public void aSendDuringAnAutosaveIsNotLost() {
        for (String then : new String[] {"left", "turned", "back", "turned and left"}) {
            ActivityController<MainActivity> controller = start();
            type(controller.get());
            subject(controller.get(), then);
            synchronized (App.of(context).pimdir().locks().store) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
                View send = controller.get().findViewById(R.id.bar_send);
                send.performClick();
                assertFalse("taken", send.isEnabled());
                if (then.startsWith("turned")) {
                    controller.recreate();
                    assertFalse(controller.get().findViewById(R.id.bar_send).isEnabled());
                }
                if (then.endsWith("left")) {
                    controller.pause().stop();
                }
                if (then.equals("back")) {
                    controller.get().compose.close();
                }
            }
            settled(controller.get());
            settled(controller.get());
            List<MailStore.StoredMessage> waiting = store().outbox().outgoing();
            assertEquals(then, waiting.get(0).subject);
            assertEquals(List.of(), listed("Drafts"));
            assertEquals(Panels.MAIL, controller.get().screen);
            assertFalse(controller.get().compose.isWriting());
            controller.destroy();
        }
        assertEquals(4, store().outbox().outgoing(JANE).size());
    }

    /** Going back during an autosave is done on the screen a rotation makes. */
    @Test
    public void leavingDuringAnAutosaveOutlivesARotation() {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        synchronized (App.of(context).pimdir().locks().store) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            controller.get().compose.close();
            controller.recreate();
        }
        settled(controller.get());
        assertEquals(Panels.MAIL, controller.get().screen);
        assertEquals(1, listed("Drafts").size());
    }

    /** A reply saved as it opened, the phone turned meanwhile, is that draft. */
    @Test
    public void aRotationWhileAnUntouchedReplyIsSavedKeepsOneDraft() throws Exception {
        received();
        for (boolean ended : new boolean[] {false, true}) {
            ActivityController<MainActivity> controller = start();
            MainActivity host = controller.get();
            host.messageView.open(listed("INBOX").get(0));
            settled(host);
            ArrayList<View> reply = new ArrayList<>();
            host.getWindow()
                    .getDecorView()
                    .findViewsWithText(
                            reply,
                            host.getString(R.string.message_reply),
                            View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            reply.get(0).performClick();
            settled(host);
            synchronized (App.of(context).pimdir().locks().store) {
                host.findViewById(R.id.bar_draft).performClick();
                awaitBlockedOnStore();
                if (!ended) {
                    controller.recreate();
                }
            }
            if (ended) {
                saved();
                controller.recreate();
            }
            MainActivity again = controller.get();
            settled(again);
            assertTrue(again.compose.isDraft());
            subject(again, "Re: changed");
            again.compose.saveDraft();
            settled(again);
            assertEquals(1, listed("Drafts").size());
            delete(again, listed("Drafts"));
            press(DialogInterface.BUTTON_POSITIVE);
            settled(again);
            controller.pause().stop().destroy();
        }
    }

    /** An autosave that failed is tried again with nothing more typed. */
    @Test
    public void anAutosaveThatFailedIsTriedAgain() {
        MainActivity host = start().get();
        type(host);
        android.database.sqlite.SQLiteDatabase db =
                App.of(context).pimdir().getWritableDatabase();
        db.execSQL(
                "CREATE TRIGGER fail_draft_insert BEFORE INSERT ON items"
                        + " BEGIN SELECT RAISE(ABORT, 'disk full'); END");
        ShadowToast.reset();
        pausing(host);
        assertEquals("Could not save the draft", toast());
        pausing(host);
        assertNull("told once", toast());
        db.execSQL("DROP TRIGGER fail_draft_insert");
        assertEquals(List.of(), listed("Drafts"));
        pausing(host);
        assertEquals(1, listed("Drafts").size());
    }

    /** A draft about to be sent is not uploaded first. */
    @Test
    public void aSendUploadsOnceTheMessageIsQueued() {
        MainActivity host = start().get();
        type(host);
        pausing(host);
        upload();
        synchronized (App.of(context).pimdir().locks().store) {
            host.findViewById(R.id.bar_send).performClick();
            assertNull("the draft is about to go", upload());
        }
        settled(host);
        assertNotNull(upload());
        assertEquals(1, store().outbox().outgoing(JANE).size());
        assertEquals(List.of(), listed("Drafts"));
    }

    /** A save that ends with its screen gone lets go of that screen. */
    @Test
    public void aSaveLetsGoOfAScreenGoneMeanwhile() throws Exception {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        java.lang.reflect.Field saving =
                org.pimalaya.mail.MessageCompose.class.getDeclaredField("saving");
        saving.setAccessible(true);
        synchronized (App.of(context).pimdir().locks().store) {
            controller.pause().stop();
            assertNotNull(saving.get(null));
            controller.destroy();
        }
        saved();
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(saving.get(null));
    }

    /** What was written goes out with the screen it was written on gone. */
    @Test
    public void theScreenGoneMeanwhileHoldsNoUpload() throws Exception {
        for (boolean sent : new boolean[] {false, true}) {
            ActivityController<MainActivity> controller = start();
            MainActivity host = controller.get();
            type(host);
            upload();
            java.util.concurrent.ExecutorService io = host.io;
            synchronized (App.of(context).pimdir().locks().store) {
                if (sent) {
                    host.compose.send();
                }
                controller.pause().stop();
                upload();
                controller.destroy();
            }
            saved();
            io.awaitTermination(20, TimeUnit.SECONDS);
            shadowOf(Looper.getMainLooper()).idle();
            assertNotNull(sent ? "sent" : "autosaved", upload());
        }
    }

    /**
     * Sent while the screen's own thread is busy, the screen gone before its
     * turn: the message goes out all the same, and is no draft.
     */
    @Test
    public void aSendOutlivesItsScreen() throws Exception {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        type(host);
        upload();
        CountDownLatch gate = new CountDownLatch(1);
        host.io.execute(
                () -> {
                    while (gate.getCount() > 0) {
                        try {
                            gate.await();
                        } catch (InterruptedException stopped) {
                            continue;
                        }
                    }
                });
        host.compose.send();
        controller.pause().stop();
        upload();
        controller.destroy();
        gate.countDown();
        saved();
        shadowOf(Looper.getMainLooper()).idle();

        assertNotNull("goes out", upload());
        assertEquals(1, store().outbox().outgoing(JANE).size());
        settled(startAgain().get());
        assertEquals(List.of(), listed("Drafts"));
    }

    /** A rotation during a send: it goes out once, and is no draft either. */
    @Test
    public void aRotationMidSendSendsOnce() throws Exception {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        CountDownLatch gate = new CountDownLatch(1);
        saves().execute(
                () -> {
                    try {
                        gate.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException stopped) {
                        throw new AssertionError(stopped);
                    }
                });
        MainActivity host;
        try {
            controller.get().compose.send();
            controller.recreate();
            host = controller.get();
        } finally {
            gate.countDown();
        }
        settled(host);

        assertEquals(Panels.MAIL, host.screen);
        assertEquals(1, store().outbox().outgoing(JANE).size());
        assertEquals(List.of(), listed("Drafts"));
    }

    /** A draft opened from its thread's page is left back to it. */
    @Test
    public void aDraftOpenedFromItsThreadIsLeftBackToIt() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        host.compose.close();

        host.show(Panels.THREAD);
        openDraft(host, listed("Drafts").get(0));
        assertEquals(Panels.COMPOSE, host.screen);
        host.compose.close();
        assertEquals(Panels.THREAD, host.screen);

        openDraft(host, listed("Drafts").get(0));
        host.compose.open();
        host.compose.close();
        assertEquals("another message", Panels.MAIL, host.screen);
    }

    /** A send refused leaves the message being written: kept over a rotation. */
    @Test
    public void aSendRefusedGoesOnBeingWritten() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        type(host);
        ((org.pimalaya.ui.ChipField) host.findViewById(R.id.compose_to)).set("bob");
        host.compose.send();
        settled(host);
        assertEquals(0, store().outbox().outgoing(JANE).size());
        assertTrue(host.compose.isWriting());

        subject(host, "Dinner");
        controller.recreate();
        assertEquals(Panels.COMPOSE, controller.get().screen);
        assertEquals(
                "Dinner",
                ((EditText) controller.get().findViewById(R.id.compose_subject))
                        .getText()
                        .toString());
    }

    /**
     * A message sent as it was opened, refused once its screen is gone, is found
     * again in the drafts.
     */
    @Test
    public void anUntouchedMessageRefusedOffScreenIsADraft() throws Exception {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        Intent link =
                new Intent(
                        Intent.ACTION_VIEW, android.net.Uri.parse("mailto:bob?subject=Lunch"));
        ShareActivity way = Robolectric.buildActivity(ShareActivity.class, link).create().get();
        controller.pause().stop();
        controller.newIntent(shadowOf(way).getNextStartedActivity());
        controller.restart().start().resume();
        settled(host);
        assertEquals(Panels.COMPOSE, host.screen);
        CountDownLatch gate = new CountDownLatch(1);
        saves().execute(
                () -> {
                    try {
                        gate.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException stopped) {
                        throw new AssertionError(stopped);
                    }
                });
        try {
            host.compose.send();
            controller.pause().stop().destroy();
        } finally {
            gate.countDown();
        }
        saved();
        shadowOf(Looper.getMainLooper()).idle();

        settled(startAgain().get());
        assertEquals(0, store().outbox().outgoing(JANE).size());
        assertEquals(1, listed("Drafts").size());
        assertEquals("Lunch", listed("Drafts").get(0).subject);
    }

    /** Save pressed during an autosave has nothing left to store. */
    @Test
    public void savePressedDuringAnAutosaveAddsNoVersion() {
        MainActivity host = start().get();
        type(host);
        synchronized (App.of(context).pimdir().locks().store) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            host.findViewById(R.id.bar_draft).performClick();
        }
        settled(host);
        String id = listed("Drafts").get(0).id;
        settled(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals(id, listed("Drafts").get(0).id);
        assertFalse(host.findViewById(R.id.bar_draft).isEnabled());
        ShadowDialog.reset();
        host.compose.close();
        assertNull(ShadowDialog.getLatestDialog());
    }

    @Test
    public void anAccountWithNoDraftsMailboxIsNotAutosaved() {
        mailboxes(new Mailbox("INBOX", "inbox"));
        MainActivity host = start().get();
        type(host);
        ShadowToast.reset();
        pausing(host);
        assertNull(toast());
        host.compose.close();
        assertAsks(host, "Discard this message?", R.string.compose_discard);
    }

    private static final String NAMED =
            "Ann Lee <ann@example.org>, \"Doe, Jane\" <jane@example.org>, bob@example.org";

    private static final String COPIED = "Léa Noël <lea@example.org>";

    /** A message written to people with names, in all three fields. */
    private static void typeNamed(MainActivity host) {
        type(host);
        ((ChipField) host.findViewById(R.id.compose_to)).set(NAMED);
        ((ChipField) host.findViewById(R.id.compose_cc)).set(COPIED);
        ((ChipField) host.findViewById(R.id.compose_bcc)).set(COPIED);
    }

    private static void assertNamed(MainActivity host) {
        assertEquals(NAMED, chips(host, R.id.compose_to));
        assertEquals(COPIED, chips(host, R.id.compose_cc));
        assertEquals(COPIED, chips(host, R.id.compose_bcc));
        assertEquals(
                "Doe, Jane <jane@example.org>",
                ((android.widget.TextView)
                                ((ChipField) host.findViewById(R.id.compose_to)).getChildAt(1))
                        .getText()
                        .toString());
    }

    @Test
    public void aDraftKeepsItsRecipientsNamesSaveAfterSave() {
        MainActivity host = start().get();
        typeNamed(host);
        for (int version = 0; version < 2; version++) {
            subject(host, "Version " + version);
            host.compose.saveDraft();
            settled(host);
            assertBar(host, R.string.message_draft, SAVED, false);
            host.compose.close();
            assertEquals(1, listed("Drafts").size());

            openDraft(host, listed("Drafts").get(0));
            assertNamed(host);
            assertBar(host, R.string.message_draft, SAVED, false);
        }
    }

    @Test
    public void aCrashAndARotationKeepTheRecipientsNames() {
        ActivityController<MainActivity> controller = start();
        typeNamed(controller.get());
        controller.recreate();
        assertNamed(controller.get());
        passing();

        MainActivity again = startAgain().get();
        openDraft(again, listed("Drafts").get(0));
        assertNamed(again);
    }

    @Test
    public void sendingNamesTheRecipients() {
        MainActivity host = start().get();
        typeNamed(host);
        host.compose.send();
        settled(host);

        List<MailStore.StoredMessage> queued = store().outbox().outgoing();
        assertEquals(1, queued.size());
        String source =
                new String(store().source(queued.get(0)), java.nio.charset.StandardCharsets.UTF_8)
                        .replace("\r\n ", " ");
        assertTrue(source, source.contains("\r\nTo: " + NAMED + "\r\n"));
        assertTrue(source, source.contains(" <lea@example.org>\r\n"));
    }

    private static String from(MainActivity host) {
        return ((TextView) host.findViewById(R.id.compose_from)).getText().toString();
    }

    @Test
    public void theSenderIsShownUnderItsName() {
        MainActivity host = start().get();
        host.compose.open();
        assertEquals(JANE, from(host));
        host.compose.close();

        SenderName.learn(context, JANE, "Jane");
        host.compose.open();
        assertEquals("the server's", "Jane <jane@example.org>", from(host));
        host.compose.close();

        SenderName.set(context, JANE, "Doe, Jane");
        type(host);
        assertEquals("Doe, Jane <jane@example.org>", from(host));
        host.compose.saveDraft();
        settled(host);
        host.compose.close();

        openDraft(host, listed("Drafts").get(0));
        assertEquals("Doe, Jane <jane@example.org>", from(host));
    }

    /** It waits for a network only when there is none, mobile data being one. */
    @Test
    public void sendingSaysWhetherItWaitsForANetwork() {
        MainActivity host = start().get();
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities mobile = ShadowNetworkCapabilities.newInstance();
        shadowOf(mobile).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        shadowOf(mobile).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        shadowOf(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), mobile);
        type(host);
        host.compose.send();
        settled(host);
        assertEquals(
                context.getString(R.string.compose_sending), ShadowToast.getTextOfLatestToast());

        shadowOf(connectivity).setActiveNetworkInfo(null);
        type(host);
        host.compose.send();
        settled(host);
        assertEquals(
                context.getString(R.string.compose_queued), ShadowToast.getTextOfLatestToast());
    }

    /** What is no address is refused the same with a name and without. */
    @Test
    public void aNameMakesNoAddressOfAWord() {
        for (String to : new String[] {"bob", "Bob <bob>"}) {
            MainActivity host = start().get();
            type(host);
            ((ChipField) host.findViewById(R.id.compose_to)).set(to);
            ShadowDialog.reset();
            host.compose.send();
            settled(host);
            assertNotNull(to, ShadowDialog.getLatestDialog());
            assertEquals(to, 0, store().outbox().outgoing(JANE).size());
            host.compose.saveDraft();
            settled(host);
        }
    }

    @Test
    public void anAddressTakenBackToBeCorrectedKeepsItsName() {
        MainActivity host = start().get();
        host.compose.open();
        ChipField to = host.findViewById(R.id.compose_to);
        EditText input = (EditText) to.getChildAt(0);
        input.setText("Ann Lee <ann@example.org>, Bob <bob@example.org>");
        assertEquals("pasted", 3, to.getChildCount());

        android.view.KeyEvent delete =
                new android.view.KeyEvent(
                        android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL);
        input.dispatchKeyEvent(delete);
        assertEquals("bob@example.org", input.getText().toString());
        assertEquals("Ann Lee <ann@example.org>, Bob <bob@example.org>", to.value());
        input.append(",");
        assertEquals("Ann Lee <ann@example.org>, Bob <bob@example.org>", to.value());

        input.dispatchKeyEvent(delete);
        input.setText("rob@example.org,");
        assertEquals("Ann Lee <ann@example.org>, rob@example.org", to.value());

        to.set("Bob <\"bob lee\"@example.org>");
        input.dispatchKeyEvent(delete);
        assertEquals("\"bob lee\"@example.org", input.getText().toString());
        assertEquals("Bob <\"bob lee\"@example.org>", to.value());
        input.setText("\"bob lee\"@example.net");
        assertEquals("still being corrected", 1, to.getChildCount());
        assertEquals("<\"bob lee\"@example.net>", to.value());
    }

    /** An address with a space or an escaped quote in it can be corrected too. */
    @Test
    public void anOddAddressTakenBackStaysInTheInput() {
        MainActivity host = start().get();
        host.compose.open();
        ChipField to = host.findViewById(R.id.compose_to);
        EditText input = (EditText) to.getChildAt(0);
        android.view.KeyEvent delete =
                new android.view.KeyEvent(
                        android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL);

        to.set("Bob <a b@example.org>");
        input.dispatchKeyEvent(delete);
        assertEquals("a b@example.org", input.getText().toString());
        assertEquals("not two recipients", "Bob <a b@example.org>", to.value());
        input.setText("a b@example.or");
        assertEquals("still being corrected", 1, to.getChildCount());
        input.setText("ab@example.org");
        input.append(" ");
        assertEquals("ab@example.org", to.value());
        assertEquals("ended by a space again", 2, to.getChildCount());

        to.set("Bob <\"a \\\" b\"@example.org>");
        input.dispatchKeyEvent(delete);
        assertEquals("\"a \\\" b\"@example.org", input.getText().toString());
        input.append(",");
        assertEquals("Bob <\"a \\\" b\"@example.org>", to.value());
        assertEquals(2, to.getChildCount());
    }

    /** A name taken back and let go is not given to a recipient typed later. */
    @Test
    public void aNameLetGoIsForgotten() {
        MainActivity host = start().get();
        host.compose.open();
        ChipField to = host.findViewById(R.id.compose_to);
        to.set("Bob Lee <bob@example.org>");
        EditText input = (EditText) to.getChildAt(1);
        input.dispatchKeyEvent(
                new android.view.KeyEvent(
                        android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL));
        input.setText("rob@example.org,");
        input.setText("bob@example.org,");
        assertEquals("rob@example.org, bob@example.org", to.value());
    }

    @Test
    public void aListPastedLineByLineSplitsAtOnce() {
        MainActivity host = start().get();
        host.compose.open();
        ChipField to = host.findViewById(R.id.compose_to);
        ((EditText) to.getChildAt(0)).setText("ann@example.org\nBob Lee <bob@example.org>");
        assertEquals(3, to.getChildCount());
        assertEquals("ann@example.org, Bob Lee <bob@example.org>", to.value());
    }

    /** Punctuation named beside an empty address is an entry like any other. */
    @Test
    public void quotedPunctuationWithNoAddressMakesAChip() {
        MainActivity host = start().get();
        host.compose.open();
        ChipField to = host.findViewById(R.id.compose_to);
        for (String typed : new String[] {"\",\" <>", "\";\" <>", "\"<>\" <>", "\"Doe, Jane\" <>"}) {
            to.set(typed);
            assertEquals(typed, 2, to.getChildCount());
            String value = to.value();
            to.set(value);
            assertEquals(value, to.value());
        }
    }

    /** A draft the server holds, tapped while it is being sent, is not opened again. */
    @Test
    public void openingABoundDraftWhileItIsBeingSentDoesNotReopenIt() throws Exception {
        MainActivity host = start().get();
        String drafts = store().collectionOf(JANE, "Drafts");
        String raw =
                "From: " + JANE + "\r\nTo: ann@example.org\r\nSubject: Bound\r\n"
                        + "Message-ID: <bound-1@example.org>\r\nDate: Mon, 5 Jan 2026 09:00:00 +0000\r\n\r\nHello\r\n";
        byte[] bytes = raw.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String hash = org.pimalaya.pimdir.PimdirHash.of(bytes);
        new org.pimalaya.pimdir.PimdirBlobs(App.of(context).pimdir().blobs()).put(hash, bytes);
        org.json.JSONArray writes =
                new org.json.JSONArray()
                        .put(
                                new org.json.JSONObject()
                                        .put("op", "storeObject")
                                        .put("hash", hash)
                                        .put("size", bytes.length)
                                        .put("persisted", true))
                        .put(
                                new org.json.JSONObject()
                                        .put("op", "upsert")
                                        .put(
                                                "placement",
                                                new org.json.JSONObject()
                                                        .put("collection", drafts)
                                                        .put("handle", "99")
                                                        .put("linkId", "bound-1@example.org")
                                                        .put("object", hash)
                                                        .put("level", "full")
                                                        .put("status", "clean")
                                                        .put(
                                                                "flags",
                                                                new org.json.JSONArray()
                                                                        .put("\\Seen")
                                                                        .put("\\Draft"))
                                                        .put(
                                                                "summary",
                                                                org.pimalaya.pimdir.PimdirSummary.mail(
                                                                        "bound-1@example.org",
                                                                        "Bound",
                                                                        "",
                                                                        JANE,
                                                                        null,
                                                                        "Mon, 5 Jan 2026 09:00:00 +0000",
                                                                        0,
                                                                        false))
                                                        .put("sortKey", "2026-01-05T09:00:00Z")
                                                        .put(
                                                                "base",
                                                                new org.json.JSONObject()
                                                                        .put(
                                                                                "flags",
                                                                                new org.json.JSONArray()
                                                                                        .put("\\Seen")
                                                                                        .put("\\Draft")))));
        new org.pimalaya.pimdir.PimdirStorage(App.of(context).pimdir()).applyWrites(writes);

        MailStore.StoredMessage draft = store().message(drafts, "bound-1@example.org");
        assertNotNull(draft);
        openDraft(host, draft);
        assertEquals(Panels.COMPOSE, host.screen);

        CountDownLatch gate = new CountDownLatch(1);
        saves().execute(
                () -> {
                    try {
                        gate.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException stopped) {
                        throw new AssertionError(stopped);
                    }
                });
        try {
            host.compose.send();
            host.show(Panels.MAIL);
            host.compose.openDraft(draft);
        } finally {
            gate.countDown();
        }
        settled(host);

        assertEquals(1, store().outbox().outgoing(JANE).size());
        assertEquals(List.of(), listed("Drafts"));
        assertEquals(
                "sent bound draft must not reopen in composer or reader",
                Panels.MAIL,
                host.screen);
    }

    /** Nor is one only the phone holds, its screen rotated meanwhile. */
    @Test
    public void openingALocalDraftAfterRotationMidSendDoesNotReopenIt() throws Exception {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.get().compose.saveDraft();
        settled(controller.get());
        MailStore.StoredMessage draft = listed("Drafts").get(0);

        CountDownLatch gate = new CountDownLatch(1);
        saves().execute(
                () -> {
                    try {
                        gate.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException stopped) {
                        throw new AssertionError(stopped);
                    }
                });
        MainActivity again;
        try {
            controller.get().compose.send();
            controller.recreate();
            again = controller.get();
            assertEquals(Panels.MAIL, again.screen);
            again.compose.openDraft(draft);
        } finally {
            gate.countDown();
        }
        settled(again);

        assertEquals(1, store().outbox().outgoing(JANE).size());
        assertEquals(List.of(), listed("Drafts"));
        assertEquals(
                "sent local draft must not reopen in composer or reader",
                Panels.MAIL,
                again.screen);
    }
}
