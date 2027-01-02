package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Calendar;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.MessageBody;
import org.pimalaya.mail.Incoming;
import org.pimalaya.mail.KeptMessage;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MessageCompose;
import org.pimalaya.setup.CalendarPage;
import org.pimalaya.trash.DeletedItemsPage;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Messages begun elsewhere: a forward, files shared, a mail link. */
@RunWith(RobolectricTestRunner.class)
public class HandedOverTest {
    private static final String JANE = "jane@example.org";

    private static final Uri NOTES = Uri.parse("content://docs/notes.txt");

    /** A PDF, one sent inline, a picture the HTML draws and another message. */
    private static final String FILES =
            """
            From: Ann <ann@example.org>
            To: jane@example.org
            Subject: Plans
            Message-ID: <plans@example.org>
            Date: Mon, 5 Jan 2026 09:00:00 +0000
            Content-Type: multipart/mixed; boundary=m

            --m
            Content-Type: multipart/related; boundary=r

            --r
            Content-Type: text/html

            <p>See <b>it</b> <img src="cid:pic@x"></p>
            --r
            Content-Type: image/png
            Content-ID: <pic@x>
            Content-Disposition: inline

            png
            --r--
            --m
            Content-Type: application/pdf; name="a.pdf"
            Content-Disposition: attachment; filename="a.pdf"
            Content-Transfer-Encoding: base64

            AAEC
            --m
            Content-Type: application/pdf; name="inline.pdf"
            Content-Disposition: inline; filename="inline.pdf"

            pdf
            --m--
            """
                    .replace("\n", "\r\n");

    private Context context;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        connect(JANE);
        shadowOf(context.getContentResolver())
                .registerInputStreamSupplier(
                        NOTES, () -> new ByteArrayInputStream("one\ntwo".getBytes()));
    }

    private void connect(String email) {
        new SecureStore(context)
                .connect(
                        email,
                        PimDomain.MAIL,
                        "imaps://imap.example.org:993",
                        "smtps://smtp.example.org:465",
                        AccountCredential.password(email, "secret"));
        store().replaceMailboxes(
                email,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Trash", "trash")));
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

    private void settled(MainActivity host) {
        for (int round = 0; round < 4; round++) {
            try {
                java.lang.reflect.Field saves = MessageCompose.class.getDeclaredField("SAVES");
                saves.setAccessible(true);
                ((java.util.concurrent.ExecutorService) saves.get(null))
                        .submit(() -> {})
                        .get(20, TimeUnit.SECONDS);
                KeptMessage.forget(context, "nobody@example.org");
                host.interactive.submit(() -> {}).get(20, TimeUnit.SECONDS);
                UnsentMessageTest.saves().submit(() -> {}).get(20, TimeUnit.SECONDS);
                host.io.submit(() -> {}).get(20, TimeUnit.SECONDS);
            } catch (Exception error) {
                throw new AssertionError(error);
            }
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    /** Lets the files come in. */
    private void added(MainActivity host) {
        for (int turn = 0; turn < 1_000; turn++) {
            settled(host);
            if (rows(host).stream().noneMatch(row -> row.endsWith("Adding…"))) {
                return;
            }
        }
        throw new AssertionError("still coming in: " + rows(host));
    }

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

    private static void press(int button) {
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("a dialog asks", dialog);
        dialog.getButton(button).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static String field(MainActivity host, int id) {
        return ((EditText) host.findViewById(id)).getText().toString();
    }

    private static String to(MainActivity host) {
        return ((ChipField) host.findViewById(R.id.compose_to)).value();
    }

    private int directories() {
        File[] left = new File(context.getFilesDir(), "compose").listFiles();
        return left == null ? 0 : left.length;
    }

    private static Intent share(Uri... files) {
        return new Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_SUBJECT, "Shared")
                .putExtra(Intent.EXTRA_TEXT, "a*b*c")
                .putParcelableArrayListExtra(
                        Intent.EXTRA_STREAM, new ArrayList<>(List.of(files)));
    }

    private static Intent link(String link) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(link));
    }

    /** Another app hands {@code intent} over; what it brings up. */
    private Intent handOver(Intent intent) {
        ShareActivity way = Robolectric.buildActivity(ShareActivity.class, intent).create().get();
        assertTrue("it shows nothing", way.isFinishing());
        return shadowOf(way).getNextStartedActivity();
    }

    /** Handed over with the app on another screen, which comes up again. */
    private void arrive(ActivityController<MainActivity> controller, Intent intent) {
        controller.pause().stop();
        controller.newIntent(handOver(intent));
        controller.restart().start().resume();
        added(controller.get());
    }

    private MailStore.StoredMessage received(String source) {
        try {
            return MailFixtures.filed(
                    context, App.of(context).pimdir(), JANE, "plans", source.getBytes());
        } catch (org.json.JSONException error) {
            throw new AssertionError(error);
        }
    }

    private void read(MainActivity host, MailStore.StoredMessage message) {
        host.compose.uncover.run();
        host.messageView.open(message);
        settled(host);
    }

    private static void forward(MainActivity host) {
        View button = described(host.findViewById(android.R.id.content), R.string.message_forward);
        assertNotNull("a forward button", button);
        button.performClick();
    }

    private static View described(View view, int text) {
        if (view.getContext().getString(text).contentEquals(
                view.getContentDescription() == null ? "" : view.getContentDescription())) {
            return view;
        }
        for (int at = 0; view instanceof ViewGroup group && at < group.getChildCount(); at++) {
            View found = described(group.getChildAt(at), text);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Test
    public void aForwardTakesEveryFile() {
        MainActivity host = start().get();
        read(host, received(FILES));
        ViewGroup badges = host.findViewById(R.id.message_view_attachments);
        assertNotNull(text(badges, "a.pdf"));
        assertNotNull("sent inline, listed too", text(badges, "inline.pdf"));
        assertNull("drawn in the text", text(badges, "image.png"));

        forward(host);
        settled(host);
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals(List.of("image.png, 3 B", "a.pdf, 3 B", "inline.pdf, 3 B"), rows(host));
        assertEquals(1, directories());

        ShadowDialog.reset();
        host.compose.close();
        settled(host);
        assertNull("as it opened, nothing asked", ShadowDialog.getLatestDialog());
        assertEquals(0, directories());

        read(host, listed("INBOX").get(0));
        forward(host);
        settled(host);
        ((ChipField) host.findViewById(R.id.compose_to)).set("bob@example.org");
        host.compose.send();
        settled(host);
        byte[] sent = store().outbox().outgoing(JANE).get(0).source();
        List<String> names = new ArrayList<>();
        for (MessageBody.Attachment file : new MailClient().parseMessage(sent).attachments()) {
            names.add(file.name() + " " + file.mime() + " " + file.size());
        }
        assertEquals(
                List.of(
                        "image.png image/png 3",
                        "a.pdf application/pdf 3",
                        "inline.pdf application/pdf 3"),
                names);
    }

    private static TextView text(View view, String start) {
        if (view instanceof TextView text && text.getText().toString().startsWith(start)) {
            return text;
        }
        for (int at = 0; view instanceof ViewGroup group && at < group.getChildCount(); at++) {
            TextView found = text(group.getChildAt(at), start);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Test
    public void aReplyTakesNoFile() {
        MainActivity host = start().get();
        read(host, received(FILES));
        described(host.findViewById(android.R.id.content), R.string.message_reply).performClick();
        settled(host);
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals(List.of(), rows(host));
    }

    /** With no body to read and no network, no forward that looks whole. */
    @Test
    public void aForwardOfAMessageNotOnThePhoneSaysSo() {
        MainActivity host = start().get();
        MailStore.StoredMessage message = received(FILES);
        File body = MailFixtures.bodyOf(store(), message);
        assertTrue(body.delete());
        read(host, message);
        ShadowToast.reset();
        forward(host);
        settled(host);
        assertEquals(Panels.MESSAGE, host.screen);
        assertNotNull(ShadowToast.getTextOfLatestToast());
        assertEquals(0, directories());
    }

    @Test
    public void aForwardLeftBeforeItIsMadeOpensNothing() {
        MainActivity host = start().get();
        read(host, received(FILES));
        forward(host);
        host.messageView.leave();
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(0, directories());
    }

    @Test
    public void theReaderDrawsItsOwnPicturesAlone() throws Exception {
        MainActivity host = start().get();
        read(host, received(FILES));
        WebView view = (WebView) ((FrameLayout) host.findViewById(R.id.message_view_body)).getChildAt(0);
        assertTrue("remote ones blocked", view.getSettings().getBlockNetworkLoads());
        WebResourceResponse picture = asked(view, "cid:pic%40x", false);
        assertEquals("image/png", picture.getMimeType());
        assertEquals("png", new String(picture.getData().readAllBytes()));
        for (String other : new String[] {"cid:none", "https://x.example/a.png", "file:///etc/hosts"}) {
            assertEquals(other, 404, asked(view, other, false).getStatusCode());
        }
        assertNull("the message itself", asked(view, "data:text/html,x", true));
    }

    private static WebResourceResponse asked(WebView view, String url, boolean main) {
        return shadowOf(view)
                .getWebViewClient()
                .shouldInterceptRequest(
                        view,
                        new WebResourceRequest() {
                            @Override
                            public Uri getUrl() {
                                return Uri.parse(url);
                            }

                            @Override
                            public boolean isForMainFrame() {
                                return main;
                            }

                            @Override
                            public boolean isRedirect() {
                                return false;
                            }

                            @Override
                            public boolean hasGesture() {
                                return false;
                            }

                            @Override
                            public String getMethod() {
                                return "GET";
                            }

                            @Override
                            public Map<String, String> getRequestHeaders() {
                                return Map.of();
                            }
                        });
    }

    @Test
    public void filesSharedOpenAMessageOnce() {
        ActivityController<MainActivity> controller = start();
        arrive(controller, share(NOTES));
        MainActivity host = controller.get();
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals(List.of("notes.txt, 7 B"), rows(host));
        assertEquals("Shared", field(host, R.id.compose_subject));
        assertEquals("as it reads", "a*b*c", field(host, R.id.compose_body));

        controller.recreate();
        host = controller.get();
        added(host);
        assertEquals("not again", List.of("notes.txt, 7 B"), rows(host));
        host.compose.close();
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertEquals(0, directories());
        controller.pause().stop().restart().start().resume();
        settled(host);
        assertEquals("nor coming back", Panels.MAIL, host.screen);
    }

    /** The app not started yet, a crash having left a message in it. */
    @Test
    public void aShareThatStartsTheAppLosesNoMessage() {
        ActivityController<MainActivity> first = start();
        first.get().compose.open();
        ((EditText) first.get().findViewById(R.id.compose_subject)).setText("Lunch");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4));
        settled(first.get());
        App.of(context).state.writers.clear();

        handOver(share(NOTES));
        MainActivity host = start().get();
        added(host);
        assertEquals(1, listed("Drafts").size());
        assertEquals("Lunch", listed("Drafts").get(0).subject);
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals("Shared", field(host, R.id.compose_subject));
        assertEquals(List.of("notes.txt, 7 B"), rows(host));
    }

    /** As the message before it is autosaved once the app is left. */
    @Test
    public void aMessageOpenIsKeptBeforeTheSharedOne() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        arrive(controller, share(NOTES));
        assertEquals(1, listed("Drafts").size());
        assertEquals("Lunch", listed("Drafts").get(0).subject);
        assertEquals("Shared", field(host, R.id.compose_subject));
        assertEquals(List.of("notes.txt, 7 B"), rows(host));
    }

    /** With no drafts mailbox its writer is asked, again after a rotation. */
    @Test
    public void aShareWaitsForTheAnswerAboutTheMessageOpen() {
        store().replaceMailboxes(JANE, List.of(new Mailbox("INBOX", "inbox")));
        for (boolean taken : new boolean[] {false, true}) {
            ShadowDialog.reset();
            ActivityController<MainActivity> controller = start();
            controller.get().compose.open();
            ((EditText) controller.get().findViewById(R.id.compose_subject)).setText("Lunch");
            arrive(controller, share(NOTES));
            assertEquals("Lunch", field(controller.get(), R.id.compose_subject));
            assertNotNull(ShadowDialog.getLatestDialog());

            ShadowDialog.reset();
            controller.recreate();
            MainActivity host = controller.get();
            settled(host);
            assertEquals("Lunch", field(host, R.id.compose_subject));
            press(taken ? DialogInterface.BUTTON_POSITIVE : DialogInterface.BUTTON_NEGATIVE);
            added(host);
            assertEquals(taken ? "Shared" : "Lunch", field(host, R.id.compose_subject));
            assertNull("decided", App.of(context).state.incoming);
            controller.pause().stop().destroy();
            App.of(context).state.writers.clear();
            new File(context.getFilesDir(), "unsent-message.json").delete();
        }
    }

    @Test
    public void aLinkLeftAsItOpenedAsksNothing() {
        ActivityController<MainActivity> controller = start();
        arrive(controller, link("mailto:ann@example.org?subject=Hi&body=1.%20one%0D%0A_two_"));
        MainActivity host = controller.get();
        assertEquals("ann@example.org", to(host));
        assertEquals("1. one\n_two_", field(host, R.id.compose_body));
        ShadowDialog.reset();
        controller.recreate();
        host = controller.get();
        settled(host);
        assertEquals("1. one\n_two_", field(host, R.id.compose_body));
        host.compose.close();
        settled(host);
        assertNull(ShadowDialog.getLatestDialog());
        assertEquals(0, listed("Drafts").size());
        assertEquals("nothing sent", 0, store().outbox().outgoing().size());
    }

    /** Each refused one is told, the message opening with the rest. */
    @Test
    public void whatIsNotTheOtherAppsIsRefused() {
        ActivityController<MainActivity> controller = start();
        String own = context.getPackageName() + ".files";
        arrive(
                controller,
                share(Uri.parse("file:///data/data/x"), Uri.parse("content://" + own + "/1/a"), NOTES));
        assertEquals(List.of("notes.txt, 7 B"), rows(controller.get()));
        assertEquals(
                context.getResources().getQuantityString(R.plurals.compose_shared_refused, 2, 2),
                ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void whereTheMessageOpensNothingCoversIt() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.findViewById(R.id.drawer_settings).performClick();
        assertEquals(Panels.SETTINGS, host.screen);
        arrive(controller, link("mailto:ann@example.org"));
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals(View.INVISIBLE, host.findViewById(R.id.overlay_settings).getVisibility());
        host.onBackPressed();
        assertEquals(Panels.MAIL, host.screen);
    }

    /** Turned down, the files of a message that was to open go. */
    @Test
    public void withSeveralAccountsTheSenderIsAskedOnce() {
        connect("joe@example.org");
        ActivityController<MainActivity> controller = start();
        arrive(controller, share(NOTES));
        AlertDialog asked = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(asked.isShowing());
        int dialogs = ShadowDialog.getShownDialogs().size();
        controller.pause().resume();
        settled(controller.get());
        assertEquals("not twice", dialogs, ShadowDialog.getShownDialogs().size());
        asked.cancel();
        settled(controller.get());
        assertNull(App.of(context).state.incoming);
        assertEquals(0, directories());
        assertEquals(Panels.MAIL, controller.get().screen);
    }

    /** The message before it is gone: nothing is typed into what shows it. */
    @Test
    public void turningDownTheSenderLeavesTheComposer() {
        connect("joe@example.org");
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.compose.open();
        pickFirst();
        settled(host);
        assertEquals(Panels.COMPOSE, host.screen);
        arrive(controller, share(NOTES));
        AlertDialog asked = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(asked.isShowing());
        asked.cancel();
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
    }

    /** The sender still being asked for, a newer link is the one opened. */
    @Test
    public void aNewerLinkTakesThePlaceOfOneAskingWhoSends() {
        connect("joe@example.org");
        ActivityController<MainActivity> controller = start();
        arrive(controller, link("mailto:first@example.org"));
        AlertDialog first = (AlertDialog) ShadowDialog.getLatestDialog();
        arrive(controller, link("mailto:second@example.org"));
        AlertDialog second = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(!first.isShowing() && second.isShowing());
        pickFirst();
        settled(controller.get());
        assertEquals("second@example.org", to(controller.get()));
        assertNull(App.of(context).state.incoming);
    }

    /** In a split screen the app is not stopped, and its question stays. */
    @Test
    public void aNewerLinkTakesThePlaceOfOneAskingWhetherTheOpenMessageMayGo() {
        store().replaceMailboxes(JANE, List.of(new Mailbox("INBOX", "inbox")));
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        handOver(link("mailto:first@example.org"));
        controller.pause().resume();
        AlertDialog first = (AlertDialog) ShadowDialog.getLatestDialog();
        controller.pause().resume();
        assertEquals("asked once", first, ShadowDialog.getLatestDialog());
        handOver(link("mailto:second@example.org"));
        controller.pause().resume();
        AlertDialog second = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(!first.isShowing() && second.isShowing());
        second.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        settled(host);
        assertEquals("second@example.org", to(host));
        assertNull(App.of(context).state.incoming);
    }

    @Test
    public void aTextWaitsForAnErrorToBeRead() {
        ActivityController<MainActivity> controller = start();
        controller.get().showError(new Exception("boom"), R.string.compose_draft_failed);
        AlertDialog error = (AlertDialog) ShadowDialog.getLatestDialog();
        arrive(
                controller,
                new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "Milk"));
        assertEquals(error, ShadowDialog.getLatestDialog());
        assertNotNull(App.of(context).state.incoming);
        error.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        settled(controller.get());
        assertNotEquals(error, ShadowDialog.getLatestDialog());
        assertNull(App.of(context).state.incoming);
    }

    /** The mailboxes of an account are picked over the account's own page. */
    @Test
    public void nothingCoversItFromAPageOverAPage() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.openAccountsDrawer();
        ((ViewGroup) host.findViewById(R.id.home_container)).getChildAt(0).performClick();
        settled(host);
        assertEquals(Panels.ACCOUNT, host.screen);
        shadowOf((android.widget.ListView) host.findViewById(R.id.account_list)).populateItems();
        View row =
                text(
                        host.findViewById(R.id.overlay_account),
                        context.getString(R.string.subscribed_mailboxes));
        while (!row.hasOnClickListeners()) {
            row = (View) row.getParent();
        }
        row.performClick();
        settled(host);
        assertEquals(Panels.FILTER, host.screen);

        arrive(controller, link("mailto:ann@example.org"));
        assertEquals(Panels.COMPOSE, host.screen);
        for (int page : new int[] {R.id.overlay_filter, R.id.overlay_account}) {
            assertEquals(View.INVISIBLE, host.findViewById(page).getVisibility());
        }
    }

    /** Takes the first choice of the picker on screen. */
    private static void pickFirst() {
        AlertDialog picker = (AlertDialog) ShadowDialog.getLatestDialog();
        tap(((ViewGroup) picker.findViewById(R.id.picker_rows)).getChildAt(0));
    }

    /** Opens a new task and names it, which is a change to lose. */
    private void writeTask(MainActivity host) {
        new EventStore(context, App.of(context).pimdir())
                .replaceCalendars(
                        JANE,
                        List.of(
                                new Calendar(
                                        "cal", "Home", "https://dav.example.org/cal/", "", null,
                                        "", true, true)));
        host.taskPage.openNew(Panels.TASKS);
        settled(host);
        type(host.findViewById(R.id.task_page), R.string.event_field_summary, "Milk");
        assertEquals(Panels.TASK, host.screen);
    }

    private void type(View page, int label, String value) {
        tap(text(page, context.getString(label)));
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        input(dialog.getWindow().getDecorView()).setText(value);
        press(DialogInterface.BUTTON_POSITIVE);
    }

    private static void tap(View view) {
        View row = view;
        while (!row.hasOnClickListeners()) {
            row = (View) row.getParent();
        }
        row.performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static EditText input(View view) {
        if (view instanceof EditText input) {
            return input;
        }
        for (int at = 0; view instanceof ViewGroup group && at < group.getChildCount(); at++) {
            EditText found = input(group.getChildAt(at));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** A page with changes on it is left for the composer only when told to. */
    @Test
    public void aPageWithChangesIsAskedAboutBeforeTheComposerOpens() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        writeTask(host);

        ShadowDialog.reset();
        arrive(controller, link("mailto:ann@example.org"));
        arrive(controller, link("mailto:bob@example.org"));
        assertEquals("asked first", Panels.TASK, host.screen);
        assertEquals("asked once", 1, ShadowDialog.getShownDialogs().size());
        press(DialogInterface.BUTTON_NEGATIVE);
        assertEquals(Panels.TASK, host.screen);
        assertNull("turned down", App.of(context).state.incoming);

        arrive(controller, link("mailto:ann@example.org"));
        arrive(controller, link("mailto:bob@example.org"));
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals("the latest", "bob@example.org", to(host));
        assertNull(App.of(context).state.incoming);
    }

    /** Settings raised over the page hide its changes, and lose them no less. */
    @Test
    public void aPageUnderAnotherIsAskedAboutToo() throws Exception {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        writeTask(host);
        calendarPage(host).open(JANE, null);
        settled(host);
        ShadowDialog.reset();

        arrive(controller, link("mailto:ann@example.org"));
        assertEquals("asked for the task", 1, ShadowDialog.getShownDialogs().size());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.COMPOSE, host.screen);
        assertEquals(
                "nothing over the composer",
                View.INVISIBLE,
                host.findViewById(R.id.overlay_calendar_page).getVisibility());
    }

    /** The drawer's mailboxes leave a page as the navigation does. */
    @Test
    public void aMailboxOfTheDrawerAsksBeforeDroppingChanges() {
        MainActivity host = start().get();
        writeTask(host);
        host.openAccountsDrawer();
        tap(text(host.findViewById(R.id.home_container), "Inbox"));
        settled(host);

        assertEquals(Panels.TASK, host.screen);
        press(DialogInterface.BUTTON_POSITIVE);
        assertEquals(Panels.MAIL, host.screen);
    }

    /** A message being written is left for a mailbox of the drawer once asked about. */
    @Test
    public void aMailboxOfTheDrawerAsksBeforeLeavingTheComposer() {
        MainActivity host = start().get();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        assertEquals(Panels.COMPOSE, host.screen);
        assertTrue(host.compose.isWriting());
        ShadowDialog.reset();

        host.openAccountsDrawer();
        tap(text(host.findViewById(R.id.home_container), "Inbox"));
        settled(host);

        assertNotNull("asks before leaving the composer", ShadowDialog.getLatestDialog());
        assertEquals(Panels.COMPOSE, host.screen);
        press(DialogInterface.BUTTON_NEGATIVE);
        assertEquals("cancelled", Panels.COMPOSE, host.screen);
        assertTrue(host.compose.isWriting());

        host.openAccountsDrawer();
        tap(text(host.findViewById(R.id.home_container), "Inbox"));
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
        assertFalse("let go", host.compose.isWriting());
    }

    /** So it is for a message read from Deleted items, which leaves to the list. */
    @Test
    public void aDeletedMessageReadOverTheComposerAsksBeforeLeavingIt() throws Exception {
        MailStore.StoredMessage message = received(FILES);
        MainActivity host = start().get();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        assertEquals(Panels.COMPOSE, host.screen);
        DeletedItemsPage deleted = (DeletedItemsPage) held(host, "deletedPage");
        deleted.open();
        settled(host);
        ShadowDialog.reset();

        java.lang.reflect.Method read =
                MainActivity.class.getDeclaredMethod("readDeleted", MailStore.StoredMessage.class);
        read.setAccessible(true);
        read.invoke(host, message);

        assertNotNull("asks before leaving the composer", ShadowDialog.getLatestDialog());
        assertEquals(Panels.DELETED, host.screen);
        press(DialogInterface.BUTTON_NEUTRAL);
        settled(host);
        assertEquals(Panels.MESSAGE, host.screen);
        assertFalse("let go", host.compose.isWriting());
        host.onBackPressed();
        settled(host);
        assertEquals(Panels.DELETED, host.screen);
        host.onBackPressed();
        settled(host);
        assertEquals("not the composer, blank", Panels.MAIL, host.screen);
    }

    /** A message being queued is left by its send alone, which would come back over the tasks. */
    @Test
    public void aWidgetDuringASendWaitsForNothingAndMovesNothing() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        arrive(controller, link("mailto:ann@example.org?subject=Lunch"));
        settled(host);
        assertEquals(Panels.COMPOSE, host.screen);
        synchronized (App.of(context).pimdir().locks().store) {
            host.compose.send();
            assertFalse("queued", host.compose.isWriting());
            controller.newIntent(new Intent(MainActivity.ACTION_NEXT));
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Panels.COMPOSE, host.screen);
        }
        settled(host);
        assertEquals(Panels.MAIL, host.screen);
    }

    /** Two widgets pressed in a row ask once, and the last one is opened. */
    @Test
    public void twoWidgetsAskOnceAboutAPage() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        writeTask(host);
        ShadowDialog.reset();
        controller.newIntent(new Intent(MainActivity.ACTION_INBOX));
        controller.newIntent(new Intent(MainActivity.ACTION_NEXT));
        assertEquals("asked once", 1, ShadowDialog.getShownDialogs().size());
        press(DialogInterface.BUTTON_NEGATIVE);
        assertEquals(Panels.TASK, host.screen);

        controller.newIntent(new Intent(MainActivity.ACTION_INBOX));
        assertEquals("asked again once kept", 2, ShadowDialog.getShownDialogs().size());
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.TASKS, host.screen);
    }

    /** What was shared is dropped for a widget pressed while it asks, not opened later. */
    @Test
    public void aWidgetTakingOverFromAShareClearsTheShare() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        writeTask(host);
        ShadowDialog.reset();

        arrive(controller, link("mailto:ann@example.org"));
        assertEquals("share asked", 1, ShadowDialog.getShownDialogs().size());
        assertNotNull(App.of(context).state.incoming);

        controller.newIntent(new Intent(MainActivity.ACTION_INBOX));
        assertEquals("same dialog reused", 1, ShadowDialog.getShownDialogs().size());
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.TASKS, host.screen);

        controller.pause().resume();
        settled(host);
        assertNull("old share dropped", App.of(context).state.incoming);
        assertEquals("stays on Tasks", Panels.TASKS, host.screen);
    }

    /** So it is when it asked over the composer. */
    @Test
    public void aWidgetTakingOverFromAShareOverTheComposerClearsTheShare() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        handOver(link("mailto:ann@example.org"));
        controller.pause().resume();
        assertNotNull(ShadowDialog.getLatestDialog());
        assertNotNull(App.of(context).state.incoming);

        controller.newIntent(new Intent(MainActivity.ACTION_INBOX));
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertNull("old share dropped", App.of(context).state.incoming);
        assertEquals("stays on Tasks", Panels.TASKS, host.screen);
    }

    /** And for a widget, the message kept in the drafts when told to. */
    @Test
    public void aWidgetOverTheComposerAsksAndSaves() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        host.findViewById(R.id.drawer_settings).performClick();
        ShadowDialog.reset();

        controller.newIntent(new Intent(MainActivity.ACTION_NEXT));
        settled(host);
        assertNotNull("asks before leaving the composer", ShadowDialog.getLatestDialog());
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.TASKS, host.screen);
        assertFalse(host.compose.isWriting());
        assertEquals(
                View.INVISIBLE, host.findViewById(R.id.overlay_settings).getVisibility());
    }

    /** A widget asks for the page under Settings too, and leaves nothing over the tasks. */
    @Test
    public void aWidgetActionOverAnOverlayAsksBeforeDroppingChanges() {
        ActivityController<MainActivity> controller = start();
        MainActivity host = controller.get();
        writeTask(host);
        host.findViewById(R.id.drawer_settings).performClick();
        assertEquals(Panels.SETTINGS, host.screen);
        ShadowDialog.reset();

        controller.newIntent(new Intent(MainActivity.ACTION_INBOX));
        settled(host);

        assertNotNull("asks before dropping the task underneath", ShadowDialog.getLatestDialog());
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.TASKS, host.screen);
        assertEquals(
                "overlay uncovered",
                View.INVISIBLE,
                host.findViewById(R.id.overlay_settings).getVisibility());
    }

    /** So does a message read from Deleted items, raised over the page. */
    @Test
    public void aDeletedMessageReadOverAPageAsksBeforeDroppingItsChanges() throws Exception {
        MailStore.StoredMessage message = received(FILES);
        MainActivity host = start().get();
        writeTask(host);
        DeletedItemsPage deleted = (DeletedItemsPage) held(host, "deletedPage");
        deleted.open();
        settled(host);
        java.lang.reflect.Method read =
                MainActivity.class.getDeclaredMethod("readDeleted", MailStore.StoredMessage.class);
        read.setAccessible(true);

        read.invoke(host, message);
        press(DialogInterface.BUTTON_NEGATIVE);
        assertEquals(Panels.DELETED, host.screen);
        deleted.leave();
        assertEquals("kept", Panels.TASK, host.screen);

        deleted.open();
        read.invoke(host, message);
        press(DialogInterface.BUTTON_POSITIVE);
        settled(host);
        assertEquals(Panels.MESSAGE, host.screen);
    }

    private static CalendarPage calendarPage(MainActivity host) throws Exception {
        return (CalendarPage) held(host, "calendarPage");
    }

    private static Object held(MainActivity host, String name) throws Exception {
        java.lang.reflect.Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(host);
    }

    /** The reason is read first, then the question comes again. */
    @Test
    public void aSaveThatFailsIsToldBeforeTheQuestionComesAgain() {
        MainActivity host = start().get();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("Lunch");
        App.of(context).state.incoming = Incoming.of(link("mailto:ann@example.org"), uri -> true);
        ShadowDialog.reset();
        host.compose.onFree.run();
        AlertDialog ask = (AlertDialog) ShadowDialog.getLatestDialog();
        store().replaceMailboxes(JANE, List.of(new Mailbox("INBOX", "inbox")));
        ShadowDialog.reset();
        ask.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        settled(host);
        assertEquals("the reason alone", 1, ShadowDialog.getShownDialogs().size());
        press(DialogInterface.BUTTON_POSITIVE);
        assertEquals("then asked", 2, ShadowDialog.getShownDialogs().size());
        assertNotNull(App.of(context).state.incoming);
        assertEquals("Lunch", field(host, R.id.compose_subject));
    }

    /** A save may end on one behind another, or gone with a rotation. */
    @Test
    public void aScreenNotShownTakesNothing() {
        ActivityController<MainActivity> controller = start();
        MainActivity rotated = controller.get();
        controller.recreate();
        handOver(share(NOTES));
        rotated.compose.onFree.run();
        assertEquals(Panels.MAIL, rotated.screen);
        assertNotNull(App.of(context).state.incoming);
        controller.pause();
        handOver(new Intent(Intent.ACTION_SEND).setType("text/plain"));
        ShadowDialog.reset();
        controller.get().compose.onFree.run();
        assertNull("nor a text", ShadowDialog.getLatestDialog());
    }

    @Test
    public void withNoAccountItSaysSoAndKeepsNothing() {
        new SecureStore(context).remove(JANE);
        handOver(share(NOTES));
        MainActivity host = start().get();
        settled(host);
        assertEquals(
                context.getString(R.string.compose_no_account), ShadowToast.getTextOfLatestToast());
        assertNull(App.of(context).state.incoming);
        assertEquals(0, directories());
    }

    @Test
    public void aTextAloneIsATask() {
        ActivityController<MainActivity> controller = start();
        arrive(
                controller,
                new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "Milk"));
        EditText sheet = ShadowDialog.getLatestDialog().findViewById(R.id.capture_text);
        assertEquals("Milk", sheet.getText().toString());
        assertEquals(Panels.MAIL, controller.get().screen);
    }

    /** The app's own screen, whichever app asks, with the right to the files. */
    @Test
    public void theAppComesUpInItsOwnTask() {
        Intent up = handOver(share(NOTES));
        assertEquals(MainActivity.class.getName(), up.getComponent().getClassName());
        assertEquals(Intent.ACTION_MAIN, up.getAction());
        int flags = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP;
        assertEquals(flags, up.getFlags() & flags);
        assertNull("nothing to take again", up.getExtras());
    }
}
