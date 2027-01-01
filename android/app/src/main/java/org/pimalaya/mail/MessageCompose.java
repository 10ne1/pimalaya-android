package org.pimalaya.mail;

import android.app.AlertDialog;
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
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.ui.ChipField;
import org.pimalaya.ui.Dates;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.Panels;
import org.pimalaya.ui.PillField;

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
 * by itself after a pause in the typing or when the app is left. What was only
 * autosaved goes on being a draft unless, more being typed since, its writer
 * answers no, which puts back what they last saved.
 * Sending queues, offline too; both go out right after ({@link #upload}). The
 * account is fixed once opened (a server checks the sender), so with several
 * the picker comes first.
 */
public final class MessageCompose {
    /** The three address fields. */
    private static final int[] RECIPIENTS = {
        R.id.compose_to, R.id.compose_cc, R.id.compose_bcc
    };

    /** How often what is typed is kept, when it changed. */
    private static final long KEEP_MILLIS = 3_000;

    /** How soon after a change the bar tells whether it is saved. */
    private static final long STATE_MILLIS = 300;

    /** The pause in the typing after which the message is autosaved. */
    private static final long AUTOSAVE_MILLIS = 30_000;

    /** Saves drafts one at a time across screens so rotation never cuts one. */
    private static final ExecutorService SAVES =
            Executors.newSingleThreadExecutor(
                    task -> {
                        Thread thread = new Thread(task, "pimalaya-draft-save");
                        thread.setDaemon(true);
                        return thread;
                    });

    /** Guards {@link #saving} across the save thread and rotating screens. */
    private static final Object SAVE_LOCK = new Object();

    /** The draft save currently in flight, or null. */
    private static InFlight saving;

    /** What a save does to the drafts. */
    private enum Kind {
        /** Saves the message, as its writer asked. */
        SAVE,
        /** Saves it with nobody asking ({@link MailDrafts#autosave}). */
        AUTOSAVE,
        /** Puts back what its writer last saved ({@link MailDrafts#revert}). */
        REVERT
    }

    /** One draft save shared with a screen replacing the one that began it. */
    private static final class InFlight {
        final Kind kind;
        final Prefill message;
        final boolean uploads;

        /** Whether nobody asked for it, so the bar's buttons go on answering. */
        final boolean quiet;

        MessageCompose screen;
        Runnable then;
        boolean done;
        Exception failure;

        InFlight(
                MessageCompose screen,
                Kind kind,
                boolean quiet,
                Prefill message,
                boolean uploads,
                Runnable then) {
            this.screen = screen;
            this.kind = kind;
            this.quiet = quiet;
            this.message = message;
            this.uploads = uploads;
            this.then = then;
        }
    }

    private final Host host;

    private final MailParts parts;

    private final KeptMessage kept;

    private final MailDrafts drafts;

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

    /** Whether {@link #busy} is for an autosave, which holds no button. */
    private boolean quiet;

    /** What was asked during an autosave, done once it ends; null for nothing. */
    private Runnable next;

    /** The text last autosaved over {@link #opened}; null for none. */
    private Prefill autosaved;

    /** Whether a failure to autosave this message was told, once being enough. */
    private boolean autosaveFailed;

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

        /** When its writer saved that draft, in epoch milliseconds; 0 for unknown. */
        long savedAt;

        /** When that draft was autosaved; 0 for one its writer saved. */
        long autosavedAt;

        /** Whether the draft autosaved holds this very text. */
        boolean stored;

        /**
         * The draft an autosave replaced, as its writer last saved it; empty
         * when there was none.
         */
        byte[] original = new byte[0];

        /** Whether it was being written before, so it has something to lose. */
        boolean resumed;

        /** The draft held is its writer's from here on, no longer an autosave's. */
        void savedByHand() {
            autosavedAt = 0;
            stored = false;
            original = new byte[0];
        }

        /** Whether its writer ever saved it, an autosave not counting. */
        boolean isSavedByHand() {
            return autosavedAt > 0 ? original.length > 0 : !draftId.isEmpty();
        }

        /** Goes on over the draft {@code saved} is, the text left alone. */
        void over(Prefill saved) {
            draftCollection = saved.draftCollection;
            draftId = saved.draftId;
            autosavedAt = saved.autosavedAt;
            original = saved.original;
        }

        /** Whether {@code other} says the same. */
        boolean reads(Prefill other) {
            return to.equals(other.to)
                    && cc.equals(other.cc)
                    && bcc.equals(other.bcc)
                    && subject.equals(other.subject)
                    && body.equals(other.body)
                    && Objects.equals(rich, other.rich);
        }

        /** Whether it says nothing at all. */
        boolean isBlank() {
            return (to + cc + bcc + subject + body).trim().isEmpty();
        }
    }

    /** The composer of {@code messageView}, reloading {@code mailList}. */
    public MessageCompose(Host host, MailParts parts, MessageView messageView, MailList mailList) {
        this.host = host;
        this.parts = parts;
        this.messageView = messageView;
        this.mailList = mailList;
        this.kept = new KeptMessage(host);
        this.drafts = new MailDrafts(host, parts);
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
        if (writing) {
            settle(
                    () -> {
                        stop();
                        kept.drop();
                        choose(prefill);
                    });
        } else {
            choose(prefill);
        }
    }

    /**
     * Opens a draft to go on writing it, or in the reader, saying so, when the
     * composer cannot hold all of it.
     */
    public void openDraft(MailStore.StoredMessage draft) {
        host.background(
                host.interactive,
                () -> drafts.read(draft, messageView.sourceOf(draft)),
                message -> {
                    if (host.screen != Panels.MAIL) {
                        return;
                    }
                    if (message == null) {
                        messageView.open(draft);
                        host.toast(host.getString(R.string.compose_draft_read_only));
                        return;
                    }
                    open(message);
                },
                error -> {
                    Log.w("pimalaya", "draft not opened: " + draft.id, error);
                    if (host.screen == Panels.MAIL) {
                        messageView.open(draft);
                    }
                });
    }

    /**
     * Moves the message a crash left to the drafts, saying so; opens it when it
     * cannot be saved there, so it is never out of sight. Done after any save
     * under way, as the autosave of a screen just closed holds this message.
     */
    public void recoverUnsent() {
        SAVES.execute(
                () ->
                        kept.recover(
                                drafts::save,
                                () -> host.postAlive(this::recovered),
                                unsent ->
                                        host.postAlive(
                                                () -> {
                                                    if (!writing) {
                                                        resume(unsent);
                                                    }
                                                })));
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
        if (untyped != null) {
            choose(untyped);
            return;
        }
        InFlight active;
        synchronized (SAVE_LOCK) {
            active = saving;
        }
        Prefill unsent = kept.read();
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
                active.screen = this;
                active.then = this::keep;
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
        quiet = false;
        busy(false);
        Runnable asked = next;
        next = null;
        if (save.failure != null) {
            Log.w("pimalaya", "draft not saved", save.failure);
            if (!save.quiet) {
                host.showError(save.failure, R.string.compose_draft_failed);
            } else if (!autosaveFailed && !away) {
                autosaveFailed = true;
                host.toast(host.getString(R.string.compose_draft_failed));
            }
            keptContent = null;
            keep();
            if (asked != null) {
                asked.run();
            }
            return;
        }
        if (save.kind == Kind.SAVE) {
            opened = save.message;
            loaded = save.message.body;
            autosaved = null;
        } else {
            opened.over(save.message);
            autosaved = save.kind == Kind.AUTOSAVE ? save.message : null;
        }
        keptContent = "";
        owing = true;
        showState();
        if (save.kind == Kind.SAVE) {
            host.toast(
                    host.getString(
                            save.uploads
                                    ? R.string.compose_draft_saved
                                    : R.string.compose_draft_saved_here));
        } else if (save.kind == Kind.AUTOSAVE) {
            untold = true;
            tell();
        }
        mailList.reload();
        then.run();
        if (away) {
            uploadDrafts();
        }
        if (asked != null) {
            asked.run();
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
        choose(unsent);
    }

    /**
     * Opens the composer on the prefill's account when it can send.
     *
     * <p>Otherwise asks which account sends when several, taking the only one.
     */
    private void choose(Prefill prefill) {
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
            return;
        }
        for (AccountEntry candidate : accounts) {
            if (candidate.email.equals(prefill.from)) {
                open(candidate, prefill);
                return;
            }
        }
        prefill.draftCollection = "";
        prefill.draftId = "";
        prefill.savedByHand();
        if (accounts.size() == 1) {
            open(accounts.get(0), prefill);
            return;
        }

        CharSequence[] labels = new CharSequence[accounts.size()];
        for (int index = 0; index < accounts.size(); index++) {
            labels[index] = accounts.get(index).email;
        }

        new AlertDialog.Builder(host)
                .setTitle(R.string.compose_from_title)
                .setItems(labels, (dialog, which) -> open(accounts.get(which), prefill))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Opens the composer on one account, filled with the prefill. */
    private void open(AccountEntry account, Prefill prefill) {
        this.account = account;
        this.opened = prefill;

        ((TextView) host.findViewById(R.id.compose_from)).setText(account.email);
        ((ChipField) host.findViewById(R.id.compose_to)).set(prefill.to);
        ((ChipField) host.findViewById(R.id.compose_cc)).set(prefill.cc);
        ((ChipField) host.findViewById(R.id.compose_bcc)).set(prefill.bcc);
        ((EditText) host.findViewById(R.id.compose_subject)).setText(prefill.subject);
        MarkdownField body = body();
        boolean rich = prefill.rich != null ? prefill.rich : ComposeFormat.rich(host, account.email);
        body.open(prefill.body, rich);
        formatBar();
        loaded = body.markdown();
        // NOTE: the caret above a quote, where a reply is written.
        body.setSelection(0);

        copies(!prefill.cc.isEmpty() || !prefill.bcc.isEmpty());
        host.findViewById(R.id.compose_copies).setOnClickListener(view -> copies(true));
        host.show(Panels.COMPOSE);

        keptContent = null;
        keepFailed = false;
        autosaved = prefill.stored ? typed() : null;
        autosaveFailed = false;
        quiet = false;
        next = null;
        busy(false);
        write();
        autosaveLater();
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

    /** Stops keeping what is typed; what is kept stays. */
    private void stop() {
        writing = false;
        onWriting.accept(false);
        host.main.removeCallbacks(keeping);
        host.main.removeCallbacks(autosaving);
        uploadDrafts();
    }

    /** Autosaves once nothing was typed for a while. */
    private void autosaveLater() {
        host.main.removeCallbacks(autosaving);
        host.main.postDelayed(autosaving, AUTOSAVE_MILLIS);
    }

    /**
     * Saves the message to the drafts with nobody asking, if it says anything
     * new; typed back to what its writer last saved, that is put back instead.
     */
    private void autosave() {
        host.main.removeCallbacks(autosaving);
        if (!writing) {
            return;
        }
        if (busy) {
            autosaveLater();
            return;
        }
        if (untouched()) {
            if (opened.autosavedAt > 0) {
                run(Kind.REVERT, true, typed(), this::keep);
            }
            return;
        }
        Prefill message = typed();
        if (message.stored || message.isBlank() || !drafts.keeps(account.email)) {
            return;
        }
        run(Kind.AUTOSAVE, true, message, this::keep);
    }

    /**
     * Whether {@code action} has to wait: until an autosave ends, which then
     * does it, or for good while the message is worked on otherwise.
     */
    private boolean waits(Runnable action) {
        if (busy && quiet) {
            next = action;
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
     * unless an autosaved draft is still to be put back as it was.
     */
    private void keep() {
        if (!writing || busy) {
            return;
        }
        String content =
                untouched() && opened.autosavedAt == 0 ? null : KeptMessage.content(typed());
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
        typed.autosavedAt = opened.autosavedAt;
        typed.original = opened.original;
        typed.stored = autosaved != null && typed.reads(autosaved);
        return typed;
    }

    /** Keeps what is typed before the app leaves the screen, on the disk. */
    public void paused() {
        if (!writing) {
            return;
        }
        uploadDrafts();
        keep();
        host.main.removeCallbacks(keeping);
        kept.settle();
    }

    /** Autosaves the message, the app having left the screen. */
    public void left() {
        away = true;
        if (!waits(this::autosave)) {
            autosave();
        }
    }

    /** Goes on keeping what is typed, back on the screen. */
    public void resumed() {
        away = false;
        tell();
        if (writing) {
            write();
            autosaveLater();
        }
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
        settle(this::leave);
    }

    /**
     * Goes on with {@code then} once the open message may go: at once when it
     * is as it was opened or saved, by an autosave too, else as its writer
     * answers, saved to the drafts, let go, or, cancelled, not at all.
     */
    private void settle(Runnable then) {
        if (waits(() -> settle(then))) {
            return;
        }
        if (untouched()) {
            revert(then);
            return;
        }
        if (autosaveHolds()) {
            then.run();
            return;
        }
        AlertDialog.Builder ask =
                new AlertDialog.Builder(host).setNegativeButton(android.R.string.cancel, null);
        if (!drafts.keeps(account.email)) {
            ask.setMessage(R.string.compose_discard_confirm)
                    .setPositiveButton(R.string.compose_discard, (dialog, which) -> then.run())
                    .show();
            return;
        }
        if (opened.autosavedAt > 0) {
            ask.setMessage(
                    opened.isSavedByHand()
                            ? R.string.compose_draft_autosaved_undone
                            : R.string.compose_draft_autosaved_removed);
        } else if (opened.isSavedByHand()) {
            ask.setMessage(R.string.compose_draft_kept);
        }
        ask.setTitle(R.string.compose_draft_ask)
                .setPositiveButton(R.string.compose_draft_yes, (dialog, which) -> save(then))
                .setNeutralButton(R.string.compose_draft_no, (dialog, which) -> revert(then))
                .show();
    }

    /** Lets what was typed go, an autosave of it included, then {@code then}. */
    private void revert(Runnable then) {
        if (waits(() -> revert(then))) {
            return;
        }
        if (opened.autosavedAt == 0) {
            then.run();
            return;
        }
        run(Kind.REVERT, false, typed(), then);
    }

    /**
     * Saves the message to the drafts and stays on it. Asked during an
     * autosave, it makes the draft its writer's once that ends.
     */
    public void saveDraft() {
        if (account == null
                || waits(() -> save(this::keep))
                || !savable(untouched(), autosaveHolds())) {
            return;
        }
        save(this::keep);
    }

    /** Whether a save has anything new to store, an autosave counting as one. */
    private boolean savable(boolean untouched, boolean autosaved) {
        return !autosaved && (!untouched || !opened.isSavedByHand() && !opened.isBlank());
    }

    /** Whether the draft an autosave stored holds what the fields say. */
    private boolean autosaveHolds() {
        return opened.autosavedAt > 0 && typed().stored;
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
        boolean held = !untouched && autosaveHolds();
        String state = "";
        if (held) {
            state =
                    host.getString(
                            R.string.compose_state_autosaved,
                            Dates.brief(host, opened.autosavedAt));
        } else if (!untouched) {
            state = host.getString(R.string.compose_state_unsaved);
        } else if (opened.isSavedByHand() && opened.savedAt > 0) {
            state =
                    host.getString(
                            R.string.compose_state_saved, Dates.brief(host, opened.savedAt));
        }

        View bar = host.findViewById(R.id.compose_bar);
        ((TextView) bar.findViewById(R.id.page_title))
                .setText(draft ? R.string.message_draft : R.string.compose_new);
        TextView line = bar.findViewById(R.id.page_state);
        line.setText(state);
        line.setVisibility(state.isEmpty() ? View.GONE : View.VISIBLE);
        View save = host.findViewById(R.id.bar_draft);
        save.setEnabled((!busy || quiet) && savable(untouched, held));
        save.setAlpha(save.isEnabled() ? 1f : 0.4f);
    }

    /** Saves the message to the drafts, then goes on with {@code then}. */
    private void save(Runnable then) {
        if (!waits(() -> save(then))) {
            run(Kind.SAVE, false, typed(), then);
        }
    }

    /** Changes the drafts by {@code message}, then goes on with {@code then}. */
    private void run(Kind kind, boolean quiet, Prefill message, Runnable then) {
        boolean uploads = account.server(PimDomain.MAIL).info().filesDrafts();
        keep();
        InFlight current = new InFlight(this, kind, quiet, message, uploads, then);
        hold(current);
        synchronized (SAVE_LOCK) {
            saving = current;
        }
        SAVES.execute(
                () -> {
                    Exception failure = null;
                    try {
                        switch (kind) {
                            case SAVE -> drafts.save(message);
                            case AUTOSAVE -> drafts.autosave(message);
                            case REVERT -> drafts.revert(message);
                        }
                        kept.keep(KeptMessage.content(message), error -> {});
                    } catch (Exception error) {
                        failure = error;
                    }
                    MessageCompose target;
                    Runnable after;
                    synchronized (SAVE_LOCK) {
                        if (saving == current) {
                            saving = null;
                        }
                        current.done = true;
                        current.failure = failure;
                        target = current.screen;
                        after = current.then;
                    }
                    target.host.postAlive(() -> target.finishSave(current, after));
                });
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
        if (account == null || waits(this::discard)) {
            return;
        }
        boolean saved = isDraft();
        if (!saved && untouched()) {
            leave();
            return;
        }
        new AlertDialog.Builder(host)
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
        if (waits(this::deleteDraft)) {
            return;
        }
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
        quiet = save.quiet;
        if (quiet) {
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
    }

    /** Leaves the composer, nothing of the message being kept. */
    private void leave() {
        stop();
        kept.drop();
        host.showBack(Panels.MAIL);
    }

    /** Whether every field still reads what the composer opened with. */
    private boolean untouched() {
        Prefill prefill = opened != null ? opened : new Prefill();
        return !prefill.resumed
                && recipients(R.id.compose_to).equals(normalized(prefill.to))
                && recipients(R.id.compose_cc).equals(normalized(prefill.cc))
                && recipients(R.id.compose_bcc).equals(normalized(prefill.bcc))
                && value(R.id.compose_subject).equals(prefill.subject.trim())
                && body().markdown().trim().equals(loaded.trim());
    }

    /** Addresses as a recipient field reads them back once chipped. */
    private static String normalized(String addresses) {
        List<String> all = new ArrayList<>();
        for (String address : addresses.split("[,; ]+")) {
            if (!address.isEmpty()) {
                all.add(address);
            }
        }
        return String.join(", ", all);
    }

    /**
     * Told of a mail sent with {@link #sendAndWait}: its subject, its first
     * recipient and the `Message-ID` it was queued under, bare.
     */
    public interface Waiting {
        void sent(String subject, String recipient, String messageId);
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
        if (account == null || waits(() -> send(wait))) {
            return;
        }
        if (recipients(R.id.compose_to).isEmpty()
                && recipients(R.id.compose_cc).isEmpty()
                && recipients(R.id.compose_bcc).isEmpty()) {
            host.toast(host.getString(R.string.compose_no_recipient));
            return;
        }

        // NOTE: everything the fields say, read before the work moves off
        // this thread. A view is the main thread's, and the composition
        // that follows is not.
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
                        opened != null ? opened.references : "");

        AccountEntry sender = account;
        Account server = account.server(PimDomain.MAIL);
        MailStore.StoredMessage parent =
                opened == null || !server.info().keepsAnswered() ? null : opened.parent;
        keep();
        stop();
        Prefill sent = typed();
        busy(true);
        host.io.execute(
                () -> {
                    Exception failure = null;
                    try {
                        String queued =
                                new MailSubmit(
                                                parts.clients().mail(),
                                                parts.mail(),
                                                new MailStager(parts.pimdir(), parts.clients()))
                                        .queue(draft);
                        kept.drop();
                        drafts.remove(sent);
                        if (wait && waiting != null) {
                            String to = draft.to() == null ? "" : draft.to();
                            waiting.sent(
                                    draft.subject(),
                                    to.split(",")[0].trim(),
                                    PimdirSummary.bare(queued));
                        }
                    } catch (Exception error) {
                        Log.w("pimalaya", "compose failed: " + AccountEntry.redacted(sender.email), error);
                        failure = error;
                    }

                    Exception outcome = failure;
                    host.postAlive(
                            () -> {
                                busy(false);
                                if (outcome != null) {
                                    keptContent = null;
                                    write();
                                    autosaveLater();
                                    host.showError(outcome, R.string.compose_failed);
                                    return;
                                }
                                upload.run();
                                host.toast(host.getString(R.string.compose_queued));
                                host.showBack(Panels.MAIL);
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
