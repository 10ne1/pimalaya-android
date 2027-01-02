package org.pimalaya.mail;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * The message being written, kept on the phone until it is sent, saved or
 * discarded.
 *
 * <p>One file beside the store rather than an item in it: a composed message
 * has lost what the composer holds (the Markdown, a half typed address), and
 * nothing here is for a server. It is the open message alone: one a crash left
 * goes to the drafts ({@link #recover}). A crash or an empty battery leaves the last
 * version written, whole: each is flushed to the disk under another name, then
 * renamed over the one before.
 *
 * <p>Every read and write takes its turn on one thread the process shares, so
 * a write queued before a removal never lands after it.
 */
public final class KeptMessage {
    private static final String FILE = "unsent-message.json";

    /** The longest the main thread waits for the disk. */
    private static final long WAIT_SECONDS = 3;

    private static final ExecutorService DISK =
            Executors.newSingleThreadExecutor(
                    task -> {
                        Thread thread = new Thread(task, "pimalaya-kept-message");
                        thread.setDaemon(true);
                        return thread;
                    });

    private final File file;

    /** Where the files of the message kept are. */
    private final ComposeFiles files;

    public KeptMessage(Context context) {
        files = new ComposeFiles(context);
        file = new File(context.getFilesDir(), FILE);
    }

    /** Drops what is kept when it was to be sent from a removed account. */
    public static void forget(Context context, String email) {
        KeptMessage kept = new KeptMessage(context);
        MessageCompose.Prefill message = kept.read();
        if (message != null && email.equals(message.from)) {
            kept.drop();
            DISK.execute(() -> ComposeFiles.drop(message.dir));
        }
    }

    /** Keeps {@code content} in place of the last, or tells why it could not. */
    void keep(String content, Consumer<IOException> failed) {
        DISK.execute(
                () -> {
                    try {
                        write(content);
                    } catch (IOException error) {
                        Log.w("pimalaya", "unsent message not kept", error);
                        failed.accept(error);
                    }
                });
    }

    /**
     * Notes that the drafts hold {@code saved} now: what is kept is that
     * version, or, more having been typed since, goes on from it.
     */
    void saved(MessageCompose.Prefill saved) {
        String content = content(saved);
        DISK.execute(
                () -> {
                    try {
                        MessageCompose.Prefill typed = null;
                        try {
                            typed = load();
                        } catch (JSONException error) {
                            Log.w("pimalaya", "unsent message not read", error);
                        }
                        if (typed == null || typed.reads(saved)) {
                            write(content);
                            return;
                        }
                        typed.draftCollection = saved.draftCollection;
                        typed.draftId = saved.draftId;
                        typed.savedAt = saved.savedAt;
                        typed.autosaved = saved.autosaved;
                        typed.stored = false;
                        typed.untouched = false;
                        write(content(typed));
                    } catch (IOException error) {
                        Log.w("pimalaya", "unsent message not kept", error);
                    }
                });
    }

    /** Forgets the message: sent, or discarded. */
    void drop() {
        DISK.execute(
                () -> {
                    try {
                        Files.deleteIfExists(file.toPath());
                    } catch (IOException error) {
                        Log.w("pimalaya", "unsent message not removed", error);
                    }
                });
    }

    /**
     * Deletes the directories in {@code left}, but for the message kept: none
     * when it cannot be read, as one may be its own.
     */
    void sweep(List<File> left) {
        if (left.isEmpty()) {
            return;
        }
        DISK.execute(
                () -> {
                    try {
                        MessageCompose.Prefill message = load();
                        for (File dir : left) {
                            if (message == null || !dir.equals(message.dir)) {
                                ComposeFiles.drop(dir);
                            }
                        }
                    } catch (IOException | JSONException error) {
                        Log.w("pimalaya", "unsent message not read", error);
                    }
                });
    }

    /** Waits for what was asked so far, as the app may be stopped next. */
    void settle() {
        await(() -> null);
    }

    /** The message kept, {@code resumed} when it has something to lose; null for none. */
    MessageCompose.Prefill read() {
        return await(this::load);
    }

    /** Puts a message kept somewhere it lasts, or throws. */
    interface Saver {
        void save(MessageCompose.Prefill message) throws Exception;
    }

    /**
     * Hands the message a crash left to {@code saver} and forgets it, telling
     * {@code saved}; one that could not be saved stays kept, for {@code
     * failed}. Nothing is told when there is none, or nothing typed in it:
     * that one was kept for the file picker to come back to.
     *
     * <p>In this file's one turn, so a message begun meanwhile is kept after
     * it, never lost to it.
     */
    void recover(
            Saver saver,
            Consumer<MessageCompose.Prefill> saved,
            Consumer<MessageCompose.Prefill> failed) {
        DISK.execute(
                () -> {
                    MessageCompose.Prefill message;
                    try {
                        message = load();
                    } catch (IOException | JSONException error) {
                        Log.w("pimalaya", "unsent message not read", error);
                        return;
                    }
                    if (message == null) {
                        return;
                    }
                    boolean nothing = message.untouched && !message.stored;
                    try {
                        if (!nothing) {
                            saver.save(message);
                        }
                        Files.deleteIfExists(file.toPath());
                        ComposeFiles.drop(message.dir);
                    } catch (Exception error) {
                        Log.w("pimalaya", "unsent message not saved as a draft", error);
                        failed.accept(message);
                        return;
                    }
                    if (!nothing) {
                        saved.accept(message);
                    }
                });
    }

    /** Runs {@code then} once what was asked so far is done. */
    void after(Runnable then) {
        DISK.execute(then);
    }

    private MessageCompose.Prefill load() throws IOException, JSONException {
        if (!file.isFile()) {
            return null;
        }
        return parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    private void write(String content) throws IOException {
        File temp = new File(file.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        }
        Files.move(
                temp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    private static <T> T await(java.util.concurrent.Callable<T> task) {
        try {
            return DISK.submit(task).get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException error) {
            Log.w("pimalaya", "unsent message not read or written in time", error);
        }
        return null;
    }

    /** A message as the file holds it. */
    static String content(MessageCompose.Prefill message) {
        try {
            JSONObject content =
                    new JSONObject()
                            .put("from", message.from)
                            .put("to", message.to)
                            .put("cc", message.cc)
                            .put("bcc", message.bcc)
                            .put("subject", message.subject)
                            .put("body", message.body)
                            .put("rich", message.rich)
                            .put("inReplyTo", message.inReplyTo)
                            .put("references", message.references)
                            .put("draftCollection", message.draftCollection)
                            .put("draftId", message.draftId)
                            .put("savedAt", message.savedAt)
                            .put("autosaved", message.autosaved)
                            .put("stored", message.stored)
                            .put("untouched", message.untouched);
            if (message.dir != null) {
                content.put("dir", message.dir.getName());
            }
            JSONArray attachments = new JSONArray();
            for (ComposeFiles.Part part : message.attachments) {
                attachments.put(
                        new JSONObject()
                                .put("part", part.part().getName())
                                .put("name", part.name())
                                .put("mime", part.mime())
                                .put("size", part.size()));
            }
            content.put("attachments", attachments);
            if (message.parent != null) {
                content.put("parentCollection", message.parent.collection)
                        .put("parentId", message.parent.id);
            }
            return content.toString();
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    private MessageCompose.Prefill parse(String content) throws JSONException {
        JSONObject read = new JSONObject(content);
        MessageCompose.Prefill message = new MessageCompose.Prefill();
        message.stored = read.optBoolean("stored");
        message.untouched = read.optBoolean("untouched");
        message.resumed = !message.stored && !message.untouched;
        message.from = read.getString("from");
        message.to = read.getString("to");
        message.cc = read.getString("cc");
        message.bcc = read.getString("bcc");
        message.subject = read.getString("subject");
        message.body = read.getString("body");
        message.rich = read.getBoolean("rich");
        message.inReplyTo = read.getString("inReplyTo");
        message.references = read.getString("references");
        message.draftCollection = read.optString("draftCollection", "");
        message.draftId = read.optString("draftId", "");
        message.savedAt = read.optLong("savedAt");
        message.autosaved = read.optBoolean("autosaved");
        message.parentCollection = read.optString("parentCollection", "");
        message.parentId = read.optString("parentId", "");
        message.dir = files.named(read.optString("dir", ""));
        JSONArray attachments = read.optJSONArray("attachments");
        List<ComposeFiles.Part> parts = new ArrayList<>();
        for (int index = 0; attachments != null && index < attachments.length(); index++) {
            JSONObject part = attachments.getJSONObject(index);
            parts.add(
                    new ComposeFiles.Part(
                            new File(message.dir, new File(part.getString("part")).getName()),
                            part.getString("name"),
                            part.getString("mime"),
                            part.getLong("size")));
        }
        message.attachments = List.copyOf(parts);
        return message;
    }
}
