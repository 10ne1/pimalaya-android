package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/** The reader's recipients show whole, and leave the message its room. */
@RunWith(RobolectricTestRunner.class)
public class CappedScrollTest {
    private static final int WIDTH = 320;

    private final View page =
            LayoutInflater.from(
                            new ContextThemeWrapper(
                                    RuntimeEnvironment.getApplication(), R.style.AppTheme))
                    .inflate(R.layout.panel_message, null);
    private final View scroll = page.findViewById(R.id.message_view_recipients_scroll);
    private final TextView recipients = page.findViewById(R.id.message_view_recipients);
    private final int screen = page.getResources().getDisplayMetrics().heightPixels;

    @Test
    public void aFewRecipientsTakeTheirOwnHeight() {
        lay(2);

        assertEquals(recipients.getHeight(), scroll.getHeight());
    }

    @Test
    public void aLongListScrollsWithinItsShareOfTheScreen() {
        lay(200);

        assertEquals(Math.round(screen * CappedScroll.SHARE), scroll.getHeight());
        assertTrue(recipients.getHeight() > scroll.getHeight());
        assertTrue(page.findViewById(R.id.message_view_body).getHeight() > 0);
    }

    private void lay(int lines) {
        scroll.setVisibility(View.VISIBLE);
        recipients.setText("someone@example.org\n".repeat(lines).trim());
        page.measure(
                View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screen, View.MeasureSpec.EXACTLY));
        page.layout(0, 0, WIDTH, screen);
    }
}
