package org.pimalaya.mail;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ComposeDraft;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.Mailbox;
import org.pimalaya.pimdir.PimdirDb;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * The composer's queue, through the real bridge and store.
 *
 * <p>A draft lands in the outbox composed, and the rule deciding whether its
 * parent is marked answered.
 */
@RunWith(RobolectricTestRunner.class)
public class MailSubmitTest {
    private static final String EMAIL = "jane@example.com";

    private MailStore store;
    private PimdirDb pimdir;
    private MailSubmit submit;

    @Before
    public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        pimdir = new PimdirDb(context);
        store = new MailStore(context, pimdir);
        store.replaceMailboxes(EMAIL, List.of(new Mailbox("INBOX", "")));
        submit = new MailSubmit(new MailClient(), store, new MailStager(pimdir, Clients.real()));
    }

    @Test
    public void aReplyLandsInTheOutboxWithItsThreadHeaders() throws Exception {
        submit.queue(
                new MailSubmit.Draft(
                        EMAIL,
                        "Jane",
                        "bob@example.org",
                        "",
                        "",
                        "Re: Hi",
                        "the body",
                        false,
                        "<a@example.org>",
                        "<root@example.org> <a@example.org>",
                        List.of()),
                MailSubmit.messageId(EMAIL));

        List<Outbox.Outgoing> waiting = store.outbox().outgoing(EMAIL);
        assertEquals(1, waiting.size());
        String source = new String(waiting.get(0).source(), StandardCharsets.UTF_8);
        assertTrue(source, source.contains("In-Reply-To: <a@example.org>\r\n"));
        assertTrue(
                source, source.contains("References: <root@example.org>\r\n <a@example.org>\r\n"));
        assertTrue(
                "minted under the sender's domain",
                waiting.get(0).messageId.endsWith("@example.com"));
    }

    @Test
    public void aDraftQueuesTheBytesItComposesTo() throws Exception {
        // NOTE: literal stamps in place of the minted date and Message-ID;
        // MailClientTest pins these bytes to the ones the JSON draft gave.
        ComposeDraft draft =
                new ComposeDraft(
                        EMAIL,
                        "",
                        "bob@example.org, carol@example.org",
                        "dan@example.org",
                        "eve@example.org",
                        "Re: Hi",
                        "line one\nline two\n",
                        false,
                        "Wed, 14 Oct 2026 10:00:00 +0200",
                        "<fixed-16@example.com>",
                        "<a@example.org>",
                        "<root@example.org> <a@example.org>");
        submit.queue(draft);

        List<Outbox.Outgoing> waiting = store.outbox().outgoing(EMAIL);
        assertEquals(1, waiting.size());
        assertEquals("fixed-16@example.com", waiting.get(0).messageId);
        File composed = File.createTempFile("composed", null);
        new MailClient().compose(draft, composed);
        assertArrayEquals(Files.readAllBytes(composed.toPath()), waiting.get(0).source());
    }

    /** The listing reads no further, a message's files being any size. */
    @Test
    public void aQueuedRowIsReadOffItsHeaders() throws Exception {
        submit.queue(
                new ComposeDraft(
                        EMAIL, "", "bob@example.org", "", "", "Hi", "the body", false,
                        "Wed, 14 Oct 2026 10:00:00 +0200", "<m1@example.com>", "", ""));
        try (Stream<Path> files = Files.walk(pimdir.blobs().toPath())) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String stored = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                Files.write(file, stored.replace("the body", "no matter").getBytes());
            }
        }
        List<MailStore.StoredMessage> rows =
                new MailStore(RuntimeEnvironment.getApplication(), pimdir).outbox().outgoing();
        assertEquals("Hi", rows.get(0).subject);
        assertEquals("m1@example.com", rows.get(0).id);
    }
}
