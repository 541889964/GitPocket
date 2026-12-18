package com.gitpocket.app.translate;

/** User-facing translation failure with a message that is safe to show directly in the UI. */
public class TranslateException extends Exception {
    public TranslateException(String message) {
        super(message);
    }
}