package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowAlertDialog;

/** What the bar of an item's page offers, holds back and asks. */
@RunWith(RobolectricTestRunner.class)
public class ItemBarTest {
    /** A page whose every answer a test sets. */
    private static final class Page implements ItemPage {
        boolean deletable = true;
        boolean extensible = true;
        boolean writable = true;
        boolean settled = true;
        boolean changed;
        final List<String> did = new ArrayList<>();

        @Override
        public boolean deletable() {
            return deletable;
        }

        @Override
        public boolean extensible() {
            return extensible;
        }

        @Override
        public boolean writable() {
            return writable;
        }

        @Override
        public boolean settled() {
            return settled;
        }

        @Override
        public boolean savable() {
            return changed;
        }

        @Override
        public boolean unsaved() {
            return changed;
        }

        @Override
        public void delete() {
            did.add("delete");
        }

        @Override
        public void addField() {
            did.add("add");
        }

        @Override
        public void save() {
            did.add("save");
        }
    }

    private final Page page = new Page();
    private TextView save;
    private LinearLayout view;
    private ItemBar bar;
    private Host host;

    @Before
    public void setUp() {
        host = Robolectric.buildActivity(StubHost.class).create().get();
        save = new TextView(host);
        view = new LinearLayout(host);
        bar = new ItemBar(host, save, view, page);
    }

    @Test
    public void saveIsGreyedUntilSomethingChanged() {
        bar.draw();
        assertEquals(View.VISIBLE, save.getVisibility());
        assertFalse(save.isEnabled());
        assertEquals(0.4f, save.getAlpha(), 0.001f);

        page.changed = true;
        bar.draw();
        assertTrue(save.isEnabled());
        assertEquals(1f, save.getAlpha(), 0f);
        assertEquals(host.getColor(R.color.on_accent), save.getCurrentTextColor());
    }

    @Test
    public void deleteComesFirstThenTheField() {
        page.changed = true;
        bar.draw();
        assertEquals(List.of("Delete", "Field"), names());
        assertEquals("Add field", view.getChildAt(1).getContentDescription());

        view.getChildAt(0).performClick();
        view.getChildAt(1).performClick();
        save.performClick();
        assertEquals(List.of("delete", "add", "save"), page.did);
    }

    @Test
    public void anItemBeingCreatedHasNoDelete() {
        page.deletable = false;
        bar.draw();

        assertEquals(List.of("Field"), names());
    }

    @Test
    public void aPageOnlyTakingAFieldHasNoSave() {
        page.deletable = false;
        page.writable = false;
        bar.draw();
        assertEquals(View.GONE, save.getVisibility());
        assertEquals(List.of("Field"), names());

        page.extensible = false;
        bar.draw();
        assertEquals("nothing left, no bar", View.GONE, view.getVisibility());
    }

    @Test
    public void aConflictHoldsTheSaveInTheErrorTone() {
        page.changed = true;
        page.settled = false;
        bar.draw();

        assertFalse(save.isEnabled());
        assertEquals("a signal, not a dimmed save", 1f, save.getAlpha(), 0f);
        assertEquals(host.getColor(R.color.error), save.getCurrentTextColor());
        assertEquals(
                "Save, " + host.getString(R.string.contact_diverged_pending),
                save.getContentDescription());

        page.settled = true;
        bar.draw();
        assertTrue(save.isEnabled());
        assertEquals(host.getColor(R.color.on_accent), save.getCurrentTextColor());
        assertNull(save.getBackgroundTintList());
        assertNull(save.getContentDescription());
    }

    @Test
    public void nothingAnswersWhileASaveRuns() {
        page.changed = true;
        bar.busy(true);
        assertFalse(save.isEnabled());
        assertFalse(view.getChildAt(0).isEnabled());
        assertFalse(view.getChildAt(1).isEnabled());

        bar.busy(false);
        assertTrue(save.isEnabled());
        assertTrue(view.getChildAt(0).isEnabled());
        assertTrue(view.getChildAt(1).isEnabled());
    }

    @Test
    public void leavingAsksOnlyWhenSomethingWouldBeLost() {
        List<String> left = new ArrayList<>();
        bar.leave(() -> left.add("unchanged"));
        assertEquals(List.of("unchanged"), left);
        assertNull(ShadowAlertDialog.getLatestAlertDialog());

        page.changed = true;
        bar.leave(() -> left.add("changed"));
        AlertDialog asked = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(asked);
        assertEquals("Discard your changes?", shadowOf(asked).getMessage().toString());
        asked.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("cancelled, the page stays", List.of("unchanged"), left);

        bar.leave(() -> left.add("changed"));
        ShadowAlertDialog.getLatestAlertDialog()
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(List.of("unchanged", "changed"), left);
    }

    private List<String> names() {
        List<String> names = new ArrayList<>();
        for (int index = 0; index < view.getChildCount(); index++) {
            names.add(name(index).getText().toString());
        }
        return names;
    }

    private TextView name(int index) {
        return (TextView) ((ViewGroup) view.getChildAt(index)).getChildAt(1);
    }
}
