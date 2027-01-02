package org.pimalaya.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.Context;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.FakeAndroidKeyStore;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.account.SyncScope;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Account;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.FloorReply;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.MailPage;
import org.pimalaya.client.MailRequest;
import org.pimalaya.client.MailSession;
import org.pimalaya.client.MailWire;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.client.PimalayaException;
import org.pimalaya.contact.CardStore;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.SenderName;
import org.pimalaya.pimdir.PimdirDb;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/** The name mail goes out under, its server's where none is set. */
@RunWith(RobolectricTestRunner.class)
public class SenderNameTest {
    private static final String JANE = "jane@example.org";

    private Context context;
    private SyncPasses passes;

    /** What the server answers for the name, null refusing the request. */
    private String served = "Jane Doe";

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        PimdirDb pimdir = new PimdirDb(context);
        SecureStore store = new SecureStore(context);
        store.connect(
                JANE,
                PimDomain.MAIL,
                "imaps://127.0.0.1:1",
                "",
                AccountCredential.password(JANE, "secret"));
        passes =
                new SyncPasses(
                        context,
                        new SyncPasses.Parts(
                                pimdir,
                                new CardStore(context, pimdir),
                                store,
                                new MailStore(context, pimdir),
                                new EventStore(context, pimdir),
                                new Clients(
                                        new AccountClient(),
                                        new ContactClient(),
                                        new CalendarClient(),
                                        new Server(),
                                        new OfflineClient())),
                        SyncPasses.HEADLESS);
    }

    /** A server with an empty inbox. */
    private final class Server extends MailClient {
        @Override
        public MailSession open(Account account) {
            return MailWire.session(account);
        }

        @Override
        public List<Mailbox> listMailboxes(MailSession session) {
            return List.of(new Mailbox("INBOX", "inbox"));
        }

        @Override
        public FloorReply floor(MailSession session, String mailbox, String before, int count) {
            return new FloorReply(null, 0, List.of());
        }

        @Override
        public MailPage enumerateMailbox(MailSession session, String mailbox, MailRequest request) {
            try {
                return MailWire.page(
                        new JSONObject()
                                .put("items", new JSONArray())
                                .put("vanished", new JSONArray())
                                .put("complete", true)
                                .put("last", true));
            } catch (JSONException failure) {
                throw new AssertionError(failure);
            }
        }

        @Override
        public String senderName(MailSession session, String sender) {
            assertEquals(JANE, sender);
            if (served == null) {
                throw new PimalayaException("no");
            }
            return served;
        }
    }

    private String passed() {
        assertNull(passes.mailPass(SyncScope.all(context), true).failure);
        return SenderName.of(context, JANE);
    }

    @Test
    public void aPassReadsTheServersName() {
        assertEquals("", SenderName.of(context, JANE));
        assertEquals("Jane Doe", passed());

        served = null;
        assertEquals("kept, and the pass is no failure", "Jane Doe", passed());
        served = "Jane\r\nRoe";
        assertEquals("the server's now, on one line", "Jane Roe", passed());
        served = JANE.toUpperCase(java.util.Locale.ROOT);
        assertEquals("the address is no name", "", passed());
    }

    @Test
    public void theNameSetComesFirst() {
        SenderName.set(context, JANE, "J.");
        assertEquals("J.", passed());

        SenderName.set(context, JANE, "");
        assertEquals("cleared, the server's", "Jane Doe", SenderName.of(context, JANE));

        SenderName.set(context, JANE, "Jane Doe");
        served = "Jane Roe";
        assertEquals("one saved as the server has it follows it", "Jane Roe", passed());

        SenderName.set(context, JANE, "J.");
        SenderName.forget(context, JANE);
        assertEquals("", SenderName.of(context, JANE));
    }
}
