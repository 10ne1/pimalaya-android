package org.pimalaya.mail;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.MailPage;
import org.pimalaya.client.MailRequest;
import org.pimalaya.client.MailSession;
import org.pimalaya.client.MailWire;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.List;

/** What a mailbox's count is worth while the phone holds part of it. */
@RunWith(RobolectricTestRunner.class)
public class MailCountsTest {
    private static final String JANE = "jane@example.org";

    private Context context;
    private PimdirDb pimdir;
    private MailStore store;
    private String inbox;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        pimdir = new PimdirDb(context);
        store = new MailStore(context, pimdir);
        roster(null);
        inbox = store.collectionOf(JANE, "INBOX");
    }

    private void roster(Long total) {
        store.replaceMailboxes(JANE, List.of(new Mailbox("INBOX", "INBOX", "inbox", total)));
    }

    private long count() {
        return MailFolders.of(
                        context, store, MergedFilter.of(context, PimDomain.MAIL), store.edges())
                .get(0)
                .count;
    }

    /** Lists the inbox from {@code since}, null for all of it: two messages. */
    private void list(String since) {
        MailClient server =
                new MailClient() {
                    @Override
                    public MailPage enumerateMailbox(
                            MailSession session, String mailbox, MailRequest request) {
                        try {
                            return MailWire.page(
                                    new JSONObject()
                                            .put(
                                                    "items",
                                                    new JSONArray()
                                                            .put(named("2"))
                                                            .put(named("1")))
                                            .put("vanished", new JSONArray())
                                            .put("complete", true)
                                            .put("last", true)
                                            .put("checkpoint", "cp-1"));
                        } catch (JSONException failure) {
                            throw new AssertionError(failure);
                        }
                    }
                };
        MailEngine engine =
                new MailEngine(
                        pimdir,
                        new Clients(
                                new AccountClient(),
                                new ContactClient(),
                                new CalendarClient(),
                                server,
                                new OfflineClient()),
                        null,
                        new PimdirAccount(context).idOf(JANE));
        new OfflineClient().syncImmutable(engine, inbox, since, false);
        assertNotNull(store.coverage(inbox).at);
        assertEquals(since, store.coverage(inbox).since);
    }

    private static JSONObject named(String handle) throws JSONException {
        String date = "2026-10-07T08:00:00Z";
        return new JSONObject()
                .put("handle", handle)
                .put("flags", new JSONArray())
                .put("linkId", handle)
                .put(
                        "summary",
                        PimdirSummary.mail(
                                null, "Subject", "", "a@example.org", null, date, 0, false))
                .put("sortKey", PimdirSummary.mailSortKey(date));
    }

    @Test
    public void aTotalIsTheServersWhileThePhoneHoldsPartOfIt() {
        MailCounts.choose(context, inbox, MailCounts.Kind.ALL);
        list("2026-01-01T00:00:00Z");
        assertEquals("nothing told: what is here", 2, count());

        roster(8700L);
        assertEquals(8700, count());
        roster(1L);
        assertEquals("told before what is here", 2, count());

        roster(8700L);
        MailCounts.choose(context, inbox, MailCounts.Kind.UNREAD);
        assertEquals("the unread are those listed", 2, count());
        MailCounts.choose(context, inbox, MailCounts.Kind.NONE);
        assertEquals(0, count());
    }

    /** Else a message removed here would count until the next sync. */
    @Test
    public void aTotalIsThePhonesOnceItHoldsTheMailboxWhole() {
        MailCounts.choose(context, inbox, MailCounts.Kind.ALL);
        roster(3L);
        list(null);
        assertEquals(2, count());
    }
}
