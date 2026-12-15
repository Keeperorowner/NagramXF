package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.ClipData;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.exteragram.messenger.ExteraConfig;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.RadioColorCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.glass.GlassTabView;
import org.telegram.ui.MainTabsConfigManager;

import java.util.ArrayList;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.CellGroup;
import tw.nekomimi.nekogram.config.cell.AbstractConfigCell;
import tw.nekomimi.nekogram.config.cell.ConfigCellCustom;
import tw.nekomimi.nekogram.config.cell.ConfigCellDivider;
import tw.nekomimi.nekogram.config.cell.ConfigCellHeader;
import tw.nekomimi.nekogram.helpers.MainTabsHelper;
import xyz.nextalone.nagram.NaConfig;

public class MainTabsCustomizeActivity extends BaseNekoXSettingsActivity implements NotificationCenter.NotificationCenterDelegate {

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    private static final int VIEW_TYPE_PREVIEW = 100;

    private ArrayList<MainTabsConfigManager.TabState> tabs = new ArrayList<>();
    private MainTabsPreviewCell previewCell;
    private ListAdapter listAdapter;

    private final CellGroup cellGroup = new CellGroup(this);
    private final AbstractConfigCell headerRow = cellGroup.appendCell(new ConfigCellHeader(getString(R.string.MainTabsCustomize)));
    private final AbstractConfigCell previewRow = cellGroup.appendCell(new ConfigCellCustom("MainTabsPreview", VIEW_TYPE_PREVIEW, false));
    private final AbstractConfigCell previewInfoRow = cellGroup.appendCell(new ConfigCellCustom("MainTabsCustomizeDesc", CellGroup.ITEM_TYPE_TEXT, false));
    private final AbstractConfigCell feedDividerRow = cellGroup.appendCell(new ConfigCellDivider());
    private final AbstractConfigCell feedHeaderRow = cellGroup.appendCell(new ConfigCellHeader(getString(R.string.Feed)));
    private final AbstractConfigCell feedTabRow = cellGroup.appendCell(new ConfigCellCustom("FeedBottomTab", CellGroup.ITEM_TYPE_TEXT_CHECK, true, R.string.FeedBottomTab));
    private final ConfigCellCustom useOfficialNewsRow = (ConfigCellCustom) cellGroup.appendCell(new ConfigCellCustom("FeedUseOfficialNews", CellGroup.ITEM_TYPE_TEXT_CHECK, true, R.string.FeedUseOfficialNews));
    private final AbstractConfigCell otherSettingsDividerRow = cellGroup.appendCell(new ConfigCellDivider());
    private final AbstractConfigCell otherSettingsHeaderRow = cellGroup.appendCell(new ConfigCellHeader(getString(R.string.OtherSettings)));
    private final AbstractConfigCell showTabTitlesRow = cellGroup.appendCell(new ConfigCellCustom("MainTabsShowTitles", CellGroup.ITEM_TYPE_TEXT_CHECK, true));
    private final AbstractConfigCell bottomBarDisplayModeRow = cellGroup.appendCell(new ConfigCellCustom("MainTabsDisplayMode", CellGroup.ITEM_TYPE_TEXT_SETTINGS_CELL, true));
    private final AbstractConfigCell forceOpenChatsDividerRow = cellGroup.appendCell(new ConfigCellDivider());
    private final AbstractConfigCell forceOpenChatsRow = cellGroup.appendCell(new ConfigCellCustom("MainTabsForceOpenChats", CellGroup.ITEM_TYPE_TEXT_CHECK, true));
    private final AbstractConfigCell forceOpenChatsInfoRow = cellGroup.appendCell(new ConfigCellCustom("MainTabsForceOpenChatsDesc", CellGroup.ITEM_TYPE_TEXT, false));
    private final AbstractConfigCell disableNewsFeedRow = cellGroup.appendCell(new ConfigCellCustom("DisableNewsFeed", CellGroup.ITEM_TYPE_TEXT_CHECK, true, R.string.DisableNewsFeed));
    private final AbstractConfigCell disableNewsFeedInfoRow = cellGroup.appendCell(new ConfigCellCustom("DisableNewsFeedDesc", CellGroup.ITEM_TYPE_TEXT, false));

    public MainTabsCustomizeActivity() {
        addRowsToMap(cellGroup);
    }

    @Override
    public boolean onFragmentCreate() {
        tabs = MainTabsConfigManager.getAllTabs();
        if (!super.onFragmentCreate()) {
            return false;
        }
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.appConfigUpdated);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.currentUserPremiumStatusChanged);
        return true;
    }

    @Override
    public void onResume() {
        super.onResume();
        tabs = MainTabsConfigManager.getAllTabs();
        refreshFeedOptions();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (account == currentAccount) {
            refreshFeedOptions();
        }
    }

    private boolean isFeedTabShown() {
        return ExteraConfig.getShowFeedTab() && MainTabsConfigManager.isTabEnabled(MainTabsConfigManager.TabType.CONTACTS);
    }

    private void refreshFeedOptions() {
        refreshFeedOptions(null);
    }

    private void refreshFeedOptions(AbstractConfigCell animatedRow) {
        useOfficialNewsRow.setEnabled(isFeedTabShown() && !NaConfig.INSTANCE.getDisableNewsFeed().Bool()
                && (MainTabsConfigManager.isOfficialNewsAvailable(currentAccount) || ExteraConfig.getUseOfficialNews()));
        if (listAdapter != null) {
            if (animatedRow != feedTabRow) {
                listAdapter.notifyItemChanged(cellGroup.rows.indexOf(feedTabRow));
            }
            if (animatedRow != useOfficialNewsRow) {
                listAdapter.notifyItemChanged(cellGroup.rows.indexOf(useOfficialNewsRow));
            }
        }
        if (previewCell != null) {
            previewCell.setTabs(tabs, previewCell.getContext(), getResourceProvider(), currentAccount);
        }
    }

    @Override
    protected RecyclerListView.SelectionAdapter getListAdapter() {
        return listAdapter;
    }

    @Override
    protected CellGroup getCellGroup() {
        return cellGroup;
    }

    @Override
    public View createView(Context context) {
        View view = super.createView(context);
        listAdapter = new ListAdapter(context);
        listView.setAdapter(listAdapter);
        setupDefaultListeners();
        refreshFeedOptions();
        return view;
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.appConfigUpdated);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.currentUserPremiumStatusChanged);
        super.onFragmentDestroy();
    }

    @Override
    protected void onCustomCellClick(View view, int position, float x, float y) {
        AbstractConfigCell row = cellGroup.rows.get(position);
        if (row == showTabTitlesRow) {
            boolean checked = !NaConfig.INSTANCE.getMainTabsHideTitles().toggleConfigBool();
            if (view instanceof TextCheckCell textCheckCell) {
                textCheckCell.setChecked(checked);
            }
            if (previewCell != null) {
                previewCell.refreshTabs(getContext());
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainTabsLayoutChanged);
        } else if (row == feedTabRow) {
            boolean enabled = !isFeedTabShown();
            ExteraConfig.setShowFeedTab(enabled);
            tabs = MainTabsConfigManager.getAllTabs();
            int slot = MainTabsConfigManager.findTabIndex(tabs, MainTabsConfigManager.TabType.CONTACTS);
            if (enabled && slot >= 0 && !tabs.get(slot).enabled) {
                tabs.get(slot).enabled = true;
                MainTabsConfigManager.saveTabs(tabs);
            }
            if (view instanceof TextCheckCell textCheckCell) {
                textCheckCell.setChecked(isFeedTabShown());
            }
            refreshFeedOptions(view instanceof TextCheckCell ? row : null);
            refreshDialogsForNewsStateChange();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainTabsLayoutChanged);
        } else if (row == useOfficialNewsRow) {
            if (!useOfficialNewsRow.isEnabled()) {
                return;
            }
            boolean enabled = !ExteraConfig.getUseOfficialNews();
            ExteraConfig.setUseOfficialNews(enabled);
            refreshFeedOptions(view instanceof TextCheckCell ? row : null);
            if (view instanceof TextCheckCell textCheckCell) {
                textCheckCell.setChecked(enabled);
                textCheckCell.setEnabled(useOfficialNewsRow.isEnabled());
            }
            refreshDialogsForNewsStateChange();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainTabsLayoutChanged);
        } else if (row == bottomBarDisplayModeRow) {
            showBottomBarDisplayModeDialog();
        } else if (row == forceOpenChatsRow) {
            boolean checked = NaConfig.INSTANCE.getMainTabsForceOpenChats().toggleConfigBool();
            if (view instanceof TextCheckCell textCheckCell) {
                textCheckCell.setChecked(checked);
            }
        } else if (row == disableNewsFeedRow) {
            boolean checked = NaConfig.INSTANCE.getDisableNewsFeed().toggleConfigBool();
            if (view instanceof TextCheckCell textCheckCell) {
                textCheckCell.setChecked(checked);
            }
            refreshFeedOptions(view instanceof TextCheckCell ? row : null);
            refreshDialogsForNewsStateChange();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainTabsLayoutChanged);
        }
    }

    private void refreshDialogsForNewsStateChange() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) {
                continue;
            }
            MessagesController.getInstance(a).sortDialogs(null);
            NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.dialogsNeedReload);
            NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_ALL);
        }
    }

    @Override
    public String getTitle() {
        return getString(R.string.MainTabsCustomize);
    }

    @Override
    protected String getSettingsPrefix() {
        return "maintabs";
    }

    @Override
    protected void styleTextInfoPrivacyCell(TextInfoPrivacyCell cell) {
        cell.setBackground(Theme.getThemedDrawable(cell.getContext(), R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
    }

    private String getBottomBarDisplayModeTitle() {
        return getBottomBarDisplayModeName(MainTabsHelper.getBottomBarDisplayMode());
    }

    private void showBottomBarDisplayModeDialog() {
        if (getParentActivity() == null) {
            return;
        }

        final int[] modes = new int[]{
                MainTabsHelper.BOTTOM_BAR_MODE_SHOW,
                MainTabsHelper.BOTTOM_BAR_MODE_HIDE,
                MainTabsHelper.BOTTOM_BAR_MODE_FLOATING
        };
        final AlertDialog[] dialog = new AlertDialog[1];

        FrameLayout container = new FrameLayout(getParentActivity());
        container.setPadding(0, dp(8), 0, 0);

        android.widget.LinearLayout linearLayout = new android.widget.LinearLayout(getParentActivity());
        linearLayout.setOrientation(android.widget.LinearLayout.VERTICAL);
        container.addView(linearLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        for (int i = 0; i < modes.length; i++) {
            final int mode = modes[i];
            RadioColorCell cell = new RadioColorCell(getParentActivity(), getResourceProvider());
            cell.setPadding(dp(4), 0, dp(4), 0);
            cell.setCheckColor(Theme.getColor(Theme.key_dialogRadioBackground, getResourceProvider()), Theme.getColor(Theme.key_dialogRadioBackgroundChecked, getResourceProvider()));
            cell.setTextAndValue(getBottomBarDisplayModeName(mode), MainTabsHelper.getBottomBarDisplayMode() == mode);
            cell.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, getResourceProvider()), Theme.RIPPLE_MASK_ALL));
            linearLayout.addView(cell);
            cell.setOnClickListener(v -> {
                if (MainTabsHelper.getBottomBarDisplayMode() != mode) {
                    MainTabsHelper.setBottomBarDisplayMode(mode);
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainTabsLayoutChanged);
                    if (listAdapter != null) {
                        int rowIndex = cellGroup.rows.indexOf(bottomBarDisplayModeRow);
                        if (rowIndex >= 0) {
                            listAdapter.notifyItemChanged(rowIndex);
                        }
                    }
                }
                if (dialog[0] != null) {
                    dialog[0].dismiss();
                }
            });
        }

        dialog[0] = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.MainTabsDisplayMode))
                .setView(container)
                .setNegativeButton(getString(R.string.Cancel), null)
                .create();
        showDialog(dialog[0]);
    }

    private String getBottomBarDisplayModeName(int mode) {
        if (mode == MainTabsHelper.BOTTOM_BAR_MODE_HIDE) {
            return getString(R.string.MainTabsDisplayModeHide);
        } else if (mode == MainTabsHelper.BOTTOM_BAR_MODE_FLOATING) {
            return getString(R.string.MainTabsDisplayModeFloating);
        }
        return getString(R.string.MainTabsDisplayModeShow);
    }

    private void saveAndNotify() {
        String oldValue = NaConfig.INSTANCE.getMainTabsOrder().String();
        MainTabsConfigManager.saveTabs(tabs);
        String newValue = NaConfig.INSTANCE.getMainTabsOrder().String();
        if (!TextUtils.equals(oldValue, newValue)) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainTabsLayoutChanged);
        }
    }

    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        protected void onBindCustomViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            AbstractConfigCell row = cellGroup.rows.get(position);
            if (row == previewRow) {
                PreviewRowCell cell = (PreviewRowCell) holder.itemView;
                cell.bind();
            } else if (row == previewInfoRow) {
                TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                cell.setText(getString(R.string.MainTabsCustomizeDesc));
                cell.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
            } else if (row == feedTabRow) {
                TextCheckCell cell = (TextCheckCell) holder.itemView;
                cell.setTextAndValueAndCheck(getString(R.string.FeedBottomTab), getString(R.string.FeedBottomTabInfo),
                        isFeedTabShown(), true, cellGroup.needSetDivider(row), true);
            } else if (row == useOfficialNewsRow) {
                TextCheckCell cell = (TextCheckCell) holder.itemView;
                boolean newsDisabled = NaConfig.INSTANCE.getDisableNewsFeed().Bool();
                String description = getString(newsDisabled ? R.string.FeedOfficialNewsDisabled
                        : MainTabsConfigManager.isOfficialNewsAvailable(currentAccount)
                        ? R.string.FeedUseOfficialNewsInfo : R.string.FeedOfficialNewsAccountUnavailable);
                cell.setTextAndValueAndCheck(getString(R.string.FeedUseOfficialNews), description,
                        ExteraConfig.getUseOfficialNews() && !newsDisabled, true, cellGroup.needSetDivider(row), true);
                cell.setEnabled(useOfficialNewsRow.isEnabled());
            } else if (row == bottomBarDisplayModeRow) {
                TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                cell.setTextAndValue(getString(R.string.MainTabsDisplayMode), getBottomBarDisplayModeTitle(), false);
            } else if (row == showTabTitlesRow) {
                TextCheckCell cell = (TextCheckCell) holder.itemView;
                cell.setTextAndCheck(getString(R.string.MainTabsShowTitles), !NaConfig.INSTANCE.getMainTabsHideTitles().Bool(), true);
            } else if (row == forceOpenChatsRow) {
                TextCheckCell cell = (TextCheckCell) holder.itemView;
                cell.setTextAndCheck(getString(R.string.MainTabsForceOpenChats), NaConfig.INSTANCE.getMainTabsForceOpenChats().Bool(), true);
            } else if (row == forceOpenChatsInfoRow) {
                TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                cell.setText(getString(R.string.MainTabsForceOpenChatsDesc));
                cell.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
            } else if (row == disableNewsFeedRow) {
                TextCheckCell cell = (TextCheckCell) holder.itemView;
                cell.setTextAndCheck(getString(R.string.DisableNewsFeed), NaConfig.INSTANCE.getDisableNewsFeed().Bool(), false);
            } else if (row == disableNewsFeedInfoRow) {
                TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                cell.setText(getString(R.string.DisableNewsFeedDesc));
                cell.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
            }
        }

        @Override
        protected View onCreateCustomViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == VIEW_TYPE_PREVIEW) {
                View view = new PreviewRowCell(mContext);
                view.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
                return view;
            }
            return null;
        }
    }

    private class PreviewRowCell extends FrameLayout {

        private final MainTabsPreviewCell tabsPreviewCell;

        public PreviewRowCell(Context context) {
            super(context);
            if (!useSimpleActionBar()) {
                // the sectioned list draws the white card itself on glass screens
                setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
            }

            PreviewContainer container = new PreviewContainer(context);
            addView(container, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            tabsPreviewCell = new MainTabsPreviewCell(context);
            previewCell = tabsPreviewCell;
            container.setPreviewCell(tabsPreviewCell);
            container.addView(tabsPreviewCell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 60, Gravity.CENTER, dp(6), dp(2), dp(6), dp(2)));
            setPadding(0, 0, 0, dp(12));
        }

        public void bind() {
            tabsPreviewCell.setTabs(tabs, getContext(), getResourceProvider(), currentAccount);
            tabsPreviewCell.setOnTabsChangedListener(updatedTabs -> {
                tabs = updatedTabs;
                saveAndNotify();
                refreshFeedOptions();
            });
        }
    }

    private class PreviewContainer extends FrameLayout {

        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private MainTabsPreviewCell previewCell;

        public PreviewContainer(Context context) {
            super(context);
            setWillNotDraw(false);
            int base = Theme.getColor(Theme.key_switchTrack, getResourceProvider());
            bgPaint.setColor(Theme.multAlpha(base, 0.12f));
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(Math.max(2, dp(1)));
            strokePaint.setColor(Theme.multAlpha(base, 0.25f));
        }

        public void setPreviewCell(MainTabsPreviewCell previewCell) {
            this.previewCell = previewCell;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float stroke = strokePaint.getStrokeWidth() / 2f;
            if (previewCell != null && previewCell.getMeasuredWidth() > 0 && previewCell.getMeasuredHeight() > 0) {
                rect.set(
                        previewCell.getLeft() + stroke,
                        previewCell.getTop() + stroke,
                        previewCell.getRight() - stroke,
                        previewCell.getBottom() - stroke
                );
            } else {
                rect.set(dp(6) + stroke, dp(2) + stroke, getMeasuredWidth() - dp(6) - stroke, getMeasuredHeight() - dp(2) - stroke);
            }
            float radius = rect.height() / 2f;
            canvas.drawRoundRect(rect, radius, radius, bgPaint);
            canvas.drawRoundRect(rect, radius, radius, strokePaint);
        }
    }

    private static class MainTabsPreviewCell extends org.telegram.ui.MainTabsLayout {

        private ArrayList<MainTabsConfigManager.TabState> tabs = new ArrayList<>();
        private Theme.ResourcesProvider resourceProvider;
        private int currentAccount;
        private View draggingView;
        private OnTabsChangedListener onTabsChangedListener;

        public interface OnTabsChangedListener {
            void onTabsChanged(ArrayList<MainTabsConfigManager.TabState> tabs);
        }

        public MainTabsPreviewCell(Context context) {
            super(context, null);
            setPadding(dp(12), dp(6), dp(12), dp(6));
        }

        public void setOnTabsChangedListener(OnTabsChangedListener listener) {
            onTabsChangedListener = listener;
        }

        public void setTabs(ArrayList<MainTabsConfigManager.TabState> tabs, Context context, Theme.ResourcesProvider resourceProvider, int currentAccount) {
            this.tabs = MainTabsConfigManager.copyTabs(tabs);
            this.resourceProvider = resourceProvider;
            this.currentAccount = currentAccount;
            rebuildTabs(context);
        }

        public void refreshTabs(Context context) {
            rebuildTabs(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            if (View.MeasureSpec.getMode(widthMeasureSpec) == View.MeasureSpec.EXACTLY) {
                setMeasuredDimension(View.MeasureSpec.getSize(widthMeasureSpec), getMeasuredHeight());
            }
        }

        private void rebuildTabs(Context context) {
            int horizontalPad = dp(12);
            int verticalPad = dp(6);
            setPadding(horizontalPad, verticalPad, horizontalPad, verticalPad);
            removeAllViews();
            for (int i = 0; i < tabs.size(); i++) {
                final int index = i;
                MainTabsConfigManager.TabState state = tabs.get(i);

                GlassTabView tabView = MainTabsConfigManager.createTabView(context, resourceProvider, currentAccount, state.type);
                tabView.setSelected(false, false);
                tabView.setGestureSelectedOverride(0, false);
                applyEnabledVisual(tabView, state);

                addTabToIgnoreClick(tabView);
                tabView.setOnClickListener(v -> {
                    MainTabsConfigManager.TabState clicked = tabs.get(index);
                    if (clicked.type == MainTabsConfigManager.TabType.CHATS) {
                        return;
                    }
                    if (clicked.enabled && getEnabledCount() <= 1) {
                        return;
                    }
                    clicked.enabled = !clicked.enabled;
                    applyEnabledVisual((GlassTabView) v, clicked);
                    dispatchTabsChanged();
                });
                tabView.setOnLongClickListener(v -> {
                    MainTabsConfigManager.TabState clicked = tabs.get(index);
                    if (NekoConfig.navigationDrawerEnabled.Bool() && clicked.type == MainTabsConfigManager.TabType.CHATS) {
                        return false;
                    }
                    return startDrag(index, v);
                });

                addView(tabView);
                setViewVisible(tabView, true, false);
            }

            GlassTabView searchTab = GlassTabView.createMainTab(context, resourceProvider, GlassTabView.TabAnimation.CONTACTS, R.string.Search);
            addTabToIgnoreClick(searchTab);
            searchTab.setIcon(R.drawable.outline_header_search);
            searchTab.setTitleVisible(!NaConfig.INSTANCE.getMainTabsHideTitles().Bool());
            boolean searchEnabled = NaConfig.INSTANCE.getMainTabsShowSearchButton().Bool();
            applySearchButtonVisual(searchTab, searchEnabled);
            searchTab.setSelected(false, false);
            int dividerColor = Theme.multAlpha(Theme.getColor(Theme.key_switchTrack, resourceProvider), 63 / 255f);
            searchTab.setBackground(new SearchDividerDrawable(dividerColor));
            searchTab.setOnClickListener(v -> {
                boolean checked = NaConfig.INSTANCE.getMainTabsShowSearchButton().toggleConfigBool();
                applySearchButtonVisual(searchTab, checked);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainTabsLayoutChanged);
            });
            addView(searchTab);
            setViewVisible(searchTab, true, false);

            requestLayout();
        }

        private int getEnabledCount() {
            int count = 0;
            for (MainTabsConfigManager.TabState tab : tabs) {
                if (tab.enabled) {
                    count++;
                }
            }
            return count;
        }

        private void applyEnabledVisual(GlassTabView tabView, MainTabsConfigManager.TabState state) {
            boolean enabled = state.type == MainTabsConfigManager.TabType.CHATS || state.enabled;
            tabView.setAlpha(enabled ? 1f : 0.4f);
            tabView.setTag(state);
        }

        private void applySearchButtonVisual(GlassTabView tabView, boolean enabled) {
            tabView.setAlpha(enabled ? 1f : 0.4f);
            tabView.setTag(Boolean.valueOf(enabled));
        }

        @Override
        protected void setChildVisibilityFactor(View view, float factor) {
            float scale = org.telegram.messenger.AndroidUtilities.lerp(0.7f, 1f, factor);
            float enabledAlpha = 1f;
            Object tag = view.getTag();
            if (tag instanceof MainTabsConfigManager.TabState state) {
                enabledAlpha = (state.type == MainTabsConfigManager.TabType.CHATS || state.enabled) ? 1f : 0.4f;
            } else if (tag instanceof Boolean) {
                enabledAlpha = (Boolean) tag ? 1f : 0.4f;
            }
            view.setTranslationX(view.getTranslationX() + getCenteredOffset());
            view.setTranslationY(getVerticalOffset());
            view.setAlpha(factor * enabledAlpha);
            view.setScaleX(scale);
            view.setScaleY(scale);
        }

        private float getCenteredOffset() {
            int availableWidth = getMeasuredWidth() - getPaddingLeft() - getPaddingRight();
            if (availableWidth <= 0) {
                return 0f;
            }
            float contentWidth = Math.min(availableWidth, getMetadata().getTotalWidth());
            return Math.max(0f, (availableWidth - contentWidth) / 2f);
        }

        private float getVerticalOffset() {
            return 0f;
        }

        private boolean startDrag(int index, View view) {
            draggingView = view;
            ClipData clipData = ClipData.newPlainText("tab_index", String.valueOf(index));
            View.DragShadowBuilder shadow = new View.DragShadowBuilder(view);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                view.startDragAndDrop(clipData, shadow, null, 0);
            } else {
                view.startDrag(clipData, shadow, null, 0);
            }
            return true;
        }

        @Override
        public boolean onDragEvent(DragEvent event) {
            int action = event.getAction();
            if (action == DragEvent.ACTION_DRAG_STARTED) {
                if (draggingView != null) {
                    draggingView.setVisibility(INVISIBLE);
                }
                return true;
            } else if (action == DragEvent.ACTION_DROP) {
                try {
                    int fromIndex = Integer.parseInt(String.valueOf(event.getClipData().getItemAt(0).getText()));
                    int toIndex = findDropIndex(event.getX());
                    moveTab(fromIndex, toIndex);
                } catch (Exception ignore) {
                }
                return true;
            } else if (action == DragEvent.ACTION_DRAG_ENDED) {
                if (draggingView != null) {
                    draggingView.setVisibility(VISIBLE);
                    draggingView = null;
                }
                return true;
            }
            return true;
        }

        private int findDropIndex(float x) {
            int count = getChildCount();
            if (count <= 0) {
                return 0;
            }
            for (int i = 0; i < count; i++) {
                View child = getChildAt(i);
                if (x < child.getRight()) {
                    return i;
                }
            }
            return count - 1;
        }

        private void moveTab(int fromIndex, int toIndex) {
            if (fromIndex < 0 || fromIndex >= tabs.size() || toIndex < 0 || toIndex >= tabs.size() || fromIndex == toIndex) {
                return;
            }
            if (NekoConfig.navigationDrawerEnabled.Bool()) {
                MainTabsConfigManager.TabState movingTab = tabs.get(fromIndex);
                if (movingTab.type == MainTabsConfigManager.TabType.CHATS) {
                    return;
                }
                toIndex = Math.max(toIndex, 1);
            }
            MainTabsConfigManager.TabState moving = tabs.remove(fromIndex);
            tabs.add(toIndex, moving);
            rebuildTabs(getContext());
            dispatchTabsChanged();
        }

        private void dispatchTabsChanged() {
            if (onTabsChangedListener != null) {
                onTabsChangedListener.onTabsChanged(MainTabsConfigManager.copyTabs(tabs));
            }
        }
    }

    private static class SearchDividerDrawable extends Drawable {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float strokeWidth;
        private final float verticalInset;

        public SearchDividerDrawable(int color) {
            strokeWidth = dp(2);
            verticalInset = dp(6);
            paint.setColor(color);
            paint.setStrokeWidth(strokeWidth);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float x = strokeWidth / 2f;
            float bottom = getBounds().height() - verticalInset;
            canvas.drawLine(x, verticalInset, x, bottom, paint);
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }
    }
}
