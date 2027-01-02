package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.Intent;
import android.net.Uri;
import android.text.SpannableString;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.mail.Incoming;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.List;

/** What a link or a share says, before anything opens. */
@RunWith(RobolectricTestRunner.class)
public class IncomingTest {
    private static Incoming link(String link) {
        return Incoming.of(new Intent(Intent.ACTION_VIEW, Uri.parse(link)), file -> true);
    }

    @Test
    public void aLinkFillsTheFields() {
        Incoming mail =
                link(
                        "MAILTO:ann@example.org,bob+news%25x@example.org?To=carl@example.org"
                                + "&cc=d%C3%A9@example.org&CC=eve@example.org&bcc=fay@example.org"
                                + "&subject=1%2B1+1%20%C3%A9%0D%0ABcc:%20x&body=a*b*c%0D%0Ad&amp"
                                + "&subject=again&in-reply-to=%3Cx%3E");
        assertEquals(
                "ann@example.org, bob+news%x@example.org, carl@example.org", mail.to());
        assertEquals("dé@example.org, eve@example.org", mail.cc());
        assertEquals("fay@example.org", mail.bcc());
        assertEquals("1+1+1 é Bcc: x", mail.subject());
        assertEquals("a*b*c\nd", mail.text());
        assertNull(mail.task());
    }

    @Test
    public void aLinkAttachesNothing() {
        Intent intent =
                new Intent(
                                Intent.ACTION_SENDTO,
                                Uri.parse(
                                        "mailto:?attach=/data/x&attachment=content://a/b&subject=Hi"))
                        .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://a/b"));
        Incoming mail = Incoming.of(intent, file -> true);
        assertEquals(List.of(), mail.files());
        assertEquals("Hi", mail.subject());
        assertEquals("", mail.to());
    }

    @Test
    public void aLinkWithNothingElseTakesTheAppsOwnFields() {
        Intent intent =
                new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:?subject=Link"))
                        .putExtra(Intent.EXTRA_EMAIL, new String[] {"ann@example.org", null, "b@c"})
                        .putExtra(Intent.EXTRA_SUBJECT, "App")
                        .putExtra(Intent.EXTRA_TEXT, new SpannableString("Hi"));
        Incoming mail = Incoming.of(intent, file -> true);
        assertEquals("ann@example.org, b@c", mail.to());
        assertEquals("Link", mail.subject());
        assertEquals("Hi", mail.text());
    }

    @Test
    public void aTextAloneIsATaskAndOneWithAFileIsNot() {
        Intent text =
                new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Milk")
                        .putExtra(Intent.EXTRA_TEXT, new SpannableString("two"));
        assertEquals("Milk\ntwo", Incoming.of(text, file -> true).task());

        text.putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///sdcard/a.txt"));
        Incoming refused = Incoming.of(text, file -> false);
        assertNull(refused.task());
        assertEquals(1, refused.refused());
        assertEquals("two", refused.text());
    }

    @Test
    public void severalFilesKeepTheirOrder() {
        ArrayList<Uri> files =
                new ArrayList<>(List.of(Uri.parse("content://a/1"), Uri.parse("content://a/2")));
        Intent several =
                new Intent(Intent.ACTION_SEND_MULTIPLE)
                        .setType("*/*")
                        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, files)
                        .putExtra(Intent.EXTRA_EMAIL, new String[] {"ann@example.org"});
        Incoming mail = Incoming.of(several, file -> true);
        assertEquals(files, mail.files());
        assertEquals("ann@example.org", mail.to());
        assertEquals(
                "nothing of another kind",
                List.of(),
                Incoming.of(several.putExtra(Intent.EXTRA_STREAM, "x"), file -> true).files());
        assertNull(Incoming.of(new Intent(Intent.ACTION_MAIN), file -> true));
        assertNull(link("http://example.org"));
    }
}
