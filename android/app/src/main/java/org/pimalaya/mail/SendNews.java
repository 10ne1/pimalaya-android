package org.pimalaya.mail;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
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
 * what did not go.
 */
public final class SendNews {
    /** The process holding the news, which the app is. */
    public interface Owner {
        /** The process's news of what it sends. */
        SendNews sendNews();
    }

    private final Context context;
    private final BooleanSupplier onScreen;
    private final ToIntFunction<String> held;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** The messages said to be on their way with nothing said since, by id. */
    private final Set<String> awaited = ConcurrentHashMap.newKeySet();

    /** What last said a message is on its way, on the main thread. */
    private Toast sending;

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

    /** Says what a server answered of the messages handed to it. */
    public void answered(
            Collection<String> sent, Collection<String> refused, Collection<String> uncertain) {
        awaited.removeAll(sent);
        awaited.removeAll(refused);
        awaited.removeAll(uncertain);

        List<String> news = new ArrayList<>();
        if (!sent.isEmpty() && !refused.isEmpty()) {
            news.add(
                    context.getString(
                            R.string.message_news_mixed, sent.size(), refused.size()));
        } else if (!sent.isEmpty()) {
            news.add(quantity(R.plurals.message_news_sent, sent.size()));
        } else if (!refused.isEmpty()) {
            news.add(quantity(R.plurals.message_news_refused, refused.size()));
        }
        if (!uncertain.isEmpty()) {
            news.add(context.getString(R.string.message_news_uncertain));
        }
        say(news);
    }

    /**
     * Says that messages of {@code tried}, awaited as an upload began, wait
     * still: once, a later try saying only what comes of it.
     */
    public void waiting(Set<String> tried, Collection<String> waiting) {
        boolean some = false;
        for (String id : tried) {
            some |= waiting.contains(id) && awaited.remove(id);
        }
        if (some) {
            say(List.of(context.getString(R.string.message_news_waiting)));
        }
    }

    private String quantity(int plural, int count) {
        return context.getResources().getQuantityString(plural, count, count);
    }

    /** Says each in turn, in place of a message being on its way. */
    private void say(List<String> news) {
        if (news.isEmpty()) {
            return;
        }
        main.post(
                () -> {
                    settle();
                    if (onScreen.getAsBoolean()) {
                        news.forEach(this::show);
                    }
                });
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
