package org.pimalaya.mail;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.LeadingMarginSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.pimalaya.R;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.PimDomain;
import org.pimalaya.client.Flags;
import org.pimalaya.client.MailSession;
import org.pimalaya.client.MessageBody;
import org.pimalaya.file.FileActions;
import org.pimalaya.file.FileStore;
import org.pimalaya.file.FilesList;
import org.pimalaya.file.OpenedCopies;
import org.pimalaya.pimdir.ItemLinks;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.MailDate;
import org.pimalaya.ui.Avatar;
import org.pimalaya.ui.Dates;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.Linked;
import org.pimalaya.ui.Panels;
import org.pimalaya.ui.Recipient;
import org.pimalaya.ui.SelectionBar;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The reader for one message: the header card, then the message itself.
 *
 * <p>The card comes from the tapped row, so it is never blank; the body from
 * the store, else fetched once and filed. HTML renders with scripts and loads
 * off, its pictures the message's own: a remote one is a read receipt nobody
 * agreed to.
 */
public final class MessageView implements FilesList.Origins {
    /** How wide a badge row may run: the reader's own inner width. */
    private static final int CARD_INSET = 32;

    private final Host host;

    private final MailParts parts;

    /** The foreground sync, which opens a session for a fetch. */
    private final MailSync sync;

    /** What an attachment offers: open, share, save to a folder. */
    private final FileActions fileActions;

    /** The Linked card the reader's badge opens. */
    private final Linked<ItemLinks.Endpoint> linked;

    /** The list read again after a write; set by the list once built. */
    MailList mailList;

    /** The page of the open message's thread; set by the list once built. */
    ThreadPage threadPage;

    /** The composer replies and forwards open; set by it once built. */
    MessageCompose compose;

    /** The row the reader opened, and what the header is drawn from. */
    private MailStore.StoredMessage current;

    /** The message the reader shows, null when none. */
    public MailStore.StoredMessage current() {
        return current;
    }

    /**
     * What the open message's markers stand at.
     *
     * <p>Held beside the row, which is the listing's answer while the reader
     * moves them; the store is written in the same pass, so they agree with no
     * re-read per tap.
     */
    private boolean seen;

    private boolean flagged;

    private boolean answered;

    /** Whether the header card shows the recipients, the date and links. */
    private boolean unfolded;

    /** How many links the open message has, -1 while unknown or unlinkable. */
    private int links;

    /** When the open message was sent, 0 for unknown. */
    private long stamp;

    /** The open message as read, quoted by replies; null until it loads. */
    private MessageBody loaded;

    /** The message a forward is being made of; null for none. */
    private MailStore.StoredMessage forwarding;

    /** The reader, drawn in {@code host}. */
    public MessageView(
            Host host,
            MailParts parts,
            MailSync sync,
            FileActions fileActions,
            Linked<ItemLinks.Endpoint> linked) {
        this.host = host;
        this.parts = parts;
        this.sync = sync;
        this.fileActions = fileActions;
        this.linked = linked;
    }

    /** What leaving the reader raises over the mail list, null for nothing. */
    private Runnable back;

    /** Whether the reader was opened from its message's thread, its way back. */
    private boolean fromThread;

    /** Opens the reader on one row, then fetches what it does not hold. */
    public void open(MailStore.StoredMessage message) {
        open(message, null);
    }

    /** Opens the reader on one row, {@code back} run once it is left. */
    public void open(MailStore.StoredMessage message, Runnable back) {
        open(message, back, false);
    }

    /** Opens the reader on a message of the thread shown, left back to it. */
    void openFromThread(MailStore.StoredMessage message) {
        open(message, null, true);
    }

    private void open(MailStore.StoredMessage message, Runnable back, boolean fromThread) {
        this.back = back;
        this.fromThread = fromThread;
        current = message;
        loaded = null;
        seen = message.seen();
        flagged = message.flagged();
        answered = message.answered();
        unfolded = false;
        links = -1;
        stamp = message.stamp;

        header(message);
        badges(new ArrayList<>());
        thread(message, 1);
        actions();
        fold();
        loading();
        host.show(Panels.MESSAGE);

        load(message);
        countThread(message);
    }

    /**
     * Counts the message's thread for its badge, apart from its body, which
     * must not wait for a search index being built.
     */
    private void countThread(MailStore.StoredMessage message) {
        mailList.reads()
                .execute(
                        () -> {
                            int count = parts.mail().thread(message).size();
                            host.postAlive(
                                    () -> {
                                        if (current == message) {
                                            thread(message, count);
                                        }
                                    });
                        });
    }

    /** The search index took in what was written: the thread may be another. */
    void folded() {
        if (current != null) {
            countThread(current);
        }
    }

    /** Leaves the reader for what it was opened from. */
    public void leave() {
        Runnable from = back;
        back = null;
        if (fromThread) {
            fromThread = false;
            host.showBack(Panels.THREAD);
            return;
        }
        host.showBack(Panels.MAIL);
        if (from != null) {
            from.run();
        }
    }

    /**
     * The badge opening the message's thread, saying how many messages are in
     * it; none for a message alone.
     */
    private void thread(MailStore.StoredMessage message, int count) {
        TextView badge = host.findViewById(R.id.message_view_thread);
        badge.setVisibility(count > 1 ? View.VISIBLE : View.GONE);
        badge.setText(
                host.getResources().getQuantityString(R.plurals.thread_messages, count, count));
        badge.setOnClickListener(
                view -> {
                    if (fromThread) {
                        leave();
                    } else {
                        threadPage.open(message, back);
                    }
                });
    }

    /** The header the store already knows, drawn before anything loads. */
    private void header(MailStore.StoredMessage message) {
        TextView avatar = host.findViewById(R.id.message_view_avatar);
        avatar.setText(Avatar.letter(message.fromAddress));
        Avatar.paint(avatar, message.fromAddress);

        ((TextView) host.findViewById(R.id.message_view_subject))
                .setText(
                        message.subject.isEmpty()
                                ? host.getString(R.string.message_no_subject)
                                : message.subject);
        ((TextView) host.findViewById(R.id.message_view_from)).setText(sender(message));
        ((TextView) host.findViewById(R.id.message_view_mailbox))
                .setText(message.mailboxLabel + " · " + message.accountEmail);

        // NOTE: a scroll keeps the taps on it, so its text takes them itself.
        View.OnClickListener toggle =
                view -> {
                    unfolded = !unfolded;
                    fold();
                };
        host.findViewById(R.id.message_view_card).setOnClickListener(toggle);
        host.findViewById(R.id.message_view_recipients).setOnClickListener(toggle);
    }

    /**
     * Draws the header card folded or not.
     *
     * <p>Folded: the sender, on one line, and how long ago. Unfolded: the
     * sender whole, the recipients once the body brought them, the exact date
     * and the Linked badge.
     */
    private void fold() {
        boolean recipients = unfolded && loaded != null && (!loaded.to().isEmpty() || !loaded.cc().isEmpty());
        ((TextView) host.findViewById(R.id.message_view_from))
                .setMaxLines(unfolded ? Integer.MAX_VALUE : 1);
        host.findViewById(R.id.message_view_recipients_scroll)
                .setVisibility(recipients ? View.VISIBLE : View.GONE);
        host.findViewById(R.id.message_view_linked)
                .setVisibility(unfolded && links >= 0 ? View.VISIBLE : View.GONE);

        TextView date = host.findViewById(R.id.message_view_date);
        if (stamp <= 0) {
            date.setText("");
        } else if (unfolded) {
            date.setText(Dates.full(host, stamp) + " (" + Dates.relative(host, stamp) + ")");
        } else {
            date.setText(Dates.relative(host, stamp));
        }

        ImageView chevron = host.findViewById(R.id.message_view_fold);
        chevron.setImageResource(unfolded ? R.drawable.ic_expand_less : R.drawable.ic_expand_more);
        host.findViewById(R.id.message_view_card)
                .setContentDescription(host.getString(R.string.message_details));
    }

    /** The sender as the header names them: the name over the address. */
    private String sender(MailStore.StoredMessage message) {
        if (message.fromName.isEmpty()) {
            return message.fromAddress;
        }
        return message.fromName + " <" + message.fromAddress + ">";
    }

    /**
     * Renders the message, from the store, else the server, filing a fetch.
     *
     * <p>The store first, always: a sent message is immutable, so the filed
     * copy is the message, and the reader works offline.
     */
    private void load(MailStore.StoredMessage message) {
        AccountEntry account = accountOf(message.accountEmail);
        if (account == null) {
            state(host.getString(R.string.message_no_account));
            return;
        }

        // NOTE: off the io executor, which a step of the background fill or
        // of the body download can hold for seconds: someone is waiting.
        host.interactive.execute(
                () -> {
                    MessageBody loaded = null;
                    boolean fetched = false;
                    Exception failure = null;
                    try {
                        MailReader.Read read =
                                reader().read(message, () -> openOnline(message, account));
                        if (read.body == null) {
                            throw new IllegalStateException(
                                    host.getString(R.string.message_failed));
                        }
                        loaded = read.body;
                        fetched = read.fetched;
                    } catch (Exception error) {
                        Log.w("pimalaya", "message fetch failed: " + message.id, error);
                        failure = error;
                    }
                    // NOTE: read whether or not the body came: a message
                    // whose body was released keeps its attachments listed.
                    List<FileStore.StoredFile> files =
                            message.pending()
                                    ? new ArrayList<>()
                                    : reader().attachments(message, loaded);
                    ItemLinks.Endpoint self = MailStore.endpointOf(message);
                    int links = self == null ? -1 : parts.links().links(self).size();

                    MessageBody outcome = loaded;
                    boolean stored = fetched;
                    Exception error = failure;
                    host.postAlive(
                            () -> {
                                // NOTE: its row is on the phone now, no
                                // longer dimmed.
                                if (stored) {
                                    mailList.reload();
                                }
                                // NOTE: the reader may have left while the
                                // fetch ran, and a second message may
                                // already be on screen.
                                if (current != message) {
                                    return;
                                }
                                badges(files);
                                linked(message, links);
                                if (outcome == null) {
                                    state(host.message(error, R.string.message_failed));
                                    return;
                                }
                                render(outcome);
                                // NOTE: after the body, not before it. The
                                // fetch asks for BODY.PEEK[], so a read that
                                // failed leaves the message unread, which is
                                // the honest answer: nothing was read.
                                if (!seen) {
                                    write(Flags.Marker.SEEN, true);
                                }
                            });
                });
    }

    /**
     * The reader of the message's account, on a stage-only mail driver.
     *
     * <p>No account, so it serves a mutation's storage yields and reaches no
     * server: all the reader and composer need, a sync pushing what it stages.
     */
    private MailReader reader() {
        return new MailReader(
                parts.mail(),
                parts.files(),
                parts.clients().mail(),
                new MailStager(parts.pimdir(), parts.clients()));
    }

    /**
     * A session to fetch the message on, when there is a network.
     *
     * <p>Else the body step brings it back online within its window, or an
     * open.
     */
    private MailSession openOnline(MailStore.StoredMessage message, AccountEntry account) {
        if (!sync.online()) {
            boolean taken =
                    MailBodies.takes(
                            message.sortKey,
                            parts.mail().mailboxWindow(message.collection),
                            parts.mail().roles().get(message.collection),
                            MailOffline.whole(host, message.collection));
            throw new IllegalStateException(
                    host.getString(
                            taken
                                    ? R.string.message_not_on_phone
                                    : R.string.message_not_on_phone_later));
        }
        return sync.openMail(account);
    }

    /**
     * The badge opening the message's Linked card, counting its links.
     *
     * <p>Hidden for a message that cannot be linked ({@code count} -1), and
     * while the header card is folded.
     */
    private void linked(MailStore.StoredMessage message, int count) {
        links = count;
        fold();
        TextView badge = host.findViewById(R.id.message_view_linked);
        badge.setText(
                count == 0
                        ? host.getString(R.string.linked_link_to)
                        : host.getResources()
                                .getQuantityString(R.plurals.linked_count, count, count));
        badge.setOnClickListener(
                view ->
                        linked.dialog(
                                MailStore.endpointOf(message),
                                message.subject,
                                () ->
                                        host.io.execute(
                                                () -> {
                                                    int links =
                                                            parts.links()
                                                                    .links(
                                                                            MailStore.endpointOf(
                                                                                    message))
                                                                    .size();
                                                    host.postAlive(
                                                            () -> {
                                                                if (current == message) {
                                                                    linked(message, links);
                                                                }
                                                            });
                                                })));
    }

    /** What a tap on an attachment offers: open, share, or save to a folder. */
    private void choose(MailStore.StoredMessage message, FileStore.StoredFile attachment) {
        FileActions.Source bytes = () -> fileOf(message, attachment);
        CharSequence[] actions = {
            host.getString(R.string.attachment_open),
            host.getString(R.string.files_share),
            host.getString(R.string.attachment_save)
        };
        new AlertDialog.Builder(host)
                .setTitle(fileActions.label(attachment))
                .setItems(
                        actions,
                        (dialog, which) -> {
                            if (which == 0) {
                                fileActions.open(attachment, bytes);
                            } else if (which == 1) {
                                fileActions.share(attachment, bytes);
                            } else {
                                fileActions.saveToFolder(attachment, bytes);
                            }
                        })
                .show();
    }

    /**
     * The file one attachment is read from.
     *
     * <p>A saved copy's blob, else the part the bridge writes out of the
     * message's blob, fetched first when not held, and again when the blob
     * fails its name ({@link MailReader#part}). Every backend reads the whole
     * message, though a part fetch would spare the rest.
     */
    public java.io.File fileOf(MailStore.StoredMessage message, FileStore.StoredFile attachment) {
        java.io.File saved = parts.files().saved(attachment);
        if (saved != null) {
            return saved;
        }
        java.io.File source = sourceOf(message);
        if (source == null) {
            throw new IllegalStateException(host.getString(R.string.attachment_failed));
        }
        java.io.File part = OpenedCopies.partFile(host, attachment.seq);
        reader().part(
                message, source, attachment.part, part, () -> sync.openMail(fetchable(message)));
        return part;
    }

    /** A message's stored body, fetched first when not held; null if it is not kept. */
    java.io.File sourceOf(MailStore.StoredMessage message) {
        java.io.File source = parts.mail().sourceFile(message);
        if (source != null) {
            return source;
        }
        AccountEntry account = fetchable(message);
        reader().fetch(message, () -> sync.openMail(account));
        host.postAlive(mailList::reload);
        return parts.mail().sourceFile(message);
    }

    /**
     * The account a message's body is fetched from, refused when it is gone
     * or there is no network.
     */
    private AccountEntry fetchable(MailStore.StoredMessage message) {
        AccountEntry account = accountOf(message.accountEmail);
        if (account == null) {
            throw new IllegalStateException(host.getString(R.string.message_no_account));
        }
        if (!sync.online()) {
            throw new IllegalStateException(host.getString(R.string.message_not_on_phone_later));
        }
        return account;
    }

    /**
     * A stand-in's file: its message's part, refused when the message is gone.
     */
    @Override
    public java.io.File fileOf(FileStore.Origin origin, FileStore.StoredFile file) {
        MailStore.StoredMessage message =
                origin == null
                        ? null
                        : parts.mail().message(origin.collection, origin.linkId);
        if (message == null || file.part == null) {
            throw new IllegalStateException(host.getString(R.string.files_no_message));
        }
        return fileOf(message, file);
    }

    /** Opens the message a file came from in the reader. */
    @Override
    public void openOrigin(FileStore.Origin origin) {
        host.io.execute(
                () -> {
                    MailStore.StoredMessage message =
                            parts.mail().message(origin.collection, origin.linkId);
                    host.postAlive(
                            () -> {
                                if (message == null) {
                                    host.toast(host.getString(R.string.files_no_message));
                                } else {
                                    open(message);
                                }
                            });
                });
    }

    /** The message's actions: copy and flags on top, the rest at the bottom. */
    private void actions() {
        // NOTE: a message still in the outbox has no markers to move and is
        // filed nowhere. It has never been anywhere that keeps any, and
        // offering them would promise a state nothing would remember.
        boolean pending = current != null && current.pending();
        // NOTE: a waiting message has nothing to answer yet; one that may
        // have gone is sent again only when the user says so.
        boolean uncertain = current != null && current.uncertain;

        View copy = host.findViewById(R.id.message_view_copy);
        copy.setVisibility(pending ? View.GONE : View.VISIBLE);
        copy.setOnClickListener(view -> chooseMailbox(true));

        ImageButton flags = host.findViewById(R.id.message_view_flags);
        flags.setVisibility(pending ? View.GONE : View.VISIBLE);
        flags.setImageTintList(
                android.content.res.ColorStateList.valueOf(
                        host.getColor(flagged ? R.color.star_line : R.color.ink)));
        flags.setOnClickListener(view -> chooseFlags());

        List<SelectionBar.Action> bottom = new ArrayList<>();
        if (uncertain) {
            bottom.add(
                    new SelectionBar.Action(
                            R.drawable.ic_send,
                            R.string.message_send_again,
                            () -> sendAgain(current)));
        } else if (!pending) {
            bottom.add(
                    new SelectionBar.Action(
                            R.drawable.ic_reply,
                            R.string.message_reply,
                            () -> compose.open(reply(current, loaded))));
        }
        if (!pending) {
            bottom.add(
                    new SelectionBar.Action(
                            R.drawable.ic_forward,
                            R.string.message_forward,
                            this::forward));
            bottom.add(
                    new SelectionBar.Action(
                            R.drawable.ic_move_item,
                            R.string.message_move,
                            () -> chooseMailbox(false)));
        }
        bottom.add(
                new SelectionBar.Action(
                        R.drawable.ic_delete_bar, R.string.message_delete, this::confirmDelete));
        SelectionBar.fill(host, host.findViewById(R.id.message_bottom), bottom);
    }

    /**
     * Asks which markers the open message carries, then stages the changes.
     *
     * <p>Read, important, and answered where the backend keeps it.
     */
    private void chooseFlags() {
        MailStore.StoredMessage message = current;
        AccountEntry account = accountOf(message.accountEmail);
        boolean keepsAnswered =
                account != null
                        && account.server(PimDomain.MAIL) != null
                        && account.server(PimDomain.MAIL).info().keepsAnswered();

        List<Flags.Marker> markers = new ArrayList<>(List.of(Flags.Marker.SEEN, Flags.Marker.FLAGGED));
        List<CharSequence> labels =
                new ArrayList<>(
                        List.of(
                                host.getString(R.string.message_flag_seen),
                                host.getString(R.string.message_flagged)));
        if (keepsAnswered) {
            markers.add(Flags.Marker.ANSWERED);
            labels.add(host.getString(R.string.message_flag_answered));
        }
        boolean[] checked = new boolean[markers.size()];
        for (int index = 0; index < markers.size(); index++) {
            checked[index] = on(markers.get(index));
        }

        new AlertDialog.Builder(host)
                .setTitle(R.string.message_flags)
                .setMultiChoiceItems(
                        labels.toArray(new CharSequence[0]),
                        checked,
                        (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(
                        android.R.string.ok,
                        (dialog, which) -> {
                            for (int index = 0; index < markers.size(); index++) {
                                if (checked[index] != on(markers.get(index))) {
                                    write(markers.get(index), checked[index]);
                                }
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Whether the open message carries one marker, as the reader holds it. */
    private boolean on(Flags.Marker marker) {
        switch (marker) {
            case SEEN:
                return seen;
            case FLAGGED:
                return flagged;
            case ANSWERED:
                return answered;
            default:
                return false;
        }
    }

    /**
     * Asks which of its account's mailboxes the open message goes to.
     *
     * <p>Every one but its own, the outbox and Gmail's All Mail, under the
     * names the list shows; then stages a move, or a {@code copy}.
     */
    private void chooseMailbox(boolean copy) {
        MailStore.StoredMessage message = current;
        host.io.execute(
                () -> {
                    String allMail =
                            MailStore.allMailOf(parts.mail().accountIdOf(message.accountEmail));
                    String outbox = parts.mail().outbox().outboxOf(message.accountEmail);
                    List<String> targets = new ArrayList<>();
                    List<String> names = new ArrayList<>();
                    for (PimdirCollections.Stored mailbox :
                            parts.mail().loadMailboxes(List.of(message.accountEmail))) {
                        if (mailbox.id.equals(message.collection)
                                || mailbox.id.equals(outbox)
                                || mailbox.id.equals(allMail)) {
                            continue;
                        }
                        targets.add(mailbox.id);
                        names.add(parts.mail().mailboxLabel(mailbox));
                    }
                    host.postAlive(
                            () -> {
                                if (current != message) {
                                    return;
                                }
                                if (targets.isEmpty()) {
                                    host.toast(host.getString(R.string.message_no_other_mailbox));
                                    return;
                                }
                                new AlertDialog.Builder(host)
                                        .setTitle(
                                                copy
                                                        ? R.string.message_copy_to
                                                        : R.string.message_move_to)
                                        .setItems(
                                                names.toArray(new CharSequence[0]),
                                                (dialog, which) ->
                                                        file(
                                                                message,
                                                                targets.get(which),
                                                                names.get(which),
                                                                copy))
                                        .setNegativeButton(android.R.string.cancel, null)
                                        .show();
                            });
                });
    }

    /**
     * Stages a move or a copy of {@code message} into {@code target}.
     *
     * <p>Store only, as every action: the next sync carries it out as a server
     * move or copy, a move out of the trash at once. A move leaves the reader,
     * the message gone from where it was opened.
     */
    private void file(MailStore.StoredMessage message, String target, String name, boolean copy) {
        host.io.execute(
                () -> {
                    Exception failure = null;
                    boolean trashed = "trash".equals(parts.mail().roles().get(message.collection));
                    try {
                        MailStager stager = new MailStager(parts.pimdir(), parts.clients());
                        if (copy) {
                            stager.stageCopy(message, target);
                        } else {
                            stager.stageMove(message, target);
                        }
                    } catch (Exception error) {
                        Log.w("pimalaya", "message " + (copy ? "copy" : "move") + " failed", error);
                        failure = error;
                    }
                    Exception error = failure;
                    host.postAlive(
                            () -> {
                                if (error != null) {
                                    host.showError(error, R.string.message_write_failed);
                                    return;
                                }
                                host.toast(
                                        host.getString(
                                                copy
                                                        ? R.string.message_copied
                                                        : R.string.message_moved,
                                                name));
                                if (trashed && !copy) {
                                    compose.upload.run();
                                }
                                mailList.reload();
                                if (!copy && current == message) {
                                    leave();
                                }
                            });
                });
    }

    /**
     * Takes a message out of the trash, then runs {@code done}.
     *
     * <p>Goes at once, or once there is a network. No mailbox is asked for: the
     * server says where the message belongs ({@link MailStore#restoresTo}).
     */
    public void restore(MailStore.StoredMessage message, Runnable done) {
        host.io.execute(
                () -> {
                    Exception failure = null;
                    try {
                        new MailStager(parts.pimdir(), parts.clients())
                                .stageMove(message, parts.mail().restoresTo(message));
                    } catch (Exception error) {
                        Log.w("pimalaya", "message restore failed", error);
                        failure = error;
                    }
                    Exception error = failure;
                    host.postAlive(
                            () -> {
                                if (error != null) {
                                    host.showError(error, R.string.deleted_restore_failed);
                                    return;
                                }
                                compose.upload.run();
                                host.toast(host.getString(R.string.deleted_mail_restored));
                                mailList.reload();
                                done.run();
                            });
                });
    }

    /**
     * Queues a message that did not go to be sent again, leaving the reader.
     */
    private void sendAgain(MailStore.StoredMessage message) {
        SendNews news = SendNews.of(host);
        host.io.execute(
                () -> {
                    Exception failure = null;
                    Runnable said = null;
                    try {
                        said = news.sending(message.accountEmail, message.id);
                        parts.mail().outbox().resendOutgoing(message.queued.id());
                    } catch (Exception error) {
                        Log.w("pimalaya", "send again failed", error);
                        news.forget(message.id);
                        failure = error;
                    }
                    Exception error = failure;
                    Runnable say = said;
                    host.postAlive(
                            () -> {
                                if (error != null) {
                                    host.showError(error, R.string.message_write_failed);
                                    return;
                                }
                                say.run();
                                compose.upload.run();
                                mailList.reload();
                                if (current == message) {
                                    leave();
                                }
                            });
                });
    }

    /**
     * A reply to everyone on the message, the account's own address left out.
     *
     * <p>A message the account sent answers its recipients. The quote and the
     * people beyond the sender wait for the body; before it, the sender alone.
     */
    private MessageCompose.Prefill reply(MailStore.StoredMessage message, MessageBody body) {
        MailReply.People people =
                MailReply.replyAll(
                        message.accountEmail,
                        message.fromName,
                        message.fromAddress,
                        body != null ? body.to() : null,
                        body != null ? body.cc() : null);

        MessageCompose.Prefill prefill = new MessageCompose.Prefill();
        prefill.from = message.accountEmail;
        prefill.to = people.to();
        prefill.cc = people.cc();
        prefill.subject = MailReply.prefixed("Re:", message.subject);
        prefill.parent = message;
        List<String> thread = parts.mail().threadOf(message.collection, message.id);
        if (!thread.isEmpty()) {
            prefill.inReplyTo = MailReply.inReplyTo(thread);
            prefill.references = MailReply.references(thread);
        }
        if (body != null) {
            // NOTE: a reply follows the original: an HTML one is quoted as
            // Markdown in a rich reply, a plain one as text in a plain one.
            prefill.rich = html(body);
            prefill.body =
                    "\n\n"
                            + host.getString(
                                    R.string.compose_quote_intro, when(message), sender(message))
                            + "\n"
                            + MailReply.quoted(
                                    prefill.rich ? SpannedMarkdown.html(body.body()) : plain(body));
        }
        return prefill;
    }

    /**
     * Opens a forward with every file of the message, the pictures of its text
     * included, off the main thread: its body may have to be fetched first.
     *
     * <p>Nothing opens when it cannot be read whole, its reader told why, nor
     * once the reader is on something else.
     */
    private void forward() {
        MailStore.StoredMessage message = current;
        MessageBody read = loaded;
        if (forwarding == message) {
            return;
        }
        forwarding = message;
        File dir = new ComposeFiles(host).fresh();
        host.interactive.execute(
                () -> {
                    MessageCompose.Prefill prefill = null;
                    Exception failure = null;
                    try {
                        prefill = forward(message, read, dir);
                    } catch (Exception error) {
                        Log.w("pimalaya", "message not forwarded: " + message.id, error);
                        failure = error;
                    }
                    MessageCompose.Prefill made = prefill;
                    Exception error = failure;
                    host.main.post(
                            () -> {
                                if (forwarding == message) {
                                    forwarding = null;
                                }
                                boolean here =
                                        !host.isDestroyed()
                                                && host.screen == Panels.MESSAGE
                                                && current == message;
                                if (here && made != null) {
                                    compose.open(made);
                                    return;
                                }
                                MessageCompose.drop(dir);
                                if (here) {
                                    host.toast(host.message(error, R.string.message_failed));
                                }
                            });
                });
    }

    /** A forward, {@code read} what the reader shows, its files in {@code dir}. */
    private MessageCompose.Prefill forward(
            MailStore.StoredMessage message, MessageBody read, File dir) throws IOException {
        Supplier<MailSession> open = () -> sync.openMail(fetchable(message));
        MessageBody body = read != null ? read : reader().read(message, open).body;
        if (body == null) {
            throw new IllegalStateException(host.getString(R.string.message_failed));
        }
        MessageCompose.Prefill prefill = forward(message, body);
        if (!body.isTextAlone()) {
            File source = sourceOf(message);
            if (source == null) {
                throw new IllegalStateException(host.getString(R.string.message_failed));
            }
            Files.createDirectories(dir.toPath());
            prefill.attachments = ComposeFiles.parts(reader().forward(message, source, dir, open));
            prefill.dir = dir;
        }
        return prefill;
    }

    /** A forward's text: no recipient, the subject marked, headers over it. */
    private MessageCompose.Prefill forward(MailStore.StoredMessage message, MessageBody body) {
        MessageCompose.Prefill prefill = new MessageCompose.Prefill();
        prefill.from = message.accountEmail;
        prefill.subject = MailReply.prefixed("Fwd:", message.subject);
        StringBuilder text = new StringBuilder("\n\n");
        text.append(host.getString(R.string.compose_forward_intro)).append('\n');
        text.append("From: ").append(sender(message)).append('\n');
        text.append("Date: ").append(when(message)).append('\n');
        text.append("Subject: ").append(message.subject).append('\n');
        text.append("To: ").append(body.to()).append('\n');
        if (!body.cc().isEmpty()) {
            text.append("Cc: ").append(body.cc()).append('\n');
        }
        prefill.rich = html(body);
        text.append('\n').append(prefill.rich ? SpannedMarkdown.html(body.body()) : plain(body));
        prefill.body = text.toString();
        return prefill;
    }

    /** Whether the message is HTML, which a rich reply or forward carries. */
    private static boolean html(MessageBody body) {
        return MessageBody.HTML.equals(body.kind());
    }

    /** The message's text, an HTML body read down to what it says. */
    private static String plain(MessageBody body) {
        if (MessageBody.HTML.equals(body.kind())) {
            return android.text.Html.fromHtml(body.body(), android.text.Html.FROM_HTML_MODE_COMPACT)
                    .toString()
                    .trim();
        }
        return body.body().trim();
    }

    /** When the message was sent, as a quote's intro says it. */
    private String when(MailStore.StoredMessage message) {
        return message.stamp > 0 ? Dates.full(host, message.stamp) : "";
    }

    /** Stages one marker on the open message, then redraws the buttons. */
    private void write(Flags.Marker flag, boolean add) {
        MailStore.StoredMessage message = current;
        stageFlag(
                message,
                flag,
                add,
                () -> {
                    if (current != message) {
                        return;
                    }
                    if (flag == Flags.Marker.SEEN) {
                        seen = add;
                    } else if (flag == Flags.Marker.FLAGGED) {
                        flagged = add;
                    } else if (flag == Flags.Marker.ANSWERED) {
                        answered = add;
                    }
                    actions();
                    mailList.reload();
                });
    }

    /**
     * Stages one marker, then runs {@code done} on the main thread.
     *
     * <p>The reader's toggles and the list's star write here, to the store
     * only: the next sync pushes the difference, so it works offline.
     */
    void stageFlag(
            MailStore.StoredMessage message, Flags.Marker flag, boolean add, Runnable done) {
        stageFlag(List.of(message), flag, add, done);
    }

    /** Stages one marker on every message, the list's selection's toggles. */
    void stageFlag(
            List<MailStore.StoredMessage> messages, Flags.Marker flag, boolean add, Runnable done) {
        host.io.execute(
                () -> {
                    Exception failure = null;
                    for (MailStore.StoredMessage message : messages) {
                        if (message.pending()) {
                            continue;
                        }
                        try {
                            new MailStager(parts.pimdir(), parts.clients())
                                    .stageFlag(message, flag, add);
                        } catch (Exception error) {
                            Log.w("pimalaya", "message flag failed: " + message.id, error);
                            if (failure == null) {
                                failure = error;
                            }
                        }
                    }

                    Exception error = failure;
                    host.postAlive(
                            () -> {
                                if (error != null) {
                                    host.showError(error, R.string.message_write_failed);
                                    return;
                                }
                                done.run();
                            });
                });
    }

    /** Draws a star toggle: filled yellow when on, outlined when off. */
    static void starOf(Host host, ImageView star, boolean on) {
        star.setImageResource(on ? R.drawable.ic_star_marked : R.drawable.ic_star);
        if (on) {
            star.clearColorFilter();
        } else {
            star.setColorFilter(host.ui.resolveColor(android.R.attr.textColorSecondary));
        }
    }

    /** Asks before deleting: the reader is one tap from losing a message. */
    private void confirmDelete() {
        MailStore.StoredMessage message = current;
        confirmDelete(
                List.of(message),
                () -> {
                    if (current == message) {
                        leave();
                    }
                });
    }

    /**
     * Asks before deleting {@code messages}, then stages and runs {@code done}.
     *
     * <p>It counts the messages lost for good: those in the trash, which
     * nothing brings back. It names drafts as such when there is nothing else, and
     * says how many go with other messages, as a thread's do.
     * A message in two mailboxes, both given, is one message.
     */
    public void confirmDelete(List<MailStore.StoredMessage> messages, Runnable done) {
        host.io.execute(
                () -> {
                    Set<String> counted = new HashSet<>();
                    Set<String> lost = new HashSet<>();
                    Set<String> drafted = new HashSet<>();
                    int drafts = 0;
                    for (MailStore.StoredMessage message : messages) {
                        String one = message.accountEmail + "\n" + message.id;
                        counted.add(one);
                        if (parts.mail().erases(message)) {
                            lost.add(one);
                        }
                        if (parts.mail().draftOf(message) != null) {
                            drafts++;
                            drafted.add(one);
                        }
                    }
                    int count = counted.size();
                    int unrestorable = lost.size();
                    int unfinished = drafts < messages.size() ? drafted.size() : 0;
                    int asked =
                            drafts == messages.size()
                                    ? R.plurals.drafts_delete_confirm
                                    : R.plurals.messages_delete_confirm;
                    host.postAlive(
                            () -> {
                                String question =
                                        host.getResources()
                                                .getQuantityString(
                                                        asked, count, count);
                                if (unrestorable > 0) {
                                    String warning =
                                            count == 1
                                                    ? host.getString(
                                                            R.string.message_delete_unrestorable)
                                                    : host.getResources()
                                                            .getQuantityString(
                                                                    R.plurals
                                                                            .messages_delete_unrestorable,
                                                                    unrestorable,
                                                                    unrestorable);
                                    question += "\n\n" + warning;
                                }
                                if (unfinished > 0) {
                                    question += "\n\n"
                                            + host.getResources()
                                                    .getQuantityString(
                                                            R.plurals.messages_delete_drafts,
                                                            unfinished,
                                                            unfinished);
                                }
                                new AlertDialog.Builder(host)
                                        .setMessage(question)
                                        .setPositiveButton(
                                                R.string.message_delete,
                                                (dialog, which) -> stageDelete(messages, done))
                                        .setNegativeButton(android.R.string.cancel, null)
                                        .show();
                            });
                });
    }

    /**
     * Stages the messages' deletion, reloads the list, runs {@code done}.
     *
     * <p>The toast says what {@link MailStager#stageDelete} staged. A delete
     * for good and a draft's go at once, or once there is a network. An account
     * with no trash keeping no {@code \Deleted} marker is refused: the change
     * would fail once per sync forever.
     */
    void stageDelete(List<MailStore.StoredMessage> messages, Runnable done) {
        stageDelete(
                messages,
                deleted -> {
                    if (deleted) {
                        done.run();
                    }
                });
    }

    /**
     * Stages the messages' deletion, reloads the list, and tells {@code done}
     * whether it succeeded (false when refused for lack of a trash or failed).
     */
    void stageDelete(List<MailStore.StoredMessage> messages, Consumer<Boolean> done) {
        List<MailStore.StoredMessage> staged = new ArrayList<>();
        boolean refused = false;
        for (MailStore.StoredMessage message : messages) {
            AccountEntry account = accountOf(message.accountEmail);
            if (parts.mail().policy().trashOf(message.accountEmail).isEmpty()
                    && !message.pending()
                    && account != null
                    && account.server(PimDomain.MAIL) != null
                    && !account.server(PimDomain.MAIL).info().keepsDeleted()) {
                refused = true;
                continue;
            }
            staged.add(message);
        }
        if (refused) {
            host.toast(host.getString(R.string.message_delete_no_trash));
        }
        if (staged.isEmpty()) {
            done.accept(false);
            return;
        }

        host.io.execute(
                () -> {
                    Exception failure = null;
                    MailStager.Deletion first = null;
                    boolean owed = false;
                    for (MailStore.StoredMessage message : staged) {
                        try {
                            MailStager.Deletion deletion =
                                    new MailStager(parts.pimdir(), parts.clients())
                                            .stageDelete(message);
                            if (first == null) {
                                first = deletion;
                            }
                            owed |=
                                    deletion == MailStager.Deletion.ERASED
                                            || message.collection.equals(
                                                    parts.mail().draftsOf(message.accountEmail));
                        } catch (Exception error) {
                            Log.w("pimalaya", "message delete failed: " + message.id, error);
                            if (failure == null) {
                                failure = error;
                            }
                        }
                    }

                    Exception error = failure;
                    MailStager.Deletion deletion = first;
                    boolean uploads = owed;
                    host.postAlive(
                            () -> {
                                if (uploads) {
                                    compose.upload.run();
                                }
                                if (error != null) {
                                    host.showError(error, R.string.message_write_failed);
                                    done.accept(false);
                                    return;
                                }
                                if (staged.size() > 1) {
                                    host.toast(
                                            host.getResources()
                                                    .getQuantityString(
                                                            R.plurals.messages_deleted,
                                                            staged.size(),
                                                            staged.size()));
                                } else if (deletion != MailStager.Deletion.WITHDRAWN) {
                                    host.toast(deletedOf(staged.get(0), deletion));
                                }
                                mailList.reload();
                                done.accept(true);
                            });
                });
    }

    /** What deleting one message did, as its toast says. */
    private String deletedOf(MailStore.StoredMessage message, MailStager.Deletion deletion) {
        switch (deletion) {
            case MOVED:
                return host.getString(
                        R.string.message_deleted, host.getString(R.string.mail_chip_trash));
            case ERASED:
                return host.getString(R.string.message_deleted_for_good);
            default:
                return host.getString(R.string.message_deleted_in_place);
        }
    }

    /** The account the message came from, null when it is gone. */
    private AccountEntry accountOf(String email) {
        for (AccountEntry account : parts.store().accountsFor(PimDomain.MAIL)) {
            if (account.email.equals(email)) {
                return account;
            }
        }
        return null;
    }

    /** Fills the header in from the fetch, then shows the body. */
    private void render(MessageBody message) {
        loaded = message;
        ((TextView) host.findViewById(R.id.message_view_recipients))
                .setText(recipients(message));
        host.findViewById(R.id.message_view_recipients_scroll).scrollTo(0, 0);
        long sent = MailDate.toStamp(message.date());
        if (sent > 0) {
            stamp = sent;
        }
        fold();

        if (MessageBody.HTML.equals(message.kind())) {
            body(html(current, message));
        } else if (MessageBody.PLAIN.equals(message.kind())) {
            body(text(message.body()));
        } else {
            state(host.getString(R.string.message_no_content));
        }
    }

    /**
     * Who the message went to: each recipient on a line of their own, under
     * the header naming them, what runs past the line set in under it.
     */
    private CharSequence recipients(MessageBody message) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        recipients(text, R.string.message_to, message.to());
        recipients(text, R.string.message_cc, message.cc());
        return text;
    }

    private void recipients(SpannableStringBuilder text, int header, String field) {
        int indent = host.dp(12);
        boolean first = true;
        for (Recipient recipient : Recipient.parse(field)) {
            if (text.length() > 0) {
                text.append('\n');
            }
            int start = text.length();
            text.append(
                    first ? host.getString(header, recipient.toString()) : recipient.toString());
            text.setSpan(
                    new LeadingMarginSpan.Standard(first ? 0 : indent, 2 * indent),
                    start,
                    text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            first = false;
        }
    }

    /** Shows one view as the body, in place of whatever was there. */
    private void body(View view) {
        FrameLayout frame = clearBody();
        frame.addView(view);
        frame.setVisibility(View.VISIBLE);
        host.findViewById(R.id.message_view_state).setVisibility(View.GONE);
        host.findViewById(R.id.message_view_loading).setVisibility(View.GONE);
    }

    /** A spinner in the body's place, while the body is on its way. */
    private void loading() {
        clearBody().setVisibility(View.GONE);
        host.findViewById(R.id.message_view_state).setVisibility(View.GONE);
        host.findViewById(R.id.message_view_loading).setVisibility(View.VISIBLE);
    }

    /** A word in the body's place: nothing to show, or a failure. */
    private void state(String message) {
        TextView state = host.findViewById(R.id.message_view_state);
        state.setText(message);
        state.setVisibility(View.VISIBLE);

        clearBody().setVisibility(View.GONE);
        host.findViewById(R.id.message_view_loading).setVisibility(View.GONE);
    }

    /**
     * Empties the body frame, destroying a web view rather than dropping it.
     *
     * <p>A detached WebView keeps its renderer, piling up one per message.
     */
    private FrameLayout clearBody() {
        FrameLayout frame = host.findViewById(R.id.message_view_body);
        for (int index = 0; index < frame.getChildCount(); index++) {
            if (frame.getChildAt(index) instanceof WebView) {
                ((WebView) frame.getChildAt(index)).destroy();
            }
        }
        frame.removeAllViews();
        return frame;
    }

    /** How far a plain body's text pinches, from its 15sp. */
    private static final float MIN_TEXT = 10f;

    private static final float MAX_TEXT = 40f;

    /**
     * A plain body: selectable text, wrapped to the width, scrolling on its
     * own, pinched to zoom.
     */
    private View text(String body) {
        TextView view = new TextView(host);
        view.setText(body);
        view.setTextIsSelectable(true);
        view.setTextColor(host.ui.resolveColor(android.R.attr.textColorPrimary));
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        view.setPadding(host.dp(16), 0, host.dp(16), host.dp(16));

        float density = host.getResources().getDisplayMetrics().scaledDensity;
        ScaleGestureDetector pinch =
                new ScaleGestureDetector(
                        host,
                        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            @Override
                            public boolean onScale(ScaleGestureDetector detector) {
                                float size =
                                        view.getTextSize() / density * detector.getScaleFactor();
                                view.setTextSize(
                                        TypedValue.COMPLEX_UNIT_SP,
                                        Math.max(MIN_TEXT, Math.min(MAX_TEXT, size)));
                                return true;
                            }
                        });
        ScrollView scroll =
                new ScrollView(host) {
                    @Override
                    public boolean dispatchTouchEvent(MotionEvent event) {
                        pinch.onTouchEvent(event);
                        // NOTE: a second finger down is a pinch, not a scroll
                        // nor a selection.
                        if (event.getPointerCount() > 1) {
                            return true;
                        }
                        return super.dispatchTouchEvent(event);
                    }
                };
        scroll.addView(view);
        return scroll;
    }

    /**
     * An HTML body: a web view that can neither script nor phone home, its
     * pictures those the message itself carries.
     */
    private View html(MailStore.StoredMessage message, MessageBody body) {
        WebView view = new WebView(host);

        // NOTE: mail is written for a white page; a platform inversion turns
        // some messages fully black.
        view.setBackgroundColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            view.getSettings().setAlgorithmicDarkeningAllowed(false);
        }

        view.getSettings().setJavaScriptEnabled(false);
        view.getSettings().setBlockNetworkLoads(true);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setUseWideViewPort(true);
        view.getSettings().setLoadWithOverviewMode(true);
        // NOTE: pinch to zoom, for a layout shrunk to fit or small print.
        view.getSettings().setSupportZoom(true);
        view.getSettings().setBuiltInZoomControls(true);
        view.getSettings().setDisplayZoomControls(false);

        // NOTE: a link opens outside the message, and only one the reader
        // tapped in the message itself (linkIntent), never a refresh or a
        // frame loading on its own.
        view.setWebViewClient(
                new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(
                            WebView view, WebResourceRequest request) {
                        Intent intent =
                                linkIntent(
                                        request.getUrl(),
                                        request.hasGesture(),
                                        request.isForMainFrame());
                        if (intent != null) {
                            open(intent);
                        }
                        return true;
                    }

                    @Override
                    public WebResourceResponse shouldInterceptRequest(
                            WebView view, WebResourceRequest request) {
                        String scheme = String.valueOf(request.getUrl().getScheme());
                        if (request.isForMainFrame() || LOCAL_SCHEMES.contains(scheme)) {
                            return null;
                        }
                        // NOTE: on top of the blocked network: whatever else
                        // the message names is answered with nothing.
                        return picture(message, body, request.getUrl());
                    }
                });

        view.loadDataWithBaseURL(null, fitToWidth(body.body()), "text/html", "UTF-8", null);
        return view;
    }

    /** The schemes of what an HTML body holds itself, which it may load. */
    private static final Set<String> LOCAL_SCHEMES = Set.of("about", "data");

    /**
     * The picture of the message an address in its HTML names by {@code cid:}
     * (RFC 2392), nothing for any other; on a thread of the web view's.
     */
    private WebResourceResponse picture(
            MailStore.StoredMessage message, MessageBody body, Uri url) {
        String cid =
                "cid".equalsIgnoreCase(url.getScheme())
                        ? Uri.decode(url.getEncodedSchemeSpecificPart())
                        : null;
        for (MessageBody.Picture picture : body.pictures()) {
            if (!picture.cid().equals(cid)) {
                continue;
            }
            File scratch = MailEngine.scratch(host);
            try {
                File source = parts.mail().sourceFile(message);
                if (source != null) {
                    File content = new File(scratch, "picture");
                    parts.clients()
                            .mail()
                            .messagePart(source, source.getName(), picture.part(), content);
                    // NOTE: open, it is read to its end once its name is gone.
                    return new WebResourceResponse(
                            picture.mime(), null, new FileInputStream(content));
                }
            } catch (Exception error) {
                Log.w("pimalaya", "picture not read: " + message.id, error);
            } finally {
                MailEngine.discard(scratch);
            }
        }
        return new WebResourceResponse(
                "text/plain",
                null,
                404,
                "Not Found",
                Map.of(),
                new ByteArrayInputStream(new byte[0]));
    }

    /** The schemes a link in a message may open. */
    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto");

    /**
     * The intent a link in a message opens, null when it opens nothing.
     *
     * <p>Nothing untapped (a meta refresh opens a tracker), in a frame, or off
     * the web's and mail's schemes; browsable only, as a browser would open it.
     */
    static Intent linkIntent(Uri url, boolean gesture, boolean mainFrame) {
        String scheme = url == null ? null : url.getScheme();
        if (!gesture
                || !mainFrame
                || scheme == null
                || !LINK_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))) {
            return null;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW, url);
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        intent.setComponent(null);
        intent.setSelector(null);
        return intent;
    }

    /**
     * Hands a link to whatever handles it, silent when nothing does.
     *
     * <p>The link stays out of the log: a sign-in link carries its token.
     */
    private void open(Intent intent) {
        try {
            host.startActivity(intent);
        } catch (Exception error) {
            Log.w("pimalaya", "no handler for a " + intent.getScheme() + " link", error);
        }
    }

    /**
     * Wraps a message's HTML so nothing exceeds the viewport.
     *
     * <p>Desktop layouts then reflow instead of scrolling sideways. One that
     * still runs wider is shrunk to fit: no initial scale is set, so the
     * overview mode zooms out to the content's width.
     */
    private static String fitToWidth(String body) {
        return "<!DOCTYPE html><html><head>"
                + "<meta name=\"viewport\" content=\"width=device-width\">"
                + "<style>"
                + "html, body { margin: 0; padding: 0; background: #ffffff; color: #000000; }"
                + "body { padding: 12px; overflow-wrap: break-word; word-break: break-word; }"
                + "* { max-width: 100% !important; min-width: 0 !important; box-sizing: border-box; }"
                + "img, video { height: auto !important; }"
                + "table { width: 100% !important; }"
                + "td, th { overflow-wrap: break-word; word-break: break-word; }"
                + "pre { white-space: pre-wrap; word-wrap: break-word; }"
                + "</style></head><body>"
                + body
                + "</body></html>";
    }

    /**
     * One badge per attachment, packed onto as many rows as it takes.
     *
     * <p>Packed by hand because the platform has no wrapping row: the
     * alternative is a horizontal scroll, which hides the third
     * attachment of a message behind an edge nothing says is there.
     */
    private void badges(List<FileStore.StoredFile> attachments) {
        LinearLayout container = host.findViewById(R.id.message_view_attachments);
        container.removeAllViews();
        container.setVisibility(attachments.isEmpty() ? View.GONE : View.VISIBLE);

        int available =
                host.getResources().getDisplayMetrics().widthPixels - host.dp(CARD_INSET);
        int free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);

        LinearLayout row = null;
        int used = 0;
        MailStore.StoredMessage message = current;
        for (FileStore.StoredFile attachment : attachments) {
            View badge = badge(attachment);
            badge.setOnClickListener(view -> choose(message, attachment));
            badge.measure(free, free);
            int width = badge.getMeasuredWidth() + host.dp(8);

            if (row == null || used + width > available) {
                row = new LinearLayout(host);
                row.setOrientation(LinearLayout.HORIZONTAL);
                container.addView(row);
                used = 0;
            }

            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(host.dp(8));
            params.topMargin = host.dp(8);
            row.addView(badge, params);
            used += width;
        }
    }

    /** One attachment badge: a paperclip, the name, and how big it is. */
    private View badge(FileStore.StoredFile attachment) {
        ImageView icon = new ImageView(host);
        icon.setImageResource(R.drawable.ic_attach_file);
        icon.setImageTintList(
                android.content.res.ColorStateList.valueOf(
                        host.ui.resolveColor(android.R.attr.textColorSecondary)));

        TextView label = new TextView(host);
        label.setText(name(attachment));
        label.setTextColor(host.ui.resolveColor(android.R.attr.textColorPrimary));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams labelParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.setMarginStart(host.dp(6));

        LinearLayout badge = new LinearLayout(host);
        badge.setOrientation(LinearLayout.HORIZONTAL);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setBackgroundResource(R.drawable.badge_background);
        badge.setPadding(host.dp(10), host.dp(6), host.dp(12), host.dp(6));
        badge.addView(icon, new LinearLayout.LayoutParams(host.dp(16), host.dp(16)));
        badge.addView(label, labelParams);
        return badge;
    }

    /** What a badge calls an attachment, size included. */
    private String name(FileStore.StoredFile attachment) {
        String name = label(attachment);
        return attachment.size == null || attachment.size <= 0
                ? name
                : name + " · " + FileActions.size(host, attachment.size);
    }

    /** An attachment's name, or what stands for none. */
    private String label(FileStore.StoredFile attachment) {
        return attachment.name.isEmpty()
                ? host.getString(R.string.message_attachment_unnamed)
                : attachment.name;
    }
}
