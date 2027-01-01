package org.pimalaya.mail;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.pimalaya.R;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.MessageBody;
import org.pimalaya.file.FileActions;
import org.pimalaya.file.FileStore;
import org.pimalaya.file.OpenedCopies;
import org.pimalaya.ui.Host;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/**
 * The files of the message open in the composer: picked, listed under its
 * subject, opened and taken out.
 *
 * <p>A picked one is copied in beside the main thread, as it may come from the
 * network, and is part of the message once it is whole. The copy goes on while
 * the screen is made anew, which then finds it by the message's directory.
 */
final class ComposeAttachments {
    /** The most the files of one message come to, as most servers refuse more. */
    private static final long LIMIT = 25L * 1024 * 1024;

    /** Copies picked files in, those picked together one after another. */
    private static final ExecutorService COPIES =
            Executors.newCachedThreadPool(
                    task -> {
                        Thread thread = new Thread(task, "pimalaya-attach");
                        thread.setDaemon(true);
                        return thread;
                    });

    /** What is being copied in, for every message; on the main thread alone. */
    private static final List<Adding> ADDING = new ArrayList<>();

    /** One picked file on its way into the message of {@link #dir}. */
    private static final class Adding {
        final Uri source;
        final File dir;

        /** The screen listing it; null once its activity is gone. */
        ComposeAttachments screen;

        String name = "";
        volatile boolean cancelled;
        boolean done;
        ComposeFiles.Part part;
        Exception failure;

        Adding(Uri source, File dir, ComposeAttachments screen) {
            this.source = source;
            this.dir = dir;
            this.screen = screen;
        }
    }

    /** A file that does not fit in {@link #LIMIT}. */
    private static final class TooBig extends IOException {}

    private final Host host;

    private final MailClient mail;

    private final FileActions actions;

    private final ComposeFiles files;

    /** Told when the files of the message change. */
    private final Runnable changed;

    /** Whether the message is being sent or saved, so its files stay. */
    private final BooleanSupplier held;

    /** Where the message's files are; null while it never had one. */
    private File dir;

    /** The files of the message, replaced as a whole as a save may hold it. */
    private List<ComposeFiles.Part> parts = List.of();

    /** Whether the document picker is open over the composer. */
    private boolean picking;

    ComposeAttachments(
            Host host,
            MailClient mail,
            FileActions actions,
            Runnable changed,
            BooleanSupplier held) {
        this.host = host;
        this.mail = mail;
        this.actions = actions;
        this.files = new ComposeFiles(host);
        this.changed = changed;
        this.held = held;
        host.findViewById(R.id.compose_attach).setOnClickListener(view -> pick());
    }

    /** Lists the files of a message just opened, and those still coming in. */
    void open(MessageCompose.Prefill message) {
        dir = message.dir;
        parts = message.attachments;
        picking = false;
        for (Adding adding : adding()) {
            adding.screen = this;
            if (adding.done) {
                finish(adding);
            }
        }
        show();
    }

    File dir() {
        return dir;
    }

    List<ComposeFiles.Part> parts() {
        return parts;
    }

    /** Whether the message has these files and no other is coming in. */
    boolean reads(List<ComposeFiles.Part> others) {
        return parts.equals(others) && !isAdding();
    }

    /** Whether a picked file is not in the message yet. */
    boolean isAdding() {
        return !adding().isEmpty();
    }

    private List<Adding> adding() {
        List<Adding> ours = new ArrayList<>(ADDING);
        ours.removeIf(adding -> dir == null || !adding.dir.equals(dir));
        return ours;
    }

    /** Lets the message go: nothing more comes into it. */
    void stop() {
        for (Adding adding : adding()) {
            cancel(adding);
        }
    }

    boolean isPicking() {
        return picking;
    }

    /** Says the picker closed, with or without a file. */
    void back() {
        picking = false;
    }

    private void pick() {
        if (held.getAsBoolean()) {
            return;
        }
        picking = true;
        try {
            host.startActivityForResult(
                    new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*")
                            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                    MessageCompose.REQUEST_ATTACH);
        } catch (ActivityNotFoundException none) {
            picking = false;
            host.toast(host.getString(R.string.attachment_no_app));
        }
    }

    /** The documents a picker answered; several come as a clip. */
    static List<Uri> sources(Intent picked) {
        List<Uri> sources = new ArrayList<>();
        ClipData clip = picked == null ? null : picked.getClipData();
        for (int index = 0; clip != null && index < clip.getItemCount(); index++) {
            sources.add(clip.getItemAt(index).getUri());
        }
        if (sources.isEmpty() && picked != null) {
            sources.add(picked.getData());
        }
        sources.removeIf(Objects::isNull);
        return sources;
    }

    /** Starts copying the picked documents into the message. */
    void add(List<Uri> sources) {
        if (sources.isEmpty()) {
            return;
        }
        if (dir == null) {
            dir = files.fresh();
        }
        List<Adding> picked = new ArrayList<>();
        for (Uri source : sources) {
            picked.add(new Adding(source, dir, this));
        }
        ADDING.addAll(picked);
        Context context = host.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        COPIES.execute(
                () -> {
                    for (Adding adding : picked) {
                        copy(context, main, adding);
                    }
                });
        show();
        changed.run();
    }

    /** Copies one document in, on a thread of {@link #COPIES}. */
    private void copy(Context context, Handler main, Adding adding) {
        if (adding.cancelled) {
            return;
        }
        ComposeFiles.Part part = null;
        Exception failure = null;
        try {
            part = part(context, main, adding);
        } catch (Exception error) {
            failure = error;
        }
        ComposeFiles.Part copied = part;
        Exception failed = failure;
        main.post(
                () -> {
                    if (adding.cancelled) {
                        discard(copied);
                        return;
                    }
                    adding.done = true;
                    adding.part = copied;
                    adding.failure = failed;
                    ComposeAttachments screen = adding.screen;
                    if (screen != null && !screen.host.isDestroyed()) {
                        screen.finish(adding);
                        screen.show();
                        screen.changed.run();
                    } else {
                        adding.screen = null;
                    }
                });
    }

    /** One document as a part of the message, on the disk once this returns. */
    private ComposeFiles.Part part(Context context, Handler main, Adding adding)
            throws IOException {
        ContentResolver resolver = context.getContentResolver();
        String name = OpenedCopies.nameOf(resolver, adding.source);
        main.post(
                () -> {
                    adding.name = name;
                    if (!adding.cancelled && adding.screen != null) {
                        adding.screen.show();
                    }
                });
        String type = resolver.getType(adding.source);
        String mime = type == null ? "" : type;

        File picked = File.createTempFile("attaching", null, context.getCacheDir());
        File made = new File(adding.dir, UUID.randomUUID().toString());
        File writing = new File(made.getPath() + ".new");
        try {
            try (InputStream in = resolver.openInputStream(adding.source);
                    OutputStream out = new FileOutputStream(picked)) {
                if (in == null) {
                    throw new IOException("Unreadable " + adding.source);
                }
                byte[] buffer = new byte[64 * 1024];
                long size = 0;
                for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                    size += read;
                    if (size > LIMIT) {
                        throw new TooBig();
                    }
                    if (adding.cancelled) {
                        throw new IOException("Cancelled");
                    }
                    out.write(buffer, 0, read);
                }
            }
            if (!adding.dir.isDirectory() && !adding.dir.mkdirs()) {
                throw new IOException("Could not create " + adding.dir);
            }
            mail.attach(picked, name, mime, writing);
            Files.move(writing.toPath(), made.toPath());
            return new ComposeFiles.Part(made, name, mime, picked.length());
        } finally {
            picked.delete();
            writing.delete();
        }
    }

    /** Takes a copied file into the message, or says why not. */
    private void finish(Adding adding) {
        ADDING.remove(adding);
        long size = adding.part == null ? 0 : adding.part.size();
        for (ComposeFiles.Part part : parts) {
            size += part.size();
        }
        if (adding.part != null && size <= LIMIT) {
            List<ComposeFiles.Part> more = new ArrayList<>(parts);
            more.add(adding.part);
            parts = List.copyOf(more);
            return;
        }
        discard(adding.part);
        Log.w("pimalaya", "file not attached", adding.failure);
        host.toast(
                host.getString(
                        adding.part != null || adding.failure instanceof TooBig
                                ? R.string.compose_attach_too_big
                                : R.string.compose_attach_failed,
                        label(adding.name)));
    }

    private static void discard(ComposeFiles.Part part) {
        if (part != null) {
            part.part().delete();
        }
    }

    private static void cancel(Adding adding) {
        adding.cancelled = true;
        discard(adding.part);
        ADDING.remove(adding);
    }

    private String label(String name) {
        return name.isEmpty() ? host.getString(R.string.message_attachment_unnamed) : name;
    }

    /** Draws a row for each file, those still coming in last. */
    private void show() {
        ViewGroup list = host.findViewById(R.id.compose_files);
        list.removeAllViews();
        for (ComposeFiles.Part part : parts) {
            row(
                    list,
                    label(part.name()),
                    FileActions.size(host, part.size()),
                    () -> open(part),
                    () -> {
                        List<ComposeFiles.Part> fewer = new ArrayList<>(parts);
                        fewer.remove(part);
                        parts = List.copyOf(fewer);
                    });
        }
        for (Adding adding : adding()) {
            row(
                    list,
                    adding.name,
                    host.getString(R.string.compose_attaching),
                    null,
                    () -> cancel(adding));
        }
        list.setVisibility(list.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void row(ViewGroup list, String name, String state, Runnable open, Runnable remove) {
        View row = LayoutInflater.from(host).inflate(R.layout.item_compose_file, list, false);
        ((TextView) row.findViewById(R.id.compose_file_name)).setText(name);
        ((TextView) row.findViewById(R.id.compose_file_state)).setText(state);
        if (open != null) {
            row.setOnClickListener(view -> open.run());
        }
        View button = row.findViewById(R.id.compose_file_remove);
        button.setContentDescription(host.getString(R.string.compose_remove_recipient, name));
        button.setOnClickListener(
                view -> {
                    if (!held.getAsBoolean()) {
                        remove.run();
                        show();
                        changed.run();
                    }
                });
        list.addView(row);
    }

    /** Opens a file of the message in the app the phone picks, as the reader does. */
    private void open(ComposeFiles.Part part) {
        // NOTE: past every public id, which the reader's copies go by.
        long seq = (1L << 40) + (part.part().getPath().hashCode() & 0xffffffffL);
        FileStore.StoredFile file =
                FileStore.parts(
                                seq,
                                List.of(
                                        new MessageBody.Attachment(
                                                part.name(), part.mime(), part.size(), "")))
                        .get(0);
        actions.open(
                file,
                () -> {
                    File content = OpenedCopies.partFile(host, file.seq);
                    mail.attached(part.part(), content);
                    return content;
                });
    }
}
