package org.pimalaya.mail;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.pimalaya.R;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.PimDomain;
import org.pimalaya.client.Account;
import org.pimalaya.client.Flags;
import org.pimalaya.file.FileActions;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.ui.ChipField;
import org.pimalaya.ui.Dates;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.Panels;
import org.pimalaya.ui.Picker;
import org.pimalaya.ui.PillField;
import org.pimalaya.ui.Recipient;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The composer: who it is from, who it goes to, and what it says.
 *
 * <p>Rich (styled, with a formatting bar, sent with its Markdown) or plain.
 * What is typed is kept on the phone meanwhile ({@link KeptMessage}), for a
 * crash. It becomes a draft of the account's mailbox ({@link MailDrafts}) when
 * its writer says so, by the bar's button or asked as the composer is left, and
 * by itself after a pause in the typing or when the app is left.
 * Sending queues, offline too; both go out right after ({@link #upload}). The
 * account is fixed once opened (a server checks the sender), so with several
 * the picker comes first.
 */
public final class MessageCompose {
    /** The three address fields. */
    private static final int[] RECIPIENTS = {
        R.id.compose_to, R.id.compose_cc, R.id.compose_bcc
    };

    /** The request code of the picker of files to attach ({@link #picked}). */
    public static final int REQUEST_ATTACH = 7;

    /** How often what is typed is kept, when it changed. */
    private static final long KEEP_MILLIS = 3_000;

    /** How soon after a change the bar tells whether it is saved. */
    private static final long STATE_MILLIS = 300;

    /** The pause in the typing after which the message is autosaved. */
    private static final long AUTOSAVE_MILLIS = 30_000;

    /**
     * Saves drafts and queues what is sent, one at a time across screens: a
     * screen's own thread drops what has not had its turn when it goes. A new
     * screen looks for an unsent message after both ({@link #recoverUnsent}).
     */
    private static final ExecutorService SAVES =
            Executors.newSingleThreadExecutor(
                    task -> {
                        Thread thread = new Thread(task, "pimalaya-draft-save");
                        thread.setDaemon(true);
                        return thread;
                    });

    /** The page under the composer: the mail list, or a draft's thread. */
    private int under = Panels.MAIL;

    /** Guards {@link #saving} across the save thread and rotating screens. */
    private static final Object SAVE_LOCK = new Object();

    /** The draft save whose outcome no screen has taken yet, or null. */
    private static InFlight saving;

    /** One draft save shared with a screen replacing the one that began it. */
    private static final class InFlight {
        final Prefill message;
        final boolean uploads;

        /** Whether nobody asked for it, so the bar's buttons go on answering. */
        final boolean quiet;

        MessageCompose screen;
        Runnable then;

        /** Run in place of {@link #then} for one that failed. */
        Runnable stuck;

        boolean done;
        Exception failure;

        /**
         * What was asked during an autosave, done once it ends, on the screen
         * there is then; null for nothing. On the main thread alone.
         */
        Consumer<MessageCompose> asked;

        /** Whether that is to send, which nothing asked later replaces. */
        boolean sends;

        InFlight(
                MessageCompose screen,
                boolean quiet,
                Prefill message,
                boolean uploads,
                Runnable then,
                Runnable stuck) {
            this.screen = screen;
            this.quiet = quiet;
            this.message = message;
            this.uploads = uploads;
            this.then = then;
            this.stuck = stuck;
        }
    }

    private final Host host;

    private final MailParts parts;

    private final KeptMessage kept;

    private final MailDrafts drafts;

    /** The message's files. */
    private final ComposeAttachments attachments;

    /** Keeps what is typed, again and again while a message is open. */
    private final Runnable keeping = this::keepOn;

    /** Tells in the bar whether the message is saved, soon after a change. */
    private final Runnable stating = this::showState;

    /** Autosaves the message, after a pause in the typing. */
    private final Runnable autosaving = this::autosave;

    /** Whether {@link #stating} is on its way. */
    private boolean stateDue;

    /** Whether a message is open and not handed to the outbox. */
    private boolean writing;

    /** What the phone was last asked to keep; null for nothing. */
    private String keptContent;

    /** Whether a failure to keep this message was told, once being enough. */
    private boolean keepFailed;

    /** Whether the message is being saved, sent or deleted, off this thread. */
    private boolean busy;

    /** The autosave {@link #busy} is for, which holds no button; else null. */
    private InFlight quiet;

    /** What the composer asks before letting the message go; null for nothing. */
    private AlertDialog question;

    /** Whether a failure to autosave this message was told, once being enough. */
    private boolean autosaveFailed;

    /** Who sends a message, being asked; null for nothing. */
    private AlertDialog senders;

    /** What another app handed over that {@link #senders} is about, or null. */
    private Incoming offered;

    /** Whether the message a crash left is still on its way to the drafts. */
    private boolean recovering;

    /** Whether the app is off the screen, where Android shows no toast. */
    private boolean away;

    /** Whether an autosave is still to be told, once back on the screen. */
    private boolean untold;

    /** Whether a draft was saved since the last {@link #upload}. */
    private boolean owing;

    /**
     * Sends out what was written; set by the host. Asked once a message
     * is queued, and for the drafts once the composer or the app is left: each
     * save is one more message for the server.
     */
    public Runnable upload = () -> {};

    /** Told when the composer starts or stops writing a message; set by the host. */
    public Consumer<Boolean> onWriting = writing -> {};

    /** Told when a message may be opened that had to wait; set by the host. */
    public Runnable onFree = () -> {};

    /** Takes what covers the composer off the screen; set by the host. */
    public Runnable uncover = () -> {};

    /** The reader, which stages the parent's answered marker. */
    private final MessageView messageView;

    /** The list read again once a message is queued. */
    private final MailList mailList;

    /** Which account the message is sent from; null while none is open. */
    private AccountEntry account;

    /** What the composer opened on, so leaving untouched asks nothing. */
    private Prefill opened;

    /** The text as it opened, as Markdown, so leaving untouched asks nothing. */
    private String loaded = "";

    /**
     * What the composer opens with: blank, or a parent's reply or forward.
     */
    public static final class Prefill {
        /** The account to send from, when the message has one; null to ask. */
        String from;

        /** The recipients as {@link Recipient} spells them, as in both copies. */
        String to = "";
        String cc = "";
        String bcc = "";
        String subject = "";
        String body = "";

        /** Whether it starts rich; null for the account's default. */
        Boolean rich;

        /** The parent's `Message-ID`, in brackets; empty outside a reply. */
        String inReplyTo = "";

        /** The thread a reply continues, space separated; else empty. */
        String references = "";

        /** The message replied to, marked answered once the reply is queued. */
        MailStore.StoredMessage parent;

        /** Where {@link #parent} is read again, for a message kept; else empty. */
        String parentCollection = "";

        String parentId = "";

        /** Where the draft this is the next version of is held; else empty. */
        String draftCollection = "";

        String draftId = "";

        /** When that draft was saved, in epoch milliseconds; 0 for unknown. */
        long savedAt;

        /** Whether it was saved with nobody asking. */
        boolean autosaved;

        /** Whether that draft holds this very text. */
        boolean stored;

        /** Whether it was being written before, so it has something to lose. */
        boolean resumed;

        /** Whether it was kept still reading as it opened. */
        boolean untouched;

        /** Where its files are ({@link ComposeFiles}); null for none yet. */
        File dir;

        /** The files it goes with, in order; never changed in place. */
        List<ComposeFiles.Part> attachments = List.of();

        /** Files another app shared, copied in once it is open. */
        List<Uri> shared = List.of();

        /** Whether {@link #body} is text as it reads, in a rich message too. */
        boolean literal;

        /** Its files as composing takes them. */
        List<String> paths() {
            List<String> paths = new ArrayList<>();
            for (ComposeFiles.Part part : attachments) {
                paths.add(part.part().getPath());
            }
            return paths;
        }

        /** Whether it says the same as {@code other}, to the same people. */
        boolean reads(Prefill other) {
            return Objects.equals(from, other.from)
                    && to.equals(other.to)
                    && cc.equals(other.cc)
                    && bcc.equals(other.bcc)
                    && subject.equals(other.subject)
                    && body.equals(other.body)
                    && attachments.equals(other.attachments);
        }

        /** Whether it says nothing at all. */
        boolean isBlank() {
            return (to + cc + bcc + subject + body).trim().isEmpty() && attachments.isEmpty();
        }
    }

    /** The composer of {@code messageView}, reloading {@code mailList}. */
    public MessageCompose(
            Host host,
            MailParts parts,
            FileActions fileActions,
            MessageView messageView,
            MailList mailList) {
        this.host = host;
        this.parts = parts;
        this.messageView = messageView;
        this.mailList = mailList;
        this.kept = new KeptMessage(host);
        this.drafts = new MailDrafts(host, parts);
        this.attachments =
                new ComposeAttachments(
                        host,
                        parts.clients().mail(),
                        fileActions,
                        this::filesChanged,
                        () -> busy && (quiet == null || quiet.sends));
        messageView.compose = this;

        MarkdownField body = body();
        body.setOnStateChanged(
                () -> {
                    formatBar();
                    changed();
                });
        TextWatcher typing =
                new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    @Override
                    public void afterTextChanged(Editable text) {
                        changed();
                    }
                };
        body.addTextChangedListener(typing);
        ((EditText) host.findViewById(R.id.compose_subject)).addTextChangedListener(typing);
        for (int recipients : RECIPIENTS) {
            ((ChipField) host.findViewById(recipients)).setOnChanged(this::changed);
        }
        body.setOnFocusChangeListener((view, focused) -> formatBar());
        inline(R.id.compose_bold, "strong");
        inline(R.id.compose_italic, "emphasis");
        inline(R.id.compose_strike, "strike");
        inline(R.id.compose_code, "code");
        lines(R.id.compose_bullets, "bullet");
        lines(R.id.compose_numbers, "ordered");
        lines(R.id.compose_quote, "quote");
        host.findViewById(R.id.compose_link).setOnClickListener(view -> link());
        host.findViewById(R.id.compose_clear).setOnClickListener(view -> body.clearInline());

        // NOTE: a label puts the caret in its field, as a form's label does.
        for (int[] pair :
                new int[][] {
                    {R.id.compose_to_label, R.id.compose_to},
                    {R.id.compose_cc_label, R.id.compose_cc},
                    {R.id.compose_bcc_label, R.id.compose_bcc},
                    {R.id.compose_subject_label, R.id.compose_subject},
                }) {
            View field = host.findViewById(pair[1]);
            host.findViewById(pair[0])
                    .setOnClickListener(
                            view -> {
                                if (field instanceof ChipField recipients) {
                                    recipients.focus();
                                } else {
                                    field.requestFocus();
                                }
                                host.showKeyboard();
                            });
        }
    }

    /** Opens the composer on a blank message. */
    public void open() {
        open(new Prefill());
    }

    /** Opens the composer filled, a message still open in it settled first. */
    void open(Prefill prefill) {
        Runnable gone = () -> drop(prefill.dir);
        open(prefill, () -> {}, gone, gone);
    }

    /**
     * Opens the composer filled, {@code opened} run as it does, or {@code
     * gone} once it is not to, its writer going on with the one before; {@code
     * stuck} when that one could not be saved, so nothing is decided.
     */
    private void open(Prefill prefill, Runnable opened, Runnable gone, Runnable stuck) {
        if (writing) {
            settle(
                    screen -> {
                        screen.letGo();
                        screen.choose(prefill, opened, gone);
                    },
                    gone,
                    stuck);
        } else {
            choose(prefill, opened, gone);
        }
    }

    /**
     * Opens what another app handed over, {@code taken} run once it is open or
     * turned down; nothing while the composer is not free, to be asked again
     * ({@link #onFree}). It takes the place of an earlier message still asking
     * who sends it, or whether the open one may go.
     */
    public void take(Incoming incoming, Runnable taken) {
        boolean asks = asks();
        boolean picks = senders != null && senders.isShowing();
        if (recovering || host.isShowingError() || busy && (quiet == null || quiet.sends)) {
            return;
        }
        if ((asks || picks) && offered == incoming) {
            return;
        }
        if (asks) {
            question.dismiss();
        }
        if (picks) {
            senders.cancel();
        }
        offered = incoming;
        open(
                incoming.message(),
                () -> {
                    taken.run();
                    if (incoming.refused() > 0) {
                        host.toast(
                                host.getResources()
                                        .getQuantityString(
                                                R.plurals.compose_shared_refused,
                                                incoming.refused(),
                                                incoming.refused()));
                    }
                },
                taken,
                () -> {});
    }

    /** Deletes a message's files, after any save under way. */
    static void drop(File dir) {
        SAVES.execute(() -> ComposeFiles.drop(dir));
    }

    /**
     * Opens a draft to go on writing it, or in the reader, saying so, when the
     * composer cannot hold all of it. Read after any save or send under way, and
     * not opened when that took it out of the drafts.
     */
    public void openDraft(MailStore.StoredMessage draft) {
        int from = host.screen;
        boolean thread = from == Panels.THREAD;
        boolean[] gone = {false};
        host.background(
                host.interactive,
                () -> {
                    SAVES.submit(() -> {}).get();
                    gone[0] = parts.mail().message(draft.collection, draft.id) == null;
                    if (gone[0]) {
                        return null;
                    }
                    return drafts.read(draft, messageView.sourceOf(draft));
                },
                message -> {
                    if (gone[0]) {
                        host.postAlive(mailList::reload);
                        return;
                    }
                    if (host.screen != from) {
                        if (message != null) {
                            drop(message.dir);
                        }
                        return;
                    }
                    if (message == null) {
                        openRead(draft, thread);
                        host.toast(host.getString(R.string.compose_draft_read_only));
                        return;
                    }
                    open(message);
                    under = thread ? Panels.THREAD : Panels.MAIL;
                },
                error -> {
                    Log.w("pimalaya", "draft not opened: " + draft.id, error);
                    if (host.screen == from) {
                        openRead(draft, thread);
                    }
                });
    }

    /**
     * Moves the message a crash left to the drafts, saying so, but for one
     * autosaved there and gone since; opens it when it
     * cannot be saved there, so it is never out of sight. Done after any save
     * under way, as the autosave of a screen just closed holds this message.
     */
    public void recoverUnsent() {
        List<File> left = new ComposeFiles(host).left();
        recovering = true;
        SAVES.execute(
                () -> {
                    kept.recover(
                            drafts::save,
                            message -> {
                                if (drafts.held(message) != null) {
                                    host.postAlive(this::recovered);
                                }
                            },
                            unsent ->
                                    host.postAlive(
                                            () -> {
                                                if (!writing) {
                                                    resume(unsent);
                                                }
                                            }));
                    kept.sweep(left);
                    // NOTE: what another app shared waits: it would be kept in
                    // the very file the message is read from.
                    kept.after(
                            () ->
                                    host.postAlive(
                                            () -> {
                                                recovering = false;
                                                onFree.run();
                                            }));
                });
    }

    private void recovered() {
        upload.run();
        host.toast(host.getString(R.string.compose_draft_recovered));
        mailList.reload();
    }

    /**
     * Opens the message again, the screen being made anew under it.
     *
     * <p>{@code untyped} is what {@link #untyped()} said of it, null when it
     * is the unsent message that is kept.
     */
    public void resumeUnsent(Prefill untyped) {
        InFlight active;
        synchronized (SAVE_LOCK) {
            active = saving;
        }
        if (untyped != null) {
            choose(untyped, () -> {}, () -> {});
            attachSave(active);
            return;
        }
        Prefill unsent = kept.read();
        kept.sweep(new ComposeFiles(host).left());
        if (unsent != null) {
            resume(unsent);
            attachSave(active);
        }
    }

    /** Follows a draft save started on the previous screen until it ends. */
    private void attachSave(InFlight active) {
        if (active == null) {
            return;
        }
        boolean done;
        synchronized (SAVE_LOCK) {
            done = active.done;
            if (!done) {
                saving = active;
                active.screen = this;
                active.then = this::keep;
                active.stuck = () -> {};
            }
        }
        if (done) {
            finishSave(active, this::keep);
        } else {
            hold(active);
        }
    }

    /** Applies the outcome of {@code save} on this screen and runs {@code then}. */
    private void finishSave(InFlight save, Runnable then) {
        if (!writing || opened == null) {
            return;
        }
        synchronized (SAVE_LOCK) {
            saving = null;
        }
        quiet = null;
        busy(false);
        Consumer<MessageCompose> asked = save.asked;
        if (save.failure != null) {
            Log.w("pimalaya", "draft not saved", save.failure);
            if (!save.quiet) {
                host.showError(save.failure, R.string.compose_draft_failed);
            } else if (!autosaveFailed && !away) {
                autosaveFailed = true;
                host.toast(host.getString(R.string.compose_draft_failed));
            }
            if (save.quiet && !away) {
                autosaveLater();
            }
            keptContent = null;
            keep();
            save.stuck.run();
            if (asked != null) {
                asked.accept(this);
            }
            return;
        }
        opened = save.message;
        loaded = save.message.body;
        keptContent = "";
        owing = true;
        showState();
        if (save.quiet) {
            untold = true;
            tell();
        } else {
            host.toast(
                    host.getString(
                            save.uploads
                                    ? R.string.compose_draft_saved
                                    : R.string.compose_draft_saved_here));
        }
        mailList.reload();
        then.run();
        if (asked != null) {
            asked.accept(this);
        }
        if (away && !busy && !attachments.isPicking()) {
            uploadDrafts();
        }
    }

    /** Says the message was autosaved, once the app is on the screen. */
    private void tell() {
        if (untold && !away) {
            untold = false;
            host.toast(host.getString(R.string.compose_draft_autosaved));
        }
    }

    private void resume(Prefill unsent) {
        if (!unsent.parentId.isEmpty()) {
            unsent.parent = parts.mail().message(unsent.parentCollection, unsent.parentId);
        }
        choose(unsent, () -> {}, () -> {});
    }

    /**
     * Opens the composer on the prefill's account when it can send.
     *
     * <p>Otherwise asks which account sends when several, taking the only one.
     * Runs {@code opened} as it opens, {@code gone} when it does not.
     */
    private void choose(Prefill prefill, Runnable opened, Runnable gone) {
        under = Panels.MAIL;
        Runnable none =
                () -> {
                    gone.run();
                    // NOTE: the message before it was let go, its fields still
                    // up: what is typed there would be kept nowhere.
                    if (!writing && host.screen == Panels.COMPOSE) {
                        host.show(Panels.MAIL);
                    }
                };
        List<AccountEntry> accounts = new ArrayList<>();
        for (AccountEntry candidate : parts.store().accountsFor(PimDomain.MAIL)) {
            // NOTE: an account with nowhere to submit is not offered rather
            // than offered and refused at the send: one connected before
            // submission was discovered at all. JMAP, Graph and Gmail submit
            // over the session they read from, whatever endpoint is stored.
            Account server = candidate.server(PimDomain.MAIL);
            boolean endpoint =
                    server != null && server.submitUrl != null && !server.submitUrl.isEmpty();
            if (endpoint || server != null && server.info().submitsOverSession()) {
                accounts.add(candidate);
            }
        }

        if (accounts.isEmpty()) {
            host.toast(host.getString(R.string.compose_no_account));
            none.run();
            return;
        }
        for (AccountEntry candidate : accounts) {
            if (candidate.email.equals(prefill.from)) {
                opened.run();
                open(candidate, prefill);
                return;
            }
        }
        prefill.draftCollection = "";
        prefill.draftId = "";
        prefill.stored = false;
        prefill.autosaved = false;
        if (accounts.size() == 1) {
            opened.run();
            open(accounts.get(0), prefill);
            return;
        }

        senders =
                Picker.one(
                        host,
                        R.string.compose_from_title,
                        accounts,
                        candidate -> candidate.email,
                        picked -> {
                            opened.run();
                            open(picked, prefill);
                        });
        senders.setOnCancelListener(dialog -> none.run());
    }

    /** Opens the composer on one account, filled with the prefill. */
    private void open(AccountEntry account, Prefill prefill) {
        this.account = account;
        this.opened = prefill;

        ((TextView) host.findViewById(R.id.compose_from))
                .setText(
                        new Recipient(SenderName.of(host, account.email), account.email).shown());
        ((ChipField) host.findViewById(R.id.compose_to)).set(prefill.to);
        ((ChipField) host.findViewById(R.id.compose_cc)).set(prefill.cc);
        ((ChipField) host.findViewById(R.id.compose_bcc)).set(prefill.bcc);
        ((EditText) host.findViewById(R.id.compose_subject)).setText(prefill.subject);
        attachments.open(prefill);
        MarkdownField body = body();
        boolean rich = prefill.rich != null ? prefill.rich : ComposeFormat.rich(host, account.email);
        if (prefill.literal) {
            body.openText(prefill.body, rich);
        } else {
            body.open(prefill.body, rich);
        }
        formatBar();
        loaded = body.markdown();
        // NOTE: the caret above a quote, where a reply is written.
        body.setSelection(0);

        copies(!prefill.cc.isEmpty() || !prefill.bcc.isEmpty());
        host.findViewById(R.id.compose_copies).setOnClickListener(view -> copies(true));
        uncover.run();
        host.show(Panels.COMPOSE);

        keptContent = null;
        keepFailed = false;
        question = null;
        autosaveFailed = false;
        quiet = null;
        synchronized (SAVE_LOCK) {
            saving = null;
        }
        busy(false);
        write();
        autosaveLater();
        attachments.add(prefill.shared);
    }

    /** Whether a message is open, to be opened again on a screen made anew. */
    public boolean isWriting() {
        return writing;
    }

    /** The message while it reads as it was opened, so it is not kept; else null. */
    public Prefill untyped() {
        return writing && untouched() ? typed() : null;
    }

    /** Starts keeping what is typed. */
    private void write() {
        writing = true;
        onWriting.accept(true);
        host.main.removeCallbacks(keeping);
        host.main.postDelayed(keeping, KEEP_MILLIS);
    }

    /** Lets the message go, nothing of it being kept, and the drafts go out. */
    private void letGo() {
        File dir = attachments.dir();
        attachments.stop();
        pause();
        uploadDrafts();
        kept.drop();
        drop(dir);
    }

    /** Stops keeping what is typed; what is kept stays. */
    private void pause() {
        writing = false;
        onWriting.accept(false);
        host.main.removeCallbacks(keeping);
        host.main.removeCallbacks(autosaving);
    }

    /** Autosaves once nothing was typed for a while. */
    private void autosaveLater() {
        host.main.removeCallbacks(autosaving);
        host.main.postDelayed(autosaving, AUTOSAVE_MILLIS);
    }

    /**
     * Saves the message to the drafts with nobody asking, if it says anything
     * new; not under a question, whose answer may be to let it go, nor before
     * the files picked for it are in.
     */
    private void autosave() {
        host.main.removeCallbacks(autosaving);
        if (!writing) {
            return;
        }
        if (busy || attachments.isAdding() || question != null && question.isShowing()) {
            autosaveLater();
            return;
        }
        if (untouched()) {
            return;
        }
        Prefill message = typed();
        if (!message.isBlank() && drafts.keeps(account.email)) {
            save(true, message, this::keep, () -> {});
        }
    }

    /**
     * Whether {@code action} has to wait: until an autosave ends, which then
     * does the last one asked, or for good while the message is worked on
     * otherwise, a send waiting for that autosave included.
     */
    private boolean waits(Consumer<MessageCompose> action) {
        if (busy && quiet != null && !quiet.sends) {
            quiet.asked = action;
        }
        return busy;
    }

    /** Sends the drafts out, if one changed. */
    private void uploadDrafts() {
        if (owing) {
            owing = false;
            upload.run();
        }
    }

    private void keepOn() {
        keep();
        write();
    }

    /**
     * Keeps what the fields say, if it changed; nothing for one untouched,
     * unless autosaved: its writer still has it open, to find it so again.
     * During an autosave too, its writer typing on; and under the file picker
     * one untouched too, as the app may be stopped there.
     */
    private void keep() {
        if (!writing || busy && quiet == null) {
            return;
        }
        String content =
                untouched() && !opened.autosaved && !attachments.isPicking()
                        ? null
                        : KeptMessage.content(typed());
        if (Objects.equals(content, keptContent)) {
            return;
        }
        keptContent = content;
        if (content == null) {
            kept.drop();
            return;
        }
        kept.keep(
                content,
                failure ->
                        host.postAlive(
                                () -> {
                                    keptContent = null;
                                    if (!keepFailed) {
                                        keepFailed = true;
                                        host.toast(host.getString(R.string.compose_not_kept));
                                    }
                                }));
    }

    /** The fields as the message to open again. */
    private Prefill typed() {
        Prefill typed = new Prefill();
        typed.from = account.email;
        typed.to = recipients(R.id.compose_to);
        typed.cc = recipients(R.id.compose_cc);
        typed.bcc = recipients(R.id.compose_bcc);
        typed.subject = value(R.id.compose_subject);
        typed.body = body().markdown();
        typed.rich = body().isRich();
        typed.inReplyTo = opened.inReplyTo;
        typed.references = opened.references;
        typed.parent = opened.parent;
        typed.draftCollection = opened.draftCollection;
        typed.draftId = opened.draftId;
        typed.savedAt = opened.savedAt;
        typed.autosaved = opened.autosaved;
        typed.untouched = untouched();
        typed.stored = opened.autosaved && typed.untouched;
        typed.dir = attachments.dir();
        typed.attachments = attachments.parts();
        return typed;
    }

    /** Keeps what is typed before the app leaves the screen, on the disk. */
    public void paused() {
        if (!writing) {
            return;
        }
        if (!attachments.isPicking()) {
            uploadDrafts();
        }
        keep();
        host.main.removeCallbacks(keeping);
        kept.settle();
    }

    /**
     * Autosaves the message, the app having left the screen; a question still
     * open goes, as it may never be answered. Not under the file picker, which
     * comes back.
     */
    public void left() {
        away = true;
        if (attachments.isPicking()) {
            return;
        }
        if (question != null) {
            question.dismiss();
            question = null;
        }
        if (!waits(MessageCompose::autosave)) {
            autosave();
        }
    }

    /** Goes on keeping what is typed, back on the screen. */
    public void resumed() {
        away = false;
        attachments.back();
        tell();
        if (writing) {
            write();
            autosaveLater();
        }
    }

    /** Takes what the picker of files to attach answered; null for nothing. */
    public void picked(Intent answer) {
        away = false;
        attachments.back();
        List<Uri> sources = ComposeAttachments.sources(answer);
        if (writing) {
            attachments.add(sources);
        } else if (!sources.isEmpty()) {
            host.toast(host.getString(R.string.attachment_failed));
        }
    }

    /**
     * Notes a change of the message's files, autosaved once all are in with the
     * app left.
     *
     * <p>Kept at once: a file may come in after the last keep of a screen on
     * its way out.
     */
    private void filesChanged() {
        changed();
        keep();
        if (away && !attachments.isPicking() && !attachments.isAdding()) {
            autosave();
        }
        if (!attachments.isAdding()) {
            onFree.run();
        }
    }

    /** Whether a file is still being added, telling its writer to wait. */
    private boolean awaitsFiles() {
        if (attachments.isAdding()) {
            host.toast(host.getString(R.string.compose_attach_wait));
            return true;
        }
        return false;
    }

    /** Whether the two copy rows are showing, and their reveal with them. */
    private void copies(boolean shown) {
        int visibility = shown ? View.VISIBLE : View.GONE;
        host.findViewById(R.id.compose_cc_row).setVisibility(visibility);
        host.findViewById(R.id.compose_bcc_row).setVisibility(visibility);
        host.findViewById(R.id.compose_copies).setVisibility(shown ? View.GONE : View.VISIBLE);
    }

    /** Leaves the composer, asking whether to save when there is anything to. */
    public void close() {
        settle(MessageCompose::leave, () -> {}, () -> {});
    }

    /** Whether it is asking what becomes of the message. */
    public boolean asks() {
        return question != null && question.isShowing();
    }

    /**
     * Leaves the composer for {@code go} rather than what it was opened from,
     * asking as {@link #close} does. A screen made anew while the message was
     * saved only leaves it, and one sending its message leaves by itself.
     */
    public void leave(Runnable go) {
        if (!writing && !busy) {
            if (senders != null && senders.isShowing()) {
                senders.cancel();
            }
            go.run();
            return;
        }
        if (asks()) {
            question.dismiss();
        }
        settle(
                screen -> {
                    if (screen != this) {
                        screen.leave();
                        return;
                    }
                    letGo();
                    under = Panels.MAIL;
                    go.run();
                },
                () -> {},
                () -> {});
    }

    /**
     * Goes on with {@code then} once the open message may go: at once when it
     * is as it was opened or saved, by an autosave too, else as its writer
     * answers, saved to the drafts, let go, or, cancelled, not at all, which
     * is {@code stay}; {@code stuck} when it was to be saved and could not.
     */
    private void settle(Consumer<MessageCompose> then, Runnable stay, Runnable stuck) {
        if (waits(screen -> screen.settle(then, stay, stuck))) {
            return;
        }
        if (untouched()) {
            then.accept(this);
            return;
        }
        AlertDialog.Builder ask =
                new AlertDialog.Builder(host)
                        .setNegativeButton(android.R.string.cancel, (dialog, which) -> stay.run())
                        .setOnCancelListener(dialog -> stay.run());
        if (!drafts.keeps(account.email)) {
            ask.setMessage(R.string.compose_discard_confirm)
                    .setPositiveButton(R.string.compose_discard, (dialog, which) -> then.accept(this));
            question = ask.show();
            return;
        }
        if (isDraft()) {
            ask.setMessage(R.string.compose_draft_kept);
        }
        ask.setTitle(R.string.compose_draft_ask)
                .setPositiveButton(R.string.compose_draft_yes, (dialog, which) -> save(() -> then.accept(this), stuck))
                .setNeutralButton(R.string.compose_draft_no, (dialog, which) -> then.accept(this));
        question = ask.show();
    }

    /** Saves the message to the drafts and stays on it. */
    public void saveDraft() {
        if (account == null || waits(MessageCompose::saveDraft) || !savable(untouched())) {
            return;
        }
        save(this::keep, () -> {});
    }

    /** Whether a save has anything new to store. */
    private boolean savable(boolean untouched) {
        return !untouched || opened.draftId.isEmpty() && !opened.isBlank();
    }

    /** Has the bar tell whether the message is saved, once for many changes. */
    private void changed() {
        if (writing) {
            autosaveLater();
        }
        if (writing && !stateDue) {
            stateDue = true;
            host.main.postDelayed(stating, STATE_MILLIS);
        }
    }

    /**
     * Tells in the bar what is open: a draft or a new message, when it was
     * saved or autosaved or that it is not, nothing being said of one still as
     * it opened, and the save button inert with nothing new to save.
     */
    public void showState() {
        host.main.removeCallbacks(stating);
        stateDue = false;
        if (opened == null) {
            return;
        }
        boolean draft = !opened.draftId.isEmpty();
        boolean untouched = untouched();
        String state = "";
        if (!untouched) {
            state = host.getString(R.string.compose_state_unsaved);
        } else if (draft && opened.savedAt > 0) {
            state =
                    host.getString(
                            opened.autosaved
                                    ? R.string.compose_state_autosaved
                                    : R.string.compose_state_saved,
                            Dates.brief(host, opened.savedAt));
        }

        View bar = host.findViewById(R.id.compose_bar);
        ((TextView) bar.findViewById(R.id.page_title))
                .setText(draft ? R.string.message_draft : R.string.compose_new);
        TextView line = bar.findViewById(R.id.page_state);
        line.setText(state);
        line.setVisibility(state.isEmpty() ? View.GONE : View.VISIBLE);
        View save = host.findViewById(R.id.bar_draft);
        save.setEnabled((!busy || quiet != null && !quiet.sends) && savable(untouched));
        save.setAlpha(save.isEnabled() ? 1f : 0.4f);
    }

    /**
     * Saves the message to the drafts, then goes on with {@code then}, or with
     * {@code stuck} when it cannot be.
     */
    private void save(Runnable then, Runnable stuck) {
        if (awaitsFiles()) {
            stuck.run();
            return;
        }
        save(false, typed(), then, stuck);
    }

    /** Saves {@code message}, {@code quiet} when nobody asked for it. */
    private void save(boolean quiet, Prefill message, Runnable then, Runnable stuck) {
        boolean uploads = account.server(PimDomain.MAIL).info().filesDrafts();
        keep();
        InFlight current = new InFlight(this, quiet, message, uploads, then, stuck);
        synchronized (SAVE_LOCK) {
            saving = current;
        }
        hold(current);
        SAVES.execute(
                () -> {
                    Exception failure = null;
                    try {
                        drafts.save(message);
                        message.autosaved = quiet;
                        kept.saved(message);
                    } catch (Exception error) {
                        failure = error;
                    }
                    MessageCompose target;
                    Runnable after;
                    synchronized (SAVE_LOCK) {
                        current.done = true;
                        current.failure = failure;
                        target = current.screen;
                        after = current.then;
                    }
                    boolean written = failure == null;
                    target.ended(
                            () -> target.finishSave(current, after),
                            () -> {
                                synchronized (SAVE_LOCK) {
                                    if (saving == current) {
                                        saving = null;
                                    }
                                }
                                if (written && !target.host.isChangingConfigurations()) {
                                    target.upload.run();
                                }
                            });
                });
    }

    /**
     * Goes on with {@code then} on the main thread, or with {@code gone} when
     * the screen is no more.
     */
    private void ended(Runnable then, Runnable gone) {
        host.main.post(() -> (host.isDestroyed() ? gone : then).run());
    }

    /** Whether the message open is one the drafts hold, once saved included. */
    public boolean isDraft() {
        return opened != null && !opened.draftId.isEmpty();
    }

    /**
     * Throws the message away, asking first: a saved one is a draft to delete,
     * one never saved is discarded.
     */
    public void discard() {
        if (account == null || waits(MessageCompose::discard)) {
            return;
        }
        boolean saved = isDraft();
        if (!saved && untouched()) {
            leave();
            return;
        }
        question = new AlertDialog.Builder(host)
                .setMessage(
                        saved
                                ? host.getResources()
                                        .getQuantityString(R.plurals.drafts_delete_confirm, 1, 1)
                                : host.getString(R.string.compose_discard_confirm))
                .setPositiveButton(
                        saved ? R.string.message_delete : R.string.compose_discard,
                        (dialog, which) -> deleteDraft())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Deletes the saved draft, as the list does, then leaves the composer.
     *
     * <p>{@link MessageView#stageDelete} asks for the upload, so none is owed.
     */
    private void deleteDraft() {
        MailStore.StoredMessage draft = drafts.held(opened);
        if (draft == null) {
            leave();
            return;
        }
        busy(true);
        messageView.stageDelete(
                List.of(draft),
                deleted -> {
                    busy(false);
                    if (deleted) {
                        owing = false;
                        leave();
                    }
                });
    }

    /** Waits for {@code save}, holding the bar's buttons if it was asked for. */
    private void hold(InFlight save) {
        quiet = save.quiet ? save : null;
        if (quiet != null && !save.sends) {
            busy = true;
        } else {
            busy(true);
        }
    }

    /** Holds the bar's buttons while the message is worked on elsewhere. */
    private void busy(boolean busy) {
        this.busy = busy;
        host.setSending(busy);
        showState();
        if (!busy) {
            host.main.post(onFree);
        }
    }

    /** Marks the message answered, its reply sent with the screen gone. */
    private void answered(MailStore.StoredMessage parent) {
        if (parent == null || parent.pending()) {
            return;
        }
        SAVES.execute(
                () -> {
                    try {
                        new MailStager(parts.pimdir(), parts.clients())
                                .stageFlag(parent, Flags.Marker.ANSWERED, true);
                    } catch (Exception error) {
                        Log.w("pimalaya", "answered not marked: " + parent.id, error);
                    }
                });
    }

    /** Shows what the composer was opened over. */
    private void back() {
        int to = under;
        under = Panels.MAIL;
        host.show(to);
    }

    /** Opens a draft the composer does not take, left back to where it was. */
    private void openRead(MailStore.StoredMessage draft, boolean thread) {
        if (thread) {
            messageView.openFromThread(draft);
        } else {
            messageView.open(draft);
        }
    }

    /** Leaves the composer, nothing of the message being kept. */
    private void leave() {
        letGo();
        back();
    }

    /** Whether every field still reads what the composer opened with. */
    private boolean untouched() {
        Prefill prefill = opened != null ? opened : new Prefill();
        return !prefill.resumed
                && recipients(R.id.compose_to).equals(asField(prefill.to))
                && recipients(R.id.compose_cc).equals(asField(prefill.cc))
                && recipients(R.id.compose_bcc).equals(asField(prefill.bcc))
                && value(R.id.compose_subject).equals(prefill.subject.trim())
                && body().markdown().trim().equals(loaded.trim())
                && attachments.reads(prefill.attachments);
    }

    /** Recipients as their field reads them back once chipped. */
    private static String asField(String recipients) {
        return Recipient.join(Recipient.parse(recipients));
    }

    /**
     * Told of a mail sent with {@link #sendAndWait}: its subject, its first
     * recipient, null for none in its To, and the `Message-ID` it was queued
     * under, bare.
     */
    public interface Waiting {
        void sent(String subject, Recipient recipient, String messageId);
    }

    /** Who files a Waiting For on a send that waits; set by the host. */
    public Waiting waiting;

    /** Composes what is on screen into the outbox ({@link MailSubmit}). */
    public void send() {
        send(false);
    }

    /** Sends, then files a Waiting For on the reply ({@link #waiting}). */
    public void sendAndWait() {
        send(true);
    }

    private void send(boolean wait) {
        if (account == null) {
            return;
        }
        if (waits(screen -> screen.send(wait))) {
            if (quiet != null) {
                quiet.sends = true;
                hold(quiet);
            }
            return;
        }
        if (recipients(R.id.compose_to).isEmpty()
                && recipients(R.id.compose_cc).isEmpty()
                && recipients(R.id.compose_bcc).isEmpty()) {
            host.toast(host.getString(R.string.compose_no_recipient));
            return;
        }

        if (awaitsFiles()) {
            return;
        }

        // NOTE: everything the fields say, read before the work moves off
        // this thread. A view is the main thread's, and the composition
        // that follows is not.
        Prefill sent = typed();
        MailSubmit.Draft draft =
                new MailSubmit.Draft(
                        account.email,
                        SenderName.of(host, account.email),
                        recipients(R.id.compose_to),
                        recipients(R.id.compose_cc),
                        recipients(R.id.compose_bcc),
                        value(R.id.compose_subject),
                        body().markdown().trim(),
                        body().isRich(),
                        opened != null ? opened.inReplyTo : "",
                        opened != null ? opened.references : "",
                        sent.paths());

        AccountEntry sender = account;
        Account server = account.server(PimDomain.MAIL);
        MailStore.StoredMessage parent =
                opened == null || !server.info().keepsAnswered() ? null : opened.parent;
        sent.untouched = false;
        kept.keep(KeptMessage.content(sent), failure -> {});
        pause();
        busy(true);
        SendNews news = SendNews.of(host);
        String id = MailSubmit.messageId(sender.email);
        SAVES.execute(
                () -> {
                    Exception failure = null;
                    Runnable said = null;
                    try {
                        said = news.sending(sender.email, id);
                        new MailSubmit(
                                        parts.clients().mail(),
                                        parts.mail(),
                                        new MailStager(parts.pimdir(), parts.clients()))
                                .queue(draft, id);
                        kept.drop();
                        drafts.remove(sent);
                        drop(sent.dir);
                        if (wait && waiting != null) {
                            List<Recipient> to = Recipient.parse(draft.to());
                            waiting.sent(
                                    draft.subject(),
                                    to.isEmpty() ? null : to.get(0),
                                    PimdirSummary.bare(id));
                        }
                    } catch (Exception error) {
                        Log.w("pimalaya", "compose failed: " + AccountEntry.redacted(sender.email), error);
                        news.forget(id);
                        failure = error;
                    }

                    Exception outcome = failure;
                    Runnable say = said;
                    ended(
                            () -> {
                                busy(false);
                                if (outcome != null) {
                                    keptContent = null;
                                    write();
                                    autosaveLater();
                                    if (away) {
                                        uploadDrafts();
                                    }
                                    host.showError(outcome, R.string.compose_failed);
                                    return;
                                }
                                owing = false;
                                say.run();
                                upload.run();
                                back();
                                // NOTE: the parent is answered once the
                                // reply is queued: both go out on the
                                // next sync.
                                if (parent != null && !parent.pending()) {
                                    messageView.stageFlag(
                                            parent,
                                            Flags.Marker.ANSWERED,
                                            true,
                                            mailList::reload);
                                } else {
                                    mailList.reload();
                                }
                            },
                            () -> {
                                if (outcome == null) {
                                    answered(parent);
                                    upload.run();
                                }
                            });
                });
    }

    /**
     * The formatting bar: shown while a rich text has the focus, each button
     * pressed while the caret sits in its style.
     */
    private void formatBar() {
        MarkdownField body = body();
        boolean shown = body.isRich() && body.hasFocus();
        host.findViewById(R.id.compose_format_bar)
                .setVisibility(shown ? View.VISIBLE : View.GONE);
        if (!shown) {
            return;
        }
        int[] ids = {
            R.id.compose_bold, R.id.compose_italic, R.id.compose_strike, R.id.compose_code,
            R.id.compose_link, R.id.compose_bullets, R.id.compose_numbers, R.id.compose_quote
        };
        String[] kinds = {
            "strong", "emphasis", "strike", "code", "link", "bullet", "ordered", "quote"
        };
        for (int index = 0; index < ids.length; index++) {
            host.findViewById(ids[index]).setActivated(body.active(kinds[index]));
        }
    }

    /** A button toggling an inline style's markers. */
    private void inline(int id, String kind) {
        host.findViewById(id).setOnClickListener(view -> body().toggle(kind));
    }

    /** A button toggling a list or a quote over the selected lines. */
    private void lines(int id, String kind) {
        host.findViewById(id).setOnClickListener(view -> body().toggleLines(kind));
    }

    /**
     * The link sheet: the text and the address of the link the caret sits
     * in, or of a new one around the selection.
     */
    private void link() {
        MarkdownField body = body();
        MarkdownField.Link current = body.link();
        PillField text =
                PillField.of(
                        host,
                        R.string.compose_link_text,
                        current != null ? current.text() : body.selected(),
                        false,
                        true);
        text.input.setInputType(InputType.TYPE_CLASS_TEXT);
        PillField url =
                PillField.of(
                        host, R.string.compose_link_url, current != null ? current.url() : "", false, true);

        LinearLayout fields = new LinearLayout(host);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(host.ui.dp(24), 0, host.ui.dp(24), 0);
        fields.addView(text.view);
        fields.addView(url.view);

        AlertDialog.Builder dialog =
                new AlertDialog.Builder(host)
                        .setTitle(R.string.compose_link_title)
                        .setView(fields)
                        .setPositiveButton(
                                R.string.compose_link_apply,
                                (shown, which) -> {
                                    String label = text.text().isEmpty() ? url.text() : text.text();
                                    body.writeLink(current, label, url.text());
                                })
                        .setNegativeButton(android.R.string.cancel, null);
        if (current != null) {
            dialog.setNeutralButton(
                    R.string.compose_link_remove,
                    (shown, which) -> body.writeLink(current, current.text(), ""));
        }
        dialog.show();
        (current == null && !body.selected().isEmpty() ? url : text).input.requestFocus();
    }

    private MarkdownField body() {
        return host.findViewById(R.id.compose_body);
    }

    private String value(int id) {
        return ((EditText) host.findViewById(id)).getText().toString().trim();
    }

    /** One address field's recipients, comma separated. */
    private String recipients(int id) {
        return ((ChipField) host.findViewById(id)).value();
    }
}
