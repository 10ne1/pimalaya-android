package org.pimalaya.mail;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;
import org.pimalaya.R;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.Panels;

/**
 * One thread's page: its messages as a tree, each under the one it answers,
 * read and unread, a tap opening one in the reader.
 *
 * <p>Every message of the account's thread the phone holds ({@link
 * MailStore#thread}), whatever the list under it shows.
 */
public final class ThreadPage {
    /** How many replies deep a row still steps in. */
    private static final int STEPS = 5;

    /** How far one reply steps in, in dp. */
    private static final int STEP = 16;

    private final Host host;
    private final MailStore store;
    private final MessageView messageView;
    private final MailList mailList;
    private final Adapter adapter = new Adapter();

    /** The thread shown, in reading order. */
    private List<MailStore.Threaded> thread = List.of();

    /** The message the thread was opened from, whose mailbox comes first. */
    private MailStore.StoredMessage from;

    /** What leaving the page raises over the mail list, null for nothing. */
    private Runnable back;

    /** Bumped by every read, so an answer to an older one is dropped. */
    private int generation;

    /** The lines over the messages: the subject and how many there are. */
    private View top;

    ThreadPage(Host host, MailStore store, MessageView messageView, MailList mailList) {
        this.host = host;
        this.store = store;
        this.messageView = messageView;
        this.mailList = mailList;
    }

    /** Opens the thread of a message, {@code back} run once it is left. */
    void open(MailStore.StoredMessage message, Runnable back) {
        from = message;
        this.back = back;
        read(true);
    }

    /** Reads the thread again, where it stands; left once it has no message. */
    public void refresh() {
        if (from != null) {
            read(false);
        }
    }

    /** Leaves the page for what it was opened from. */
    public void leave() {
        Runnable over = back;
        back = null;
        from = null;
        generation++;
        host.showBack(Panels.MAIL);
        if (over != null) {
            over.run();
        }
    }

    private void read(boolean opening) {
        MailStore.StoredMessage message = from;
        int asked = ++generation;
        mailList.reads()
                .execute(
                        () -> {
                            List<MailStore.Threaded> read = store.thread(message);
                            host.postAlive(
                                    () -> {
                                        if (asked == generation) {
                                            draw(read, opening);
                                        }
                                    });
                        });
    }

    private void draw(List<MailStore.Threaded> read, boolean opening) {
        thread = read;
        if (read.isEmpty()) {
            if (host.screen == Panels.THREAD) {
                leave();
            }
            return;
        }
        ListView list = host.findViewById(R.id.thread_list);
        if (top == null) {
            top = LayoutInflater.from(host).inflate(R.layout.item_thread_top, list, false);
            list.addHeaderView(top, null, false);
            list.setAdapter(adapter);
            list.setOnItemClickListener(
                    (parent, view, position, id) -> openAt(position - list.getHeaderViewsCount()));
        }
        int unread = 0;
        int first = -1;
        for (int at = 0; at < read.size(); at++) {
            if (!read.get(at).message().seen()) {
                unread++;
                first = first < 0 ? at : first;
            }
        }
        String subject = read.get(0).message().subject;
        ((TextView) top.findViewById(R.id.thread_subject))
                .setText(
                        subject.isEmpty() ? host.getString(R.string.message_no_subject) : subject);
        int count = read.size();
        ((TextView) top.findViewById(R.id.thread_meta))
                .setText(
                        unread > 0
                                ? host.getResources()
                                        .getQuantityString(
                                                R.plurals.mail_meta_unread, unread, unread, count)
                                : host.getResources()
                                        .getQuantityString(R.plurals.mail_meta, count, count));
        adapter.notifyDataSetChanged();
        if (opening) {
            list.setSelection(first <= 1 ? 0 : first - 1 + list.getHeaderViewsCount());
            host.show(Panels.THREAD);
        }
    }

    private void openAt(int position) {
        if (position < 0 || position >= thread.size()) {
            return;
        }
        MailStore.StoredMessage message = thread.get(position).message();
        MailStore.StoredMessage draft = store.draftOf(message);
        if (draft != null) {
            messageView.compose.openDraft(draft);
        } else {
            messageView.openFromThread(message);
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return thread.size();
        }

        @Override
        public Object getItem(int position) {
            return thread.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            View view = recycled;
            if (view == null) {
                view = LayoutInflater.from(host).inflate(R.layout.item_message, parent, false);
            }
            MailStore.Threaded threaded = thread.get(position);
            MailStore.StoredMessage message = threaded.message();
            boolean last = position == thread.size() - 1;
            view.findViewById(R.id.row_card)
                    .setBackgroundResource(
                            position == 0
                                    ? last ? R.drawable.row_card_single : R.drawable.row_card_top
                                    : last
                                            ? R.drawable.row_card_bottom
                                            : R.drawable.row_card_middle);
            view.findViewById(R.id.message_divider)
                    .setVisibility(position == 0 ? View.GONE : View.VISIBLE);
            view.findViewById(R.id.row_card)
                    .setPaddingRelative(
                            host.getResources().getDimensionPixelSize(R.dimen.row_gutter)
                                    + host.dp(STEP * Math.min(threaded.depth(), STEPS)),
                            0,
                            0,
                            0);
            mailList.bind(view, message, false);

            MailStore.StoredMessage above =
                    threaded.parent() != null ? threaded.parent() : thread.get(0).message();
            boolean same =
                    MailThreads.bare(message.subject).equals(MailThreads.bare(above.subject));
            TextView subject = view.findViewById(R.id.message_subject);
            TextView origin = view.findViewById(R.id.message_origin);
            ((View) origin.getParent()).setVisibility(same ? View.GONE : View.VISIBLE);
            if (same) {
                subject.setText(origin.getText());
                subject.setTypeface(null, android.graphics.Typeface.NORMAL);
                subject.setTextColor(host.resolveColor(android.R.attr.textColorSecondary));
            }
            return view;
        }
    }
}
