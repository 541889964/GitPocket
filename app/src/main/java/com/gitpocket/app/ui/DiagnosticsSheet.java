package com.gitpocket.app.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.gitpocket.app.R;
import com.gitpocket.app.core.AppPrefs;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.dns.DohProvider;
import com.gitpocket.app.dns.NetworkDiagnostics;
import com.gitpocket.app.ui.widgets.GradientPillButton;
import com.gitpocket.app.vpn.VpnState;
import com.google.android.material.bottomsheet.BottomSheetDialog;

/** Bottom sheet that runs the four connectivity checks and explains the result in plain language. */
public final class DiagnosticsSheet {
    public interface Host {
        void requestAcceleration(boolean enable, Runnable onEnabled);
    }

    private DiagnosticsSheet() {
    }

    public static void show(Activity activity, Host host) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final ThemeColors tc = ThemeColors.get(activity);
        final DohProvider provider = DohProvider.fromId(AppPrefs.getProviderId(activity));
        final BottomSheetDialog dialog = new BottomSheetDialog(activity);
        final LinearLayout root = Ui.sheetRoot(activity);
        int navBottom = 0;
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView());
        if (insets != null) {
            navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
        }
        root.setPadding(Ui.dp(activity, 20), Ui.dp(activity, 10), Ui.dp(activity, 20),
                Ui.dp(activity, 24) + navBottom);

        // Header
        LinearLayout header = Ui.row(activity);
        LinearLayout titleCol = Ui.column(activity);
        titleCol.addView(Ui.bold(activity, "网络体检", 20f, tc.textPrimary));
        TextView subtitle = Ui.text(activity, "检测 github.com · " + provider.displayName + " · 约 3–6 秒", 11.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(activity, 5);
        titleCol.addView(subtitle, subLp);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView close = Ui.iconButton(activity, R.drawable.ic_close, 36, 18, tc.textSecondary,
                Ui.alpha(tc.textSecondary, 0.12f), "关闭");
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close);
        root.addView(header);

        // Summary card
        final LinearLayout summary = Ui.row(activity);
        summary.setGravity(Gravity.TOP);
        summary.setOrientation(LinearLayout.HORIZONTAL);
        summary.setPadding(Ui.dp(activity, 14), Ui.dp(activity, 13), Ui.dp(activity, 14), Ui.dp(activity, 13));
        final ImageView summaryIcon = Ui.icon(activity, R.drawable.ic_globe, 20, tc.accent);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(Ui.dp(activity, 20), Ui.dp(activity, 20));
        siLp.topMargin = Ui.dp(activity, 1);
        summary.addView(summaryIcon, siLp);
        LinearLayout summaryCol = Ui.column(activity);
        LinearLayout headlineRow = Ui.row(activity);
        final TextView tvHeadline = Ui.text(activity, "正在检测网络…", 14.5f, tc.textPrimary, true);
        headlineRow.addView(tvHeadline);
        final ProgressBar spinner = new ProgressBar(activity);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(tc.accent));
        LinearLayout.LayoutParams spinnerLp = new LinearLayout.LayoutParams(Ui.dp(activity, 16), Ui.dp(activity, 16));
        spinnerLp.leftMargin = Ui.dp(activity, 8);
        headlineRow.addView(spinner, spinnerLp);
        summaryCol.addView(headlineRow);
        final TextView tvAdvice = Ui.text(activity, "正在并行检测系统 DNS、加密 DNS 与 GitHub 连接。", 11.5f, tc.textSecondary, false);
        tvAdvice.setLineSpacing(Ui.dpF(activity, 2.5f), 1.0f);
        LinearLayout.LayoutParams adviceLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        adviceLp.topMargin = Ui.dp(activity, 5);
        summaryCol.addView(tvAdvice, adviceLp);
        LinearLayout.LayoutParams summaryColLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        summaryColLp.leftMargin = Ui.dp(activity, 11);
        summary.addView(summaryCol, summaryColLp);
        summary.setBackground(Ui.round(tc.accentSoft, Ui.dpF(activity, 18), 0, 0));
        LinearLayout.LayoutParams summaryLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryLp.topMargin = Ui.dp(activity, 14);
        root.addView(summary, summaryLp);

        // Rows
        LinearLayout rows = Ui.column(activity);
        rows.setPadding(Ui.dp(activity, 2), 0, Ui.dp(activity, 2), 0);
        final CheckRow rowSystem = new CheckRow(activity, "系统 DNS");
        final CheckRow rowDoh = new CheckRow(activity, "加密 DNS · " + provider.displayName);
        final CheckRow rowHttps = new CheckRow(activity, "GitHub 网页 HTTPS");
        final CheckRow rowRaw = new CheckRow(activity, "Raw 文件服务");
        rows.addView(rowSystem.root);
        addRowDivider(rows, activity, tc);
        rows.addView(rowDoh.root);
        addRowDivider(rows, activity, tc);
        rows.addView(rowHttps.root);
        addRowDivider(rows, activity, tc);
        rows.addView(rowRaw.root);
        LinearLayout.LayoutParams rowsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowsLp.topMargin = Ui.dp(activity, 10);
        root.addView(rows, rowsLp);

        // Buttons
        LinearLayout buttons = Ui.row(activity);
        GradientPillButton retry = new GradientPillButton(activity);
        retry.setPrimary(false);
        retry.setText("重新检测");
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        buttons.addView(retry, retryLp);

        final GradientPillButton accel = new GradientPillButton(activity);
        accel.setPrimary(true);
        accel.setText("开启直连加速");
        LinearLayout.LayoutParams accelLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        accelLp.leftMargin = Ui.dp(activity, 10);
        buttons.addView(accel, accelLp);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = Ui.dp(activity, 16);
        root.addView(buttons, btnLp);

        dialog.setContentView(root);
        final Runnable[] startRef = new Runnable[1];
        final VpnState.Listener vpnListener = () -> {
            if (VpnState.isRunning() && accel.isEnabled()) {
                accel.setText("直连加速已开启");
                accel.setEnabled(false);
            }
        };

        startRef[0] = () -> {
            if (!dialog.isShowing()) {
                return;
            }
            rowSystem.setPending();
            rowDoh.setPending();
            rowHttps.setPending();
            rowRaw.setPending();
            tvHeadline.setText("正在检测网络…");
            tvHeadline.setTextColor(tc.textPrimary);
            tvAdvice.setText("正在并行检测系统 DNS、加密 DNS 与 GitHub 连接。");
            spinner.setVisibility(View.VISIBLE);
            summary.setBackground(Ui.round(tc.accentSoft, Ui.dpF(activity, 18), 0, 0));
            summaryIcon.setImageResource(R.drawable.ic_globe);
            summaryIcon.setImageTintList(ColorStateList.valueOf(tc.accent));
            accel.setEnabled(false);
            accel.setText("检测中…");
            NetworkDiagnostics.run(provider, report -> {
                if (!dialog.isShowing()) {
                    return;
                }
                spinner.setVisibility(View.GONE);
                rowSystem.setResult(report.systemDns.ok, report.systemDns.detail, activity);
                rowDoh.setResult(report.doh.ok, report.doh.detail, activity);
                rowHttps.setResult(report.httpsGithub.ok, report.httpsGithub.detail, activity);
                rowRaw.setResult(report.httpsRaw.ok, report.httpsRaw.detail, activity);
                boolean reachable = report.httpsGithub.ok && report.httpsRaw.ok;
                int tint = reachable ? tc.success : tc.warning;
                tvHeadline.setText(report.headline);
                tvHeadline.setTextColor(tc.textPrimary);
                tvAdvice.setText(report.advice);
                summary.setBackground(Ui.round(reachable ? tc.successSoft : tc.warningSoft, Ui.dpF(activity, 18), 0, 0));
                summaryIcon.setImageResource(reachable ? R.drawable.ic_shield : R.drawable.ic_warning);
                summaryIcon.setImageTintList(ColorStateList.valueOf(tint));
                if (VpnState.isRunning()) {
                    accel.setText("直连加速已开启");
                    accel.setEnabled(false);
                } else if (!report.doh.ok) {
                    accel.setText("加密 DNS 不可用");
                    accel.setEnabled(false);
                } else {
                    accel.setText("开启直连加速");
                    accel.setEnabled(true);
                }
            });
        };

        retry.setOnClickListener(v -> startRef[0].run());
        accel.setOnClickListener(v -> host.requestAcceleration(true, () -> {
            if (dialog.isShowing()) {
                startRef[0].run();
            }
        }));

        dialog.setOnShowListener(d -> Ui.styleSheet(dialog, true));
        dialog.setOnDismissListener(d -> VpnState.removeListener(vpnListener));
        dialog.show();
        Ui.styleSheet(dialog, true);
        VpnState.addListener(vpnListener);
        if (VpnState.isRunning()) {
            accel.setText("直连加速已开启");
            accel.setEnabled(false);
        }
        startRef[0].run();
    }

    private static void addRowDivider(LinearLayout parent, Context context, ThemeColors tc) {
        View divider = new View(context);
        divider.setBackgroundColor(tc.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(context, 1)));
        lp.leftMargin = Ui.dp(context, 42);
        parent.addView(divider, lp);
    }

    private static final class CheckRow {
        final LinearLayout root;
        final FrameLayout badge;
        final ImageView icon;
        final TextView value;

        CheckRow(Context context, String title) {
            ThemeColors tc = ThemeColors.get(context);
            root = Ui.row(context);
            root.setPadding(Ui.dp(context, 2), Ui.dp(context, 11), Ui.dp(context, 2), Ui.dp(context, 11));
            badge = new FrameLayout(context);
            badge.setBackground(Ui.round(tc.accentSoft, Ui.dpF(context, 10), 0, 0));
            icon = Ui.icon(context, R.drawable.ic_globe, 16, tc.textTertiary);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(context, 16), Ui.dp(context, 16));
            ilp.gravity = Gravity.CENTER;
            badge.addView(icon, ilp);
            root.addView(badge, new LinearLayout.LayoutParams(Ui.dp(context, 30), Ui.dp(context, 30)));

            LinearLayout col = Ui.column(context);
            col.addView(Ui.text(context, title, 13.5f, tc.textPrimary, true));
            value = Ui.text(context, "检测中…", 11.5f, tc.textSecondary, false);
            value.setLineSpacing(Ui.dpF(context, 2), 1.0f);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.topMargin = Ui.dp(context, 3);
            col.addView(value, vlp);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.leftMargin = Ui.dp(context, 10);
            root.addView(col, colLp);
        }

        void setPending() {
            ThemeColors tc = ThemeColors.get(root.getContext());
            value.setText("检测中…");
            value.setTextColor(tc.textSecondary);
            icon.setImageResource(R.drawable.ic_globe);
            icon.setImageTintList(ColorStateList.valueOf(tc.textTertiary));
            badge.setBackground(Ui.round(tc.accentSoft, Ui.dpF(root.getContext(), 10), 0, 0));
        }

        void setResult(boolean ok, String detail, Context context) {
            ThemeColors tc = ThemeColors.get(context);
            icon.setImageResource(ok ? R.drawable.ic_check : R.drawable.ic_close);
            icon.setImageTintList(ColorStateList.valueOf(ok ? tc.success : tc.danger));
            badge.setBackground(Ui.round(ok ? tc.successSoft : tc.dangerSoft, Ui.dpF(context, 10), 0, 0));
            value.setText(detail);
            value.setTextColor(tc.textSecondary);
        }
    }
}