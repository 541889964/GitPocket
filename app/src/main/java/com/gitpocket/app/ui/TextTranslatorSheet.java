package com.gitpocket.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.gitpocket.app.R;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.translate.TranslateEngine;
import com.gitpocket.app.translate.TranslateException;
import com.gitpocket.app.ui.widgets.GradientPillButton;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.Collections;
import java.util.List;

/** Bottom sheets for manual English → Chinese translation and selected-text translation. */
public final class TextTranslatorSheet {
    private static final int MAX_INPUT_CHARS = 5000;

    private TextTranslatorSheet() {
    }

    /** Opens the "文本翻译" sheet with an optional prefilled English text. */
    public static void show(Context context, String initialText, int bottomInset) {
        if (context == null) {
            return;
        }
        final ThemeColors tc = ThemeColors.get(context);
        final BottomSheetDialog dialog = new BottomSheetDialog(context);
        final LinearLayout root = sheetRoot(context, bottomInset);
        root.addView(buildHeader(context, dialog, "文本翻译", "英文 → 简体中文"));

        final EditText input = new EditText(context);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_NONE);
        input.setMinLines(4);
        input.setMaxLines(7);
        input.setHint("输入或粘贴英文内容…");
        input.setHintTextColor(tc.textTertiary);
        input.setTextColor(tc.textPrimary);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        input.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        input.setBackground(Ui.round(tc.inputFill, Ui.dpF(context, 16), Math.max(1, Ui.dp(context, 1)), tc.glassStroke));
        input.setPadding(Ui.dp(context, 13), Ui.dp(context, 12), Ui.dp(context, 13), Ui.dp(context, 12));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_INPUT_CHARS)});
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = Ui.dp(context, 10);
        root.addView(input, inputLp);

        LinearLayout metaRow = Ui.row(context);
        final TextView tvCount = Ui.text(context, "0 / " + MAX_INPUT_CHARS, 11f, tc.textTertiary, false);
        metaRow.addView(tvCount, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView tvClear = Ui.text(context, "清空", 12f, tc.accent, true);
        tvClear.setPadding(Ui.dp(context, 8), Ui.dp(context, 4), Ui.dp(context, 2), Ui.dp(context, 4));
        tvClear.setVisibility(View.GONE);
        metaRow.addView(tvClear);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = Ui.dp(context, 6);
        root.addView(metaRow, metaLp);

        final GradientPillButton btn = new GradientPillButton(context);
        btn.setPrimary(true);
        btn.setText("翻译成中文");
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 50));
        btnLp.topMargin = Ui.dp(context, 12);
        root.addView(btn, btnLp);

        // ---------- Result card ----------
        LinearLayout resultBox = Ui.column(context);
        resultBox.setBackground(Ui.round(tc.inputFill, Ui.dpF(context, 16), Math.max(1, Ui.dp(context, 1)), tc.glassStroke));
        resultBox.setPadding(Ui.dp(context, 14), Ui.dp(context, 12), Ui.dp(context, 14), Ui.dp(context, 13));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = Ui.dp(context, 14);
        root.addView(resultBox, boxLp);

        LinearLayout resultHead = Ui.row(context);
        resultHead.addView(Ui.text(context, "译文", 11.5f, tc.accent, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView tvCopy = Ui.text(context, "复制", 12.5f, tc.accent, true);
        tvCopy.setPadding(Ui.dp(context, 8), Ui.dp(context, 3), Ui.dp(context, 2), Ui.dp(context, 3));
        tvCopy.setVisibility(View.INVISIBLE);
        resultHead.addView(tvCopy);
        resultBox.addView(resultHead);

        final TextView tvResult = Ui.text(context, "译文会显示在这里", 15f, tc.textTertiary, false);
        tvResult.setLineSpacing(Ui.dpF(context, 4), 1.0f);
        tvResult.setTextIsSelectable(true);
        LinearLayout.LayoutParams resLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resLp.topMargin = Ui.dp(context, 8);
        resultBox.addView(tvResult, resLp);

        final TextView tvProvider = Ui.text(context, "", 10.5f, tc.textTertiary, false);
        LinearLayout.LayoutParams provLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        provLp.topMargin = Ui.dp(context, 8);
        resultBox.addView(tvProvider, provLp);

        final String[] currentResult = {""};
        final int[] token = {0};

        tvCopy.setOnClickListener(v -> {
            if (currentResult[0] == null || currentResult[0].isEmpty()) {
                return;
            }
            NetworkUtils.copyToClipboard(context, "译文", currentResult[0]);
            NetworkUtils.toast(context, "已复制译文");
        });

        final Runnable submit = () -> {
            String raw = input.getText() == null ? "" : input.getText().toString();
            final String source = raw.trim();
            if (source.isEmpty()) {
                NetworkUtils.toast(context, "请输入或粘贴英文内容");
                return;
            }
            if (!hasLatin(source)) {
                NetworkUtils.toast(context, "请输入英文内容");
                return;
            }
            final int myToken = ++token[0];
            btn.setEnabled(false);
            btn.setText("正在翻译…");
            tvCopy.setVisibility(View.INVISIBLE);
            tvProvider.setText("");
            tvResult.setTextColor(tc.textSecondary);
            tvResult.setText("正在翻译，请稍候…");
            currentResult[0] = "";

            TranslateEngine.get(context).translateAsync(Collections.singletonList(source), new TranslateEngine.Listener() {
                @Override
                public void onProgress(int done, int total) {
                }

                @Override
                public void onSuccess(List<String> translations, String provider) {
                    if (!dialog.isShowing() || token[0] != myToken) {
                        return;
                    }
                    String out = translations != null && !translations.isEmpty() && translations.get(0) != null
                            ? translations.get(0) : source;
                    if (out.isEmpty()) {
                        out = source;
                    }
                    currentResult[0] = out;
                    btn.setEnabled(true);
                    btn.setText("翻译成中文");
                    tvResult.setTextColor(tc.textPrimary);
                    tvResult.setText(out);
                    tvCopy.setVisibility(View.VISIBLE);
                    tvProvider.setText(provider == null || provider.isEmpty() ? "" : "由 " + provider + " 翻译提供");
                }

                @Override
                public void onError(TranslateException error) {
                    if (!dialog.isShowing() || token[0] != myToken) {
                        return;
                    }
                    btn.setEnabled(true);
                    btn.setText("翻译成中文");
                    tvResult.setTextColor(tc.danger);
                    tvResult.setText(error == null || TextUtils.isEmpty(error.getMessage())
                            ? "翻译失败，请检查网络后重试" : error.getMessage());
                    tvCopy.setVisibility(View.INVISIBLE);
                }
            });
        };

        btn.setOnClickListener(v -> submit.run());

        final Runnable updateMeta = () -> {
            int len = input.getText() == null ? 0 : input.getText().length();
            tvCount.setText(len + " / " + MAX_INPUT_CHARS);
            tvClear.setVisibility(len > 0 ? View.VISIBLE : View.GONE);
        };
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateMeta.run();
            }
        });
        tvClear.setOnClickListener(v -> {
            input.setText("");
            input.requestFocus();
        });

        if (initialText != null && !initialText.isEmpty()) {
            input.setText(initialText);
            input.setSelection(input.getText().length());
        }
        updateMeta.run();

        present(context, dialog, root, true);
        input.post(() -> {
            if (dialog.isShowing()) {
                input.requestFocus();
            }
        });
    }

    /** Opens a sheet that translates a long-pressed/selected English snippet into Chinese. */
    public static void showSelection(Context context, String englishText, int bottomInset) {
        if (context == null) {
            return;
        }
        final String source = englishText == null ? "" : englishText.trim();
        if (source.isEmpty()) {
            NetworkUtils.toast(context, "未获取到选中文字，请重新长按选择");
            return;
        }
        final ThemeColors tc = ThemeColors.get(context);
        final BottomSheetDialog dialog = new BottomSheetDialog(context);
        final LinearLayout root = sheetRoot(context, bottomInset);
        root.addView(buildHeader(context, dialog, "选中文字翻译", "英文 → 简体中文"));

        // Original text card
        LinearLayout originalBox = Ui.column(context);
        originalBox.setBackground(Ui.round(tc.inputFill, Ui.dpF(context, 16), Math.max(1, Ui.dp(context, 1)), tc.glassStroke));
        originalBox.setPadding(Ui.dp(context, 14), Ui.dp(context, 12), Ui.dp(context, 14), Ui.dp(context, 12));
        LinearLayout.LayoutParams origBoxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        origBoxLp.topMargin = Ui.dp(context, 12);
        root.addView(originalBox, origBoxLp);
        originalBox.addView(Ui.text(context, "原文", 11.5f, tc.textTertiary, true));
        TextView tvOriginal = Ui.text(context, source, 13.5f, tc.textSecondary, false);
        tvOriginal.setLineSpacing(Ui.dpF(context, 3.5f), 1.0f);
        tvOriginal.setMaxLines(8);
        tvOriginal.setEllipsize(TextUtils.TruncateAt.END);
        tvOriginal.setTextIsSelectable(true);
        LinearLayout.LayoutParams origLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        origLp.topMargin = Ui.dp(context, 7);
        originalBox.addView(tvOriginal, origLp);

        // Translation card
        LinearLayout resultBox = Ui.column(context);
        resultBox.setBackground(Ui.round(tc.inputFill, Ui.dpF(context, 16), Math.max(1, Ui.dp(context, 1)), tc.glassStroke));
        resultBox.setPadding(Ui.dp(context, 14), Ui.dp(context, 12), Ui.dp(context, 14), Ui.dp(context, 13));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = Ui.dp(context, 10);
        root.addView(resultBox, boxLp);

        LinearLayout resultHead = Ui.row(context);
        resultHead.addView(Ui.text(context, "译文", 11.5f, tc.accent, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView tvCopy = Ui.text(context, "复制", 12.5f, tc.accent, true);
        tvCopy.setPadding(Ui.dp(context, 8), Ui.dp(context, 3), Ui.dp(context, 2), Ui.dp(context, 3));
        tvCopy.setVisibility(View.INVISIBLE);
        resultHead.addView(tvCopy);
        resultBox.addView(resultHead);

        final TextView tvResult = Ui.text(context, "正在翻译，请稍候…", 17f, tc.textSecondary, false);
        tvResult.setLineSpacing(Ui.dpF(context, 4.5f), 1.0f);
        tvResult.setTextIsSelectable(true);
        LinearLayout.LayoutParams resLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resLp.topMargin = Ui.dp(context, 8);
        resultBox.addView(tvResult, resLp);

        final TextView tvProvider = Ui.text(context, "", 10.5f, tc.textTertiary, false);
        LinearLayout.LayoutParams provLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        provLp.topMargin = Ui.dp(context, 8);
        resultBox.addView(tvProvider, provLp);

        final GradientPillButton retry = new GradientPillButton(context);
        retry.setPrimary(false);
        retry.setText("重新翻译");
        retry.setVisibility(View.GONE);
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 46));
        retryLp.topMargin = Ui.dp(context, 12);
        root.addView(retry, retryLp);

        final String[] currentResult = {""};
        final int[] token = {0};

        tvCopy.setOnClickListener(v -> {
            if (currentResult[0] == null || currentResult[0].isEmpty()) {
                return;
            }
            NetworkUtils.copyToClipboard(context, "译文", currentResult[0]);
            NetworkUtils.toast(context, "已复制译文");
        });

        final Runnable runTranslation = () -> {
            final int myToken = ++token[0];
            retry.setVisibility(View.GONE);
            tvCopy.setVisibility(View.INVISIBLE);
            tvProvider.setText("");
            tvResult.setTextColor(tc.textSecondary);
            tvResult.setText("正在翻译，请稍候…");
            currentResult[0] = "";

            TranslateEngine.get(context).translateAsync(Collections.singletonList(source), new TranslateEngine.Listener() {
                @Override
                public void onProgress(int done, int total) {
                }

                @Override
                public void onSuccess(List<String> translations, String provider) {
                    if (!dialog.isShowing() || token[0] != myToken) {
                        return;
                    }
                    String out = translations != null && !translations.isEmpty() && translations.get(0) != null
                            ? translations.get(0) : source;
                    if (out.isEmpty()) {
                        out = source;
                    }
                    currentResult[0] = out;
                    tvResult.setTextColor(tc.textPrimary);
                    tvResult.setText(out);
                    tvCopy.setVisibility(View.VISIBLE);
                    tvProvider.setText(provider == null || provider.isEmpty() ? "" : "由 " + provider + " 翻译提供");
                }

                @Override
                public void onError(TranslateException error) {
                    if (!dialog.isShowing() || token[0] != myToken) {
                        return;
                    }
                    tvResult.setTextColor(tc.danger);
                    tvResult.setText(error == null || TextUtils.isEmpty(error.getMessage())
                            ? "翻译失败，请检查网络后重试" : error.getMessage());
                    tvProvider.setText("");
                    retry.setVisibility(View.VISIBLE);
                }
            });
        };
        retry.setOnClickListener(v -> runTranslation.run());

        present(context, dialog, root, false);
        runTranslation.run();
    }

    // ---------------------------------------------------------------------------------------------
    // Shared sheet building blocks
    // ---------------------------------------------------------------------------------------------

    private static LinearLayout sheetRoot(Context c, int bottomInset) {
        LinearLayout root = Ui.sheetRoot(c);
        root.setPadding(Ui.dp(c, 20), Ui.dp(c, 10), Ui.dp(c, 20), Ui.dp(c, 24) + bottomInset);
        return root;
    }

    private static LinearLayout buildHeader(Context c, BottomSheetDialog dialog, String title, String subtitle) {
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout row = Ui.row(c);
        LinearLayout col = Ui.column(c);
        col.addView(Ui.bold(c, title, 18f, tc.textPrimary));
        TextView sub = Ui.text(c, subtitle, 11.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(c, 4);
        col.addView(sub, subLp);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView close = Ui.iconButton(c, R.drawable.ic_close, 34, 18, tc.textSecondary,
                Ui.alpha(tc.textSecondary, 0.12f), "关闭");
        close.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(Ui.dp(c, 34), Ui.dp(c, 34));
        closeLp.leftMargin = Ui.dp(c, 4);
        row.addView(close, closeLp);
        return row;
    }

    private static void present(Context c, BottomSheetDialog dialog, View root, boolean showKeyboard) {
        ScrollView scroller = new ScrollView(c);
        scroller.setFillViewport(false);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setBackgroundColor(Color.TRANSPARENT);
        scroller.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(scroller);
        dialog.setOnShowListener(d -> {
            Ui.styleSheet(dialog, true);
            if (showKeyboard && dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
        Ui.styleSheet(dialog, true);
    }

    private static boolean hasLatin(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) {
                return true;
            }
        }
        return false;
    }
}