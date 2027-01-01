package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

/** An item's page stands on the lines the lists draw their rows on. */
@RunWith(RobolectricTestRunner.class)
public class SectionLinesTest {
    private static final int WIDTH = 360;

    private LinearLayout page;
    private Sections sections;

    @Before
    public void setUp() {
        Host host = Robolectric.buildActivity(StubHost.class).create().get();
        page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        sections = Sections.lines(host, page);
    }

    @Test
    public void theIconStandsWhereAnAvatarDoesAndTheTextWhereARowsDoes() {
        section(R.string.section_phones, row("Mobile"), row("Work"));
        lay();

        ViewGroup phones = (ViewGroup) page.getChildAt(0);
        ViewGroup first = (ViewGroup) phones.getChildAt(0);
        ImageView glyph = (ImageView) first.getChildAt(0);
        assertEquals("Phones", glyph.getContentDescription());
        int avatar =
                page.getResources().getDimensionPixelSize(R.dimen.row_start)
                        + page.getResources().getDimensionPixelSize(R.dimen.card_avatar) / 2;
        assertEquals(
                "centred under the avatars", avatar, glyph.getLeft() + glyph.getWidth() / 2);
        assertEquals(68, left(((ViewGroup) first.getChildAt(1)).getChildAt(0)));
        assertEquals(68, left(((ViewGroup) phones.getChildAt(2)).getChildAt(0)));
        assertEquals(56, phones.getChildAt(2).getMinimumHeight());
    }

    @Test
    public void aHairlineStartsAtTheTextInASectionAndAtTheEdgeBetweenTwo() {
        section(R.string.section_phones, row("Mobile"), row("Work"));
        section(R.string.section_emails, row("Home"));
        lay();

        View inside = ((ViewGroup) page.getChildAt(0)).getChildAt(1);
        assertEquals(68, left(inside));
        assertEquals(WIDTH, left(inside) + inside.getWidth());
        View between = page.getChildAt(1);
        assertEquals(1, between.getHeight());
        assertEquals(0, left(between));
        assertEquals(WIDTH, between.getWidth());
        assertEquals("none under the last", 3, page.getChildCount());
    }

    @Test
    public void aPressedRowIsColouredUpToTheHairlines() {
        section(R.string.section_phones, row("Mobile"));
        section(R.string.section_emails, row("Home"));
        lay();

        ViewGroup phones = (ViewGroup) page.getChildAt(0);
        View mobile = ((ViewGroup) phones.getChildAt(0)).getChildAt(1);
        assertEquals(0, top(mobile));
        assertEquals(page.getChildAt(1).getTop(), top(mobile) + mobile.getHeight());
        View home = ((ViewGroup) ((ViewGroup) page.getChildAt(2)).getChildAt(0)).getChildAt(1);
        assertEquals(page.getChildAt(1).getBottom(), top(home));
    }

    @Test
    public void anEmptySectionVanishes() {
        sections.section(
                R.string.section_phones, R.drawable.ic_section_call, List.of(), null, true);

        assertEquals(0, page.getChildCount());
    }

    private void section(int title, View... rows) {
        sections.section(title, R.drawable.ic_section_call, List.of(rows), null, false);
    }

    private View row(String title) {
        return sections.row(title, "value", null, () -> {});
    }

    private void lay() {
        page.measure(
                View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        page.layout(0, 0, page.getMeasuredWidth(), page.getMeasuredHeight());
    }

    private int top(View view) {
        int top = 0;
        for (View at = view; at != page; at = (View) at.getParent()) {
            top += at.getTop();
        }
        return top;
    }

    private int left(View view) {
        int left = 0;
        for (View at = view; at != page; at = (View) at.getParent()) {
            left += at.getLeft();
        }
        return left;
    }
}
