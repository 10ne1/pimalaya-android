package org.pimalaya.mail;

import java.util.List;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.client.MailSession;

/** What the mail screens ask of the app's foreground sync. */
public interface MailSync {
    /** The mail list's pull, under a role chip (null for none). */
    void syncMail(String role);

    /** Whether the sync is held: a step asked for now would do nothing. */
    boolean syncHeld();

    /** Whether mail may sync on this network ({@link MailNetwork#allowed}). */
    boolean mailAllowed();

    /** Whether a network is there at all. */
    boolean online();

    /**
     * Takes the mail list footer's steps; answers whether a step started or
     * was held to run once an upload ends.
     */
    boolean loadMore(List<MailList.Step> steps);

    /** Opens one account's mail connection. */
    MailSession openMail(AccountEntry account);

    /** Moves some accounts' windows later, {@code done} on the main thread. */
    void releaseWindow(List<String> emails, String date, Runnable done);
}
