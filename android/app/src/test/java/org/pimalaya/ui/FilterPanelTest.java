package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

/** A section of collections: each account opens, closes and ticks its own. */
@RunWith(RobolectricTestRunner.class)
public class FilterPanelTest {
    private static final String JANE = "jane@example.com";
    private static final String JOHN = "john@example.org";

    private final Map<String, Map<String, String>> offered = new LinkedHashMap<>();
    private final Set<String> on = new LinkedHashSet<>();
    private ListHeader header;
    private FilterPanel panel;

    @Before
    public void setUp() {
        StubHost host = Robolectric.buildActivity(StubHost.class).create().get();
        ListView list = new ListView(host);
        host.setContentView(list);
        header = new ListHeader(host, list, Panels.ACCOUNT);
        panel = new FilterPanel(host, header, this::draw);
        offered.put(JANE, names("jane-inbox", "Inbox", "jane-sent", "Sent"));
        offered.put(JOHN, names("john-inbox", "Inbox", "john-work", "Work"));
    }

    @Test
    public void severalAccountsStartClosedAndOpenOneByOne() {
        open();
        assertEquals(List.of("Mailboxes", "Any", JANE, JOHN), shown());

        row(JOHN).performClick();
        settle();
        assertEquals(List.of("Mailboxes", "Any", JANE, JOHN, "Inbox", "Work"), shown());
        assertTrue("opening ticks nothing", on.isEmpty());

        row(JOHN).performClick();
        settle();
        assertEquals(List.of("Mailboxes", "Any", JANE, JOHN), shown());
    }

    @Test
    public void theBoxTicksTheAccountsCollectionsAndLeavesItClosed() {
        open();

        box(JANE).performClick();
        settle();
        assertEquals(Set.of("jane-inbox", "jane-sent"), on);
        assertEquals(
                List.of("Mailboxes", "Inbox, Sent", JANE, "2 of 2", JOHN), shown());

        box(JANE).performClick();
        settle();
        assertTrue(on.isEmpty());
    }

    @Test
    public void aPartlyTickedAccountTicksWholeFirst() {
        on.add("jane-sent");
        open();
        assertEquals(List.of("Mailboxes", "Sent", JANE, "1 of 2", JOHN), shown());

        box(JANE).performClick();
        settle();

        assertEquals(Set.of("jane-inbox", "jane-sent"), on);
    }

    @Test
    public void anOpenAccountStaysOpenWhenOneOfItsCollectionsIsTicked() {
        open();
        row(JANE).performClick();
        settle();

        row("Sent").performClick();
        settle();

        assertEquals(Set.of("jane-sent"), on);
        assertEquals(
                List.of("Mailboxes", "Sent", JANE, "1 of 2", "Inbox", "Sent", JOHN), shown());
    }

    @Test
    public void anAccountAloneStartsOpen() {
        offered.remove(JOHN);
        open();

        assertEquals(List.of("Mailboxes", "Any", JANE, "Inbox", "Sent"), shown());
    }

    @Test
    public void foldingThePanelClosesTheAccounts() {
        open();
        row(JANE).performClick();
        settle();

        header.filterButton().performClick();
        settle();
        open();

        assertEquals(List.of("Mailboxes", "Any", JANE, JOHN), shown());
    }

    private void draw() {
        panel.begin();
        panel.collections("mailboxes", R.string.filter_mailboxes, offered, on, this::draw);
        panel.end(!on.isEmpty());
    }

    /** Unfolds the panel on its one section. */
    private void open() {
        header.filterButton().performClick();
        settle();
        row("Mailboxes").performClick();
        settle();
    }

    private static void settle() {
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
    }

    private static Map<String, String> names(String... pairs) {
        Map<String, String> names = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            names.put(pairs[index], pairs[index + 1]);
        }
        return names;
    }

    /** The texts on the panel, top to bottom, what is closed left out. */
    private List<String> shown() {
        List<String> texts = new ArrayList<>();
        for (TextView text : texts(header.filterPanel(), new ArrayList<>())) {
            texts.add(text.getText().toString());
        }
        return texts;
    }

    private static List<TextView> texts(View view, List<TextView> into) {
        if (view.getVisibility() != View.VISIBLE) {
            return into;
        }
        if (view instanceof TextView) {
            into.add((TextView) view);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                texts(group.getChildAt(index), into);
            }
        }
        return into;
    }

    /** The row reading {@code label}, the last one when a value reads so. */
    private View row(String label) {
        View row = null;
        for (TextView text : texts(header.filterPanel(), new ArrayList<>())) {
            if (label.contentEquals(text.getText())) {
                row = text;
            }
        }
        while (!row.hasOnClickListeners()) {
            row = (View) row.getParent();
        }
        return row;
    }

    /** The box starting an account's row. */
    private View box(String account) {
        return ((LinearLayout) row(account)).getChildAt(0);
    }
}
