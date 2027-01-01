package org.pimalaya.setup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Looper;
import android.widget.CheckBox;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.FakeAndroidKeyStore;
import org.pimalaya.R;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.LocalBook;
import org.pimalaya.account.Oauth;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.Clients;
import org.pimalaya.client.OauthGrant;
import org.pimalaya.client.OauthTokens;
import org.pimalaya.client.Transport;
import org.pimalaya.contact.CardStore;
import org.pimalaya.contact.PimdirContacts;
import org.pimalaya.mail.MailStore;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.sync.SyncCoordinator;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.Host;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

/** Removing a Google account: the app's access at Google goes with it. */
@RunWith(RobolectricTestRunner.class)
public class GoogleAccessTest {
    private static final String ALICE = "alice@gmail.com";
    private static final String BOB = "bob@example.org";
    private static final String IMAP = "imaps://imap.example.org:993";

    private SecureStore store;
    private Revocations google;
    private SignInAgainTest.AccountHost host;
    private AccountSettings settings;

    /** Google's revocation endpoint, recording what it is asked to end. */
    private static final class Revocations extends AccountClient {
        final List<String> ended = new ArrayList<>();
        boolean down;

        @Override
        public void revoke(
                Transport transport,
                String endpoint,
                OauthGrant grant,
                String token,
                boolean refresh) {
            if (down) {
                throw new RuntimeException("no route to host");
            }
            ended.add(endpoint + " " + grant.clientId() + " " + token + " " + refresh);
        }
    }

    @Before
    public void setUp() throws Exception {
        FakeAndroidKeyStore.install();
        Context context = RuntimeEnvironment.getApplication();
        PimdirDb pimdir = new PimdirDb(context);
        CardStore cards = new CardStore(context, pimdir);
        cards.ensureLocalAddressbook(LocalBook.URL, LocalBook.ACCOUNT, LocalBook.ID);
        new PimdirCollections(pimdir, context)
                .ensure(LocalBook.URL, LocalBook.ACCOUNT, PimdirSummary.CONTACT, "On this device");

        String scope = Oauth.GOOGLE_MAIL_SCOPE;
        store = new SecureStore(context);
        store.connect(
                ALICE,
                PimDomain.MAIL,
                AccountClient.googleBase(ALICE),
                null,
                AccountCredential.oauth(
                        new OauthTokens("access", "Bearer", 3600, "first-refresh", scope, 0),
                        new OauthGrant(Oauth.GOOGLE_TOKEN_ENDPOINT, "client", null, scope)));
        store.connect(BOB, PimDomain.MAIL, IMAP, null, AccountCredential.password(BOB, "secret"));

        Clients real = Clients.real();
        google = new Revocations();
        SyncPasses.Parts parts =
                new SyncPasses.Parts(
                        pimdir,
                        cards,
                        store,
                        new MailStore(context, pimdir),
                        new EventStore(context, pimdir),
                        new Clients(
                                google,
                                real.contact(),
                                real.calendar(),
                                real.mail(),
                                real.offline()));

        host = Robolectric.buildActivity(SignInAgainTest.AccountHost.class).setup().get();
        host.setTheme(R.style.AppTheme);
        host.setContentView(R.layout.activity_main);
        java.lang.reflect.Field io = Host.class.getField("io");
        io.setAccessible(true);
        io.set(host, new org.robolectric.android.util.concurrent.InlineExecutorService());
        settings =
                new AccountSettings(
                        host,
                        parts,
                        new PimdirContacts(pimdir),
                        new ArrayList<>(store.loadAll()),
                        new SyncCoordinator(host, parts, host),
                        Runnable::run,
                        host);
        settings.bind();
    }

    /** Opens the account's settings and asks to remove it. */
    private AlertDialog ask(String email) {
        settings.open(email);
        android.widget.ListView list = host.findViewById(R.id.account_list);
        list.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(
                        360, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(
                        9000, android.view.View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 360, 9000);
        list.findViewById(R.id.account_delete).performClick();
        return ShadowAlertDialog.getLatestAlertDialog();
    }

    private void remove(AlertDialog dialog) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private boolean stored(String email) {
        return AccountEntry.find(store.loadAll(), email) != null;
    }

    @Test
    public void theAccessEndsAtGoogleWithTheAccount() {
        AlertDialog dialog = ask(ALICE);
        CheckBox box = dialog.findViewById(R.id.account_delete_google);
        assertTrue("ticked at first", box.isChecked());

        remove(dialog);

        assertEquals(
                List.of("https://oauth2.googleapis.com/revoke client first-refresh true"),
                google.ended);
        assertNull(AccountEntry.find(store.loadAll(), ALICE));
    }

    @Test
    public void untickedOnlyThePhoneForgetsTheAccount() {
        AlertDialog dialog = ask(ALICE);
        ((CheckBox) dialog.findViewById(R.id.account_delete_google)).setChecked(false);

        remove(dialog);

        assertEquals(List.of(), google.ended);
        assertNull(AccountEntry.find(store.loadAll(), ALICE));
    }

    @Test
    public void aFailureKeepsTheAccountSoItCanBeTriedAgain() {
        google.down = true;
        remove(ask(ALICE));

        assertTrue(stored(ALICE));
        assertEquals(
                host.getString(R.string.delete_account_google_failed),
                ShadowToast.getTextOfLatestToast());

        google.down = false;
        remove(ask(ALICE));
        assertEquals(1, google.ended.size());
        assertNull(AccountEntry.find(store.loadAll(), ALICE));
    }

    @Test
    public void anotherAccountIsNotOfferedIt() {
        AlertDialog dialog = ask(BOB);
        assertNotNull(dialog);
        assertNull(dialog.findViewById(R.id.account_delete_google));

        remove(dialog);

        assertEquals(List.of(), google.ended);
        assertTrue(stored(ALICE));
        assertNull(AccountEntry.find(store.loadAll(), BOB));
    }
}
