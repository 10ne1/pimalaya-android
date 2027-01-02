package org.pimalaya;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.mail.Incoming;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * Which shared files are not taken, before Android 15, which alone tells what
 * the app sharing them may read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class ShareRefusalTest {
    @Test
    public void whatOnlyThisAppMayReadIsNotTaken() {
        Context context = RuntimeEnvironment.getApplication();
        String own = context.getPackageName() + ".files";
        Uri file = Uri.parse("content://docs/notes.txt");
        ArrayList<Uri> shared = new ArrayList<>();
        for (String refused :
                new String[] {
                    "file:///data/data/x",
                    "notes.txt",
                    "content:///a",
                    "content://" + own + "/1/a",
                    "content://0@" + own + "/1/a",
                    "content://" + own.replace(".", "%2E") + "/1/a",
                    "content://" + own.toUpperCase() + "/1/a",
                    "content://com.android.contacts/contacts/as_vcard/1",
                    "content://contacts/people/1",
                    "content://call_log/calls",
                    "content://0@com.android.calendar/events"
                }) {
            shared.add(Uri.parse(refused));
        }
        int refused = shared.size();
        shared.add(file);
        Intent share =
                new Intent(Intent.ACTION_SEND_MULTIPLE)
                        .setType("*/*")
                        .putExtra(Intent.EXTRA_STREAM, shared);
        Robolectric.buildActivity(ShareActivity.class, share).create();
        Incoming incoming = App.of(context).state.incoming;
        assertEquals(List.of(file), incoming.files());
        assertEquals(refused, incoming.refused());
    }
}
