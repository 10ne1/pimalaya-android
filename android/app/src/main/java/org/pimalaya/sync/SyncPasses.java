package org.pimalaya.sync;

import android.content.Context;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.LocalBook;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.account.SyncScope;
import org.pimalaya.account.TokenRenewal;
import org.pimalaya.calendar.CalendarEngine;
import org.pimalaya.calendar.CalendarRows;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.calendar.RemoteAccount;
import org.pimalaya.client.Account;
import org.pimalaya.client.Addressbook;
import org.pimalaya.client.BackendInfo;
import org.pimalaya.client.Calendar;
import org.pimalaya.client.Clients;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.MailSession;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.OauthGrant;
import org.pimalaya.client.OauthTokens;
import org.pimalaya.client.PimalayaException;
import org.pimalaya.client.SubmissionRefused;
import org.pimalaya.client.SubmissionUncertain;
import org.pimalaya.client.Transport;
import org.pimalaya.contact.BookEntry;
import org.pimalaya.contact.CardStore;
import org.pimalaya.contact.ContactEngine;
import org.pimalaya.contact.ContactPhonePass;
import org.pimalaya.mail.MailBodies;
import org.pimalaya.mail.MailCounts;
import org.pimalaya.mail.MailEngine;
import org.pimalaya.mail.MailState;
import org.pimalaya.mail.MailStep;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MailTally;
import org.pimalaya.mail.MailWindow;
import org.pimalaya.mail.Outbox;
import org.pimalaya.mail.SendNews;
import org.pimalaya.mail.SenderName;
import org.pimalaya.mail.StepRun;
import org.pimalaya.phone.PhoneMirror;
import org.pimalaya.pimdir.DeletedItems;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirEngine;
import org.pimalaya.pimdir.PimdirStorage;
import org.pimalaya.pimdir.PimdirSummary;

/**
 * Every remote and phone pass, headless and blocking: run it off main.
 *
 * <p>Account lookup, book self-heal and refresh-and-retry live here once. A
 * caller keeps its own state: {@link SyncCoordinator} the dock and account
 * cache, the background check nothing ({@link #HEADLESS}).
 */
public final class SyncPasses {
    /**
     * What a pass reports as it goes, every hook on the sync thread.
     *
     * <p>For the sync dock and the account cache.
     */
    public interface Progress extends PimdirEngine.Progress {
        /** The pass moved on to one account, null between accounts. */
        void account(String email);

        /**
         * How many of an account's books, mailboxes or calendars have landed.
         */
        void collections(PimDomain domain, int done, int total);

        /** A token refresh re-persisted the account's credentials. */
        default void accountRefreshed(AccountEntry updated) {}

        /**
         * The pass waits from now on for what it cannot count (a first sync's
         * or a step's bodies): its bar runs indeterminate.
         */
        default void uncounted() {}
    }

    /** A pass nobody watches, the background check's. */
    public static final Progress HEADLESS =
            new Progress() {
                @Override
                public void account(String email) {}

                @Override
                public void collections(PimDomain domain, int done, int total) {}

                @Override
                public void step(PimDomain domain, int stage, int count) {}
            };

    /** What the passes read and write. */
    public record Parts(
            PimdirDb pimdir,
            CardStore cards,
            SecureStore accounts,
            MailStore mail,
            EventStore events,
            Clients clients) {}

    /**
     * Outcome of a remote run: pulled, pushed, conflicted, first failure.
     *
     * <p>Conflicts await manual resolution. Phone passes are not reported: the
     * phone is a view of the store, not a sync.
     */
    public static final class Outcome {
        final Set<String> remoteIn = new HashSet<>();
        final Set<String> remoteOut = new HashSet<>();
        final Set<String> remoteChanged = new HashSet<>();
        int conflicts;

        /** The first failure, null when every account went through. */
        public Exception failure;

        /** Folds one book's report in; the sets dedupe across passes. */
        void absorb(ContactEngine.Report report) {
            remoteIn.addAll(report.remoteIn);
            remoteOut.addAll(report.remoteOut);
            remoteChanged.addAll(report.remoteChanged);
            conflicts += report.conflicts;
        }
    }

    /** What one mail pass over every account came to. */
    public static final class MailPass {
        /** The first failure, null when every account went through. */
        public Exception failure;
        /** How many outbox messages went out. */
        public int sent;

        /**
         * Whether trying again may do, for a failure that is no refused
         * sign-in, the user's to mend.
         */
        public boolean again;

        /** Takes one account's failure, null for none. */
        private void failed(Exception error) {
            if (error == null) {
                return;
            }
            if (failure == null) {
                failure = error;
            }
            again |= !SignInRefusals.refusal(error);
        }
    }

    private final Context context;
    private final CardStore base;
    private final PimdirDb pimdir;
    private final SecureStore store;
    private final Clients clients;
    private final MailStore mail;
    private final EventStore events;
    private final Progress progress;

    /** What the passes read and write, the background check reading it too. */
    final Parts parts;

    /** Passes over {@code parts}, reporting to {@code progress}. */
    public SyncPasses(Context context, Parts parts, Progress progress) {
        this.parts = parts;
        this.context = context;
        this.base = parts.cards();
        this.pimdir = parts.pimdir();
        this.store = parts.accounts();
        this.clients = parts.clients();
        this.mail = parts.mail();
        this.events = parts.events();
        this.progress = progress;
    }

    /**
     * The full remote run, the in-app sync's unit.
     *
     * <p>Re-fetches books a schema rebuild dropped, then syncs each account's
     * books on one engine. A 401 refreshes and retries once; a failing account
     * never blocks the others, its error riding the outcome.
     */
    public Outcome syncRemote() {
        return syncRemote(SyncScope.all(context));
    }

    /** The remote run narrowed to what {@code scope} takes. */
    public Outcome syncRemote(SyncScope scope) {
        Outcome outcome = new Outcome();

        // NOTE: self-heal an account whose addressbooks a schema rebuild
        // dropped by re-fetching them all-subscribed. The local account
        // never appears here (synthesized in memory, seeded on launch).
        Set<String> known = new HashSet<>();
        for (BookEntry entry : base.loadAllAddressbooks()) {
            known.add(entry.accountEmail);
        }
        // NOTE: only the accounts that cover contacts. An account connected
        // for mail alone has no address books to re-fetch, and asking its
        // server for some would fail once per sync.
        for (AccountEntry account : store.loadAll()) {
            if (!account.covers(PimDomain.CONTACTS)
                    || known.contains(account.email)
                    || !scope.account(account.email)) {
                continue;
            }
            try {
                List<Addressbook> books;
                try (Transport transport = new Transport()) {
                    books =
                            clients.contact().listAddressbooks(
                                    transport, account.server(PimDomain.CONTACTS));
                }
                base.replaceAddressbooks(account.email, books);
                new PimdirCollections(pimdir, context)
                        .replace(
                                account.email,
                                PimdirSummary.CONTACT,
                                PimdirCollections.of(account.email, books),
                                PimdirStorage.SERVER);
            } catch (Exception error) {
                Log.w("pimalaya", "addressbook recovery failed", error);
            }
        }

        Map<String, List<BookEntry>> byAccount = new LinkedHashMap<>();
        for (BookEntry entry : base.loadSubscribedAddressbooks()) {
            if (!scope.collection(entry.accountEmail, entry.book.url())) {
                continue;
            }
            byAccount
                    .computeIfAbsent(entry.accountEmail, email -> new ArrayList<>())
                    .add(entry);
        }

        for (Map.Entry<String, List<BookEntry>> group : byAccount.entrySet()) {
            if (LocalBook.is(group.getKey())) {
                continue;
            }
            AccountEntry entry = entryFor(group.getKey());
            if (entry == null) {
                continue;
            }

            AccountCredential contacts = entry.credential(PimDomain.CONTACTS);
            try {
                syncAccount(
                        entry.email, entry.server(PimDomain.CONTACTS), group.getValue(), outcome);
                SyncStamps.mark(context, entry.email);
                SignInRefusals.note(context, entry.email, PimDomain.CONTACTS.id, null);
            } catch (Exception error) {
                if (PimdirEngine.expiredToken(error) && contacts.renewable()) {
                    try {
                        syncAccount(entry.email, refresh(entry), group.getValue(), outcome);
                        SyncStamps.mark(context, entry.email);
                        SignInRefusals.note(context, entry.email, PimDomain.CONTACTS.id, null);
                        continue;
                    } catch (Exception retryError) {
                        error = retryError;
                    }
                }

                // NOTE: one account failing (revoked token, server down)
                // must not block the others.
                Log.w("pimalaya", "sync failed for " + group.getKey(), error);
                SignInRefusals.note(context, entry.email, PimDomain.CONTACTS.id, error);
                if (outcome.failure == null) {
                    outcome.failure = error;
                }
            }
        }

        return outcome;
    }

    /**
     * The phone spoke alone, offline and silent: every mirrored book's pass.
     *
     * <p>Tallies into {@code report}; a book with no Android account or
     * permission is skipped. Answers the failure, or null.
     */
    public Exception syncPhone(ContactEngine.Report report) {
        try {
            ContactPhonePass engine = new ContactPhonePass(pimdir, clients);
            for (BookEntry entry : phoneSyncedBooks()) {
                engine.sync(entry.book.url(), report);
            }
        } catch (Exception error) {
            return error;
        }
        return null;
    }

    /**
     * The calendars' phone spoke alone, offline and silent.
     *
     * <p>Answers whether a shown calendar brought a calendar-app edit in;
     * nothing without the calendar permission.
     */
    public boolean syncPhoneCalendars() {
        if (!PhoneMirror.CALENDAR.granted(context)) {
            return false;
        }
        boolean changed = false;
        for (String collection : CalendarRows.shown(context)) {
            changed |= CalendarRows.phonePass(pimdir, collection);
        }
        return changed;
    }

    /** The subscribed books set to mirror into the phone's contacts. */
    public List<BookEntry> phoneSyncedBooks() {
        List<BookEntry> phone = new ArrayList<>();
        for (BookEntry entry : base.loadSubscribedAddressbooks()) {
            if (entry.phoneSynced) {
                phone.add(entry);
            }
        }
        return phone;
    }

    /**
     * One account's engine pass over its subscribed books, sharing one driver.
     *
     * <p>io-pimdir's engine reconciles each, and the account-level backends
     * list their cards once per pass. The books are listed first for their
     * roles (default, read only), and each one the store holds is registered
     * under the server, subscribed or not (pimdir STORAGE §15.6); the roster
     * itself is left as it is.
     */
    private void syncAccount(
            String email, Account account, List<BookEntry> books, Outcome outcome)
            throws Exception {
        if (progress != null) {
            progress.account(email);
        }
        try (Transport primary = new Transport()) {
            try {
                new PimdirCollections(pimdir, context)
                        .restate(
                                email,
                                PimdirSummary.CONTACT,
                                PimdirStorage.SERVER,
                                PimdirCollections.of(
                                        email, clients.contact().listAddressbooks(primary, account)));
            } catch (Exception error) {
                // NOTE: a 401 is the pass's to refresh on, anything else
                // leaves the books as last stated.
                if (PimdirEngine.expiredToken(error)) {
                    throw error;
                }
                Log.w("pimalaya", "addressbook roles failed for " + AccountEntry.redacted(email), error);
            }

            ContactEngine engine = engine(primary, account);
            if (progress != null) {
                progress.collections(PimDomain.CONTACTS, 0, books.size());
            }

            for (int index = 0; index < books.size(); index++) {
                BookEntry entry = books.get(index);
                outcome.absorb(engine.syncBook(entry.book.url(), entry.remoteSynced));
                if (progress != null) {
                    progress.collections(PimDomain.CONTACTS, index + 1, books.size());
                }
            }
        }
    }

    /** An engine wired to the pass's progress display, steps and counts. */
    private ContactEngine engine(Transport primary, Account account) {
        ContactEngine engine = new ContactEngine(base, pimdir, clients, primary, account);
        if (progress != null) {
            engine.progress = progress;
        }
        return engine;
    }

    /** Refreshes the contacts token and returns the fresh credentials. */
    private Account refresh(AccountEntry entry) {
        return refreshed(entry, PimDomain.CONTACTS).server(PimDomain.CONTACTS);
    }

    /**
     * Renews one domain's credential, re-persists the account, answers it.
     *
     * <p>Once for every domain signing in with it: stored once per consent
     * ({@link AccountCredential}), since a provider rotating refresh tokens
     * retires the old one on use.
     */
    AccountEntry refreshed(AccountEntry entry, PimDomain domain) {
        // NOTE: one renewal per credential at a time, across the workers of a
        // pass: a rotating provider retires a refresh token on its first use
        // (TokenRenewal). One write, and every domain signing in with this
        // credential is renewed by it, there being only the one copy.
        AccountEntry updated =
                TokenRenewal.renew(
                        store,
                        entry,
                        domain,
                        credential -> {
                            try (Transport transport = new Transport()) {
                                OauthGrant grant = credential.renewal.grant();
                                // NOTE: the refresh names no scope, keeping
                                // the server's default.
                                OauthTokens tokens =
                                        clients.account().refresh(
                                                transport,
                                                new OauthGrant(
                                                        grant.tokenEndpoint(),
                                                        grant.clientId(),
                                                        grant.clientSecret(),
                                                        null),
                                                credential.refreshToken());
                                return new TokenRenewal.Renewed(
                                        tokens.accessToken(), tokens.refreshToken());
                            }
                        });

        if (progress != null) {
            progress.accountRefreshed(updated);
        }
        return updated;
    }

    /**
     * One account's calls in one domain, its access token kept fresh.
     *
     * <p>A 401 refreshes the token once and runs again, later calls on the new
     * one. A token lives about an hour: without this a session's second OAuth
     * sync keeps failing.
     */
    final class Session {
        private AccountEntry account;
        private final PimDomain domain;

        private Session(AccountEntry account, PimDomain domain) {
            this.account = account;
            this.domain = domain;
        }

        /**
         * Runs {@code call}, refreshing once on a 401; any thread may call.
         *
         * <p>The call that saw the old token refreshes, the others retry on the
         * new one: a provider rotating refresh tokens retires the old one.
         */
        <T> T call(Call<T> call) throws Exception {
            AccountEntry used = current();
            try {
                return call.on(used.server(domain));
            } catch (Exception error) {
                if (!PimdirEngine.expiredToken(error) || !used.credential(domain).renewable()) {
                    throw error;
                }
                return call.on(renewedSince(used).server(domain));
            }
        }

        private synchronized AccountEntry current() {
            return account;
        }

        /** The account renewed past {@code used}, unless a call already did. */
        private synchronized AccountEntry renewedSince(AccountEntry used) {
            if (account == used) {
                account = refreshed(account, domain);
            }
            return account;
        }
    }

    /** One call against a domain's endpoint, retryable after a refresh. */
    interface Call<T> {
        T on(Account server) throws Exception;
    }

    /** A token-refreshing scope for one account's domain. */
    Session session(AccountEntry account, PimDomain domain) {
        return new Session(account, domain);
    }

    /**
     * The stored contacts account for an address, or null.
     *
     * <p>Scoped to contacts, the domain this pass syncs: one address can be
     * connected for several, and the address alone could hand back a mail
     * account and sync a mailbox as a book.
     */
    private AccountEntry entryFor(String email) {
        for (AccountEntry entry : store.loadAll()) {
            if (entry.covers(PimDomain.CONTACTS) && entry.email.equals(email)) {
                return entry;
            }
        }
        return null;
    }

    /**
     * Every mail account's outbox drained and, with {@code listing}, synced.
     *
     * <p>On the calling thread, over the accounts the scope takes. A metered
     * network lists nothing, what the phone wrote going out all the same: the
     * outbox, then the mailboxes that owe an upload ({@link #owing}).
     */
    public MailPass mailPass(SyncScope scope, boolean listing) {
        progress.account(null);
        MailPass pass = new MailPass();
        Set<String> queued = queued(scope);
        for (AccountEntry account : accountsFor(PimDomain.MAIL)) {
            if (!scope.account(account.email) || (!listing
                            && !queued.contains(account.email)
                            && owing(account, scope).isEmpty())) {
                continue;
            }
            progress.account(account.email);
            // NOTE: one connection for the drain, the walk and every marker
            // the reader moved, not one apiece.
            try (MailSession session = openMail(account)) {
                // NOTE: the outbox first, so a message sent a moment ago is
                // already in the sent mailbox by the time the walk beside it
                // lists one.
                try {
                    if (scope.collection(account.email, mail.outbox().outboxOf(account.email))) {
                        pass.sent += drainOutbox(account, session);
                    }
                } catch (Exception error) {
                    Log.w("pimalaya", "outbox drain failed: " + AccountEntry.redacted(account.email), error);
                    pass.failed(error);
                }

                pass.failed(
                        listing
                                ? fetchMail(account, session, scope)
                                : upload(account, session, scope));
            } catch (Exception error) {
                Log.w("pimalaya", "mail sync failed: " + AccountEntry.redacted(account.email), error);
                pass.failed(error);
            }
        }
        // NOTE: a message its server holds no more is kept by nothing: what
        // restores one is the server's trash.
        synchronized (pimdir.locks().store) {
            new DeletedItems(pimdir, context).purgeMail();
        }
        return pass;
    }

    /** The accounts with a message waiting in an outbox the scope takes. */
    private Set<String> queued(SyncScope scope) {
        Set<String> queued = new HashSet<>();
        for (MailStore.StoredMessage waiting : mail.outbox().waiting()) {
            if (scope.collection(waiting.accountEmail, waiting.collection)) {
                queued.add(waiting.accountEmail);
            }
        }
        return queued;
    }

    /** The {@code Message-ID}s of what waits to be handed over, bare. */
    Set<String> waiting() {
        Set<String> waiting = new HashSet<>();
        for (MailStore.StoredMessage message : mail.outbox().waiting()) {
            waiting.add(message.id);
        }
        return waiting;
    }

    /** Those of {@link #waiting} whose account must sign in again first. */
    Set<String> waitingSignIn() {
        Set<String> waiting = new HashSet<>();
        for (MailStore.StoredMessage message : mail.outbox().waiting()) {
            if (SignInRefusals.refused(
                    context, message.accountEmail, PimDomain.MAIL.id, SignInRefusals.SENDING)) {
                waiting.add(message.id);
            }
        }
        return waiting;
    }

    /** Whether a pass listing nothing would have anything to do. */
    boolean owes(SyncScope scope) {
        Set<String> queued = queued(scope);
        for (AccountEntry account : accountsFor(PimDomain.MAIL)) {
            if (scope.account(account.email)
                    && (queued.contains(account.email) || !owing(account, scope).isEmpty())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The mailboxes holding something written here that the server takes.
     *
     * <p>The drafts, and the sent mail where its copy is the app's to file.
     * Where the provider keeps none of the app's drafts or files sent mail
     * itself, what is staged stays so whatever is pushed.
     *
     * <p>The trash too, with a message deleted for good or restored there, a
     * mailbox whose message was deleted for good before its move to the trash
     * went, and one waiting to list what a restore moved into it.
     */
    List<String> owing(AccountEntry account, SyncScope scope) {
        BackendInfo info = account.server(PimDomain.MAIL).info();
        PimdirStorage storage = new PimdirStorage(pimdir);
        MailEngine engine =
                new MailEngine(pimdir, clients, null, accountIdOf(account.email));
        List<String> owing = new ArrayList<>();
        String trash =
                info.filesDrafts() && !info.appendsMail() && mail.draftsOf(account.email) != null
                        ? mail.trashCollectionOf(account.email)
                        : null;
        if (trash != null
                && scope.mailbox(account.email, trash, "trash")
                && engine.hasTrashedDraft(trash)) {
            owing.add(trash);
        }
        String drafts = info.filesDrafts() ? mail.draftsOf(account.email) : null;
        if (drafts != null
                && scope.collection(account.email, drafts)
                && storage.pending(drafts)) {
            owing.add(drafts);
        }
        String sent = info.submitsOverSession() ? null : mail.sentOf(account.email);
        if (sent != null
                && scope.collection(account.email, sent)
                && storage.pending(sent)
                && files(storage, sent)) {
            owing.add(sent);
        }
        for (PimdirCollections.Stored mailbox : mailboxesOf(account.email)) {
            if (!owing.contains(mailbox.id)
                    && scope.mailbox(account.email, mailbox.id, mailbox.role)
                    && (removes(storage, mailbox) || !engine.awaited(mailbox.id).isEmpty())) {
                owing.add(mailbox.id);
            }
        }
        return owing;
    }

    /**
     * Whether the sent mailbox holds a copy to file: one of a message still in
     * the outbox waits for it to go, one the server refused is not pushed.
     */
    private boolean files(PimdirStorage storage, String sent) {
        Set<String> refused = storage.refusedHandles(sent);
        for (Map.Entry<String, PimdirStorage.PendingCreate> copy :
                storage.pendingCreatesByMessageId(sent).entrySet()) {
            if (!copy.getValue().delivered
                    && !refused.contains(PimdirStorage.provisionalOf(copy.getValue().linkId))
                    && !mail.outbox().submitting(copy.getKey())) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code mailbox} holds an unrefused staged removal. */
    private static boolean hasRemoval(PimdirStorage storage, String mailbox) {
        for (PimdirStorage.Removal removal : removals(storage, mailbox)) {
            if (!removal.refused) {
                return true;
            }
        }
        return false;
    }

    /** An account's mailboxes as stored, but the app's own outbox. */
    private List<PimdirCollections.Stored> mailboxesOf(String email) {
        List<PimdirCollections.Stored> mailboxes =
                new ArrayList<>(mail.loadMailboxes(List.of(email)));
        String outbox = mail.outbox().outboxOf(email);
        mailboxes.removeIf(mailbox -> mailbox.id.equals(outbox));
        return mailboxes;
    }

    /**
     * Whether a mailbox holds a message its server is to delete for good, or
     * the trash one restored. A plain delete, a move to the trash, waits for
     * the next sync, and what the server refused is asked no more.
     */
    private static boolean removes(PimdirStorage storage, PimdirCollections.Stored mailbox) {
        for (PimdirStorage.Removal removal : removals(storage, mailbox.id)) {
            if (!removal.refused && (removal.target == null || "trash".equals(mailbox.role))) {
                return true;
            }
        }
        return false;
    }

    /** Whether one of some mailboxes holds a message to delete for good, a draft aside. */
    private boolean erases(PimdirStorage storage, List<String> mailboxes) {
        Map<String, String> roles = mail.roles();
        for (String mailbox : mailboxes) {
            for (PimdirStorage.Removal removal : removals(storage, mailbox)) {
                if (!removal.refused
                        && removal.target == null
                        && !"drafts".equals(roles.get(mailbox))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<PimdirStorage.Removal> removals(PimdirStorage storage, String mailbox) {
        try {
            return storage.removals(mailbox);
        } catch (org.json.JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    /**
     * Syncs the mailboxes an account owes an upload, and no other.
     *
     * <p>Before a message is deleted for good, the roster is read and the
     * mailboxes it was last listed in are listed again: held in one still, it would only leave the
     * trash. After one is restored, the mailbox it went to is, so its row is
     * the server's. Answers the first failure, or null; a mailbox the server
     * refuses is skipped, as in a whole pass.
     */
    private Exception upload(AccountEntry account, MailSession session, SyncScope scope) {
        MailEngine engine = new MailEngine(pimdir, clients, session, accountIdOf(account.email));
        PimdirStorage storage = new PimdirStorage(pimdir);
        List<String> owing = owing(account, scope);
        try {
            // NOTE: a view the roster has not named one yet would pass for a
            // mailbox holding the message, which would leave the trash
            // rather than go.
            if (erases(storage, owing)) {
                mail.replaceMailboxes(account.email, engine.mailboxes());
            }
        } catch (Exception error) {
            Log.w("pimalaya", "mail upload failed: " + AccountEntry.redacted(account.email), error);
            return error;
        }
        Set<String> first = new LinkedHashSet<>();
        Set<String> targets = new LinkedHashSet<>();
        for (String mailbox : owing) {
            for (PimdirStorage.Removal removal : removals(storage, mailbox)) {
                if (removal.refused) {
                    continue;
                }
                if (removal.target != null) {
                    targets.add(removal.target);
                } else {
                    first.addAll(engine.holders(mailbox, removal.handle));
                }
            }
        }
        first.removeAll(owing);
        first.addAll(owing);
        Exception failure = uploaded(account, session, first);
        if (failure != null) {
            return failure;
        }

        String drafts = mail.draftsOf(account.email);
        if (drafts != null
                && scope.collection(account.email, drafts)
                && hasRemoval(storage, drafts)) {
            failure = uploaded(account, session, Set.of(drafts));
            if (failure != null) {
                return failure;
            }
        }

        targets.removeIf(mailbox -> mail.coverage(mailbox).at == null);
        for (PimdirCollections.Stored mailbox : mailboxesOf(account.email)) {
            if (!engine.awaited(mailbox.id).isEmpty()) {
                targets.add(mailbox.id);
            }
        }
        return uploaded(account, session, targets);
    }

    /** Syncs some mailboxes one by one; answers the first failure, or null. */
    private Exception uploaded(
            AccountEntry account, MailSession session, Set<String> mailboxes) {
        Exception failure = null;
        for (String mailbox : mailboxes) {
            try {
                new MailEngine(pimdir, clients, session, accountIdOf(account.email)).sync(mailbox);
            } catch (Exception error) {
                Log.w("pimalaya", "mail upload failed: " + mailbox, error);
                if (failure == null && !MailEngine.refused(error)) {
                    failure = error;
                }
            }
        }
        return failure;
    }

    /**
     * Hands over one account's outbox, calling thread; answers how many went.
     *
     * <p>In order, acknowledged once accepted (STORAGE 15.5): at-least-once. A
     * refusal parks it and goes on; no verdict parks it uncertain and stops;
     * any other failure counts an attempt and stops. Each answer is told as it
     * comes ({@link SendNews}).
     */
    private int drainOutbox(AccountEntry account, MailSession session) throws Exception {
        SendNews news = SendNews.of(context);
        news.interrupted(mail.outbox().parkInterrupted(account.email));
        int sent = 0;
        for (Outbox.Outgoing waiting : mail.outbox().outgoing(account.email)) {
            byte[] source = waiting.source();
            if (source == null) {
                continue;
            }
            String filed;
            mail.outbox().handing(waiting.id);
            try {
                filed = submit(account, session, source, waiting.payload);
            } catch (SubmissionRefused refusal) {
                Log.w("pimalaya", "submission refused: " + AccountEntry.redacted(account.email), refusal);
                mail.outbox().parkOutgoing(waiting.id, refusal.getMessage());
                news.refused(waiting.messageId);
                continue;
            } catch (SubmissionUncertain unknown) {
                // NOTE: the message may have gone: parked, never handed
                // over again unasked, and the drain stops here as for any
                // failure of the connection.
                Log.w("pimalaya", "submission uncertain: " + AccountEntry.redacted(account.email), unknown);
                mail.outbox().parkUncertain(waiting.id, unknown.getMessage());
                news.uncertain(waiting.messageId, unknown.status != null);
                throw unknown;
            } catch (Exception error) {
                mail.outbox().retryOutgoing(waiting.id);
                SignInRefusals.note(context, account.email, SignInRefusals.SENDING, error);
                throw error;
            }
            if (filed != null) {
                mail.policy().aliasSentCopy(waiting.messageId, filed);
            }
            mail.outbox().acknowledge(waiting.id);
            sent++;
            news.sent(waiting.messageId);
            SignInRefusals.note(context, account.email, SignInRefusals.SENDING, null);
        }
        return sent;
    }

    /**
     * Submits one message, its token renewed once if refused: over HTTP each
     * request shows it, and it may expire with the session open. A sign-in
     * refused took nothing, so the message goes once.
     */
    private String submit(
            AccountEntry account, MailSession session, byte[] source, String payload)
            throws Exception {
        try {
            return clients.mail().submit(session, source, payload);
        } catch (PimalayaException refused) {
            if (!PimdirEngine.expiredToken(refused)
                    || !account.credential(PimDomain.MAIL).renewable()) {
                throw refused;
            }
            Account renewed = refreshed(account, PimDomain.MAIL).server(PimDomain.MAIL);
            try (MailSession again = clients.mail().open(renewed)) {
                return clients.mail().submit(again, source, payload);
            }
        }
    }

    /**
     * Downloads the bodies of the messages a background run notifies.
     *
     * <p>On the calling thread, on a session of its own: the body step is the
     * app's, but a notified message is about to be read. Answers the failure,
     * or null.
     */
    public Exception arrivedBodies(AccountEntry account, List<MailStore.StoredMessage> arrived) {
        Map<String, List<MailBodies.Row>> byCollection = new LinkedHashMap<>();
        for (MailBodies.Row row : MailBodies.rowsOf(arrived)) {
            byCollection.computeIfAbsent(row.collection, collection -> new ArrayList<>()).add(row);
        }
        if (byCollection.isEmpty()) {
            return null;
        }
        try (MailSession session = openMail(account)) {
            MailEngine engine =
                    new MailEngine(pimdir, clients, session, accountIdOf(account.email));
            for (Map.Entry<String, List<MailBodies.Row>> rows : byCollection.entrySet()) {
                engine.download(rows.getKey(), rows.getValue());
            }
            return null;
        } catch (Exception error) {
            Log.w("pimalaya", "arrived bodies failed: " + AccountEntry.redacted(account.email), error);
            return error;
        }
    }

    /**
     * Opens one account's mail session, renewing its token once if refused.
     *
     * <p>The refresh is here, not around each verb: the session is the sign-in,
     * and one already open outlives the token that opened it.
     */
    public MailSession openMail(AccountEntry account) {
        try {
            MailSession session = signIn(account);
            SignInRefusals.note(context, account.email, PimDomain.MAIL.id, null);
            return session;
        } catch (RuntimeException failure) {
            SignInRefusals.note(context, account.email, PimDomain.MAIL.id, failure);
            throw failure;
        }
    }

    /** {@link #openMail} itself, the token renewed once if refused. */
    private MailSession signIn(AccountEntry account) {
        try {
            return clients.mail().open(account.server(PimDomain.MAIL));
        } catch (Exception refused) {
            AccountCredential credential = account.credential(PimDomain.MAIL);
            if (!PimdirEngine.expiredToken(refused) || !credential.renewable()) {
                throw refused instanceof RuntimeException
                        ? (RuntimeException) refused
                        : new IllegalStateException(refused);
            }
            return clients.mail().open(
                    refreshed(account, PimDomain.MAIL).server(PimDomain.MAIL));
        }
    }

    /** The stored accounts connected for {@code domain}. */
    public List<AccountEntry> accountsFor(PimDomain domain) {
        return store.accountsFor(domain);
    }

    /**
     * Every calendar account the scope takes synced, on the calling thread.
     *
     * <p>Answers the first failure.
     */
    public Exception calendarPass(SyncScope scope) {
        progress.account(null);
        Exception failure = null;
        for (AccountEntry account : accountsFor(PimDomain.CALENDAR)) {
            if (!scope.account(account.email)) {
                continue;
            }
            Exception error = fetchCalendars(account, scope);
            if (failure == null) {
                failure = error;
            }
        }
        return failure;
    }

    /**
     * One account's mail reconciled with its server, on the calling thread.
     *
     * <p>A walk lists the mailboxes, then one pass each, inbox first, on the
     * account's {@link WorkerPool} (the caller's session first). A failing one
     * leaves the others; answers the first failure, or null.
     */
    Exception fetchMail(AccountEntry account, MailSession session, SyncScope scope) {
        progress.account(account.email);
        String accountId = accountIdOf(account.email);
        List<String> collections = new ArrayList<>();
        try {
            // NOTE: the step at once. Listing the mailboxes is a round trip,
            // and a dialog over a blank line for the length of one reads as
            // a dialog that has not started.
            progress.step(PimDomain.MAIL, PimdirEngine.Progress.STAGE_SERVER, 0);

            List<Mailbox> mailboxes =
                    new MailEngine(pimdir, clients, session, accountId).mailboxes();
            mail.replaceMailboxes(account.email, mailboxes);

            // NOTE: the inbox first, then the sent mail, rather than in the
            // order the server lists them: a first pass lists one chunk of
            // each, and the inbox is what the list has to show first.
            for (Mailbox mailbox : MailEngine.ordered(mailboxes)) {
                // NOTE: a pass scoped to the filter skips what it hides. The
                // roster above is still read, so the filter keeps offering it.
                String collection = mail.collectionOf(account.email, mailbox.name());
                if (!scope.mailbox(account.email, collection, mailbox.role())) {
                    continue;
                }
                collections.add(collection);
            }
        } catch (Exception error) {
            Log.w("pimalaya", "mail sync failed: " + AccountEntry.redacted(account.email), error);
            return error;
        }

        // NOTE: the totals read above are from before this pass's own writes.
        PimdirStorage storage = new PimdirStorage(pimdir);
        boolean recounts =
                MailCounts.tells(context, collections)
                        && collections.stream().anyMatch(storage::pending);

        // NOTE: how many there are before the first lands, so the bar fills
        // from the first count rather than from the first mailbox.
        progress.collections(PimDomain.MAIL, 0, collections.size());
        AtomicInteger landed = new AtomicInteger();
        WorkerPool.Outcome outcome;
        try (WorkerPool<MailSession> pool =
                new WorkerPool<>(
                        account.server(PimDomain.MAIL).info().sessions(),
                        session,
                        () -> openMail(account),
                        MailSession::join)) {
            outcome =
                    pool.run(
                            "mail pass " + account.email,
                            collections,
                            (worker, collection, remote) -> {
                                MailEngine engine =
                                        new MailEngine(pimdir, clients, worker, accountId);
                                try {
                                    engine.sync(collection);
                                } finally {
                                    remote.addAndGet(engine.remoteSoFar());
                                    progress.collections(
                                            PimDomain.MAIL,
                                            landed.incrementAndGet(),
                                            collections.size());
                                }
                            });
        }
        if (recounts) {
            try {
                mail.recount(
                        account.email,
                        new MailEngine(pimdir, clients, session, accountId).mailboxes());
            } catch (Exception error) {
                Log.w("pimalaya", "mailbox totals not read: " + AccountEntry.redacted(account.email), error);
            }
        }
        // NOTE: a mailbox the server refuses to open is skipped, unless every
        // one is (MailEngine.refused): the next roster drops it if it is gone.
        Exception failure = null;
        Exception refusal = null;
        for (WorkerPool.Failure failed : outcome.failures) {
            if (MailEngine.refused(failed.error)) {
                Log.w("pimalaya", "mailbox refused, skipped: " + failed.key, failed.error);
                refusal = refusal == null ? failed.error : refusal;
            } else {
                Log.w("pimalaya", "mail sync failed: " + failed.key, failed.error);
                failure = failure == null ? failed.error : failure;
            }
        }
        if (failure == null && refusal != null && outcome.failures.size() == collections.size()) {
            failure = refusal;
        }
        if (failure == null) {
            SyncStamps.mark(context, account.email);
            learnName(account, session);
        }
        return failure;
    }

    /**
     * Reads the name the account's server has for it ({@link SenderName}),
     * which fails no pass: the one read before stays.
     */
    private void learnName(AccountEntry account, MailSession session) {
        try {
            SenderName.learn(
                    context, account.email, clients.mail().senderName(session, account.email));
        } catch (Exception error) {
            Log.w("pimalaya", "sender name not read: " + AccountEntry.redacted(account.email), error);
        }
    }

    /**
     * The first sync of a mailbox the filter newly ticks, calling thread.
     *
     * <p>Its first chunk of about 50 newest headers ({@link MailEngine#widen}),
     * its frontier at what it reached. Answers the failure, or null.
     */
    public Exception firstOf(AccountEntry account, MailSession session, String collection) {
        progress.account(account.email);
        try {
            progress.step(PimDomain.MAIL, PimdirEngine.Progress.STAGE_SERVER, 0);
            progress.collections(PimDomain.MAIL, 0, 1);
            new MailEngine(pimdir, clients, session, accountIdOf(account.email))
                    .widen(collection, MailStep.COUNT);
            MailWindow.moveBackMailbox(context, collection, mail.coverage(collection).since);
            progress.collections(PimDomain.MAIL, 1, 1);
            return null;
        } catch (Exception error) {
            Log.w("pimalaya", "mailbox first sync failed: " + collection, error);
            return error;
        }
    }

    /**
     * What Load more brings one account, on the calling thread.
     *
     * <p>A {@link #stepMail} of the account or of {@code only}; junk and trash,
     * no account step's, are stepped by label on Gmail, else widened ({@link
     * MailEngine#widen}). Answers the failure, or null.
     */
    public Exception loadMore(AccountEntry account, MailSession session, String only) {
        if (only == null
                || MailBodies.downloads(mail.roles().get(only), false)
                || account.server(PimDomain.MAIL).info().hasAllMail()) {
            return stepMail(account, session, only, false);
        }
        progress.account(account.email);
        try {
            progress.step(PimDomain.MAIL, PimdirEngine.Progress.STAGE_SERVER, 0);
            progress.collections(PimDomain.MAIL, 0, 1);
            new MailEngine(pimdir, clients, session, accountIdOf(account.email))
                    .widen(only, MailStep.COUNT);
            progress.collections(PimDomain.MAIL, 1, 1);
            return null;
        } catch (Exception error) {
            Log.w("pimalaya", "mailbox widen failed: " + only, error);
            return error;
        }
    }

    /**
     * The first sync of an account listed mailbox by mailbox (IMAP, Graph),
     * on the calling thread.
     *
     * <p>Every mailbox the filter ticks lists its first chunk side by side on
     * the account's whole pool ({@link #fetchMail}), each written as it lands
     * so the list shows it; the frontier is then the account's {@link
     * MailStep#COUNT}th newest ({@link MailStore#firstFrontier}), whose
     * bodies the body step downloads behind. Answers the failure, or null.
     */
    private Exception firstListing(AccountEntry account, MailSession session) {
        SyncScope ticked = SyncScope.mail(context);
        Exception failure = fetchMail(account, session, ticked);
        if (failure != null) {
            return failure;
        }
        String outbox = mail.outbox().outboxOf(account.email);
        List<String> listed = new ArrayList<>();
        for (PimdirCollections.Stored stored : mail.loadMailboxes(List.of(account.email))) {
            if (!stored.id.equals(outbox) && ticked.collection(account.email, stored.id)) {
                listed.add(stored.id);
            }
        }
        MailStep.Outcome outcome = mail.firstFrontier(listed);
        Log.d(
                "pimalaya",
                "mail first sync " + account.email + ": " + outcome.brought
                        + " newest, frontier " + outcome.frontier
                        + (outcome.exhausted ? ", all held" : ""));
        MailWindow.stepped(context, accountIdOf(account.email), null, outcome);
        MailState.moved(context);
        stepBodies(account, session, listed, outcome.frontier, null);
        return null;
    }

    /**
     * Downloads within the pass the bodies a first sync or a step just showed,
     * the dock waiting on them indeterminate, so the fill lists the rest
     * behind it silently ({@link MailEngine#downloadStep}). One that does not
     * land is owed, and the body step tries it again; none fails the pass.
     */
    private void stepBodies(
            AccountEntry account,
            MailSession session,
            List<String> collections,
            String since,
            String until) {
        progress.step(PimDomain.MAIL, PimdirEngine.Progress.STAGE_DOWNLOAD, MailStep.COUNT);
        progress.uncounted();
        try {
            int planned =
                    new MailEngine(pimdir, clients, session, accountIdOf(account.email))
                            .downloadStep(collections, since, until);
            Log.d("pimalaya", "mail step bodies " + account.email + ": " + planned + " planned");
        } catch (Exception error) {
            Log.w("pimalaya", "mail step bodies failed: " + AccountEntry.redacted(account.email), error);
        }
    }

    /**
     * One {@link MailStep} of an account's mail, on the calling thread.
     *
     * <p>A {@code first} one reads and stores the mailboxes; else the stored
     * ones or {@code only}. The frontier moves back to what it brought ({@link
     * MailWindow}). Answers the failure, or null.
     */
    public Exception stepMail(AccountEntry account, MailSession session, String only, boolean first) {
        if (first
                && account.server(PimDomain.MAIL).info().mailStep()
                        != org.pimalaya.client.MailStepKind.ACCOUNT) {
            return firstListing(account, session);
        }
        progress.account(account.email);
        String accountId = accountIdOf(account.email);
        try {
            progress.step(PimDomain.MAIL, PimdirEngine.Progress.STAGE_SERVER, 0);
            MailEngine engine = new MailEngine(pimdir, clients, session, accountId);
            // NOTE: the step's bodies are its download, counted as their
            // files land: nothing before its listing ends, the bar then
            // indeterminate on the first account.
            engine.tally =
                    new MailTally(
                            (landed, planned) ->
                                    progress.advance(
                                            PimDomain.MAIL,
                                            PimdirEngine.Progress.STAGE_DOWNLOAD,
                                            landed,
                                            planned));
            List<String> collections = new ArrayList<>();
            List<Mailbox> mailboxes;
            if (first) {
                mailboxes = engine.mailboxes();
                mail.replaceMailboxes(account.email, mailboxes);
                learnName(account, session);
            } else {
                mailboxes = new ArrayList<>();
                for (PimdirCollections.Stored stored : mail.loadMailboxes(List.of(account.email))) {
                    // NOTE: the outbox is the app's queue, no mailbox the
                    // server knows.
                    if (stored.id.equals(mail.outbox().outboxOf(account.email))) {
                        continue;
                    }
                    mailboxes.add(new Mailbox(stored.name, stored.role));
                }
            }
            // NOTE: the account's step takes what the filter ticks, the inbox
            // alone to begin with off Gmail; a mailbox's own step holds by
            // every one of them.
            MergedFilter filter = MergedFilter.of(context, PimDomain.MAIL);
            for (Mailbox mailbox : MailEngine.ordered(mailboxes)) {
                String collection = mail.collectionOf(account.email, mailbox.name());
                if (only != null || filter.chosen(collection)) {
                    collections.add(collection);
                }
            }
            // NOTE: a Gmail step files what it brings in All Mail too, so an
            // archived message is held and never read again. A step over
            // the trash or the junk alone holds by that mailbox alone: what
            // lies there was taken out of every other one.
            String allMail = MailStore.allMailOf(accountId);
            if (only != null && !MailBodies.downloads(mail.roles().get(only), false)) {
                collections = new ArrayList<>(List.of(only));
            } else if (account.server(PimDomain.MAIL).info().hasAllMail()) {
                mail.ensureAllMail(account.email);
                collections.add(allMail);
            }
            progress.collections(PimDomain.MAIL, 0, 1);
            boolean fromStore =
                    account.server(PimDomain.MAIL).info().mailStep()
                            != org.pimalaya.client.MailStepKind.ACCOUNT;
            String before =
                    only == null
                            ? MailWindow.since(context, accountId)
                            : MailWindow.since(context, accountId, only);
            MailStep.Outcome outcome =
                    MailStep.of(account.server(PimDomain.MAIL))
                            .run(engine, new StepRun(account.email, collections, only, first));
            progress.collections(PimDomain.MAIL, 1, 1);
            Log.d(
                    "pimalaya",
                    "mail step " + account.email + ": " + outcome.brought + " brought, frontier "
                            + outcome.frontier + (outcome.exhausted ? ", all held" : ""));

            MailWindow.stepped(context, accountId, only, outcome);
            MailState.moved(context);
            // NOTE: a step from the store shows its messages without their
            // bodies; they download within Load more, which waits on them.
            if (fromStore && (outcome.frontier != null || outcome.exhausted)) {
                stepBodies(account, session, collections, outcome.frontier, before);
            }
            SyncStamps.mark(context, account.email);
            return null;
        } catch (Exception error) {
            Log.w("pimalaya", "mail step failed: " + AccountEntry.redacted(account.email), error);
            return error;
        }
    }

    /**
     * One account's calendars reconciled with its server, calling thread.
     *
     * <p>A failing calendar leaves the others. Answers the first failure, or
     * null.
     */
    public Exception fetchCalendars(AccountEntry account, SyncScope scope) {
        progress.account(account.email);
        // NOTE: one session for the whole account, so the listing and every
        // event round after it share the token a refresh may have replaced
        // part-way; the listing's transport is then the first calendar
        // worker's.
        Session session = session(account, PimDomain.CALENDAR);
        try (Transport transport = new Transport()) {
            try {
                // NOTE: as the mail pass does, and for the same reason: the
                // calendar listing is a discovery walk, and it is the
                // slowest round trip of the pass.
                progress.step(PimDomain.CALENDAR, PimdirEngine.Progress.STAGE_SERVER, 0);
                listCalendars(session, transport, account.email);
            } catch (Exception error) {
                Log.w("pimalaya", "calendar list failed: " + AccountEntry.redacted(account.email), error);
                SignInRefusals.note(context, account.email, PimDomain.CALENDAR.id, error);
                return error;
            }
            SignInRefusals.note(context, account.email, PimDomain.CALENDAR.id, null);
            // NOTE: the roster the phone's calendars hang off, its first
            // listing included: a setup chooses before its calendars are known.
            try {
                CalendarRows.reconcile(context, pimdir);
            } catch (Exception error) {
                Log.w("pimalaya", "phone calendars failed: " + AccountEntry.redacted(account.email), error);
            }

            List<String> calendars = new ArrayList<>();
            for (EventStore.StoredCalendar calendar : events.loadCalendars()) {
                if (!calendar.accountEmail.equals(account.email)) {
                    continue;
                }
                if (!scope.collection(account.email, calendar.id)) {
                    continue;
                }
                calendars.add(calendar.id);
            }

            // NOTE: the calendars side by side, as the mailboxes are, the
            // listing's transport the first worker's: the wait was the
            // network's, one calendar after another.
            progress.collections(PimDomain.CALENDAR, 0, calendars.size());
            String accountId = accountIdOf(account.email);
            AtomicInteger running = new AtomicInteger();
            AtomicInteger landed = new AtomicInteger();
            PimdirEngine.Progress alone = alone(running);
            Exception failure;
            try (WorkerPool<Transport> pool =
                    new WorkerPool<>(CalendarEngine.WORKERS, transport, Transport::new, null)) {
                WorkerPool.Outcome outcome =
                        pool.run(
                                "calendar pass " + account.email,
                                calendars,
                                (worker, collection, remote) -> {
                                    running.incrementAndGet();
                                    try {
                                        session.call(
                                                server -> {
                                                    CalendarEngine engine =
                                                            new CalendarEngine(
                                                                    pimdir,
                                                                    clients,
                                                                    new RemoteAccount(
                                                                            worker, server, accountId));
                                                    engine.progress = alone;
                                                    try {
                                                        engine.sync(collection);
                                                    } finally {
                                                        remote.addAndGet(engine.remoteSoFar());
                                                    }
                                                    return null;
                                                });
                                    } finally {
                                        running.decrementAndGet();
                                        progress.collections(
                                                PimDomain.CALENDAR,
                                                landed.incrementAndGet(),
                                                calendars.size());
                                    }
                                });
                for (WorkerPool.Failure failed : outcome.failures) {
                    Log.w("pimalaya", "calendar sync failed: " + failed.key, failed.error);
                }
                failure = outcome.failure();
            }
            if (failure == null) {
                SyncStamps.mark(context, account.email);
            }
            return failure;
        }
    }

    /**
     * Lists an account's calendars and keeps them, holding its roster ({@link
     * #roster}).
     */
    List<Calendar> listCalendars(Session session, Transport transport, String email)
            throws Exception {
        ReentrantLock roster = roster(email);
        roster.lock();
        try {
            List<Calendar> listed =
                    session.call(server -> clients.calendar().listCalendars(transport, server));
            events.replaceCalendars(email, listed);
            return listed;
        } finally {
            roster.unlock();
        }
    }

    /**
     * The lock of an account's calendar roster, from a request to what it
     * writes: a pass's listing read before a calendar was created or deleted
     * would otherwise land after it ({@link CalendarChanges}).
     */
    ReentrantLock roster(String email) {
        return pimdir.locks().collection(PimdirSummary.CALENDAR, email);
    }

    /**
     * The pass's progress for one account's calendar engines.
     *
     * <p>Every step, but a step's count only while one calendar is {@code
     * running}, so the bar never jumps between downloads.
     */
    private PimdirEngine.Progress alone(AtomicInteger running) {
        return new PimdirEngine.Progress() {
            @Override
            public void step(PimDomain domain, int stage, int count) {
                progress.step(domain, stage, count);
            }

            @Override
            public void advance(PimDomain domain, int stage, int done, int total) {
                if (running.get() == 1) {
                    progress.advance(domain, stage, done, total);
                }
            }
        };
    }

    /** The store id one account's collections are namespaced under. */
    public String accountIdOf(String email) {
        if (accountIds == null) {
            accountIds = new PimdirAccount(context);
        }
        return accountIds.idOf(email);
    }

    /** The account-to-store-id map, opened the first time one is asked for. */
    private PimdirAccount accountIds;

    /**
     * One domain's collections in the store, every account's.
     *
     * <p>The mailboxes, the calendars, or the subscribed address books (the
     * on-device one among them).
     */
    public List<PimdirCollections.Stored> collectionsOf(PimDomain domain) {
        PimdirCollections collections = new PimdirCollections(pimdir, context);
        switch (domain) {
            case MAIL:
                return collections.list(PimdirSummary.MAIL);
            case CALENDAR:
                return collections.list(PimdirSummary.CALENDAR);
            default:
                return base.subscribedBooks(collections);
        }
    }

    /**
     * Those of a domain's {@code collections} that take its new items: every
     * one but, among calendars, the task lists, which take no event.
     */
    public List<PimdirCollections.Stored> takingNew(
            PimDomain domain, List<PimdirCollections.Stored> collections) {
        return domain == PimDomain.CALENDAR
                ? EventStore.takingEvents(context, collections)
                : collections;
    }
}
