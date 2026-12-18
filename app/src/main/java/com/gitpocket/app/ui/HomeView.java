package com.gitpocket.app.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.gitpocket.app.R;
import com.gitpocket.app.core.AppPrefs;
import com.gitpocket.app.core.GitHubLinks;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.core.RecordItem;
import com.gitpocket.app.core.RecordStore;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.dns.DohProvider;
import com.gitpocket.app.ui.widgets.BrandMarkView;
import com.gitpocket.app.ui.widgets.ConnectionOrbView;
import com.gitpocket.app.ui.widgets.GlassCardView;
import com.gitpocket.app.ui.widgets.GradientPillButton;
import com.gitpocket.app.ui.widgets.QuickTileView;
import com.gitpocket.app.vpn.VpnState;

import java.util.List;

/** Launchpad: brand header, one-tap DNS acceleration console, search, quick tiles, recent pages. */
public class HomeView extends ScrollView implements VpnState.Listener {
    public interface Host {
        void openUrl(String url);

        void openRecords(int tab);

        void openDiagnostics();

        void requestAcceleration(boolean enable, Runnable onEnabled);

        void openTextTranslator();
    }

    private final Host host;
    private final LinearLayout content;
    private final ConnectionOrbView orb;
    private final TextView tvTitle;
    private final TextView tvSub;
    private final GradientPillButton btnConnect;
    private final TextView tvHeaderPill;
    private final TextView tvChipProvider;
    private final TextView tvChipStats;
    private final LinearLayout recentContainer;
    private View recentHeader;
    private TextView footer;
    private final EditText searchInput;

    public HomeView(Context context, Host host) {
        super(context);
        this.host = host;
        setFillViewport(true);
        setClipToPadding(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);

        ThemeColors tc = ThemeColors.get(context);
        content = Ui.column(context);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---------- Header ----------
        LinearLayout header = Ui.row(context);
        BrandMarkView mark = new BrandMarkView(context);
        header.addView(mark, new LinearLayout.LayoutParams(Ui.dp(context, 44), Ui.dp(context, 44)));

        LinearLayout brandCol = Ui.column(context);
        TextView brand = Ui.bold(context, "GitPocket", 22f, tc.textPrimary);
        brand.setLetterSpacing(-0.01f);
        brandCol.addView(brand);
        TextView tagline = Ui.text(context, "轻量 · 直连 GitHub", 11.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagLp.topMargin = Ui.dp(context, 4);
        brandCol.addView(tagline, tagLp);
        LinearLayout.LayoutParams brandColLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        brandColLp.leftMargin = Ui.dp(context, 12);
        header.addView(brandCol, brandColLp);

        tvHeaderPill = Ui.text(context, "普通网络", 11.5f, tc.textSecondary, true);
        tvHeaderPill.setGravity(Gravity.CENTER);
        tvHeaderPill.setPadding(Ui.dp(context, 12), Ui.dp(context, 7), Ui.dp(context, 12), Ui.dp(context, 7));
        tvHeaderPill.setClickable(true);
        tvHeaderPill.setFocusable(true);
        tvHeaderPill.setOnClickListener(v -> host.requestAcceleration(!VpnState.isRunning(), null));
        header.addView(tvHeaderPill, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---------- Acceleration console ----------
        GlassCardView hero = new GlassCardView(context);
        hero.setCornerRadiusDp(28);
        hero.setStrong(true);
        int heroPad = Ui.dp(context, 18);
        hero.setPadding(heroPad, heroPad, heroPad, heroPad);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.topMargin = Ui.dp(context, 20);
        content.addView(hero, heroLp);

        LinearLayout heroTop = Ui.row(context);
        orb = new ConnectionOrbView(context);
        heroTop.addView(orb, new LinearLayout.LayoutParams(Ui.dp(context, 70), Ui.dp(context, 70)));

        LinearLayout heroText = Ui.column(context);
        TextView eyebrow = Ui.text(context, "直连加速", 10.5f, tc.accent, true);
        eyebrow.setLetterSpacing(0.14f);
        heroText.addView(eyebrow);
        tvTitle = Ui.bold(context, "一键直连 GitHub", 19f, tc.textPrimary);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Ui.dp(context, 4);
        heroText.addView(tvTitle, titleLp);
        tvSub = Ui.text(context, "", 11.5f, tc.textSecondary, false);
        tvSub.setLineSpacing(Ui.dpF(context, 2), 1.0f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(context, 5);
        heroText.addView(tvSub, subLp);
        LinearLayout.LayoutParams heroTextLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        heroTextLp.leftMargin = Ui.dp(context, 12);
        heroTop.addView(heroText, heroTextLp);
        hero.addView(heroTop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout chips = Ui.row(context);
        tvChipProvider = Ui.text(context, "", 11f, tc.textSecondary, true);
        tvChipStats = Ui.text(context, "", 11f, tc.textSecondary, true);
        chips.addView(tvChipProvider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chipStatsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipStatsLp.leftMargin = Ui.dp(context, 8);
        chips.addView(tvChipStats, chipStatsLp);
        LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin = Ui.dp(context, 14);
        hero.addView(chips, chipsLp);

        btnConnect = new GradientPillButton(context);
        btnConnect.setText("一键开启直连加速");
        btnConnect.setOnClickListener(v -> {
            if (VpnState.isRunning()) {
                host.requestAcceleration(false, null);
            } else {
                host.requestAcceleration(true, null);
            }
        });
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = Ui.dp(context, 16);
        hero.addView(btnConnect, btnLp);

        // ---------- Search ----------
        LinearLayout searchBox = Ui.row(context);
        searchBox.setPadding(Ui.dp(context, 16), 0, Ui.dp(context, 7), 0);
        GradientDrawable searchBg = Ui.round(tc.dark ? 0xCC19243A : 0xE6FFFFFF, Ui.dpF(context, 28),
                Ui.dp(context, 1), tc.glassStroke);
        searchBox.setBackground(searchBg);
        searchBox.setElevation(Ui.dp(context, 4));
        LinearLayout.LayoutParams searchBoxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 56));
        searchBoxLp.topMargin = Ui.dp(context, 16);
        content.addView(searchBox, searchBoxLp);

        ImageView searchIcon = Ui.icon(context, R.drawable.ic_search, 20, tc.textSecondary);
        searchBox.addView(searchIcon);

        searchInput = new EditText(context);
        searchInput.setBackground(null);
        searchInput.setHint("搜索 GitHub 仓库、用户、Issue");
        searchInput.setHintTextColor(tc.textTertiary);
        searchInput.setTextColor(tc.textPrimary);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        searchInput.setSingleLine(true);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchInput.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        searchInput.setPadding(Ui.dp(context, 10), 0, Ui.dp(context, 6), 0);
        searchInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        searchInput.setContentDescription("搜索 GitHub");
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                submitSearch();
                return true;
            }
            return false;
        });
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        ImageView goButton = new ImageView(context);
        goButton.setImageResource(R.drawable.ic_arrow_forward);
        goButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        goButton.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        goButton.setPadding(Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10), Ui.dp(context, 10));
        GradientDrawable goFill = Ui.roundGradient(tc.btnStart, tc.btnEnd, Ui.dpF(context, 21));
        goButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), goFill,
                Ui.round(0xFFFFFFFF, Ui.dpF(context, 21), 0, 0)));
        goButton.setContentDescription("立即搜索");
        goButton.setClickable(true);
        goButton.setFocusable(true);
        Ui.pressScale(goButton);
        goButton.setOnClickListener(v -> submitSearch());
        searchBox.addView(goButton, new LinearLayout.LayoutParams(Ui.dp(context, 42), Ui.dp(context, 42)));

        // ---------- English → Chinese translation entry ----------
        LinearLayout translateEntry = Ui.row(context);
        translateEntry.setPadding(Ui.dp(context, 12), Ui.dp(context, 9), Ui.dp(context, 10), Ui.dp(context, 9));
        translateEntry.setBackground(Ui.rippleRound(tc.glassFill, Ui.dpF(context, 20),
                Math.max(1, Ui.dp(context, 1)), tc.glassStroke, Ui.alpha(tc.accent, 0.10f)));
        translateEntry.setClickable(true);
        translateEntry.setFocusable(true);
        FrameLayout translateBadge = new FrameLayout(context);
        translateBadge.setBackground(Ui.round(tc.accentSoft, Ui.dpF(context, 15), 0, 0));
        ImageView translateIcon = Ui.icon(context, R.drawable.ic_translate, 17, tc.accent);
        FrameLayout.LayoutParams tiLp = new FrameLayout.LayoutParams(Ui.dp(context, 17), Ui.dp(context, 17));
        tiLp.gravity = Gravity.CENTER;
        translateBadge.addView(translateIcon, tiLp);
        translateEntry.addView(translateBadge, new LinearLayout.LayoutParams(Ui.dp(context, 32), Ui.dp(context, 32)));
        LinearLayout translateCol = Ui.column(context);
        translateCol.addView(Ui.text(context, "英译中", 13.5f, tc.textPrimary, true));
        TextView translateDesc = Ui.text(context, "输入或粘贴英文，一键翻译成中文", 10.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tdLp.topMargin = Ui.dp(context, 3);
        translateCol.addView(translateDesc, tdLp);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tcLp.leftMargin = Ui.dp(context, 10);
        translateEntry.addView(translateCol, tcLp);
        translateEntry.addView(Ui.icon(context, R.drawable.ic_chevron_right, 18, tc.textTertiary));
        translateEntry.setOnClickListener(v -> host.openTextTranslator());
        LinearLayout.LayoutParams transLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        transLp.topMargin = Ui.dp(context, 10);
        content.addView(translateEntry, transLp);

        // ---------- Quick tiles ----------
        addSectionHeader("快捷入口", null);
        LinearLayout tileRow1 = Ui.row(context);
        tileRow1.setClipChildren(false);
        addTiles(tileRow1, context, new Object[][]{
                {R.drawable.ic_trending, "趋势", "TRENDING", 0xFF2563EB, GitHubLinks.TRENDING},
                {R.drawable.ic_explore, "探索", "EXPLORE", 0xFF0891B2, GitHubLinks.EXPLORE},
                {R.drawable.ic_star, "Star", "MY STARS", 0xFF7C3AED, GitHubLinks.STARS}
        });
        LinearLayout.LayoutParams row1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row1Lp.topMargin = Ui.dp(context, 10);
        content.addView(tileRow1, row1Lp);

        LinearLayout tileRow2 = Ui.row(context);
        tileRow2.setClipChildren(false);
        addTiles(tileRow2, context, new Object[][]{
                {R.drawable.ic_issue, "Issue", "ISSUES", 0xFF059669, GitHubLinks.ISSUES},
                {R.drawable.ic_pr, "PR", "PULL REQUESTS", 0xFFEA580C, GitHubLinks.PULLS},
                {R.drawable.ic_notifications, "通知", "INBOX", 0xFFDB2777, GitHubLinks.NOTIFICATIONS}
        });
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = Ui.dp(context, 10);
        content.addView(tileRow2, row2Lp);

        // ---------- Recent ----------
        recentHeader = addSectionHeader("最近访问", "全部");
        recentContainer = Ui.column(context);
        recentContainer.setClipChildren(false);
        LinearLayout.LayoutParams recentLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        recentLp.topMargin = Ui.dp(context, 10);
        content.addView(recentContainer, recentLp);

        footer = Ui.text(context, "所有数据仅保存在本机 · 无广告 · 无统计", 10.5f, tc.textTertiary, false);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = Ui.dp(context, 20);
        content.addView(footer, footerLp);

        refreshState();
        refreshRecent();
    }

    private void addTiles(LinearLayout row, Context context, Object[][] specs) {
        ThemeColors tc = ThemeColors.get(context);
        for (int i = 0; i < specs.length; i++) {
            if (i > 0) {
                row.addView(new Space(context), new LinearLayout.LayoutParams(Ui.dp(context, 10), 1));
            }
            int iconRes = (Integer) specs[i][0];
            String title = (String) specs[i][1];
            String caption = (String) specs[i][2];
            int color = (Integer) specs[i][3];
            String url = (String) specs[i][4];
            if (tc.dark) {
                color = Ui.blend(color, 0xFFFFFFFF, 0.22f);
            }
            QuickTileView tile = new QuickTileView(context, iconRes, title, caption, color);
            tile.setOnClickListener(v -> host.openUrl(url));
            row.addView(tile, new LinearLayout.LayoutParams(0, Ui.dp(context, 104), 1f));
        }
    }

    private View addSectionHeader(String title, String actionText) {
        Context context = getContext();
        ThemeColors tc = ThemeColors.get(context);
        LinearLayout row = Ui.row(context);
        TextView tv = Ui.bold(context, title, 16f, tc.textPrimary);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (actionText != null) {
            TextView action = Ui.text(context, actionText, 12f, tc.accent, true);
            action.setPadding(Ui.dp(context, 10), Ui.dp(context, 6), Ui.dp(context, 2), Ui.dp(context, 6));
            action.setClickable(true);
            action.setFocusable(true);
            action.setOnClickListener(v -> host.openRecords(1));
            row.addView(action);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(context, 24);
        content.addView(row, lp);
        return row;
    }

    private void submitSearch() {
        String raw = searchInput.getText().toString().trim();
        if (raw.isEmpty()) {
            NetworkUtils.toast(getContext(), "输入关键词或网址");
            return;
        }
        String url = GitHubLinks.normalizeInput(raw);
        searchInput.setText("");
        searchInput.clearFocus();
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        if (url != null) {
            host.openUrl(url);
        }
    }

    public void setInsets(int top, int bottom) {
        int padH = Ui.dp(getContext(), 20);
        content.setPadding(padH, top + Ui.dp(getContext(), 18), padH, bottom + Ui.dp(getContext(), 118));
    }

    public void onShown() {
        refreshState();
        refreshRecent();
    }

    @Override
    public void onVpnStateChanged() {
        refreshState();
    }

    private void refreshState() {
        Context c = getContext();
        if (c == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        boolean active = VpnState.isRunning();
        orb.setActive(active);
        String providerName = DohProvider.fromId(AppPrefs.getProviderId(c)).displayName;
        if (active && VpnState.getProviderName() != null && !VpnState.getProviderName().isEmpty()) {
            providerName = VpnState.getProviderName();
        }
        tvTitle.setText(active ? "直连加速运行中" : "一键直连 GitHub");
        String vpnError = VpnState.getErrorMessage();
        if (active) {
            tvSub.setText("仅接管 DNS 解析，网页与下载仍走本机网络");
            tvSub.setTextColor(tc.textSecondary);
        } else if (vpnError != null && !vpnError.isEmpty()) {
            tvSub.setText("启动失败：" + vpnError);
            tvSub.setTextColor(tc.warning);
        } else {
            tvSub.setText("HTTPS 加密解析，避开 DNS 污染，不代理网页");
            tvSub.setTextColor(tc.textSecondary);
        }
        btnConnect.setPrimary(!active);
        btnConnect.setText(active ? "断开直连加速" : "一键开启直连加速");

        if (active) {
            tvHeaderPill.setText("● 直连中");
            tvHeaderPill.setTextColor(tc.success);
            tvHeaderPill.setBackground(Ui.round(tc.successSoft, Ui.dpF(c, 16), Ui.dp(c, 1), Ui.alpha(tc.success, 0.28f)));
        } else {
            tvHeaderPill.setText("普通网络");
            tvHeaderPill.setTextColor(tc.textSecondary);
            tvHeaderPill.setBackground(Ui.round(tc.chipFill, Ui.dpF(c, 16), Ui.dp(c, 1), tc.glassStrokeSoft));
        }

        setChip(tvChipProvider, R.drawable.ic_shield, providerName + " · 加密解析", tc.accent);
        long count = VpnState.getResolvedCount();
        String stats;
        if (active) {
            stats = "已解析 " + count + " 次";
            if (count > 0) {
                stats += " · " + VpnState.getLastLatencyMs() + " ms";
            }
        } else {
            stats = "仅 DNS · 不绕路";
        }
        setChip(tvChipStats, R.drawable.ic_bolt, stats, active ? tc.success : tc.accent);
    }

    private void setChip(TextView chip, int iconRes, String text, int tint) {
        Context c = getContext();
        ThemeColors tc = ThemeColors.get(c);
        chip.setText(text);
        chip.setTextColor(tc.textSecondary);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(Ui.dp(c, 9), Ui.dp(c, 6), Ui.dp(c, 11), Ui.dp(c, 6));
        chip.setBackground(Ui.round(tc.chipFill, Ui.dpF(c, 14), Ui.dp(c, 1), tc.glassStrokeSoft));
        Drawable d = ContextCompat.getDrawable(c, iconRes);
        if (d != null) {
            d = d.mutate();
            int s = Ui.dp(c, 13);
            d.setBounds(0, 0, s, s);
            d.setTint(tint);
            chip.setCompoundDrawables(d, null, null, null);
            chip.setCompoundDrawablePadding(Ui.dp(c, 5));
        }
    }

    public void refreshRecent() {
        Context c = getContext();
        if (c == null || recentContainer == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        recentContainer.removeAllViews();
        RecordStore store = new RecordStore(c, "history", 300);
        List<RecordItem> items = store.all();
        if (items.isEmpty()) {
            if (recentHeader != null) {
                recentHeader.setVisibility(View.GONE);
            }
            if (footer != null) {
                footer.setVisibility(View.GONE);
            }
            return;
        }
        if (recentHeader != null) {
            recentHeader.setVisibility(View.VISIBLE);
        }
        if (footer != null) {
            footer.setVisibility(View.VISIBLE);
        }
        int limit = Math.min(3, items.size());
        for (int i = 0; i < limit; i++) {
            final RecordItem item = items.get(i);
            GlassCardView card = new GlassCardView(c);
            card.setCornerRadiusDp(20);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Ui.dp(c, 12), Ui.dp(c, 11), Ui.dp(c, 12), Ui.dp(c, 11));
            card.setClickable(true);
            card.setFocusable(true);
            card.setForeground(Ui.rippleMask(Ui.dpF(c, 20), Ui.alpha(tc.accent, 0.10f)));
            Ui.pressScale(card);

            TextView badge = Ui.text(c, GitHubLinks.siteInitial(item.url), 15f, Color.WHITE, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(Ui.badgeGradient(tc, GitHubLinks.hostOf(item.url), Ui.dpF(c, 12)));
            card.addView(badge, new LinearLayout.LayoutParams(Ui.dp(c, 38), Ui.dp(c, 38)));

            LinearLayout col = Ui.column(c);
            TextView title = Ui.text(c, item.title, 13.5f, tc.textPrimary, true);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(title);
            TextView url = Ui.text(c, GitHubLinks.displayUrl(item.url), 11f, tc.textTertiary, false);
            url.setSingleLine(true);
            url.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            urlLp.topMargin = Ui.dp(c, 4);
            col.addView(url, urlLp);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.leftMargin = Ui.dp(c, 11);
            card.addView(col, colLp);

            ImageView arrow = Ui.icon(c, R.drawable.ic_chevron_right, 18, tc.textTertiary);
            LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18));
            arrowLp.leftMargin = Ui.dp(c, 6);
            card.addView(arrow, arrowLp);

            card.setOnClickListener(v -> host.openUrl(item.url));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < limit - 1) {
                cardLp.bottomMargin = Ui.dp(c, 8);
            }
            recentContainer.addView(card, cardLp);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        VpnState.addListener(this);
        refreshState();
    }

    @Override
    protected void onDetachedFromWindow() {
        VpnState.removeListener(this);
        super.onDetachedFromWindow();
    }
}