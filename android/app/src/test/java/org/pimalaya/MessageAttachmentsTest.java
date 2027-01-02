package org.pimalaya;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.job.JobScheduler;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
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
import org.pimalaya.client.MailClient;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.MessageBody;
import org.pimalaya.mail.KeptMessage;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MessageCompose;
import org.pimalaya.mail.Outbox;
import org.pimalaya.sync.MailUpload;
import org.pimalaya.ui.ChipField;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The files of a message being written: picked, kept, saved and sent. */
@RunWith(RobolectricTestRunner.class)
public class MessageAttachmentsTest {
    private static final String JANE = "jane@example.org";

    private static final Uri PDF = Uri.parse("content://docs/report.pdf");

    private static final Uri NOTES = Uri.parse("content://docs/notes.txt");

    private static final byte[] BYTES = {0, 1, '\r', '\n', (byte) 200, '\n'};

    private Context context;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        new SecureStore(context)
                .connect(
                        JANE,
                        PimDomain.MAIL,
                        "imaps://imap.example.org:993",
                        "smtps://smtp.example.org:465",
                        AccountCredential.password(JANE, "secret"));
        store().replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Trash", "trash")));
        document(PDF, () -> new ByteArrayInputStream(BYTES));
        document(NOTES, () -> new ByteArrayInputStream("one\ntwo".getBytes()));
    }

    private void document(Uri uri, java.util.function.Supplier<InputStream> content) {
        ContentResolver resolver = context.getContentResolver();
        shadowOf(resolver).registerInputStreamSupplier(uri, content);
    }

    private MailStore store() {
        return new MailStore(context, App.of(context).pimdir());
    }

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

    private static ActivityController<MainActivity> start() {
        ActivityController<MainActivity> controller =
                Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN));
        controller.setup();
        return controller;
    }

    private ActivityController<MainActivity> startAgain(Bundle state) {
        App.of(context).state.writers.clear();
        App.of(context).state.untyped = null;
        ShadowDialog.reset();
        ActivityController<MainActivity> again =
                Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN));
        if (state == null) {
            again.setup();
        } else {
            again.setup(state);
        }
        settled(again.get());
        return again;
    }

    private static void saves() {
        try {
            java.lang.reflect.Field saves = MessageCompose.class.getDeclaredField("SAVES");
            saves.setAccessible(true);
            ((java.util.concurrent.ExecutorService) saves.get(null))
                    .submit(() -> {})
                    .get(20, TimeUnit.SECONDS);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private void settled(MainActivity host) {
        for (int round = 0; round < 3; round++) {
            saves();
            KeptMessage.forget(context, "nobody@example.org");
            try {
                host.interactive.submit(() -> {}).get(20, TimeUnit.SECONDS);
                UnsentMessageTest.saves().submit(() -> {}).get(20, TimeUnit.SECONDS);
                host.io.submit(() -> {}).get(20, TimeUnit.SECONDS);
            } catch (Exception error) {
                throw new AssertionError(error);
            }
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private void passing(MainActivity host) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
        settled(host);
    }

    private static void write(MainActivity host) {
        host.compose.open();
        ((ChipField) host.findViewById(R.id.compose_to)).set("ann@example.org");
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
    }

    /** Presses the paperclip; answers what it asked the phone. */
    private static Intent press(MainActivity host) {
        host.findViewById(R.id.compose_attach).performClick();
        return shadowOf(host).getNextStartedActivityForResult().intent;
    }

    private static void answer(MainActivity host, Intent asked, Uri... picked) {
        Intent data = new Intent();
        if (picked.length == 1) {
            data.setData(picked[0]);
        } else {
            ClipData clip = ClipData.newRawUri("", picked[0]);
            for (int index = 1; index < picked.length; index++) {
                clip.addItem(new ClipData.Item(picked[index]));
            }
            data.setClipData(clip);
        }
        shadowOf(host).receiveResult(asked, Activity.RESULT_OK, data);
    }

    private static void attach(MainActivity host, Uri... picked) {
        answer(host, press(host), picked);
        added(host);
    }

    /** What the rows under the subject say, `name, state`. */
    private static List<String> rows(MainActivity host) {
        ViewGroup list = host.findViewById(R.id.compose_files);
        List<String> rows = new ArrayList<>();
        for (int index = 0; index < list.getChildCount(); index++) {
            View row = list.getChildAt(index);
            TextView name = row.findViewById(R.id.compose_file_name);
            TextView state = row.findViewById(R.id.compose_file_state);
            rows.add(name.getText() + ", " + state.getText());
        }
        return rows;
    }

    private static void remove(MainActivity host, int row) {
        ((ViewGroup) host.findViewById(R.id.compose_files))
                .getChildAt(row)
                .findViewById(R.id.compose_file_remove)
                .performClick();
    }

    /** Lets the picked files come in. */
    private static void added(MainActivity host) {
        for (int turn = 0; turn < 2_000; turn++) {
            shadowOf(Looper.getMainLooper()).idle();
            if (rows(host).stream().noneMatch(row -> row.endsWith("Adding…"))) {
                return;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException error) {
                throw new AssertionError(error);
            }
        }
        throw new AssertionError("still coming in: " + rows(host));
    }

    private static void press(int button) {
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("a dialog asks", dialog);
        dialog.getButton(button).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void open(MainActivity host, MailStore.StoredMessage draft) {
        host.compose.openDraft(draft);
        settled(host);
    }

    /** The files a stored message carries, `name, size`. */
    private List<String> carried(byte[] source) {
        List<String> files = new ArrayList<>();
        for (MessageBody.Attachment file : new MailClient().parseMessage(source).attachments()) {
            files.add(file.name() + ", " + file.size());
        }
        return files;
    }

    /** The directories of messages' files left on the phone. */
    private int directories() {
        File[] left = new File(context.getFilesDir(), "compose").listFiles();
        return left == null ? 0 : left.length;
    }

    @Test
    public void pickedFilesAreSavedAndComeBack() throws Exception {
        MainActivity host = start().get();
        write(host);
        attach(host, PDF, NOTES);
        assertEquals(List.of("report.pdf, 6 B", "notes.txt, 7 B"), rows(host));
        host.compose.saveDraft();
        settled(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals("marked in the list", (Integer) 1, listed("Drafts").get(0).attachment);

        ShadowDialog.reset();
        host.compose.close();
        settled(host);
        assertNull("saved, nothing asked", ShadowDialog.getLatestDialog());
        assertEquals("nothing left behind", 0, directories());

        open(host, listed("Drafts").get(0));
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals(List.of("report.pdf, 6 B", "notes.txt, 7 B"), rows(host));
        host.compose.close();
        settled(host);
        assertNull("read, nothing asked", ShadowDialog.getLatestDialog());

        open(host, listed("Drafts").get(0));
        remove(host, 1);
        assertEquals(List.of("report.pdf, 6 B"), rows(host));
        host.compose.close();
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(1, listed("Drafts").size());
        open(host, listed("Drafts").get(0));
        assertEquals(List.of("report.pdf, 6 B"), rows(host));
    }

    @Test
    public void sendingCarriesTheFilesAndLeavesNone() throws Exception {
        MainActivity host = start().get();
        write(host);
        attach(host, PDF, NOTES);
        host.compose.send();
        settled(host);
        Outbox.Outgoing waiting = store().outbox().outgoing(JANE).get(0);
        assertEquals(List.of("report.pdf, 6", "notes.txt, 7"), carried(waiting.source()));
        MailStore.StoredMessage copy =
                store().message(store().collectionOf(JANE, "Sent"), waiting.messageId);
        assertEquals("its copy is marked", (Integer) 1, copy.attachment);
        assertEquals(0, directories());
    }

    @Test
    public void aTapOpensTheBytesPicked() throws Exception {
        MainActivity host = start().get();
        write(host);
        attach(host, PDF);
        ((ViewGroup) host.findViewById(R.id.compose_files)).getChildAt(0).performClick();
        settled(host);
        Intent opened = shadowOf(host).getNextStartedActivity();
        assertEquals(Intent.ACTION_VIEW, opened.getAction());
        File copy = org.pimalaya.file.OpenedCopies.fileOf(context, opened.getData());
        assertArrayEquals(BYTES, Files.readAllBytes(copy.toPath()));
    }

    @Test
    public void aCrashKeepsTheFiles() throws Exception {
        MainActivity host = start().get();
        write(host);
        attach(host, PDF);
        passing(host);
        MainActivity again = startAgain(null).get();
        assertEquals(0, directories());
        open(again, listed("Drafts").get(0));
        assertEquals(List.of("report.pdf, 6 B"), rows(again));
    }

    @Test
    public void aRotationKeepsTheFilesAndThoseComingIn() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        int[] opened = new int[1];
        document(
                NOTES,
                () -> {
                    opened[0]++;
                    return new Held(held);
                });
        ActivityController<MainActivity> controller = start();
        write(controller.get());
        attach(controller.get(), PDF);
        answer(controller.get(), press(controller.get()), NOTES);
        controller.recreate();
        MainActivity host = controller.get();
        assertEquals(2, rows(host).size());
        assertEquals("report.pdf, 6 B", rows(host).get(0));
        held.countDown();
        added(host);
        assertEquals(List.of("report.pdf, 6 B", "notes.txt, 1 B"), rows(host));
        assertEquals("copied once", 1, opened[0]);
    }

    /** One byte, once let through. */
    private static final class Held extends InputStream {
        private final CountDownLatch gate;
        private boolean read;

        Held(CountDownLatch gate) {
            this.gate = gate;
        }

        @Override
        public int read() throws IOException {
            try {
                gate.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException error) {
                throw new IOException(error);
            }
            boolean first = !read;
            read = true;
            return first ? 'x' : -1;
        }
    }

    @Test
    public void nothingGoesWithoutTheFileComingIn() {
        CountDownLatch held = new CountDownLatch(1);
        document(NOTES, () -> new Held(held));
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        write(host);
        answer(host, press(host), NOTES);

        host.compose.send();
        host.compose.saveDraft();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
        host.compose.close();
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(context.getString(R.string.compose_attach_wait), ShadowToast.getTextOfLatestToast());
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals(0, store().outbox().outgoing().size());
        assertEquals(0, listed("Drafts").size());

        controller.pause().stop();
        settled(host);
        assertEquals("not without it", 0, listed("Drafts").size());
        held.countDown();
        added(host);
        settled(host);
        assertEquals("saved once it is in", 1, listed("Drafts").size());
        assertEquals((Integer) 1, listed("Drafts").get(0).attachment);
    }

    @Test
    public void aFileComingInIsTakenOut() {
        CountDownLatch held = new CountDownLatch(1);
        document(NOTES, () -> new Held(held));
        MainActivity host = start().get();
        host.compose.open();
        answer(host, press(host), NOTES);
        remove(host, 0);
        held.countDown();
        assertEquals(List.of(), rows(host));
        ShadowDialog.reset();
        host.compose.close();
        assertNull("nothing to lose", ShadowDialog.getLatestDialog());
        assertEquals(Panels.MAIL, host.screen);
    }

    @Test
    public void aFileTooBigOrUnreadableIsRefused() {
        document(
                PDF,
                () ->
                        new InputStream() {
                            private long left = 25L * 1024 * 1024 + 1;

                            @Override
                            public int read() {
                                return left-- > 0 ? 0 : -1;
                            }

                            @Override
                            public int read(byte[] into, int at, int length) {
                                int read = (int) Math.min(left, length);
                                left -= read;
                                return read == 0 ? -1 : read;
                            }
                        });
        document(
                NOTES,
                () ->
                        new InputStream() {
                            @Override
                            public int read() throws IOException {
                                throw new IOException("gone");
                            }
                        });
        MainActivity host = start().get();
        write(host);
        attach(host, PDF);
        assertEquals(
                context.getString(R.string.compose_attach_too_big, "report.pdf"),
                ShadowToast.getTextOfLatestToast());
        attach(host, NOTES);
        assertEquals(
                context.getString(R.string.compose_attach_failed, "notes.txt"),
                ShadowToast.getTextOfLatestToast());
        assertEquals(List.of(), rows(host));
    }

    /** The app stopped while the picker was open over a blank message. */
    @Test
    public void theComposerIsBackAfterAStopUnderThePicker() throws Exception {
        for (boolean cancelled : new boolean[] {false, true}) {
            ActivityController<MainActivity> controller = start();
            controller.get().compose.open();
            Intent asked = press(controller.get());
            Bundle state = new Bundle();
            controller.pause().stop().saveInstanceState(state);
            settled(controller.get());

            ActivityController<MainActivity> again = startAgain(state);
            MainActivity host = again.get();
            assertEquals(Panels.COMPOSE, host.screen);
            Intent data = new Intent().setData(PDF);
            host.onActivityResult(
                    MessageCompose.REQUEST_ATTACH,
                    cancelled ? Activity.RESULT_CANCELED : Activity.RESULT_OK,
                    cancelled ? null : data);
            added(host);
            assertEquals(cancelled ? List.of() : List.of("report.pdf, 6 B"), rows(host));
            ShadowDialog.reset();
            host.compose.close();
            if (cancelled) {
                assertNull("nothing typed, nothing asked", ShadowDialog.getLatestDialog());
            } else {
                press(DialogInterface.BUTTON_NEUTRAL);
            }
            settled(host);
            assertEquals(0, listed("Drafts").size());
            assertEquals(0, directories());
            assertNotNull(asked);
        }
    }

    /** As it read when it opened, a message kept for the picker is no draft. */
    @Test
    public void aCrashUnderThePickerSavesNothingNobodyTyped() {
        ActivityController<MainActivity> controller = start();
        write(controller.get());
        attach(controller.get(), PDF);
        controller.get().compose.saveDraft();
        settled(controller.get());
        controller.get().compose.close();
        settled(controller.get());
        String saved = listed("Drafts").get(0).id;

        for (boolean blank : new boolean[] {true, false}) {
            MainActivity host = controller.get();
            if (blank) {
                host.compose.open();
            } else {
                open(host, listed("Drafts").get(0));
            }
            press(host);
            controller.pause().stop();
            settled(host);
            assertTrue(new File(context.getFilesDir(), "unsent-message.json").exists());
            controller = startAgain(null);
            assertEquals(Panels.MAIL, controller.get().screen);
            assertEquals(1, listed("Drafts").size());
            assertEquals("the same version", saved, listed("Drafts").get(0).id);
            assertFalse(new File(context.getFilesDir(), "unsent-message.json").exists());
        }
    }

    @Test
    public void thePickerIsNoLeaving() {
        ActivityController<MainActivity> controller = start();
        write(controller.get());
        press(controller.get());
        controller.pause().stop();
        settled(controller.get());
        assertEquals("not autosaved", 0, listed("Drafts").size());
        controller.restart().resume().pause().stop();
        settled(controller.get());
        assertEquals("left for good", 1, listed("Drafts").size());
    }

    @Test
    public void whatACrashLeftIsSweptButForTheMessageKept() throws Exception {
        File stale = new File(context.getFilesDir(), "compose/stale");
        assertTrue(stale.mkdirs());
        Files.write(new File(stale, "part").toPath(), BYTES);
        MainActivity host = start().get();
        settled(host);
        assertFalse(stale.exists());

        write(host);
        attach(host, PDF);
        settled(host);
        assertEquals(1, directories());
    }

    /** Its copy ends after the old screen kept the message, before it is gone. */
    @Test
    public void aFileComingInWhileTheScreenGoesIsNotLost() {
        CountDownLatch held = new CountDownLatch(1);
        document(NOTES, () -> new Held(held));
        ActivityController<MainActivity> controller = start();
        write(controller.get());
        answer(controller.get(), press(controller.get()), NOTES);
        controller.pause();
        assertEquals(
                "the copy is where a start sweeps",
                0,
                context.getCacheDir().listFiles((dir, name) -> name.startsWith("attaching")).length);
        held.countDown();
        added(controller.get());
        controller.recreate();
        assertEquals(List.of("notes.txt, 1 B"), rows(controller.get()));
    }

    @Test
    public void nothingIsSavedOrUploadedUnderThePicker() {
        CountDownLatch held = new CountDownLatch(1);
        document(NOTES, () -> new Held(held));
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        write(host);
        host.compose.saveDraft();
        settled(host);
        String saved = listed("Drafts").get(0).id;
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        jobs.cancelAll();

        answer(host, press(host), NOTES);
        press(host);
        controller.pause().stop();
        held.countDown();
        added(host);
        settled(host);
        assertEquals("no version without the next file", saved, listed("Drafts").get(0).id);
        assertNull("not uploaded", jobs.getPendingJob(MailUpload.JOB));

        controller.restart().resume().pause().stop();
        settled(host);
        assertEquals((Integer) 1, listed("Drafts").get(0).attachment);
        assertNotNull("left for good", jobs.getPendingJob(MailUpload.JOB));
    }

    /** A capture from another app leaves the composer open under another panel. */
    @Test
    public void aDraftNotOpenedAfterAllLeavesNoFile() {
        MainActivity host = start().get();
        write(host);
        attach(host, PDF);
        host.compose.saveDraft();
        settled(host);
        host.compose.close();
        settled(host);

        write(host);
        host.show(Panels.MAIL);
        open(host, listed("Drafts").get(0));
        press(DialogInterface.BUTTON_NEGATIVE);
        settled(host);
        assertEquals(0, directories());
        open(host, listed("Drafts").get(0));
        ((AlertDialog) ShadowDialog.getLatestDialog()).cancel();
        settled(host);
        assertEquals(0, directories());
    }
}
