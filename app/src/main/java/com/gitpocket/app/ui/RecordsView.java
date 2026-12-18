package com.gitpocket.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.gitpocket.app.R;
import com.gitpocket.app.core.GitHubLinks;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.core.RecordItem;
import com.gitpocket.app.core.RecordStore;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.ui.widgets.GlassCardView;
import com.gitpocket.app.ui.widgets.SegmentedView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Bookmarks + history in one calm surface with a segmented switch and instant filter. */
public class RecordsView extends LinearLayout {
    public interface Host {
        void openUrl(String url);
    }

    private final Host host;
    private final RecordStore bookmarks;
    private final RecordStore history;
    private final SegmentedView segmented;
    private final EditText searchInput;
    private final RecyclerView recyclerView;
    private final RecordAdapter adapter;
    private final LinearLayout emptyView;
    private final TextView emptyTitle;
    private final TextView emptyDesc;
    private final ImageView emptyIcon;
    private final TextView tvSubtitle;
    private final TextView tvClear;
    private int tab = 0;
    private String query = "";

    public RecordsView(Context context, Host host) {
        super(context);
        this.host = host;
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        ThemeColors tc = ThemeColors.get(context);
        bookmarks = new RecordStore(context, "bookmarks", 200);
        history = new RecordStore(context, "history", 300);

        LinearLayout header = Ui.row(context);
        LinearLayout titleCol = Ui.column(context);
        TextView title = Ui.bold(context, "记录", 28f, tc.textPrimary);
        titleCol.addView(title);
        tvSubtitle = Ui.text(context, "收藏与浏览足迹", 12f, tc.textSecondary, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(context, 5);
        titleCol.addView(tvSubtitle, subLp);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvClear = Ui.text(context, "清空", 12.5f, tc.danger, true);
        tvClear.setGravity(Gravity.CENTER);
        tvClear.setPadding(Ui.dp(context, 14), Ui.dp(context, 8), Ui.dp(context, 14), Ui.dp(context, 8));
        tvClear.setBackground(Ui.rippleRound(tc.dangerSoft, Ui.dpF(context, 18), 0, 0, Ui.alpha(tc.danger, 0.18f)));
        tvClear.setClickable(true);
        tvClear.setFocusable(true);
        tvClear.setOnClickListener(v -> confirmClear());
        header.addView(tvClear);
        addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        segmented = new SegmentedView(context);
        List<String> options = new ArrayList<>();
        options.add("收藏");
        options.add("历史");
        segmented.setItems(options);
        segmented.setSelected(tab, false);
        segmented.setOnSelectionChanged(index -> {
            tab = index;
            refresh();
        });
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 44));
        segLp.topMargin = Ui.dp(context, 16);
        addView(segmented, segLp);

        LinearLayout searchBox = Ui.row(context);
        searchBox.setPadding(Ui.dp(context, 13), 0, Ui.dp(context, 13), 0);
        searchBox.setBackground(Ui.round(tc.dark ? 0xCC19243A : 0xCCFFFFFF, Ui.dpF(context, 22),
                Ui.dp(context, 1), tc.glassStroke));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 44));
        searchLp.topMargin = Ui.dp(context, 12);
        addView(searchBox, searchLp);

        searchBox.addView(Ui.icon(context, R.drawable.ic_search, 17, tc.textSecondary));
        searchInput = new EditText(context);
        searchInput.setBackground(null);
        searchInput.setHint("搜索标题或链接");
        searchInput.setHintTextColor(tc.textTertiary);
        searchInput.setTextColor(tc.textPrimary);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        searchInput.setSingleLine(true);
        searchInput.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        searchInput.setPadding(Ui.dp(context, 9), 0, Ui.dp(context, 4), 0);
        searchInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                refreshListOnly();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        FrameLayout listWrap = new FrameLayout(context);
        listWrap.setClipChildren(false);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.topMargin = Ui.dp(context, 12);
        addView(listWrap, listLp);

        recyclerView = new RecyclerView(context);
        recyclerView.setLayoutManager(new LinearLayoutManager(context));
        recyclerView.setClipToPadding(false);
        recyclerView.setClipChildren(false);
        recyclerView.setOverScrollMode(OVER_SCROLL_NEVER);
        recyclerView.setVerticalScrollBarEnabled(false);
        recyclerView.setPadding(0, Ui.dp(context, 2), 0, Ui.dp(context, 16));
        adapter = new RecordAdapter(context, new RecordAdapter.Listener() {
            @Override
            public void onOpen(RecordItem item) {
                host.openUrl(item.url);
            }

            @Override
            public void onDelete(RecordItem item) {
                storeForTab().remove(item.url);
                refresh();
            }
        });
        recyclerView.setAdapter(adapter);
        listWrap.addView(recyclerView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        emptyView = Ui.column(context);
        emptyView.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyView.setPadding(Ui.dp(context, 24), 0, Ui.dp(context, 24), Ui.dp(context, 40));
        emptyIcon = new ImageView(context);
        emptyIcon.setImageResource(R.drawable.ic_bookmark);
        emptyIcon.setImageTintList(android.content.res.ColorStateList.valueOf(tc.accent));
        emptyIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        emptyIcon.setPadding(Ui.dp(context, 17), Ui.dp(context, 17), Ui.dp(context, 17), Ui.dp(context, 17));
        emptyIcon.setBackground(Ui.round(tc.accentSoft, Ui.dpF(context, 24), Ui.dp(context, 1), Ui.alpha(tc.accent, 0.18f)));
        emptyView.addView(emptyIcon, new LinearLayout.LayoutParams(Ui.dp(context, 64), Ui.dp(context, 64)));
        emptyTitle = Ui.text(context, "暂无收藏", 15.5f, tc.textPrimary, true);
        emptyTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.topMargin = Ui.dp(context, 16);
        emptyView.addView(emptyTitle, etLp);
        emptyDesc = Ui.text(context, "浏览 GitHub 时，从右上角菜单添加收藏", 12f, tc.textSecondary, false);
        emptyDesc.setGravity(Gravity.CENTER);
        emptyDesc.setLineSpacing(Ui.dpF(context, 2), 1.0f);
        LinearLayout.LayoutParams edLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        edLp.topMargin = Ui.dp(context, 7);
        emptyView.addView(emptyDesc, edLp);
        listWrap.addView(emptyView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private RecordStore storeForTab() {
        return tab == 0 ? bookmarks : history;
    }

    public void setInsets(int top, int bottom) {
        int padH = Ui.dp(getContext(), 20);
        setPadding(padH, top + Ui.dp(getContext(), 18), padH, bottom + Ui.dp(getContext(), 94));
    }

    public void selectTab(int index) {
        tab = Math.max(0, Math.min(1, index));
        segmented.setSelected(tab, false);
        refresh();
    }

    public void onShown() {
        bookmarks.reload();
        history.reload();
        refresh();
    }

    /** Called after records are cleared elsewhere (e.g. Settings). */
    public void reloadData() {
        onShown();
    }

    public void refresh() {
        ThemeColors tc = ThemeColors.get(getContext());
        List<RecordItem> filtered = filter(storeForTab().all());
        adapter.setItems(filtered);
        boolean hasAny = storeForTab().size() > 0;
        Ui.show(tvClear, hasAny);
        int total = storeForTab().size();
        if (tab == 0) {
            tvSubtitle.setText(total == 0 ? "收藏与浏览足迹" : total + " 个收藏 · 仅保存在本机");
        } else {
            tvSubtitle.setText(total == 0 ? "收藏与浏览足迹" : total + " 条浏览记录 · 仅保存在本机");
        }
        boolean empty = filtered.isEmpty();
        Ui.show(emptyView, empty);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) {
            int iconRes = tab == 0 ? R.drawable.ic_bookmark : R.drawable.ic_history;
            emptyIcon.setImageResource(iconRes);
            emptyIcon.setImageTintList(android.content.res.ColorStateList.valueOf(tc.accent));
            if (!query.isEmpty()) {
                emptyTitle.setText("没有匹配结果");
                emptyDesc.setText("换个关键词试试，或清空搜索框查看全部记录。");
            } else if (tab == 0) {
                emptyTitle.setText("暂无收藏");
                emptyDesc.setText("浏览 GitHub 时，从右上角菜单添加收藏。");
            } else {
                emptyTitle.setText("暂无历史");
                emptyDesc.setText("访问过的 GitHub 页面会自动记录在这里。");
            }
        }
    }

    private void refreshListOnly() {
        adapter.setItems(filter(storeForTab().all()));
        boolean empty = adapter.getItemCount() == 0;
        Ui.show(emptyView, empty);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        ThemeColors tc = ThemeColors.get(getContext());
        if (empty) {
            if (!query.isEmpty()) {
                emptyIcon.setImageResource(tab == 0 ? R.drawable.ic_bookmark : R.drawable.ic_history);
                emptyIcon.setImageTintList(android.content.res.ColorStateList.valueOf(tc.accent));
                emptyTitle.setText("没有匹配结果");
                emptyDesc.setText("换个关键词试试，或清空搜索框查看全部记录。");
            } else {
                refresh();
            }
        }
    }

    private List<RecordItem> filter(List<RecordItem> source) {
        if (query.isEmpty()) {
            return source;
        }
        List<RecordItem> out = new ArrayList<>();
        for (RecordItem item : source) {
            if (item.title.toLowerCase(Locale.ROOT).contains(query)
                    || item.url.toLowerCase(Locale.ROOT).contains(query)) {
                out.add(item);
            }
        }
        return out;
    }

    private void confirmClear() {
        if (storeForTab().size() == 0) {
            return;
        }
        String title = tab == 0 ? "清空收藏？" : "清空历史？";
        AlertDialog dialog = new MaterialAlertDialogBuilder(getContext())
                .setTitle(title)
                .setMessage("此操作不可撤销，所有本机记录将被移除。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, w) -> {
                    storeForTab().clear();
                    refresh();
                    NetworkUtils.toast(getContext(), "已清空");
                })
                .show();
        if (dialog.getButton(AlertDialog.BUTTON_POSITIVE) != null) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ThemeColors.get(getContext()).danger);
        }
    }

    /** RecyclerView adapter with programmatic glass rows. */
    static final class RecordAdapter extends RecyclerView.Adapter<RecordAdapter.VH> {
        interface Listener {
            void onOpen(RecordItem item);

            void onDelete(RecordItem item);
        }

        private final Context context;
        private final Listener listener;
        private final List<RecordItem> items = new ArrayList<>();

        RecordAdapter(Context context, Listener listener) {
            this.context = context;
            this.listener = listener;
        }

        void setItems(List<RecordItem> next) {
            items.clear();
            if (next != null) {
                items.addAll(next);
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ThemeColors tc = ThemeColors.get(context);
            GlassCardView card = new GlassCardView(context);
            card.setCornerRadiusDp(20);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Ui.dp(context, 12), Ui.dp(context, 11), Ui.dp(context, 8), Ui.dp(context, 11));
            card.setClickable(true);
            card.setFocusable(true);
            card.setForeground(Ui.rippleMask(Ui.dpF(context, 20), Ui.alpha(tc.accent, 0.10f)));
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(context, 9);
            card.setLayoutParams(lp);

            TextView badge = Ui.text(context, "G", 15f, Color.WHITE, true);
            badge.setGravity(Gravity.CENTER);
            card.addView(badge, new LinearLayout.LayoutParams(Ui.dp(context, 38), Ui.dp(context, 38)));

            LinearLayout col = Ui.column(context);
            TextView title = Ui.text(context, "", 13.5f, tc.textPrimary, true);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(title);
            TextView meta = Ui.text(context, "", 11f, tc.textTertiary, false);
            meta.setSingleLine(true);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            metaLp.topMargin = Ui.dp(context, 4);
            col.addView(meta, metaLp);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.leftMargin = Ui.dp(context, 11);
            colLp.rightMargin = Ui.dp(context, 4);
            card.addView(col, colLp);

            ImageView delete = new ImageView(context);
            delete.setImageResource(R.drawable.ic_close);
            delete.setImageTintList(android.content.res.ColorStateList.valueOf(tc.textTertiary));
            delete.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            delete.setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8));
            delete.setBackground(Ui.rippleMask(Ui.dpF(context, 18), Ui.alpha(tc.danger, 0.14f)));
            delete.setContentDescription("删除记录");
            delete.setClickable(true);
            delete.setFocusable(true);
            card.addView(delete, new LinearLayout.LayoutParams(Ui.dp(context, 36), Ui.dp(context, 36)));

            return new VH(card, badge, title, meta, delete);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            RecordItem item = items.get(position);
            ThemeColors tc = ThemeColors.get(context);
            holder.badge.setText(GitHubLinks.siteInitial(item.url));
            GradientDrawable bg = Ui.badgeGradient(tc, GitHubLinks.hostOf(item.url), Ui.dpF(context, 12));
            holder.badge.setBackground(bg);
            holder.title.setText(item.title);
            String time = NetworkUtils.timeAgo(item.timestamp);
            String meta = GitHubLinks.displayUrl(item.url);
            if (!time.isEmpty()) {
                meta = meta + " · " + time;
            }
            holder.meta.setText(meta);
            holder.card.setOnClickListener(v -> listener.onOpen(item));
            holder.delete.setOnClickListener(v -> listener.onDelete(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final GlassCardView card;
            final TextView badge;
            final TextView title;
            final TextView meta;
            final ImageView delete;

            VH(GlassCardView card, TextView badge, TextView title, TextView meta, ImageView delete) {
                super(card);
                this.card = card;
                this.badge = badge;
                this.title = title;
                this.meta = meta;
                this.delete = delete;
            }
        }
    }
}