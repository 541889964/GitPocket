package com.gitpocket.app.browser;

import android.webkit.WebView;

/** Runtime state for one browser tab. WebView is created lazily on first use. */
final class Tab {
    final long id;
    String url = "";
    String title = "新标签页";
    WebView webView;
    boolean loading;
    boolean initialLoading;
    boolean hasLoadedOnce;
    int progress;
    int errorCode;
    String errorDesc = "";
    String failedUrl = "";

    Tab(long id) {
        this.id = id;
    }

    boolean hasError() {
        return errorCode != 0;
    }

    void clearError() {
        errorCode = 0;
        errorDesc = "";
        failedUrl = "";
    }
}