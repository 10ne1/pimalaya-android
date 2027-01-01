package org.pimalaya.ui;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import org.pimalaya.R;

/**
 * The actions a bar has no room for ({@link SelectionBar#more}), in a sheet
 * at the bottom of the screen: a row each, its icon beside its label.
 *
 * <p>The first stands furthest from the bar, so the one that deletes goes
 * there: a second tap on More falls on the last.
 */
public final class ActionSheet {
    private ActionSheet() {}

    /** Shows {@code actions}, the one picked run once the sheet is gone. */
    static void show(Host host, List<SelectionBar.Action> actions) {
        LinearLayout sheet = new LinearLayout(host);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundResource(R.drawable.sync_sheet);
        sheet.setPadding(0, host.dp(12), 0, host.dp(16));

        Dialog dialog = new Dialog(host, R.style.SyncSheet);
        for (SelectionBar.Action action : actions) {
            View row = row(host, action);
            row.setOnClickListener(
                    view -> {
                        dialog.dismiss();
                        action.act().run();
                    });
            sheet.addView(row);
        }
        dialog.setContentView(sheet);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        window.setGravity(Gravity.BOTTOM);
        dialog.show();
    }

    private static View row(Host host, SelectionBar.Action action) {
        ImageView glyph = new ImageView(host);
        glyph.setImageResource(action.icon());
        glyph.setImageTintList(
                ColorStateList.valueOf(host.resolveColor(android.R.attr.textColorSecondary)));

        TextView label = new TextView(host);
        label.setText(action.label());
        label.setTextColor(host.resolveColor(android.R.attr.textColorPrimary));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        LinearLayout.LayoutParams labelParams =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        labelParams.setMarginStart(host.dp(20));

        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(host.getResources().getDimensionPixelSize(R.dimen.section_row));
        row.setPadding(host.dp(24), host.dp(8), host.dp(24), host.dp(8));
        row.setBackgroundResource(
                host.ui.resolveAttr(android.R.attr.selectableItemBackground));
        int icon = host.getResources().getDimensionPixelSize(R.dimen.item_icon);
        row.addView(glyph, new LinearLayout.LayoutParams(icon, icon));
        row.addView(label, labelParams);
        return row;
    }
}
