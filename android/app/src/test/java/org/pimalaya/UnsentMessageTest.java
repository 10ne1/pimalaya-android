package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Looper;
import android.widget.EditText;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.mail.KeptMessage;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MarkdownField;
import org.pimalaya.ui.ChipField;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;

import java.io.File;
import java.nio.file.Files;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/** A message being written outlives the app, until it is sent or discarded. */
@RunWith(RobolectricTestRunner.class)
public class UnsentMessageTest {
    private static final String JANE = "jane@example.org";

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
    }

    private static ActivityController<MainActivity> start() {
        ActivityController<MainActivity> controller =
                Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN));
        controller.setup();
        return controller;
    }

    /** Starts the app as after a crash, which stops nothing in order. */
    private ActivityController<MainActivity> startAgain() {
        App.of(context).state.unsentOffered = false;
        ShadowDialog.reset();
        return start();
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
        assertEquals("offered, not opened unasked", Panels.MAIL, again.screen);
        press(DialogInterface.BUTTON_POSITIVE);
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
    public void aRotationOverTheOfferMakesItAgain() {
        type(start().get());
        passing();
        ActivityController<MainActivity> controller = startAgain();
        ShadowDialog.reset();
        controller.recreate();
        press(DialogInterface.BUTTON_NEGATIVE);

        ShadowDialog.reset();
        controller.recreate();
        assertNull("answered, it is not made again", ShadowDialog.getLatestDialog());
        assertTrue(file.exists());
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
    public void discardingForgetsTheMessage() {
        MainActivity host = start().get();
        type(host);
        passing();
        host.compose.close();
        press(DialogInterface.BUTTON_POSITIVE);
        passing();
        assertEquals(Panels.MAIL, host.screen);
        assertFalse(file.exists());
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
    public void aNewMessageNeverWritesOverAnUnsentOne() throws Exception {
        type(start().get());
        passing();
        byte[] kept = Files.readAllBytes(file.toPath());

        MainActivity again = startAgain().get();
        press(DialogInterface.BUTTON_NEGATIVE);
        assertEquals(Panels.MAIL, again.screen);

        again.compose.open();
        press(DialogInterface.BUTTON_NEGATIVE);
        passing();
        assertEquals("dismissed, no composer opens", Panels.MAIL, again.screen);
        assertEquals(new String(kept), new String(Files.readAllBytes(file.toPath())));

        again.compose.open();
        press(DialogInterface.BUTTON_NEUTRAL);
        passing();
        assertEquals(Panels.COMPOSE, again.screen);
        assertEquals("", body(again).markdown());
        assertFalse(file.exists());
    }

    @Test
    public void aMessageTakenUpAgainIsNotLeftUnasked() {
        type(start().get());
        passing();
        MainActivity again = startAgain().get();
        press(DialogInterface.BUTTON_POSITIVE);
        ShadowDialog.reset();
        assertNull(ShadowDialog.getLatestDialog());

        again.compose.close();
        assertNotNull("asks before discarding", ShadowDialog.getLatestDialog());
        assertTrue(file.exists());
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
}
