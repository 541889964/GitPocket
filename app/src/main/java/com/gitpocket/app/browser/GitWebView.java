package com.gitpocket.app.browser;

import android.content.Context;
import android.graphics.Rect;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebView;

import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * WebView with one extra item in the text-selection action toolbar: "翻译".
 * Tapping it reads the current selection and hands the plain text to the host.
 */
public class GitWebView extends WebView {
    public interface SelectionListener {
        void onTranslateSelection(String text);
    }

    private SelectionListener selectionListener;

    public GitWebView(Context context) {
        super(context);
    }

    public void setSelectionListener(SelectionListener listener) {
        this.selectionListener = listener;
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback callback) {
        return super.startActionMode(wrap(callback));
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback callback, int type) {
        return super.startActionMode(wrap(callback), type);
    }

    private ActionMode.Callback wrap(final ActionMode.Callback delegate) {
        if (delegate == null) {
            return null;
        }
        return new ActionMode.Callback2() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                return delegate.onCreateActionMode(mode, menu);
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                boolean changed = delegate.onPrepareActionMode(mode, menu);
                int menuId = translateMenuId();
                if (menu.findItem(menuId) == null) {
                    MenuItem item = menu.add(Menu.NONE, menuId, 0, "翻译");
                    item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                    changed = true;
                }
                return changed;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item != null && item.getItemId() == translateMenuId()) {
                    requestSelection();
                    try {
                        mode.finish();
                    } catch (Throwable ignored) {
                    }
                    return true;
                }
                return delegate.onActionItemClicked(mode, item);
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
                delegate.onDestroyActionMode(mode);
            }

            @Override
            public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
                if (delegate instanceof ActionMode.Callback2) {
                    ((ActionMode.Callback2) delegate).onGetContentRect(mode, view, outRect);
                } else {
                    super.onGetContentRect(mode, view, outRect);
                }
            }
        };
    }

    /** Resolve the id resource dynamically (keeps the synthetic id out of hard-coded R.id checks). */
    private int translateMenuId() {
        try {
            int id = getResources().getIdentifier("action_translate_selection", "id",
                    getContext().getPackageName());
            if (id != 0) {
                return id;
            }
        } catch (Throwable ignored) {
        }
        return 0x00A71234;
    }

    private void requestSelection() {
        final SelectionListener listener = selectionListener;
        if (listener == null) {
            return;
        }
        try {
            evaluateJavascript("(function(){try{var s=window.getSelection();return s?s.toString():'';}catch(e){return '';}})()",
                    value -> {
                        try {
                            listener.onTranslateSelection(decodeJsString(value));
                        } catch (Throwable ignored) {
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    private static String decodeJsString(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty() || "null".equals(s) || "undefined".equals(s)) {
            return "";
        }
        try {
            Object parsed = new JSONTokener(s).nextValue();
            if (parsed instanceof String) {
                return (String) parsed;
            }
            if (parsed == JSONObject.NULL) {
                return "";
            }
            return String.valueOf(parsed);
        } catch (Throwable t) {
            return "";
        }
    }
}