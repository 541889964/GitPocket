package com.gitpocket.app.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.gitpocket.app.R;
import com.gitpocket.app.core.AppPrefs;
import com.gitpocket.app.core.CrashLog;
import com.gitpocket.app.core.GitHubLinks;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.dns.DohProvider;
import com.gitpocket.app.ui.widgets.BrandMarkView;
import com.gitpocket.app.ui.widgets.GlassCardView;
import com.gitpocket.app.ui.widgets.SegmentedView;
import com.gitpocket.app.ui.widgets.ToggleView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Arrays;

/** Settings grouped into a few calm glass cards: appearance, acceleration, downloads, data, about. */
public class SettingsView extends ScrollView {
    public static final String VERSION_NAME = "1.0.4";

    public interface Host {
        void applyTheme(int mode);

        void onProviderChanged(String providerId);

        void onDesktopModeChanged(boolean enabled);

        void onGatewayChanged(boolean enabled, String url);

        void openDiagnostics();

        void clearWebData();

        void clearRecords();

        void openUrl(String url);

        void openTextTranslator();
    }

    private final Host host;
    private final LinearLayout content;
    private final SegmentedView themeSeg;
    private final ToggleView toggleDesktop;
    private final ToggleView toggleAutoTranslate;
    private final ToggleView toggleGateway;
    private final TextView tvProviderValue;
    private final TextView tvGatewayValue;
    private final LinearLayout rowGateway;

    public SettingsView(Context context, Host host) {
        super(context);
        this.host = host;
        setFillViewport(true);
        setClipToPadding(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        ThemeColors tc = ThemeColors.get(context);

        content = Ui.column(context);
        content.setClipChildren(false);
        addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = Ui.bold(context, "设置", 28f, tc.textPrimary);
        content.addView(title);
        TextView subtitle = Ui.text(context, "简洁、透明、可控", 12f, tc.textSecondary, false);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleLp.topMargin = Ui.dp(context, 5);
        content.addView(subtitle, subtitleLp);

        // ---------- Appearance ----------
        GlassCardView appearance = addCard(20);
        appearance.setPadding(Ui.dp(context, 16), Ui.dp(context, 15), Ui.dp(context, 16), Ui.dp(context, 16));
        TextView themeTitle = Ui.text(context, "主题", 14.5f, tc.textPrimary, true);
        appearance.addView(themeTitle);
        TextView themeDesc = Ui.text(context, "选择浅色、深色，或跟随系统外观", 11.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tdLp.topMargin = Ui.dp(context, 4);
        appearance.addView(themeDesc, tdLp);
        themeSeg = new SegmentedView(context);
        themeSeg.setItems(Arrays.asList("跟随系统", "浅色", "深色"));
        themeSeg.setSelected(AppPrefs.getThemeMode(context), false);
        themeSeg.setOnSelectionChanged(index -> host.applyTheme(index));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 42));
        segLp.topMargin = Ui.dp(context, 12);
        appearance.addView(themeSeg, segLp);

        // ---------- Browsing ----------
        GlassCardView browsing = addCard(12);
        toggleDesktop = new ToggleView(context);
        toggleDesktop.setOnCheckedChanged(checked -> {
            AppPrefs.setDesktopMode(getContext(), checked);
            host.onDesktopModeChanged(checked);
        });
        addSettingRow(browsing, R.drawable.ic_desktop, "桌面版网站",
                "按电脑版排版加载网页，适合查看代码文件与 Release", toggleDesktop, null, false);
        addDivider(browsing);

        // ---------- Translation ----------
        GlassCardView translation = addCard(12);
        toggleAutoTranslate = new ToggleView(context);
        toggleAutoTranslate.setOnCheckedChanged(checked -> AppPrefs.setAutoTranslateEnabled(getContext(), checked));
        addSettingRow(translation, R.drawable.ic_translate, "自动翻译英文页面",
                "打开英文 GitHub 页面后自动译成中文；地址栏「译」可随时还原", toggleAutoTranslate, null, false);
        addDivider(translation);
        LinearLayout textTransRow = addSettingRow(translation, R.drawable.ic_file, "文本翻译",
                "输入或粘贴英文，快速翻译成中文", buildChevronOnly(), null, true);
        textTransRow.setOnClickListener(v -> host.openTextTranslator());
        addInfoBox(translation, R.drawable.ic_translate,
                "地址栏「译」可整页翻译，长按选中文字时可点「翻译」。译文优先由 Microsoft 翻译提供，失败时自动切换备用服务；只有待翻译的文本会发送到翻译服务，不上传账号、Cookie 或浏览记录。");

        // ---------- Direct acceleration ----------
        GlassCardView direct = addCard(12);
        tvProviderValue = Ui.text(context, "", 12.5f, tc.textSecondary, true);
        LinearLayout providerRow = addSettingRow(direct, R.drawable.ic_shield, "DNS 解析服务",
                "双线并发自动选最快线路，HTTPS 加密解析", buildValueWithChevron(tvProviderValue), null, true);
        providerRow.setOnClickListener(v -> showProviderDialog());
        addDivider(direct);
        LinearLayout diagRow = addSettingRow(direct, R.drawable.ic_trending, "网络体检",
                "检测系统与加密 DNS、GitHub 连通性", buildChevronOnly(), null, true);
        diagRow.setOnClickListener(v -> host.openDiagnostics());
        addDivider(direct);
        LinearLayout logRow = addSettingRow(direct, R.drawable.ic_file, "诊断日志",
                CrashLog.hasCrash(getContext())
                        ? "检测到上次异常退出记录，点此查看并复制反馈"
                        : "查看 VPN 与崩溃诊断记录，用于排查闪退",
                buildChevronOnly(), null, true);
        logRow.setOnClickListener(v -> showDiagnosticsLog());
        addInfoBox(direct, R.drawable.ic_shield,
                "直连加速只接管全机 DNS 解析，不代理网页与下载流量。解析采用阿里 DNS + DNSPod 双线并发竞速，自动选用最快结果，并内置本地缓存、热点域名预取与失败自动切换，让网页首次打开也更快。开启后状态栏会出现 VPN 标识，这是 Android 的系统要求。若系统开启了「私人 DNS」，请设为关闭或自动，否则可能绕过加速。");

        // ---------- Downloads ----------
        GlassCardView downloads = addCard(12);
        toggleGateway = new ToggleView(context);
        toggleGateway.setOnCheckedChanged(checked -> {
            AppPrefs.setGatewayEnabled(getContext(), checked);
            refreshValues();
            host.onGatewayChanged(checked, AppPrefs.getGatewayUrl(getContext()));
        });
        addSettingRow(downloads, R.drawable.ic_download, "下载加速",
                "Release、Raw、Archive 文件经加速网关下载；网页与登录保持直连", toggleGateway, null, false);
        addDivider(downloads);
        tvGatewayValue = Ui.text(context, "", 12.5f, tc.textSecondary, true);
        rowGateway = addSettingRow(downloads, R.drawable.ic_bolt, "加速网关",
                "公共网关可能不稳定，可替换为自建服务", buildValueWithChevron(tvGatewayValue), null, true);
        rowGateway.setOnClickListener(v -> showGatewayDialog());

        // ---------- Privacy & data ----------
        GlassCardView data = addCard(12);
        LinearLayout clearWeb = addSettingRow(data, R.drawable.ic_refresh, "清除网页数据",
                "清除内置浏览器 Cookie、缓存与网页存储（不影响仓库 Token 登录）", buildChevronOnly(), null, true);
        clearWeb.setOnClickListener(v -> confirm("清除网页数据？",
                "将清除内置浏览器的 Cookie、缓存和网页本地存储，网页端已登录的 GitHub 账号会退出；「仓库」页的 Token 登录不受影响。", "清除", () -> host.clearWebData()));
        addDivider(data);
        LinearLayout clearRecords = addSettingRow(data, R.drawable.ic_delete, "清除收藏与历史",
                "移除本机保存的全部浏览记录", buildChevronOnly(), null, true);
        clearRecords.setOnClickListener(v -> confirm("清除收藏与历史？",
                "收藏和浏览记录将被全部移除，此操作不可撤销。", "清除", () -> host.clearRecords()));

        // ---------- About ----------
        GlassCardView about = addCard(12);
        about.setPadding(Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 14));
        LinearLayout brandRow = Ui.row(context);
        BrandMarkView mark = new BrandMarkView(context);
        brandRow.addView(mark, new LinearLayout.LayoutParams(Ui.dp(context, 42), Ui.dp(context, 42)));
        LinearLayout brandCol = Ui.column(context);
        brandCol.addView(Ui.bold(context, "GitPocket", 17f, tc.textPrimary));
        TextView ver = Ui.text(context, "版本 " + VERSION_NAME + " · 轻量 GitHub 直连浏览器", 11.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        verLp.topMargin = Ui.dp(context, 4);
        brandCol.addView(ver, verLp);
        LinearLayout.LayoutParams brandColLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        brandColLp.leftMargin = Ui.dp(context, 11);
        brandRow.addView(brandCol, brandColLp);
        TextView badge = Ui.text(context, "纯净版", 10.5f, tc.accent, true);
        badge.setPadding(Ui.dp(context, 9), Ui.dp(context, 5), Ui.dp(context, 9), Ui.dp(context, 5));
        badge.setBackground(Ui.round(tc.accentSoft, Ui.dpF(context, 12), 0, 0));
        brandRow.addView(badge);
        about.addView(brandRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View divider = new View(context);
        divider.setBackgroundColor(tc.divider);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(context, 1)));
        divLp.topMargin = Ui.dp(context, 14);
        divLp.bottomMargin = Ui.dp(context, 12);
        about.addView(divider, divLp);

        TextView privacy = Ui.text(context,
                "无广告、无统计、不上传任何浏览数据。收藏、历史、设置与登录状态仅保存在本机。",
                12f, tc.textSecondary, false);
        privacy.setLineSpacing(Ui.dpF(context, 3), 1.0f);
        about.addView(privacy);

        LinearLayout sourceRow = Ui.row(context);
        sourceRow.setClickable(true);
        sourceRow.setFocusable(true);
        sourceRow.setBackground(Ui.rippleRound(tc.inputFill, Ui.dpF(context, 14), 1, tc.glassStrokeSoft, Ui.alpha(tc.accent, 0.10f)));
        sourceRow.setPadding(Ui.dp(context, 12), Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10));
        LinearLayout sourceCol = Ui.column(context);
        sourceCol.addView(Ui.text(context, "查看源代码", 13.5f, tc.textPrimary, true));
        TextView sourceUrl = Ui.text(context, "github.com/541889964/GitPocket", 11f, tc.textTertiary, false);
        LinearLayout.LayoutParams suLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        suLp.topMargin = Ui.dp(context, 3);
        sourceCol.addView(sourceUrl, suLp);
        sourceRow.addView(sourceCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sourceRow.addView(Ui.icon(context, R.drawable.ic_chevron_right, 18, tc.textTertiary));
        sourceRow.setOnClickListener(v -> host.openUrl(GitHubLinks.SOURCE_REPO));
        LinearLayout.LayoutParams sourceLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sourceLp.topMargin = Ui.dp(context, 12);
        about.addView(sourceRow, sourceLp);

        TextView disclaimer = Ui.text(context,
                "本应用与 GitHub, Inc. 无关联；GitHub 是其各自权利人的商标。",
                10.5f, tc.textTertiary, false);
        disclaimer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams disLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        disLp.topMargin = Ui.dp(context, 12);
        about.addView(disclaimer, disLp);

        refreshValues();
    }

    private GlassCardView addCard(int topMarginDp) {
        Context c = getContext();
        GlassCardView card = new GlassCardView(c);
        card.setCornerRadiusDp(24);
        card.setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, topMarginDp);
        content.addView(card, lp);
        return card;
    }

    private LinearLayout addSettingRow(GlassCardView card, int iconRes, String title, String desc,
                                       View rightView, View.OnClickListener click, boolean hasChevron) {
        Context c = getContext();
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout row = Ui.row(c);
        row.setPadding(Ui.dp(c, 10), Ui.dp(c, 11), Ui.dp(c, 10), Ui.dp(c, 11));
        row.setMinimumHeight(Ui.dp(c, 62));

        FrameLayout badge = new FrameLayout(c);
        badge.setBackground(Ui.round(tc.accentSoft, Ui.dpF(c, 11), 0, 0));
        ImageView icon = Ui.icon(c, iconRes, 19, tc.accent);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(Ui.dp(c, 19), Ui.dp(c, 19));
        iconLp.gravity = Gravity.CENTER;
        badge.addView(icon, iconLp);
        row.addView(badge, new LinearLayout.LayoutParams(Ui.dp(c, 36), Ui.dp(c, 36)));

        LinearLayout col = Ui.column(c);
        col.addView(Ui.text(c, title, 14.5f, tc.textPrimary, true));
        if (desc != null && !desc.isEmpty()) {
            TextView d = Ui.text(c, desc, 11.5f, tc.textSecondary, false);
            d.setLineSpacing(Ui.dpF(c, 2), 1.0f);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = Ui.dp(c, 3);
            col.addView(d, dLp);
        }
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Ui.dp(c, 11);
        colLp.rightMargin = Ui.dp(c, 8);
        row.addView(col, colLp);

        if (rightView != null) {
            row.addView(rightView);
        }
        if (click != null) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setForeground(Ui.rippleMask(Ui.dpF(c, 18), Ui.alpha(tc.accent, 0.08f)));
        }
        card.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private LinearLayout buildValueWithChevron(TextView valueView) {
        Context c = getContext();
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout box = Ui.row(c);
        box.addView(valueView);
        ImageView chevron = Ui.icon(c, R.drawable.ic_chevron_right, 18, tc.textTertiary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18));
        lp.leftMargin = Ui.dp(c, 2);
        box.addView(chevron, lp);
        return box;
    }

    private ImageView buildChevronOnly() {
        return Ui.icon(getContext(), R.drawable.ic_chevron_right, 18, ThemeColors.get(getContext()).textTertiary);
    }

    private void addDivider(GlassCardView card) {
        Context c = getContext();
        View divider = new View(c);
        divider.setBackgroundColor(ThemeColors.get(c).divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(c, 1)));
        lp.leftMargin = Ui.dp(c, 57);
        lp.rightMargin = Ui.dp(c, 12);
        card.addView(divider, lp);
    }

    private void addInfoBox(GlassCardView card, int iconRes, String text) {
        Context c = getContext();
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout box = Ui.row(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.TOP);
        box.setBackground(Ui.round(tc.accentSoft, Ui.dpF(c, 16), 0, 0));
        box.setPadding(Ui.dp(c, 12), Ui.dp(c, 11), Ui.dp(c, 12), Ui.dp(c, 11));
        ImageView icon = Ui.icon(c, iconRes, 16, tc.accent);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16));
        iconLp.topMargin = Ui.dp(c, 1);
        box.addView(icon, iconLp);
        TextView tv = Ui.text(c, text, 11.5f, tc.textSecondary, false);
        tv.setLineSpacing(Ui.dpF(c, 2.5f), 1.0f);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvLp.leftMargin = Ui.dp(c, 9);
        box.addView(tv, tvLp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(c, 8), Ui.dp(c, 2), Ui.dp(c, 8), Ui.dp(c, 8));
        card.addView(box, lp);
    }

    public void setInsets(int top, int bottom) {
        int padH = Ui.dp(getContext(), 20);
        content.setPadding(padH, top + Ui.dp(getContext(), 18), padH, bottom + Ui.dp(getContext(), 118));
    }

    public void onShown() {
        refreshValues();
    }

    public void refreshValues() {
        Context c = getContext();
        if (c == null) {
            return;
        }
        int mode = AppPrefs.getThemeMode(c);
        themeSeg.setSelected(mode, false);
        toggleDesktop.setChecked(AppPrefs.isDesktopMode(c), false);
        toggleAutoTranslate.setChecked(AppPrefs.isAutoTranslateEnabled(c), false);
        boolean enabled = AppPrefs.isGatewayEnabled(c);
        toggleGateway.setChecked(enabled, false);
        tvProviderValue.setText(DohProvider.fromId(AppPrefs.getProviderId(c)).displayName);
        tvGatewayValue.setText(GitHubLinks.displayUrl(AppPrefs.getGatewayUrl(c)));
        rowGateway.setAlpha(enabled ? 1f : 0.52f);
    }

    private void showDiagnosticsLog() {
        Context c = getContext();
        if (c == null) {
            return;
        }
        String log = CrashLog.readAll(c);
        if (log == null || log.trim().isEmpty()) {
            new MaterialAlertDialogBuilder(c)
                    .setTitle("诊断日志")
                    .setMessage("暂无诊断日志。\n\n当出现闪退或加速失败时，这里会记录设备信息、异常堆栈和 VPN 启动步骤，方便排查问题。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        if (log.length() > 24000) {
            log = log.substring(log.length() - 24000);
        }
        final String display = log;
        AlertDialog dialog = new MaterialAlertDialogBuilder(c)
                .setTitle("诊断日志")
                .setMessage(display)
                .setNegativeButton("关闭", null)
                .setNeutralButton("清空", (d, w) -> {
                    CrashLog.clear(c);
                    NetworkUtils.toast(c, "已清空诊断日志");
                })
                .setPositiveButton("复制", (d, w) -> NetworkUtils.copyToClipboard(c, "GitPocket 诊断日志", display))
                .create();
        dialog.show();
        int messageId = c.getResources().getIdentifier("message", "id", "android");
        TextView msg = messageId == 0 ? null : dialog.findViewById(messageId);
        if (msg != null) {
            msg.setTypeface(Typeface.MONOSPACE);
            msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            msg.setTextIsSelectable(true);
        }
    }

    private void showProviderDialog() {
        Context c = getContext();
        String[] names = DohProvider.displayNames();
        int checked = DohProvider.indexOf(AppPrefs.getProviderId(c));
        AlertDialog dialog = new MaterialAlertDialogBuilder(c)
                .setTitle("DNS 解析服务")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    DohProvider provider = DohProvider.values()[which];
                    AppPrefs.setProviderId(c, provider.id);
                    refreshValues();
                    host.onProviderChanged(provider.id);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
        if (dialog.getButton(AlertDialog.BUTTON_NEGATIVE) != null) {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(ThemeColors.get(c).textSecondary);
        }
    }

    private void showGatewayDialog() {
        Context c = getContext();
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout box = Ui.column(c);
        box.setPadding(Ui.dp(c, 20), Ui.dp(c, 6), Ui.dp(c, 20), 0);

        EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(AppPrefs.getGatewayUrl(c));
        input.setHint("https://example.com/");
        input.setHintTextColor(tc.textTertiary);
        input.setTextColor(tc.textPrimary);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        input.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        input.setBackground(Ui.round(tc.inputFill, Ui.dpF(c, 14), Ui.dp(c, 1), tc.glassStroke));
        input.setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12));
        box.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView help = Ui.text(c,
                "格式：https://网关地址/ ，下载时自动拼接原始 GitHub 文件链接。公共网关可能不稳定，也可替换为自建服务。",
                11.5f, tc.textSecondary, false);
        help.setLineSpacing(Ui.dpF(c, 2), 1.0f);
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        helpLp.topMargin = Ui.dp(c, 9);
        box.addView(help, helpLp);

        AlertDialog dialog = new MaterialAlertDialogBuilder(c)
                .setTitle("加速网关")
                .setView(box)
                .setNegativeButton("取消", null)
                .setNeutralButton("恢复默认", (d, w) -> {
                    String def = AppPrefs.DEFAULT_GATEWAY;
                    AppPrefs.setGatewayUrl(c, def);
                    refreshValues();
                    host.onGatewayChanged(AppPrefs.isGatewayEnabled(c), def);
                })
                .setPositiveButton("保存", null)
                .create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String normalized = GitHubLinks.normalizeGateway(input.getText().toString());
                Uri uri = Uri.parse(normalized);
                String hostName = uri.getHost();
                boolean valid = "https".equalsIgnoreCase(uri.getScheme()) && hostName != null && !hostName.isEmpty()
                        && (hostName.contains(".") || hostName.equals("localhost"));
                if (!valid) {
                    NetworkUtils.toast(c, "请输入合法的 https:// 网关地址");
                    return;
                }
                AppPrefs.setGatewayUrl(c, normalized);
                refreshValues();
                host.onGatewayChanged(AppPrefs.isGatewayEnabled(c), normalized);
                dialog.dismiss();
            });
        });
        dialog.show();
        if (dialog.getButton(AlertDialog.BUTTON_NEGATIVE) != null) {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(tc.textSecondary);
        }
    }

    private void confirm(String title, String message, String positive, Runnable action) {
        Context c = getContext();
        AlertDialog dialog = new MaterialAlertDialogBuilder(c)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton(positive, (d, w) -> action.run())
                .show();
        if (dialog.getButton(AlertDialog.BUTTON_POSITIVE) != null) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ThemeColors.get(c).danger);
        }
    }
}