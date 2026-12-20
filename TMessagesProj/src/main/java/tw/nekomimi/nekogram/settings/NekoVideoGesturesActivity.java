package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import android.view.View;

import org.telegram.messenger.R;
import org.telegram.ui.Components.RecyclerListView;

import tw.nekomimi.nekogram.config.CellGroup;
import tw.nekomimi.nekogram.config.cell.AbstractConfigCell;
import tw.nekomimi.nekogram.config.cell.ConfigCellDivider;
import tw.nekomimi.nekogram.config.cell.ConfigCellHeader;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheck;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextInput;
import xyz.nextalone.nagram.NaConfig;

/**
 * 视频手势子页：N-设置 → 聊天 → 视频 → 视频手势。
 *
 * <p>复用 NagramXF 自己的设置骨架（{@link BaseNekoXSettingsActivity} 的 cellGroup），
 * 所以外观、搜索、长按重置、深浅色主题都与其它设置页一致。
 */
@SuppressWarnings("unused")
public class NekoVideoGesturesActivity extends BaseNekoXSettingsActivity {

    private ListAdapter listAdapter;

    private final CellGroup cellGroup = new CellGroup(this);

    // 总开关
    private final AbstractConfigCell gesturesEnabledRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesEnabled(),
                    getString(R.string.VideoGesturesEnabledInfo)));
    private final AbstractConfigCell dividerEnabled = cellGroup.appendCell(new ConfigCellDivider());

    // 滑动
    private final AbstractConfigCell headerSwipe = cellGroup.appendCell(
            new ConfigCellHeader(getString(R.string.VideoGesturesSwipe)));
    private final AbstractConfigCell brightnessRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesBrightness()));
    private final AbstractConfigCell volumeRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesVolume()));
    private final AbstractConfigCell seekRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesSeek(),
                    getString(R.string.VideoGesturesSeekInfo)));
    private final AbstractConfigCell seekHidePlayRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesSeekHidePlay()));
    private final AbstractConfigCell seekControlsRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesSeekControls()));
    private final AbstractConfigCell swipeSwitchRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesSwipeSwitchVideo(),
                    getString(R.string.VideoGesturesSwipeSwitchInfo)));
    private final AbstractConfigCell seekScaleRow = cellGroup.appendCell(
            new ConfigCellTextInput(getString(R.string.VideoGesturesSeekScale),
                    NaConfig.INSTANCE.getVideoGesturesSeekScale(),
                    getString(R.string.VideoGesturesSeekScaleInfo), null));
    private final AbstractConfigCell dividerSwipe = cellGroup.appendCell(new ConfigCellDivider());

    // 双击
    private final AbstractConfigCell headerDoubleTap = cellGroup.appendCell(
            new ConfigCellHeader(getString(R.string.VideoGesturesDoubleTap)));
    private final AbstractConfigCell doubleTapSwitchPhotoRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesDoubleTapSwitchPhoto()));
    private final AbstractConfigCell doubleTapSwitchVideoRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesDoubleTapSwitchVideo(),
                    getString(R.string.VideoGesturesDoubleTapSwitchVideoInfo)));
    private final AbstractConfigCell doubleTapAnywhereRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesDoubleTapAnywhere()));
    private final AbstractConfigCell doubleTapToggleRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesDoubleTapToggle(),
                    getString(R.string.VideoGesturesDoubleTapToggleInfo)));
    private final AbstractConfigCell dividerDoubleTap = cellGroup.appendCell(new ConfigCellDivider());

    // 长按
    private final AbstractConfigCell headerLongPress = cellGroup.appendCell(
            new ConfigCellHeader(getString(R.string.VideoGesturesLongPress)));
    private final AbstractConfigCell longPressSpeedLongRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesLongPressSpeedLong(),
                    getString(R.string.VideoGesturesLongPressSpeedInfo)));
    private final AbstractConfigCell longPressSpeedShortRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesLongPressSpeedShort(),
                    getString(R.string.VideoGesturesLongPressSpeedInfo)));
    private final AbstractConfigCell longPressZoomRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesLongPressZoom()));
    private final AbstractConfigCell shortSpeedLockRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesShortSpeedLock()));
    private final AbstractConfigCell longShortLogicRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesLongShortLogic()));
    private final AbstractConfigCell longPressDiscRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesLongPressDisc(),
                    getString(R.string.VideoGesturesLongPressDiscInfo)));
    private final AbstractConfigCell dividerLongPress = cellGroup.appendCell(new ConfigCellDivider());

    // 反馈
    private final AbstractConfigCell headerFeedback = cellGroup.appendCell(
            new ConfigCellHeader(getString(R.string.VideoGesturesFeedback)));
    private final AbstractConfigCell vibrateRewindRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesVibrateRewind()));
    private final AbstractConfigCell vibrateToggleRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesVibrateToggle()));
    private final AbstractConfigCell vibrateSwitchRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesVibrateSwitch()));
    private final AbstractConfigCell dividerFeedback = cellGroup.appendCell(new ConfigCellDivider());

    // 其他
    private final AbstractConfigCell headerOther = cellGroup.appendCell(
            new ConfigCellHeader(getString(R.string.VideoGesturesOther)));
    private final AbstractConfigCell gestureButtonRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesGestureButton(),
                    getString(R.string.VideoGesturesGestureButtonInfo)));
    private final AbstractConfigCell videoFitRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesVideoFit(),
                    getString(R.string.VideoGesturesVideoFitInfo)));
    private final AbstractConfigCell ambientRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getVideoGesturesAmbient(),
                    getString(R.string.VideoGesturesAmbientInfo)));

    @Override
    public View createView(Context context) {
        View superView = super.createView(context);

        listAdapter = new ListAdapter(context);
        listView.setAdapter(listAdapter);
        setupDefaultListeners();

        return superView;
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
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
    protected String getSettingsPrefix() {
        return "VideoGestures";
    }

    // impl ListAdapter
    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        protected void onBindCustomViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            // 全部由 cellGroup 统一绑定，这里不需要额外处理
        }
    }
}
