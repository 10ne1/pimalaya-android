package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountActivation;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Account;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.MailSession;
import org.pimalaya.client.MailWire;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.OauthGrant;
import org.pimalaya.client.OauthTokens;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.client.PimalayaException;
import org.pimalaya.client.SubmissionRefused;
import org.pimalaya.client.SubmissionUncertain;
import org.pimalaya.client.Transport;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.SendNews;
import org.pimalaya.sync.FirstSync;
import org.pimalaya.sync.SignInRefusals;
import org.pimalaya.sync.SyncPasses;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowToast;

/** What is said of a message sent, from the composer to the server's answer. */
@RunWith(RobolectricTestRunner.class)
public class SendNewsTest {
    private static final String JANE = "jane@example.org";

    private static final String SENDING = "Sending…";
    private static final String SENT = "Sent";
    private static final String REFUSED =
            "Not sent: the server refused it. It is in the Outbox";
    private static final String LOST =
            "Connection lost. It may have been sent, so it is not retried: see the Outbox";
    private static final String INTERRUPTED =
            "App stopped. It may have been sent, so it is not retried: see the Outbox";
    private static final String WAITING = "Not sent yet: the app will try again by itself";
    private static final String QUEUED =
            "In the outbox; it goes out as soon as there is a network";

    private Context context;
    private App app;
    private MailStore mail;
    private ActivityController<MainActivity> screen;
    private AccountClient accounts = new AccountClient();

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        app = App.of(context);
        mail = new MailStore(context, app.pimdir());
        connect(JANE);
        network(true);
    }

    private void connect(String email) {
        new SecureStore(context)
                .connect(
                        email,
                        PimDomain.MAIL,
                        "imaps://imap.example.org:993",
                        "smtps://smtp.example.org:465",
                        AccountCredential.password(email, "secret"));
        mail.replaceMailboxes(
                email,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent")));
    }

    private void network(boolean there) {
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities mobile = ShadowNetworkCapabilities.newInstance();
        if (there) {
            shadowOf(mobile).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            shadowOf(mobile).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        }
        shadowOf(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), mobile);
    }

    private MainActivity host() {
        if (screen == null) {
            screen = Robolectric.buildActivity(MainActivity.class).setup();
            settled();
            ShadowToast.reset();
        }
        return screen.get();
    }

    private void settled() {
        for (int round = 0; round < 2; round++) {
            try {
                screen.get().interactive.submit(() -> {}).get(20, TimeUnit.SECONDS);
                UnsentMessageTest.saves().submit(() -> {}).get(20, TimeUnit.SECONDS);
                screen.get().io.submit(() -> {}).get(20, TimeUnit.SECONDS);
            } catch (Exception error) {
                throw new AssertionError(error);
            }
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    /** Sends one message to {@code to}, whose name tells {@link Server} what to do. */
    private void send(String to) {
        MainActivity host = host();
        host.compose.open();
        ((EditText) host.findViewById(R.id.compose_subject)).setText("To " + to);
        ((org.pimalaya.ui.ChipField) host.findViewById(R.id.compose_to)).set(to + "@example.com");
        host.compose.send();
        settled();
    }

    /** One upload, its news shown. */
    private boolean upload(Server server) {
        return upload(Robolectric.setupService(UploadJob.class), server);
    }

    private boolean upload(UploadJob job, Server server) {
        SyncPasses.Parts parts =
                new SyncPasses.Parts(
                        app.pimdir(),
                        app.cards(),
                        new SecureStore(context),
                        mail,
                        new EventStore(context, app.pimdir()),
                        new Clients(
                                accounts,
                                new ContactClient(),
                                new CalendarClient(),
                                server,
                                new OfflineClient()));
        boolean again = job.run(new SyncPasses(context, parts, SyncPasses.HEADLESS));
        pass(1);
        return again;
    }

    private static void pass(int seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS);
    }

    /** What was said since the last time asked, in order; what comes next is counted anew. */
    private List<String> said() {
        pass(6);
        List<String> said = new ArrayList<>();
        for (Toast toast : shadowOf((Application) context).getShownToasts()) {
            said.add(textOf(toast));
        }
        ShadowToast.reset();
        return said;
    }

    /** Robolectric tells the text of the latest alone, and keeps every one's. */
    private static String textOf(Toast toast) {
        return org.robolectric.util.ReflectionHelpers.getField(shadowOf(toast), "text");
    }

    @Test
    public void aMessageTakenIsSaidSent() {
        send("ann");
        Toast sending = ShadowToast.getLatestToast();
        assertEquals(List.of(SENDING), said());
        upload(new Server());
        assertTrue("no longer on its way", shadowOf(sending).isCancelled());
        assertEquals(List.of(SENT), said());

        send("ann");
        send("bob");
        said();
        upload(new Server());
        assertEquals(List.of("2 messages sent"), said());
    }

    @Test
    public void aMessageRefusedIsSaidNotSent() {
        send("refused");
        said();
        upload(new Server());
        assertEquals(List.of(REFUSED), said());

        send("refused");
        send("refused");
        said();
        upload(new Server());
        assertEquals(
                List.of(
                        "2 messages not sent: the server refused them. They are in the Outbox"),
                said());

        send("refused");
        send("ann");
        said();
        upload(new Server());
        assertEquals(List.of("1 sent, 1 refused by the server: see the Outbox"), said());
    }

    /** One that may have gone is never said not to have. */
    @Test
    public void aMessageWithNoVerdictIsSaidToHaveMaybeGone() {
        send("ann");
        send("cut");
        send("bob");
        said();
        upload(new Server());
        assertEquals(
                "the last one was not handed over",
                List.of(SENT, LOST, WAITING),
                said());
        upload(new Server());
        assertEquals(List.of(SENT), said());
    }

    /** The server out of reach is said once, then what comes of the message. */
    @Test
    public void aMessageThatCannotGoYetIsSaidToWait() {
        Server server = new Server();
        server.reached = false;
        send("ann");
        assertEquals(List.of(SENDING), said());
        assertTrue(upload(server));
        assertEquals(List.of(WAITING), said());
        assertTrue(upload(server));
        assertEquals("said already", List.of(), said());
        server.reached = true;
        upload(server);
        assertEquals(List.of(SENT), said());
    }

    /** News of an older message does not pass for the last one's. */
    @Test
    public void anotherMessagesNewsLeavesTheLastOnesToCome() {
        network(false);
        send("ann");
        assertEquals(List.of(QUEUED), said());
        network(true);
        send("later");
        assertEquals(List.of(SENDING), said());
        upload(new Server());
        assertEquals(List.of(SENT, WAITING), said());
    }

    @Test
    public void aMessageWrittenOfflineIsSaidSentOnceItGoes() {
        network(false);
        send("ann");
        assertEquals(List.of(QUEUED), said());
        Server server = new Server();
        server.reached = false;
        upload(server);
        assertEquals("it was said to wait", List.of(), said());
        server.reached = true;
        upload(server);
        assertEquals(List.of(SENT), said());
    }

    /** Off screen nothing is said, then or later. */
    @Test
    public void nothingIsSaidWithTheAppLeft() {
        send("ann");
        send("later");
        said();
        screen.pause().stop();
        upload(new Server());
        assertEquals(List.of(), said());
        screen.start().resume();
        settled();
        upload(new Server());
        assertEquals(List.of(), said());
    }

    /** A sync under way may hand it over before the composer said it is going. */
    @Test
    public void aMessageGoneAlreadyIsNotSaidToBeOnItsWay() throws Exception {
        MainActivity host = host();
        UploadJob job = Robolectric.setupService(UploadJob.class);
        host.compose.open();
        ((org.pimalaya.ui.ChipField) host.findViewById(R.id.compose_to)).set("ann@example.com");
        host.compose.send();
        UnsentMessageTest.saves().submit(() -> {}).get(20, TimeUnit.SECONDS);
        upload(job, new Server());
        assertEquals(List.of(SENT), said());
    }

    @Test
    public void aMessageSentAgainIsFollowedToo() {
        send("cut");
        upload(new Server());
        MainActivity host = host();
        host.messageView.open(mail.outbox().outgoing().get(0));
        settled();
        ShadowToast.reset();
        ArrayList<View> again = new ArrayList<>();
        host.getWindow()
                .getDecorView()
                .findViewsWithText(
                        again,
                        host.getString(R.string.message_send_again),
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        again.get(0).performClick();
        settled();
        assertEquals(List.of(SENDING), said());
        Server server = new Server();
        server.reached = false;
        upload(server);
        assertEquals(List.of(WAITING), said());
        server.reached = true;
        upload(server);
        assertEquals(List.of(LOST), said());
    }

    /** Two screens alive, as a message opened from another app makes, say it once. */
    @Test
    public void twoScreensSayItOnce() {
        send("ann");
        said();
        ActivityController<MainActivity> other =
                Robolectric.buildActivity(MainActivity.class).setup();
        shadowOf(Looper.getMainLooper()).idle();
        ShadowToast.reset();
        upload(new Server());
        assertEquals(List.of(SENT), said());
        other.pause().stop().destroy();
    }

    /** A rotation while the message goes loses no news of it. */
    @Test
    public void aRotationKeepsTheNews() {
        send("ann");
        said();
        screen.recreate();
        settled();
        ShadowToast.reset();
        upload(new Server());
        assertEquals(List.of(SENT), said());
    }

    /** An outbox no upload drains is said to wait, and why. */
    @Test
    public void aMessageHeldBackSaysWhy() {
        host();
        MergedFilter filter = MergedFilter.of(context, PimDomain.MAIL);
        filter.toggleCollection(mail.outbox().outboxOf(JANE));
        send("ann");
        assertEquals(
                List.of(
                        "In the Outbox; it does not go out while the filter leaves the Outbox out"),
                said());
        upload(new Server());
        assertEquals(List.of(), said());
        filter.toggleCollection(mail.outbox().outboxOf(JANE));

        FirstSync.owe(context, JANE, PimDomain.MAIL);
        send("ann");
        assertEquals(
                List.of("In the Outbox; it goes out after the account's first sync"), said());
        FirstSync.paid(context, JANE, PimDomain.MAIL);

        AccountActivation.set(context, JANE, false);
        send("ann");
        assertEquals(
                List.of("In the Outbox; it does not go out while the account is off"), said());
    }

    @Test
    @Config(qualifiers = "fr")
    public void theNewsIsInFrench() {
        send("ann");
        send("refused");
        send("cut");
        said();
        upload(new Server());
        assertEquals(
                List.of(
                        "Envoyés : 1 ; refusés par le serveur : 1, dans la boîte d'envoi",
                        "Connexion perdue. Peut-être envoyé, donc pas réessayé (boîte d'envoi)"),
                said());
    }

    @Test
    public void aMessageQueuedDuringAnUploadIsNotSaidToWait() throws Exception {
        send("ann");
        said();
        java.lang.reflect.Method sending =
                SendNews.class.getDeclaredMethod("sending", String.class, String.class);
        sending.setAccessible(true);
        Runnable say = (Runnable) sending.invoke(SendNews.of(context), JANE, "<m2@example.org>");
        Server server =
                new Server() {
                    @Override
                    public String submit(MailSession session, byte[] source, String payload) {
                        MailFixtures.queue(
                                mail,
                                JANE,
                                "m2@example.org",
                                "Later",
                                "Mon, 5 Jan 2026 09:00:00 +0000");
                        return super.submit(session, source, payload);
                    }
                };
        upload(server);
        assertEquals(List.of(SENT), said());
        say.run();
    }

    @Test
    public void nothingIsSaidOnItsWayOffScreen() throws Exception {
        MainActivity host = host();
        host.compose.open();
        ((org.pimalaya.ui.ChipField) host.findViewById(R.id.compose_to)).set("ann@example.com");
        java.util.concurrent.CountDownLatch hold = new java.util.concurrent.CountDownLatch(1);
        UnsentMessageTest.saves().execute(
                () -> {
                    try {
                        hold.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                });
        host.compose.send();
        screen.pause().stop();
        hold.countDown();
        settled();
        assertEquals(List.of(), said());
    }

    @Test
    public void theNewsTakesThePlaceOfEveryMessageOnItsWay() {
        send("ann");
        Toast first = ShadowToast.getLatestToast();
        send("bob");
        Toast second = ShadowToast.getLatestToast();
        said();
        upload(new Server());
        assertTrue("second Sending toast cancelled", shadowOf(second).isCancelled());
        assertTrue("first Sending toast cancelled", shadowOf(first).isCancelled());
    }

    /** Two accounts' messages, {@code apart} seconds from one answer to the other. */
    private List<String> saidOfTwoAccounts(int apart) {
        String bob = "bob@example.org";
        connect(bob);
        host();
        MailFixtures.queue(mail, JANE, "m1@example.org", "One", "Mon, 5 Jan 2026 09:00:00 +0000");
        MailFixtures.queue(mail, bob, "m2@example.org", "Two", "Mon, 5 Jan 2026 09:00:00 +0000");
        upload(
                new Server() {
                    @Override
                    public String submit(MailSession session, byte[] source, String payload) {
                        pass(apart);
                        return super.submit(session, source, payload);
                    }
                });
        return said();
    }

    @Test
    public void messagesGoingOutTogetherAreCountedTogether() {
        assertEquals(List.of("2 messages sent"), saidOfTwoAccounts(0));
    }

    /** The first is said at once, then counted with the next. */
    @Test
    public void aMessageSoonAfterAnotherJoinsIt() {
        String bob = "bob@example.org";
        connect(bob);
        host();
        MailFixtures.queue(mail, JANE, "m1@example.org", "One", "Mon, 5 Jan 2026 09:00:00 +0000");
        MailFixtures.queue(mail, bob, "m2@example.org", "Two", "Mon, 5 Jan 2026 09:00:00 +0000");
        List<Toast> first = new ArrayList<>();
        upload(
                new Server() {
                    @Override
                    public String submit(MailSession session, byte[] source, String payload) {
                        pass(3);
                        first.add(ShadowToast.getLatestToast());
                        return super.submit(session, source, payload);
                    }
                });
        assertTrue("its popup taken", shadowOf(first.get(1)).isCancelled());
        assertEquals(List.of(SENT, "2 messages sent"), said());
    }

    /** No slow server holds the news of what went already. */
    @Test
    public void messagesFarApartAreSaidEach() {
        assertEquals(List.of(SENT, SENT), saidOfTwoAccounts(6));
    }

    /** What went unseen is not counted with what is said. */
    @Test
    public void whatWentWithTheAppLeftIsNotCounted() {
        send("ann");
        screen.pause().stop();
        ShadowToast.reset();
        upload(new Server());
        screen.start().resume();
        settled();
        send("ann");
        ShadowToast.reset();
        upload(new Server());
        assertEquals(List.of(SENT), said());
    }

    @Test
    public void aMessageTheAppStoppedWhileSendingIsSaidToHaveMaybeGone() {
        send("ann");
        said();
        mail.outbox().handing(mail.outbox().outgoing(JANE).get(0).id);
        upload(new Server());
        assertEquals(List.of(INTERRUPTED), said());
    }

    /** No try is promised where the user must sign in first. */
    @Test
    public void aMessageWhoseSignInIsRefusedIsSaidToNeedOne() {
        send("ann");
        said();
        boolean again =
                upload(
                        new Server() {
                            @Override
                            public MailSession open(Account account) {
                                throw new PimalayaException("Authentication failed", 401);
                            }
                        });
        assertFalse(again);
        assertEquals(
                List.of("Not sent: the server refused the sign-in. Sign in again to send it"),
                said());
    }

    /** A token that expires with the session open is renewed, as at its opening. */
    @Test
    public void aTokenExpiringDuringTheSendIsRenewed() {
        String oauth = "oauth@example.org";
        String scope = "https://mail.google.com/";
        new SecureStore(context)
                .connect(
                        oauth,
                        PimDomain.MAIL,
                        AccountClient.googleBase(oauth),
                        null,
                        AccountCredential.oauth(
                                new OauthTokens("old", "Bearer", 3600, "again", scope, 0),
                                new OauthGrant(
                                        "https://oauth2.example.org/token", "id", null, scope)));
        mail.replaceMailboxes(
                oauth, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Sent", "sent")));
        host();
        MailFixtures.queue(mail, oauth, "m1@example.org", "One", "Mon, 5 Jan 2026 09:00:00 +0000");
        MailFixtures.queue(mail, oauth, "m2@example.org", "Two", "Mon, 5 Jan 2026 09:00:00 +0000");
        int[] renewals = {0};
        accounts =
                new AccountClient() {
                    @Override
                    public OauthTokens refresh(
                            Transport transport, OauthGrant grant, String refreshToken) {
                        renewals[0]++;
                        return new OauthTokens("new", "Bearer", 3600, "again", scope, 0);
                    }
                };
        boolean again =
                upload(
                        new Server() {
                            private final java.util.Map<MailSession, String> tokens =
                                    new java.util.HashMap<>();

                            @Override
                            public MailSession open(Account account) {
                                MailSession session = super.open(account);
                                tokens.put(session, account.secret);
                                return session;
                            }

                            @Override
                            public String submit(
                                    MailSession session, byte[] source, String payload) {
                                if ("old".equals(tokens.get(session))) {
                                    throw new PimalayaException("401 Unauthorized", 401);
                                }
                                return null;
                            }
                        });
        assertFalse(again);
        assertEquals(List.of("2 messages sent"), said());
        assertEquals(1, renewals[0]);
        assertFalse(SignInRefusals.refused(context, oauth));
    }

    @Test
    public void aServersErrorIsNoLostConnection() {
        send("ann");
        said();
        upload(
                new Server() {
                    @Override
                    public String submit(MailSession session, byte[] source, String payload) {
                        throw new SubmissionUncertain("502 Bad Gateway", 502);
                    }
                });
        assertEquals(
                List.of(
                        "Server error. It may have been sent, so it is not retried: see the"
                                + " Outbox"),
                said());
    }

    /** The phone asleep between two messages keeps them apart. */
    @Test
    public void messagesAcrossASleepAreSaidEach() {
        send("ann");
        said();
        upload(new Server());
        ShadowToast.reset();
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(1));
        send("bob");
        ShadowToast.reset();
        upload(new Server());
        assertEquals(List.of(SENT), said());
    }

    /** Takes what it is handed, but for what the recipient's name asks. */
    private static class Server extends MailClient {
        boolean reached = true;

        @Override
        public MailSession open(Account account) {
            if (!reached) {
                throw new PimalayaException("No route to host");
            }
            return MailWire.session(account);
        }

        @Override
        public String submit(MailSession session, byte[] source, String payload) {
            String message = new String(source, StandardCharsets.UTF_8);
            if (message.contains("refused@example.com")) {
                throw new SubmissionRefused("550 no such user");
            }
            if (message.contains("cut@example.com")) {
                throw new SubmissionUncertain("the connection was lost");
            }
            if (message.contains("later@example.com")) {
                throw new PimalayaException("451 try again later");
            }
            return null;
        }
    }
}
