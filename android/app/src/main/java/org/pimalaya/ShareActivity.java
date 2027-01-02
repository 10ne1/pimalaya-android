package org.pimalaya;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import org.pimalaya.mail.Incoming;

import java.util.Set;

/**
 * The way in from other apps: a share, or a {@code mailto:} link.
 *
 * <p>It shows nothing. What it read waits in {@link AppState#incoming}, and
 * {@link MainActivity} is brought up in the app's own task, where it is taken
 * once: so there is one screen, and one message being written, whichever app
 * asked; no intent holds what a rotation or Recents would hand over again; and
 * no other app can put a file there by naming {@link MainActivity}.
 */
public final class ShareActivity extends Activity {
    /**
     * Who answers for what this app may read and the one sharing maybe not:
     * the phone's contacts and calendars, by every name they go by.
     */
    private static final Set<String> PRIVATE =
            Set.of(
                    "contacts",
                    "com.android.contacts",
                    "com.android.contacts.dumpfile",
                    "call_log",
                    "com.android.calendar");

    private static final Set<String> PERMISSIONS =
            Set.of(Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALENDAR);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            Incoming incoming = Incoming.of(getIntent(), this::takes);
            if (incoming != null) {
                App.of(this).state.incoming = incoming;
                handOver(incoming);
            }
        } catch (RuntimeException error) {
            // NOTE: extras only the other app's classes can read, say.
            Log.w("pimalaya", "nothing taken from another app", error);
        } finally {
            finish();
        }
    }

    /**
     * Brings the app up as its launcher icon does, what is open above it (a
     * file picker) closed, with the right to read the files: it lasts as long
     * as the screen it is given to, and this one is gone at once.
     */
    private void handOver(Incoming incoming) {
        Intent main =
                new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setClass(this, MainActivity.class)
                        .addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK
                                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        ClipData granted = null;
        for (Uri file : incoming.files()) {
            // NOTE: one not granted here cannot be passed on, and trying would
            // refuse them all; a provider open to everyone needs no right.
            if (checkUriPermission(
                            file,
                            Process.myPid(),
                            Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    != PackageManager.PERMISSION_GRANTED) {
                continue;
            }
            if (granted == null) {
                granted = ClipData.newRawUri("", file);
            } else {
                granted.addItem(new ClipData.Item(file));
            }
        }
        if (granted == null) {
            startActivity(main);
            return;
        }
        try {
            Intent granting =
                    new Intent(main).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            granting.setClipData(granted);
            startActivity(granting);
        } catch (SecurityException refused) {
            Log.w("pimalaya", "no right to pass a shared file on", refused);
            startActivity(main);
        }
    }

    /**
     * Whether a file may be attached: one another app answers for, and not one
     * only this app's own permissions would open.
     */
    private boolean takes(Uri file) {
        String authority = file.getAuthority();
        if (!"content".equals(file.getScheme()) || authority == null || authority.isEmpty()) {
            return false;
        }
        // NOTE: past the user it may name, `10@authority`.
        String name = authority.substring(authority.lastIndexOf('@') + 1);
        ProviderInfo provider = getPackageManager().resolveContentProvider(name, 0);
        if (name.equalsIgnoreCase(getPackageName() + ".files")
                || provider != null && getPackageName().equals(provider.packageName)) {
            return false;
        }
        boolean mine =
                PRIVATE.contains(name)
                        || provider != null
                                && provider.readPermission != null
                                && PERMISSIONS.contains(provider.readPermission);
        return !mine || theirs(file);
    }

    /** Whether the app sharing a file could read it itself, where Android tells. */
    private boolean theirs(Uri file) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            return false;
        }
        try {
            return getInitialCaller()
                            .checkContentUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException unknown) {
            Log.w("pimalaya", "who shares a file is not told", unknown);
            return false;
        }
    }
}
