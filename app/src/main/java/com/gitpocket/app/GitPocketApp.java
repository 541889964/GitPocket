package com.gitpocket.app;

import android.app.Application;

import com.gitpocket.app.core.CrashLog;

/** Installs the on-device crash log before any activity or service starts. */
public class GitPocketApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
    }
}