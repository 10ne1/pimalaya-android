package org.pimalaya.client;

import java.io.File;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The mail verbs of the bridge (rs/ffi/mail.rs).
 *
 * <p>Each runs on a held {@link MailSession}, but for the reads of a message
 * the store holds. Calls on a session block: run them off the main thread.
 */
public class MailClient {
    /** The account's mailboxes with their RFC 6154 roles, in one round. */
    public List<Mailbox> listMailboxes(MailSession session) {
        return Mailbox.list(
                Replies.array(
                        on(session, open -> Native.listMailboxes(open.transport(), open.handle()))));
    }

    /** The name the server keeps for an address of the account (JMAP), or empty. */
    public String senderName(MailSession session, String sender) {
        return Replies.object(
                        on(
                                session,
                                open ->
                                        Native.senderName(
                                                open.transport(), open.handle(), sender)))
                .optString("name");
    }

    /**
     * One page of a mailbox's listing, answering the engine's enumerate yield.
     *
     * <p>Members named by their listed summary (pimdir SYNC 4), but those a
     * Graph delta or a Gmail round lists by id alone ({@link #nameMessages}).
     */
    public MailPage enumerateMailbox(MailSession session, String mailbox, MailRequest request) {
        String asked = request.toJson().toString();
        return MailPage.from(
                Replies.object(
                        on(
                                session,
                                open ->
                                        Native.enumerateMailbox(
                                                open.transport(), open.handle(), mailbox, asked))));
    }

    /**
     * The messages a listing named by id and markers alone, with summaries.
     *
     * <p>Named as a listing names them; a message gone since it was listed is
     * left out.
     */
    public List<Named> nameMessages(MailSession session, String mailbox, List<String> handles) {
        String asked = new JSONArray(handles).toString();
        JSONObject reply =
                Replies.object(
                        on(
                                session,
                                open ->
                                        Native.nameMessages(
                                                open.transport(), open.handle(), mailbox, asked)));
        return Named.list(reply.optJSONArray("items"));
    }

    /**
     * The floor of a mailbox's next chunk ({@link FloorReply}).
     *
     * <p>The {@code Date}s of its {@code count} newest messages dated before
     * {@code before}, null for no ceiling.
     */
    public FloorReply floor(MailSession session, String mailbox, String before, int count) {
        return FloorReply.from(
                Replies.object(
                        on(
                                session,
                                open ->
                                        Native.mailFloor(
                                                open.transport(),
                                                open.handle(),
                                                mailbox,
                                                before == null ? "" : before,
                                                count))));
    }

    /**
     * One step of a Gmail account's mail, read whole into files of
     * {@code dir}.
     *
     * <p>The bridge asks {@code store} which listed messages it holds
     * ({@link Native#mailStep}).
     */
    public NamedStep step(
            MailSession session, StepRequest request, File dir, OfflineDriver store) {
        String mailbox = request.mailbox();
        String asked = request.toJson().toString();
        return NamedStep.from(
                Replies.object(
                        on(
                                session,
                                open ->
                                        Native.mailStep(
                                                open.transport(),
                                                open.handle(),
                                                mailbox == null ? "" : mailbox,
                                                asked,
                                                dir.getAbsolutePath(),
                                                store))));
    }

    /**
     * Reads some messages whole into files of {@code dir}, one per message.
     *
     * <p>A message deleted since listed goes to {@code gone}, one not handed
     * over to neither. Gmail, Graph and IMAP read in batches, JMAP names
     * blobs in one {@code Email/get} then downloads each.
     */
    public MessageSources fetchSources(
            MailSession session, String mailbox, List<String> ids, File dir) {
        String asked = new JSONArray(ids).toString();
        return MessageSources.from(
                Replies.object(
                        on(
                                session,
                                open ->
                                        Native.fetchMessageSources(
                                                open.transport(),
                                                open.handle(),
                                                mailbox,
                                                asked,
                                                dir.getAbsolutePath()))));
    }

    /**
     * Writes one attachment's decoded bytes to {@code target}, answering size.
     *
     * <p>By {@link MessageBody.Attachment#part}, file to file so a large part
     * never sits on the heap, out of the stored message in {@code source},
     * checked against {@code hash}, the name its row gives it. No network.
     *
     * @throws BodyFailing when the bytes fail the name, nothing written
     */
    public long messagePart(File source, String hash, String part, File target) {
        return stored(
                        Native.messagePart(
                                source.getAbsolutePath(), hash, part, target.getAbsolutePath()))
                .optLong("size");
    }

    /**
     * The files a stored message carries, pictures of its text included, as
     * the message forwarding it takes them, written into {@code dir}. No
     * network; {@code source} is checked against {@code hash}.
     *
     * @throws BodyFailing when the bytes fail the name, nothing written
     */
    public List<ReopenedDraft.Attached> forward(File source, String hash, File dir) {
        return ReopenedDraft.Attached.list(
                stored(Native.forwardFiles(source.getPath(), hash, dir.getPath()))
                        .optJSONArray("attachments"));
    }

    /** A reply read off a stored body, its {@code failing} thrown apart. */
    private static JSONObject stored(String reply) {
        if (Replies.failed(reply)) {
            JSONObject failure = Replies.read(reply);
            if (failure.optBoolean("failing")) {
                throw new BodyFailing(failure.optString("error"));
            }
        }
        return Replies.object(reply);
    }

    /**
     * Resolves one message's MIME tree into what a reader draws.
     *
     * <p>No network: the whole read path of a message the store holds.
     */
    public MessageBody parseMessage(byte[] source) {
        return MessageBody.from(Replies.object(Native.parseMessage(source)));
    }

    /**
     * {@link #parseMessage(byte[])} of the stored message in {@code source},
     * never on the Java heap, checked against {@code hash}, the name its row
     * gives it.
     *
     * @throws BodyFailing when the bytes fail the name, nothing parsed
     */
    public MessageBody parseMessage(File source, String hash) {
        return MessageBody.from(
                stored(Native.parseMessageFile(source.getAbsolutePath(), hash)));
    }

    /** What the store files of the message in {@code source}, body-free. */
    public Description describeMessage(File source) {
        return Description.from(Replies.object(Native.describeMessage(source.getAbsolutePath())));
    }

    /** Adds or removes one marker, named the IMAP way, on one message. */
    public void setFlag(
            MailSession session, MessageRef message, Flags.Marker flag, boolean add) {
        Replies.object(
                on(
                        session,
                        open ->
                                Native.setMessageFlag(
                                        open.transport(),
                                        open.handle(),
                                        message.mailbox(),
                                        message.id(),
                                        message.listed(),
                                        flag.wire(),
                                        add)));
    }

    /**
     * Composes one draft into the RFC 5322 message an outbox holds, written to
     * {@code target}; answers what the store files of it.
     *
     * <p>No network: queued with the radio off, only {@link #submit} needs
     * one. The bytes keep a {@code Bcc} header (RFC 5322 §3.6.3), which the
     * submission takes out.
     */
    public Description compose(ComposeDraft draft, File target) {
        return Description.from(
                Replies.object(
                        Native.composeMessage(draft.toJson().toString(), target.getPath())));
    }

    /**
     * Writes the file {@code source} to {@code target} as the part a message
     * takes it as: under {@code name}, its media type {@code mime} (empty for
     * none), its bytes unchanged. On the disk once this returns.
     */
    public void attach(File source, String name, String mime, File target) {
        Replies.object(
                Native.attachFile(source.getPath(), name, mime, target.getPath()));
    }

    /** Writes the content of the part {@code source} to {@code target}. */
    public void attached(File source, File target) {
        Replies.object(Native.attachedContent(source.getPath(), target.getPath()));
    }

    /**
     * Hands one stored message over as its {@code submit} payload states
     * (Annex B.2); answers Gmail's own sent-copy Message-ID.
     *
     * <p>Null when the provider stamped none. The sent copy is a create staged
     * when queued, which the sync carries out.
     *
     * @throws SubmissionRefused when refused for good: parked, not requeued
     * @throws SubmissionUncertain when sent whole with no verdict: parked
     */
    public String submit(MailSession session, byte[] source, String payload) {
        // NOTE: run once, never retried: sending is not idempotent, and an
        // accepted submission that lost its answer would go twice. A failure
        // leaves it queued for the outbox instead.
        String json =
                patiently(
                        session,
                        source,
                        open ->
                                Native.submitMessage(
                                        open.transport(), open.handle(), source, payload));

        JSONObject reply = Replies.read(json);
        String error = reply.optString("error");
        if (!error.isEmpty()) {
            if (reply.optBoolean("permanent")) {
                throw new SubmissionRefused(error);
            }
            Integer status = reply.isNull("status") ? null : reply.optInt("status");
            throw reply.optBoolean("uncertain")
                    ? new SubmissionUncertain(error, status)
                    : new PimalayaException(error, status);
        }
        return reply.isNull("messageId") ? null : reply.optString("messageId", null);
    }

    /** Runs once a verb handing a whole message over, waiting by its size. */
    private static String patiently(MailSession session, byte[] source, OnSession verb) {
        synchronized (session) {
            Transport transport = session.transport();
            transport.patience(patience(source.length));
            try {
                return verb.run(session);
            } finally {
                transport.patience(Transport.READ_TIMEOUT_MS);
            }
        }
    }

    /**
     * How long a message of {@code size} octets waits for its answer: a server
     * may check the whole of it, or hand it to another, before it does.
     */
    static int patience(int size) {
        return Transport.READ_TIMEOUT_MS + size / 250;
    }

    /**
     * Moves one message into {@code target} on the server, answering the
     * handle the server states it took there (pimdir SYNC §4: an IMAP {@code
     * COPYUID}, Graph's new id), null where it states none.
     */
    public String relocate(MailSession session, MessageRef message, String target) {
        JSONObject reply =
                Replies.object(
                        on(
                                session,
                                open ->
                                        Native.relocateMessage(
                                                open.transport(),
                                                open.handle(),
                                                message.mailbox(),
                                                message.id(),
                                                message.listed(),
                                                target)));
        return reply.isNull("assigned") ? null : reply.optString("assigned", null);
    }

    /**
     * Copies one message into {@code target} on the server, run once.
     *
     * <p>A copy that lost its answer and ran again would file a second one.
     */
    public void copy(MailSession session, MessageRef message, String target) {
        synchronized (session) {
            Replies.object(
                    Native.copyMessage(
                            session.transport(),
                            session.handle(),
                            message.mailbox(),
                            message.id(),
                            message.listed(),
                            target));
        }
    }

    /**
     * Takes one message out of its mailbox alone, every other kept.
     *
     * <p>Gmail removes the label ({@code untrash} out of the trash), JMAP the
     * mailbox from {@code mailboxIds}: one id names the message in every
     * mailbox there, so a delete would take it from all of them.
     */
    public void detach(MailSession session, MessageRef message) {
        Replies.object(
                on(
                        session,
                        open ->
                                Native.detachMessage(
                                        open.transport(),
                                        open.handle(),
                                        message.mailbox(),
                                        message.id())));
    }

    /**
     * Deletes one message for good.
     *
     * <p>On IMAP {@code \Deleted} then {@code UID EXPUNGE} with UIDPLUS, the
     * marker alone otherwise. On Gmail, where one id names the message under
     * every label, only while it still carries its mailbox's, read right
     * before: one taken out of the trash since is left as it is.
     */
    public void destroy(MailSession session, MessageRef message) {
        Replies.object(
                on(
                        session,
                        open ->
                                Native.destroyMessage(
                                        open.transport(),
                                        open.handle(),
                                        message.mailbox(),
                                        message.id(),
                                        message.listed())));
    }

    /**
     * Files one unfinished message in the drafts mailbox {@code mailbox}, once
     * whatever became of an earlier answer; where {@link
     * BackendInfo#filesDrafts}.
     */
    public void fileDraft(MailSession session, String mailbox, byte[] source) {
        Replies.object(
                patiently(
                        session,
                        source,
                        open ->
                                Native.fileDraft(
                                        open.transport(), open.handle(), mailbox, source)));
    }

    /**
     * One stored draft as the composer's fields, its files written as parts
     * into {@code dir}; null for one carrying what the composer cannot hold,
     * such as HTML it did not write.
     */
    public ReopenedDraft reopen(File source, File dir) {
        return ReopenedDraft.from(
                Replies.object(Native.reopenDraft(source.getPath(), dir.getPath())));
    }

    /** Appends one message to {@code mailbox}; IMAP only, run once. */
    public void append(MailSession session, String mailbox, byte[] source, Flags flags) {
        Replies.object(
                patiently(
                        session,
                        source,
                        open ->
                                Native.appendMessage(
                                        open.transport(),
                                        open.handle(),
                                        mailbox,
                                        source,
                                        flags.toJson().toString())));
    }

    /**
     * Signs in to the account's submission server and out again, sending
     * nothing: whether it takes the sending credential.
     *
     * @throws PimalayaException when it is refused or cannot be reached
     */
    public static void checkSubmission(Transport transport, Account account) {
        Replies.object(Native.checkSubmission(transport, account.toJson().toString()));
    }

    /** Opens one account's mail connection ({@link #openMail}). */
    public MailSession open(Account account) {
        return openMail(account);
    }

    /**
     * Opens one account's mail connection, greeted and authenticated.
     *
     * <p>Per account, not mailbox: one IMAP session spans every mailbox, one
     * JMAP session resource the account. The caller closes it.
     */
    public static MailSession openMail(Account account) {
        Transport transport = new Transport();
        try {
            Opened opened =
                    Opened.from(
                            Replies.object(
                                    Native.openMailSession(
                                            transport, account.toJson().toString())));
            return new MailSession(account, transport, opened.handle(), opened.expungesOne());
        } catch (RuntimeException failure) {
            transport.close();
            throw failure;
        }
    }

    /** One verb against an open session. */
    private interface OnSession {
        String run(MailSession session);
    }

    /**
     * Runs one idempotent verb on a held session, reopening it once if dead.
     *
     * <p>Idle timeouts, NAT and network changes end connections silently: a
     * failure after a loss ({@link Transport#losses}) gets one retry on a fresh
     * session; a live server's refusal is reported at once. Never submission.
     */
    private static String on(MailSession session, OnSession verb) {
        synchronized (session) {
            return onLocked(session, verb);
        }
    }

    private static String onLocked(MailSession session, OnSession verb) {
        String reply;
        boolean reopened = false;
        try {
            reply = verb.run(session);
        } catch (RuntimeException failure) {
            session.reopen();
            reopened = true;
            reply = verb.run(session);
        }
        if (!reopened && Replies.failed(reply) && session.lostSinceAnswered()) {
            session.reopen();
            reply = verb.run(session);
        }
        if (!Replies.failed(reply)) {
            session.answered();
        }
        return reply;
    }
}
