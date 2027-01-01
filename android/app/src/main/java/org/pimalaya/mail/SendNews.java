package org.pimalaya.mail;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.ToIntFunction;
import org.pimalaya.R;
import org.pimalaya.pimdir.PimdirSummary;

/**
 * What becomes of the messages sent, said while the app is on screen.
 *
 * <p>The process's and no screen's: a message goes out long after its composer
 * closed, from a job or a sync. Off screen nothing is said, the outbox showing
 * what did not go. Messages going out in quick succession are counted in one
 * popup, whichever accounts send them; any other has its own, at once.
 */
public final class SendNews {
    /** The process holding the news, which the app is. */
    public interface Owner {
        /** The process's news of what it sends. */
        SendNews sendNews();
    }

    /** Messages further apart than this are each said alone. */
    static final long APART_MS = 5_000;

    /** How long news waits for more, a full outbox not flickering by. */
    static final long GATHER_MS = 400;

    private final Context context;
    private final BooleanSupplier onScreen;
    private final ToIntFunction<String> held;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** The messages said to be on their way with nothing said since, by id. */
    private final Set<String> awaited = ConcurrentHashMap.newKeySet();

    /** What last said a message is on its way, as all below on the main thread. */
    private Toast sending;

    /** The messages counted together, when the last was, and what said so. */
    private int sent;
    private int refused;
    private long counted;
    private Toast count;

    /** The news to say next: whether the count moved, and other words. */
    private boolean recount;
    private final Set<Integer> others = new LinkedHashSet<>();
    private boolean due;

    /**
     * News said over {@code context} while {@code onScreen}; {@code held} is
     * the words saying why an account's outbox is not drained, 0 when it is.
     */
    public SendNews(Context context, BooleanSupplier onScreen, ToIntFunction<String> held) {
        this.context = context;
        this.onScreen = onScreen;
        this.held = held;
    }

    /** The news of a context's application, mute in one telling none. */
    public static SendNews of(Context context) {
        Context app = context.getApplicationContext();
        return app instanceof Owner
                ? ((Owner) app).sendNews()
                : new SendNews(context, () -> false, account -> 0);
    }

    /**
     * Awaits news of a message about to be queued by {@code account}, or says
     * why none comes soon; the answer says so, run on the main thread once it
     * is queued.
     */
    Runnable sending(String account, String messageId) {
        String id = PimdirSummary.bare(messageId);
        int reason = held.applyAsInt(account);
        if (reason != 0 || !MailNetwork.online(context)) {
            return () -> {
                if (onScreen.getAsBoolean()) {
                    show(context.getString(reason != 0 ? reason : R.string.compose_queued));
                }
            };
        }
        awaited.add(id);
        return () -> {
            if (awaited.contains(id) && onScreen.getAsBoolean()) {
                settle();
                sending = show(context.getString(R.string.compose_sending));
            }
        };
    }

    /** Awaits nothing of a message that was not queued after all. */
    void forget(String messageId) {
        awaited.remove(PimdirSummary.bare(messageId));
    }

    /** The messages awaited now, for {@link #waiting}. */
    public Set<String> awaited() {
        return new HashSet<>(awaited);
    }

    /** The server took {@code messageId}. */
    public void sent(String messageId) {
        awaited.remove(messageId);
        hear(() -> count(1, 0));
    }

    /** The server refused {@code messageId} for good. */
    public void refused(String messageId) {
        awaited.remove(messageId);
        hear(() -> count(0, 1));
    }

    /**
     * {@code messageId} was handed over and may have gone: the server
     * {@code answered} with no verdict, or the connection was lost.
     */
    public void uncertain(String messageId, boolean answered) {
        awaited.remove(messageId);
        hear(
                () ->
                        others.add(
                                answered
                                        ? R.string.message_news_unclear
                                        : R.string.message_news_lost));
    }

    /** The app was stopped while sending these: they may have gone. */
    public void interrupted(Collection<String> messageIds) {
        if (!messageIds.isEmpty()) {
            awaited.removeAll(messageIds);
            hear(() -> others.add(R.string.message_news_interrupted));
        }
    }

    /**
     * Says that messages of {@code tried}, awaited as an upload began, wait
     * still: once, a later try saying only what comes of it. Those of
     * {@code signIn} wait for the user, no try being made before.
     */
    public void waiting(
            Set<String> tried, Collection<String> waiting, Collection<String> signIn) {
        for (String id : tried) {
            if (waiting.contains(id) && awaited.remove(id)) {
                int words =
                        signIn.contains(id)
                                ? R.string.message_news_sign_in
                                : R.string.message_news_waiting;
                hear(() -> others.add(words));
            }
        }
    }

    /** Notes news on the main thread, to be said with what else comes by then. */
    private void hear(Runnable news) {
        main.post(
                () -> {
                    news.run();
                    if (!due) {
                        due = true;
                        main.postDelayed(this::say, GATHER_MS);
                    }
                });
    }

    /** Counts a message with those before it, or anew {@link #APART_MS} after the last. */
    private void count(int taken, int turnedDown) {
        long now = SystemClock.elapsedRealtime();
        if (now - counted > APART_MS) {
            forgetCount();
        }
        counted = now;
        sent += taken;
        refused += turnedDown;
        recount = true;
    }

    private void forgetCount() {
        sent = 0;
        refused = 0;
        count = null;
    }

    /** Says what was heard, in place of a message being on its way. */
    private void say() {
        due = false;
        settle();
        if (!onScreen.getAsBoolean()) {
            forgetCount();
        } else {
            if (recount) {
                if (count != null) {
                    count.cancel();
                }
                count = show(countWords());
            }
            for (int words : others) {
                show(context.getString(words));
            }
        }
        recount = false;
        others.clear();
    }

    private String countWords() {
        if (sent > 0 && refused > 0) {
            return context.getString(R.string.message_news_mixed, sent, refused);
        }
        return sent > 0
                ? quantity(R.plurals.message_news_sent, sent)
                : quantity(R.plurals.message_news_refused, refused);
    }

    private String quantity(int plural, int count) {
        return context.getResources().getQuantityString(plural, count, count);
    }

    /** Takes back that a message is on its way. */
    private void settle() {
        if (sending != null) {
            sending.cancel();
            sending = null;
        }
    }

    private Toast show(String words) {
        Toast toast = Toast.makeText(context, words, Toast.LENGTH_LONG);
        toast.show();
        return toast;
    }
}
