package org.pimalaya.ui;

/** A host with no chrome, for tests that need an activity only. */
public class StubHost extends Host {
    /** Shows an item's page with its save and its bar, as the activity does. */
    public void setPage(int layout, int save, int actions) {
        setContentView(layout);
        add(new android.widget.TextView(this), save);
        add(new android.widget.LinearLayout(this), actions);
    }

    private void add(android.view.View view, int id) {
        view.setId(id);
        addContentView(
                view,
                new android.view.ViewGroup.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    @Override
    public void showBarTitle(boolean shown) {}

    @Override
    public ListHeader headerOf(int panel) {
        return null;
    }

    @Override
    public void refreshAdd() {}

    @Override
    public int titleOf(int panel) {
        return panel == Panels.ACCOUNT ? org.pimalaya.R.string.settings_account_label : 0;
    }

    @Override
    public void show(int panel) {}

    @Override
    public void openOverlay(int panel) {}

    @Override
    public void closeOverlay(int panel) {}

    @Override
    public void applyChrome(int panel) {}

    @Override
    public void hideKeyboard() {}

    @Override
    public void showKeyboard() {}

    @Override
    public void setFabEnabled(int id, boolean enabled) {}

    @Override
    public void setAuthLoading(int buttonId, int progressId, boolean loading) {}

    @Override
    public void leavePage(Runnable go) {
        go.run();
    }

    @Override
    public void updateBarTitle(String title) {}

    @Override
    public void setListBusy(boolean busy) {}

    @Override
    public void setSending(boolean sending) {}

    @Override
    public void showMailBadge(int unread) {}

    @Override
    public void reloadHome() {}
}
