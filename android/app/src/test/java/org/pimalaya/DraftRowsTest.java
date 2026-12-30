package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.client.Mailbox;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A draft's row says it is one and whom it is written to. */
@RunWith(RobolectricTestRunner.class)
public class DraftRowsTest {
    private static final String JANE = "jane@example.org";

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
        MailStore store = new MailStore(context, App.of(context).pimdir());
        store.replaceMailboxes(
                JANE, List.of(new Mailbox("INBOX", "inbox"), new Mailbox("Drafts", "drafts")));
        MergedFilter.of(context, PimDomain.MAIL)
                .toggleCollection(store.collectionOf(JANE, "Drafts"));
    }

    /** The row of the one draft written to {@code to} and {@code cc}. */
    private View row(String to, String cc, String subject) throws Exception {
        MailFixtures.draft(context, App.of(context).pimdir(), JANE, to, cc, subject);
        MainActivity host =
                Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN))
                        .setup()
                        .get();
        for (int round = 0; round < 3; round++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            CountDownLatch read = new CountDownLatch(1);
            host.mailList.reads().execute(read::countDown);
            read.await(20, TimeUnit.SECONDS);
        }
        shadowOf(Looper.getMainLooper()).idle();
        ListView list = host.findViewById(R.id.mail_list);
        for (int index = 0; index < list.getAdapter().getCount(); index++) {
            View row = list.getAdapter().getView(index, null, list);
            if (row.findViewById(R.id.message_from) != null) {
                return row;
            }
        }
        throw new AssertionError("no message listed");
    }

    private static String text(View row, int id) {
        return ((TextView) row.findViewById(id)).getText().toString();
    }

    @Test
    public void aDraftNamesWhomItIsWrittenTo() throws Exception {
        View row = row("Bob@example.org, ann@example.org", "carl@example.org", "Lunch");
        assertEquals(
                "Draft · To: bob@example.org, ann@example.org, carl@example.org",
                text(row, R.id.message_from));
        assertEquals("Lunch", text(row, R.id.message_subject));
        assertEquals("the recipient's disc", "B", text(row, R.id.avatar_disc));

        Spanned line = (Spanned) ((TextView) row.findViewById(R.id.message_from)).getText();
        ForegroundColorSpan[] colours =
                line.getSpans(0, line.length(), ForegroundColorSpan.class);
        assertEquals(1, colours.length);
        assertEquals(context.getColor(R.color.accent_ink), colours[0].getForegroundColor());
        assertEquals("the word alone", 5, line.getSpanEnd(colours[0]));
    }

    @Test
    public void aDraftToNobodySaysSo() throws Exception {
        View row = row("", "", "");
        assertEquals("Draft · No recipient yet", text(row, R.id.message_from));
        assertEquals("(No subject)", text(row, R.id.message_subject));
        assertEquals("", text(row, R.id.avatar_disc));
        assertTrue(row.findViewById(R.id.avatar_glyph).getVisibility() == View.VISIBLE);
    }

    @Test
    public void aDraftToCopiesAloneNamesThem() throws Exception {
        assertEquals(
                "Draft · To: carl@example.org",
                text(row("", "carl@example.org", "Lunch"), R.id.message_from));
    }
}
