package org.pimalaya.mail;

import android.content.Context;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The files of the messages being written, kept on the phone beside them.
 *
 * <p>One directory a message, one file an attachment: its complete MIME part, as
 * composing takes it, so a save never encodes or carries it again. A part is
 * never changed once listed; one taken out of the message stays until the
 * directory goes, as a save under way may be reading it. That is once the message
 * is left, sent or recovered, and for what a crash left, on the next start.
 */
final class ComposeFiles {
    private static final String DIRECTORY = "compose";

    /** The roots swept in this process, whose directories are all in use since. */
    private static final Set<String> SWEPT = Collections.synchronizedSet(new HashSet<>());

    private final File root;

    ComposeFiles(Context context) {
        root = new File(context.getFilesDir(), DIRECTORY);
    }

    /**
     * One file of a message.
     *
     * @param part where its MIME part is
     * @param name its name, empty for none
     * @param mime its media type, empty for none
     * @param size its size in octets, not encoded
     */
    record Part(File part, String name, String mime, long size) {}

    /** A directory for one more message, not made yet. */
    File fresh() {
        return new File(root, UUID.randomUUID().toString());
    }

    /** The directory of this name; null for an empty one. */
    File named(String name) {
        return name.isEmpty() ? null : new File(root, new File(name).getName());
    }

    /**
     * What an earlier process left, asked before this one writes any message;
     * nothing the next times.
     */
    List<File> left() {
        File[] left = SWEPT.add(root.getPath()) ? root.listFiles() : null;
        return left == null ? List.of() : List.of(left);
    }

    /** Deletes a message's directory; nothing for null. */
    static void drop(File dir) {
        if (dir != null) {
            MailEngine.discard(dir);
        }
    }
}
