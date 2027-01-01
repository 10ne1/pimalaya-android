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
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.View;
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
            java.lang.reflect.Field saves =
                    org.pimalaya.mail.MessageCompose.class.getDeclaredField("SAVES");
            saves.setAccessible(true);
            ((java.util.concurrent.ExecutorService) saves.get(null))
                    .submit(() -> {})
                    .get(20, TimeUnit.SECONDS);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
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

    /** Picks Delete draft in the composer's menu, its only entry over a saved one. */
    private static void discard(MainActivity host) {
        pick(host, R.string.compose_draft_delete);
    }

    private static void pick(MainActivity host, int title) {
        host.findViewById(R.id.bar_more).performClick();
        android.view.Menu menu =
                org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu().getMenu();
        assertEquals(1, menu.size());
        assertEquals(host.getString(title), menu.getItem(0).getTitle());
        menu.performIdentifierAction(menu.getItem(0).getItemId(), 0);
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

    /** Draft and message together are asked about as messages. */
    @Test
    public void aDraftAmongMessagesIsAskedAboutAsAMessage() throws Exception {
        received();
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, "Lunch");
        MainActivity host = start().get();
        upload();
        List<MailStore.StoredMessage> both = new ArrayList<>(listed("INBOX"));
        both.addAll(listed("Drafts"));
        delete(host, both);
        assertAsks(host, "Delete these 2 messages?", R.string.message_delete);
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

    /** What the store holds of a draft, its Message-ID aside. */
    private String source(MailStore.StoredMessage draft) {
        return MailFixtures.source(store(), draft).replaceFirst("(?m)^Message-ID: .*\r\n", "");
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

    /** More typed since the autosave: leaving asks, and No leaves nothing. */
    @Test
    public void noRemovesWhatOnlyAutosaveMade() {
        MainActivity host = start().get();
        type(host);
        pausing(host);
        assertEquals(1, listed("Drafts").size());

        subject(host, "Dinner");
        host.compose.close();
        assertAsks(
                host, "If not, the auto-saved draft is removed.", R.string.compose_draft_yes);
        ShadowToast.reset();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(List.of(), listed("Drafts"));
        assertEquals("no bin for it", List.of(), listed("Trash"));
        assertNull("nothing said", toast());
        passing();
        assertFalse(file.exists());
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

    /** The question left open until the message is autosaved under it. */
    @Test
    public void yesKeepsTheVersionAutosavedUnderTheQuestion() {
        MainActivity host = start().get();
        type(host);
        host.compose.close();
        pausing(host);
        String id = listed("Drafts").get(0).id;
        ShadowToast.reset();
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(1, listed("Drafts").size());
        assertEquals(id, listed("Drafts").get(0).id);
        assertEquals("Saved to Drafts", toast());
    }

    /** No puts a draft back whole, what the composer does not hold included. */
    @Test
    public void noPutsTheDraftBackAsItWasOpened() throws Exception {
        MailFixtures.file(
                context,
                App.of(context).pimdir(),
                JANE,
                "From: jane@example.org\r\n"
                        + "To: Ann Lee <ann@example.org>\r\n"
                        + "Date: Tue, 29 Dec 2026 10:00:00 +0200\r\n"
                        + "message-id:\r\n <one@example.org>\r\n"
                        + "Subject: Lunch\r\n\r\n"
                        + "Message-ID: in the text\r\n");
        MailStore.StoredMessage draft = listed("Drafts").get(0);
        MainActivity host = start().get();
        openDraft(host, draft);
        subject(host, "Dinner");
        pausing(host);
        subject(host, "Supper");
        pausing(host);
        assertEquals("Supper", listed("Drafts").get(0).subject);

        upload();
        subject(host, "Breakfast");
        host.compose.close();
        assertAsks(
                host,
                "If not, the draft goes back to how it was before it was auto-saved.",
                R.string.compose_draft_yes);
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(1, listed("Drafts").size());
        MailStore.StoredMessage back = listed("Drafts").get(0);
        assertEquals(
                "From: jane@example.org\r\n"
                        + "To: Ann Lee <ann@example.org>\r\n"
                        + "Date: Tue, 29 Dec 2026 10:00:00 +0200\r\n"
                        + "Subject: Lunch\r\n\r\n"
                        + "Message-ID: in the text\r\n",
                source(back));
        assertFalse("a server may refuse the one it had", back.id.equals(draft.id));
        assertEquals("in its place in the list", draft.stamp, back.stamp);
        assertNotNull("the server may have the autosaved one", upload());
    }

    /** No goes back to the last save by hand, not to what was opened. */
    @Test
    public void noPutsBackTheLastSaveByHand() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        String saved = source(listed("Drafts").get(0));
        subject(host, "Dinner");
        pausing(host);
        subject(host, "Supper");
        host.compose.close();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals(saved, source(listed("Drafts").get(0)));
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

    /** Typed back to what was saved, the autosaved version goes by itself. */
    @Test
    public void aChangeTakenBackPutsTheDraftBack() {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        String saved = source(listed("Drafts").get(0));
        for (boolean leaving : new boolean[] {false, true}) {
            subject(host, "Dinner");
            pausing(host);
            assertEquals("Dinner", listed("Drafts").get(0).subject);
            subject(host, "Lunch");
            assertBar(host, R.string.message_draft, SAVED, false);
            ShadowDialog.reset();
            ShadowToast.reset();
            if (leaving) {
                host.compose.close();
                settled(host);
                assertEquals(Panels.MAIL, host.screen);
            } else {
                pausing(host);
            }
            assertNull(ShadowDialog.getLatestDialog());
            assertNull(toast());
            assertEquals(1, listed("Drafts").size());
            assertEquals(saved, source(listed("Drafts").get(0)));
        }
    }

    /** Saved, sent or deleted in another client, a draft is not brought back. */
    @Test
    public void noBringsNothingBackOnceTheAutosavedVersionIsGone() throws Exception {
        MainActivity host = start().get();
        type(host);
        host.compose.saveDraft();
        settled(host);
        subject(host, "Dinner");
        pausing(host);
        MailStore.StoredMessage draft = listed("Drafts").get(0);
        MailFixtures.remove(App.of(context).pimdir(), draft);
        subject(host, "Supper");
        host.compose.close();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(List.of(), listed("Drafts"));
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

    /** The version to put back outlives the screen and the process. */
    @Test
    public void noPutsTheDraftBackAfterARotation() {
        ActivityController<MainActivity> controller = start();
        type(controller.get());
        controller.get().compose.saveDraft();
        settled(controller.get());
        String saved = source(listed("Drafts").get(0));
        subject(controller.get(), "Dinner");
        pausing(controller.get());
        String id = listed("Drafts").get(0).id;

        controller.recreate();
        MainActivity host = controller.get();
        View bar = host.findViewById(R.id.compose_bar);
        TextView line = bar.findViewById(R.id.page_state);
        assertTrue(line.getText().toString(), line.getText().toString().startsWith("Auto-saved "));
        assertFalse("nothing new to save", host.findViewById(R.id.bar_draft).isEnabled());
        pausing(host);
        assertEquals("nothing new", id, listed("Drafts").get(0).id);

        subject(host, "Supper");
        host.compose.close();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals(saved, source(listed("Drafts").get(0)));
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

    /** Save pressed during an autosave is its writer's answer, asked no more. */
    @Test
    public void savePressedDuringAnAutosaveSavesByHand() {
        MainActivity host = start().get();
        type(host);
        synchronized (App.of(context).pimdir().locks().store) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            assertTrue(host.findViewById(R.id.bar_draft).isEnabled());
            host.findViewById(R.id.bar_draft).performClick();
        }
        settled(host);
        settled(host);
        assertBar(host, R.string.message_draft, SAVED, false);
        assertEquals(1, listed("Drafts").size());
        ShadowDialog.reset();
        host.compose.close();
        assertNull(ShadowDialog.getLatestDialog());
        assertEquals(Panels.MAIL, host.screen);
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
}
