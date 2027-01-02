package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.widget.ListView;

import org.json.JSONArray;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.client.Mailbox;
import org.pimalaya.mail.MailStore;
import org.pimalaya.pimdir.ItemFixtures;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** What a selection of threads holds. */
@RunWith(RobolectricTestRunner.class)
public class ThreadSelectionTest {
    private static final String JANE = "jane@example.org";

    private Context context;
    private PimdirDb pimdir;
    private MailStore store;
    private ItemFixtures fixtures;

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
        pimdir = App.of(context).pimdir();
        store = new MailStore(context, pimdir);
        fixtures = new ItemFixtures(pimdir);
        store.replaceMailboxes(
                JANE, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Trash", "trash")));
    }

    private void file(String id, int day, String references) throws Exception {
        String collection = store.collectionOf(JANE, "INBOX");
        String date = "Mon, " + day + " Jan 2026 09:00:00 +0000";
        String subject = (references.isEmpty() ? "" : "Re: ") + "Subject " + id;
        SQLiteDatabase db = pimdir.getWritableDatabase();
        db.beginTransaction();
        try {
            fixtures.put(
                    db,
                    collection,
                    new ItemFixtures.Row(
                            id,
                            null,
                            PimdirSummary.mail(
                                    id, subject, "Ann", "ann@example.org", null, date, 0, false),
                            PimdirSummary.mailSortKey(date),
                            new JSONArray().toString(),
                            null));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        String raw =
                "Message-ID: <" + id + ">\r\nSubject: " + subject
                        + "\r\nFrom: Ann <ann@example.org>\r\nDate: " + date
                        + (references.isEmpty() ? "" : "\r\nReferences: " + references)
                        + "\r\n\r\nbody\r\n";
        fixtures.putObject(collection, id, raw.getBytes(StandardCharsets.UTF_8));
    }

    private static void settle(MainActivity host) throws Exception {
        for (int round = 0; round < 3; round++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            CountDownLatch read = new CountDownLatch(1);
            host.mailList.reads().execute(read::countDown);
            read.await(20, TimeUnit.SECONDS);
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** A reply arriving in a thread taken out of all selected is out as well. */
    @Test
    @SuppressWarnings("unchecked")
    public void selectAllExcludesNewReplyArrivingInUncheckedThread() throws Exception {
        file("a@x", 5, "");
        file("b@x", 6, "");
        pimdir.startIndex().refresh();

        MainActivity host =
                Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN))
                        .setup()
                        .get();
        settle(host);

        host.mailList.toggleSelectAll();
        ListView list = host.findViewById(R.id.mail_list);
        int aPosition = -1;
        for (int i = 0; i < list.getAdapter().getCount(); i++) {
            Object item = list.getAdapter().getItem(i);
            if (item != null && item.toString().contains("a@x")) {
                aPosition = i;
                break;
            }
        }
        assertFalse("found row for a@x", aPosition < 0);
        list.performItemClick(list.getAdapter().getView(aPosition, null, list), aPosition, aPosition);
        shadowOf(Looper.getMainLooper()).idle();

        file("a2@x", 7, "<a@x>");
        pimdir.index().refresh();
        host.mailList.reload();
        settle(host);

        Method withSelection =
                host.mailList.getClass().getDeclaredMethod("withSelection", Consumer.class);
        withSelection.setAccessible(true);
        AtomicReference<List<MailStore.StoredMessage>> acted = new AtomicReference<>();
        withSelection.invoke(host.mailList, (Consumer<List<MailStore.StoredMessage>>) acted::set);
        settle(host);

        assertNotNull(acted.get());
        List<String> ids = acted.get().stream().map(m -> m.id).toList();
        assertEquals(
                "new reply a2@x in the unchecked thread must not be selected for deletion",
                List.of("b@x"),
                ids);
    }
}
