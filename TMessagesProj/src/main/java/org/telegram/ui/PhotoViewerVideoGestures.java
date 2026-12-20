package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.video.VideoPlayerRewinder;
import org.telegram.ui.Components.VideoPlayer;

import java.util.Locale;

import tw.nekomimi.nekogram.helpers.VideoGestureOverlay;
import tw.nekomimi.nekogram.helpers.VideoGestureState;
import xyz.nextalone.nagram.NaConfig;

/**
 * 视频播放器手势（原 VideoGestures 插件的内置实现）。
 *
 * <p>覆盖三类手势：
 * <ul>
 *   <li>单指滑动：左半屏亮度、右半屏音量、水平滑动调进度、上下滑动切换视频；</li>
 *   <li>双击：左右三分之一处切换媒体或快进快退，中间暂停/播放；</li>
 *   <li>长按：任意区域正向倍速，可隐藏倍速圆环。</li>
 * </ul>
 *
 * <p>作为 {@link PhotoViewer} 的成员类存在，因此可以直接访问播放器字段，不需要反射。
 * 所有行为由 {@link NaConfig} 里的开关控制；总开关关闭时完全不介入原生逻辑。
 */
final class PhotoViewerVideoGestures {

    private static final long HIDE_OVERLAY_DELAY_MS = 900L;

    private final PhotoViewer photoViewer;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable hideOverlayRunnable = this::removeOverlay;

    private final Runnable toggleSyncRunnable = new Runnable() {
        @Override
        public void run() {
            if (toggleSyncIdle < 25) {
                toggleSyncIdle++;
                handler.postDelayed(this, 200L);
            }
        }
    };

    private Runnable seekControlsRunnable;
    private Runnable toggleRetryRunnable;
    private int toggleSyncIdle;

    private boolean seekFieldVisible = true;
    private float seekBarProgress = 1.0f;

    /** 触摸滑动阈值；取系统值，取不到时用 16px。 */
    private final int touchSlop = Math.max(1, Math.round(AndroidUtilities.touchSlop));

    PhotoViewerVideoGestures(PhotoViewer photoViewer) {
        this.photoViewer = photoViewer;
    }

    // ---------------------------------------------------------------- 开关

    /** 总开关：关闭时所有手势交还原生。 */
    /**
     * 手势是否生效。
     *
     * <p>设置里的总开关打开，且没有被右下角按钮临时切到原生。
     */
    private static boolean enabled() {
        return NaConfig.INSTANCE.getVideoGesturesEnabled().Bool()
                && !VideoGestureState.sessionPaused;
    }

    /** 设置里的总开关是否打开（用于按钮图标表现，不受会话临时状态影响）。 */
    private static boolean masterEnabled() {
        return NaConfig.INSTANCE.getVideoGesturesEnabled().Bool();
    }

    private static boolean flag(boolean value) {
        return enabled() && value;
    }

    /** 播放器处于前台、可见、非编辑态时手势才生效。 */
    private boolean isActive() {
        if (!enabled() || !photoViewer.isVisible) {
            return false;
        }
        int sendType = photoViewer.sendPhotoType;
        if ((sendType != 0 && sendType != 2 && sendType != -1)
                || photoViewer.currentEditMode != 0) {
            return false;
        }
        return isVideo();
    }

    private boolean isVideo() {
        return photoViewer.videoPlayer != null || photoViewer.isCurrentVideo;
    }

    // ---------------------------------------------------------------- 触摸

    /**
     * 处理 onTouchEvent 的 before 阶段。
     *
     * @return true 表示模块已消费这次事件，调用方应直接返回 true
     */
    boolean onTouchEvent(MotionEvent event) {
        try {
            if (event == null) {
                return false;
            }
            int action = event.getActionMasked();
            // 长按重定向到短视频倍速器后，抬手要取消，否则会一直倍速
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                releaseLongRedirect();
            }
            if (action == MotionEvent.ACTION_DOWN) {
                ensureToggleSync();
                updateToggleButton();
                if (consumeTogglePress(event)) {
                    return true;
                }
            }
            if (!isActive()) {
                VideoGestureState.reset();
                restoreBrightness();
                restoreSeekPlayback();
                return false;
            }
            if (isRewinding()) {
                restoreSeekPlayback();
                VideoGestureState.reset();
                return false;
            }
            if (action == MotionEvent.ACTION_DOWN) {
                onTouchDown(event);
                return false;
            }
            if (!VideoGestureState.active) {
                return false;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                VideoGestureState.reset();
                restoreSeekPlayback();
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                return onTouchMove(event);
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                return onTouchUp(event);
            }
        } catch (Throwable ignored) {
            VideoGestureState.reset();
            restoreBrightness();
            restoreSeekPlayback();
        }
        return false;
    }

    private void onTouchDown(MotionEvent event) {
        if (event.getPointerCount() != 1 || isOnSeekBar(event)) {
            return;
        }
        VideoGestureState.reset();
        VideoGestureState.active = true;
        VideoGestureState.downX = event.getX();
        VideoGestureState.downY = event.getY();
        VideoGestureState.startBrightness = currentBrightness();
        AudioManager audio = audioManager();
        if (audio != null) {
            VideoGestureState.maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            VideoGestureState.startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        } else {
            VideoGestureState.maxVolume = 1;
            VideoGestureState.startVolume = -1;
        }
        VideoGestureState.startPosition = getCurrentPosition();
        VideoGestureState.videoDuration = getDuration();
        VideoGestureState.switchDir = VideoGestureState.MODE_NONE;
        VideoGestureState.switchThreshold = Math.max(
                AndroidUtilities.dp(64), AndroidUtilities.displaySize.y * 0.1f);
    }

    private boolean onTouchMove(MotionEvent event) {
        if (isRewinding()) {
            return false;
        }
        float deltaX = event.getX() - VideoGestureState.downX;
        float deltaY = event.getY() - VideoGestureState.downY;
        if (Math.abs(deltaX) > touchSlop || Math.abs(deltaY) > touchSlop) {
            cancelLongPress();
        }
        if (VideoGestureState.mode == VideoGestureState.MODE_NONE) {
            if (VideoGestureState.videoDuration <= 0 && photoViewer.videoPlayer != null) {
                VideoGestureState.videoDuration = getDuration();
            }
            resolveMode(deltaX, deltaY);
            if (VideoGestureState.mode != VideoGestureState.MODE_NONE) {
                VideoGestureState.moved = true;
                showOverlay(" ");
            }
            if (VideoGestureState.mode == VideoGestureState.MODE_SEEK) {
                beginSeekPreview();
            }
        }
        switch (VideoGestureState.mode) {
            case VideoGestureState.MODE_BRIGHTNESS:
                applyBrightness(deltaY);
                break;
            case VideoGestureState.MODE_VOLUME:
                applyVolume(deltaY);
                break;
            case VideoGestureState.MODE_SEEK:
                applySeek(deltaX);
                break;
            case VideoGestureState.MODE_SWITCH: {
                int direction = deltaY < 0.0f ? 1 : -1;
                if (direction != VideoGestureState.switchDir) {
                    VideoGestureState.switchDir = direction;
                    updateOverlay(direction > 0 ? "↑ 下一个" : "↓ 上一个");
                }
                break;
            }
            case VideoGestureState.MODE_BLOCK:
                updateOverlay(photoViewer.videoPlayer != null
                        ? "视频加载中，稍后再滑" : "已播完，左右滑动不切换");
                break;
            default:
                break;
        }
        return VideoGestureState.mode != VideoGestureState.MODE_NONE;
    }

    /** 根据位移方向与开关决定本次滑动做什么。 */
    private void resolveMode(float deltaX, float deltaY) {
        float threshold = AndroidUtilities.dp(12);
        float absX = Math.abs(deltaX);
        float absY = Math.abs(deltaY);
        if (absY > threshold && absY > absX * 1.2f) {
            if (flag(NaConfig.INSTANCE.getVideoGesturesSwipeSwitchVideo().Bool())) {
                if (isVideo()) {
                    VideoGestureState.mode = VideoGestureState.MODE_SWITCH;
                }
            } else if (VideoGestureState.downX < AndroidUtilities.displaySize.x / 2.0f) {
                if (flag(NaConfig.INSTANCE.getVideoGesturesBrightness().Bool())) {
                    VideoGestureState.mode = VideoGestureState.MODE_BRIGHTNESS;
                }
            } else if (flag(NaConfig.INSTANCE.getVideoGesturesVolume().Bool())) {
                VideoGestureState.mode = VideoGestureState.MODE_VOLUME;
            }
            return;
        }
        if (absX > threshold && absX > absY * 1.2f
                && flag(NaConfig.INSTANCE.getVideoGesturesSeek().Bool())) {
            VideoGestureState.mode = VideoGestureState.videoDuration > 0
                    ? VideoGestureState.MODE_SEEK : VideoGestureState.MODE_BLOCK;
        }
    }

    private boolean onTouchUp(MotionEvent event) {
        boolean swallow = VideoGestureState.moved
                && event.getActionMasked() == MotionEvent.ACTION_UP;
        if (event.getActionMasked() == MotionEvent.ACTION_POINTER_UP) {
            restoreSeekPlayback();
        }
        if (VideoGestureState.mode == VideoGestureState.MODE_SEEK
                && VideoGestureState.lastSeekPos >= 0) {
            seekTo(VideoGestureState.lastSeekPos, false);
            syncSeekbar(VideoGestureState.lastSeekPos, VideoGestureState.videoDuration);
        }
        if (VideoGestureState.mode == VideoGestureState.MODE_SWITCH
                && event.getActionMasked() == MotionEvent.ACTION_UP) {
            finishVerticalSwitch(event);
        }
        VideoGestureState.reset();
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            restoreSeekPlayback();
        }
        return swallow;
    }

    /** 上下滑动结束后跳到相邻视频。 */
    private void finishVerticalSwitch(MotionEvent event) {
        float deltaY = event.getY() - VideoGestureState.downY;
        if (Math.abs(deltaY) < VideoGestureState.switchThreshold) {
            return;
        }
        int direction = deltaY < 0.0f ? 1 : -1;
        int index = findVideoIndex(direction);
        if (index == -2) {
            photoViewer.switchToNextIndex(direction, true);
            return;
        }
        if (index < 0) {
            updateOverlay(direction > 0 ? "已是最后一个视频" : "已是第一个视频");
            return;
        }
        photoViewer.switchToNextIndex(index - photoViewer.currentIndex, true);
        if (flag(NaConfig.INSTANCE.getVideoGesturesVibrateSwitch().Bool())) {
            vibrate(30);
        }
    }

    /** 沿 direction 找下一个视频下标；-2 表示列表为空，-1 表示没找到。 */
    private int findVideoIndex(int direction) {
        int size = !photoViewer.imagesArr.isEmpty() ? photoViewer.imagesArr.size()
                : photoViewer.imagesArrLocations.size();
        if (size <= 0) {
            return -2;
        }
        int index = photoViewer.currentIndex;
        while (true) {
            index += direction;
            if (index < 0 || index >= size) {
                return -1;
            }
            if (isVideoAt(index)) {
                return index;
            }
        }
    }

    /** 指定下标的媒体是否为视频。 */
    private boolean isVideoAt(int index) {
        if (!photoViewer.imagesArr.isEmpty()) {
            if (index < 0 || index >= photoViewer.imagesArr.size()) {
                return false;
            }
            MessageObject message = photoViewer.imagesArr.get(index);
            return message != null && (message.isVideo() || message.isYouTubeVideo());
        }
        if (index < 0 || index >= photoViewer.imagesArrLocations.size()
                || index >= photoViewer.imagesArrLocationsVideo.size()) {
            return false;
        }
        Object marker = photoViewer.imagesArrLocationsVideo.get(index);
        return marker != null && marker != photoViewer.imagesArrLocations.get(index);
    }

    // ---------------------------------------------------------------- 双击

    /**
     * canDoubleTap 的 before 阶段：让模块要用到的区域被识别为可双击。
     *
     * @return true 表示强制允许双击
     */
    boolean canDoubleTap(MotionEvent event) {
        if (!enabled()) {
            return false;
        }
        boolean video = isVideo();
        if (video && NaConfig.INSTANCE.getVideoGesturesDoubleTapAnywhere().Bool()) {
            return true;
        }
        boolean switchEnabled = video
                ? NaConfig.INSTANCE.getVideoGesturesDoubleTapSwitchVideo().Bool()
                : NaConfig.INSTANCE.getVideoGesturesDoubleTapSwitchPhoto().Bool();
        if (switchEnabled) {
            return true;
        }
        if (!video || event == null || photoViewer.containerView == null
                || photoViewer.containerView.getMeasuredWidth() <= 0) {
            return false;
        }
        float third = photoViewer.containerView.getMeasuredWidth() / 3.0f;
        float x = event.getX();
        if (x >= third && x < third * 2.0f) {
            return NaConfig.INSTANCE.getVideoGesturesDoubleTapToggle().Bool();
        }
        // 左右区域：模块要在这里接管快进或切换媒体
        return true;
    }

    /**
     * onDoubleTap 的 before 阶段：左右三分之一切换/快进，中间暂停播放。
     *
     * @return true 表示模块已消费这次双击
     */
    boolean onDoubleTap(MotionEvent event) {
        if (!enabled() || event == null) {
            return false;
        }
        boolean video = isVideo();
        if (video && NaConfig.INSTANCE.getVideoGesturesDoubleTapAnywhere().Bool()) {
            photoViewer.toggleVideoPlayer();
            if (NaConfig.INSTANCE.getVideoGesturesVibrateToggle().Bool()) {
                vibrate(30);
            }
            return true;
        }
        boolean switchEnabled = video
                ? NaConfig.INSTANCE.getVideoGesturesDoubleTapSwitchVideo().Bool()
                : NaConfig.INSTANCE.getVideoGesturesDoubleTapSwitchPhoto().Bool();
        if (photoViewer.containerView == null
                || photoViewer.containerView.getMeasuredWidth() <= 0) {
            return false;
        }
        float third = photoViewer.containerView.getMeasuredWidth() / 3.0f;
        float x = event.getX();
        boolean left = x < third;
        boolean right = x >= third * 2.0f;
        if (switchEnabled) {
            if (left) {
                switchMedia(-1);
                return true;
            }
            if (right) {
                switchMedia(1);
                return true;
            }
        }
        if (video && (left || right)) {
            return seekByDoubleTap(right);
        }
        if (video && !left && !right
                && NaConfig.INSTANCE.getVideoGesturesDoubleTapToggle().Bool()) {
            photoViewer.toggleVideoPlayer();
            if (NaConfig.INSTANCE.getVideoGesturesVibrateToggle().Bool()) {
                vibrate(30);
            }
            return true;
        }
        return false;
    }

    private void switchMedia(int delta) {
        photoViewer.switchToNextIndex(delta, true);
        if (NaConfig.INSTANCE.getVideoGesturesVibrateSwitch().Bool()) {
            vibrate(30);
        }
    }

    /**
     * onSingleTapUp 的 before 阶段：双击中间暂停时，单击不应触发原生控制栏切换。
     *
     * @return true 表示让原生单击返回 false
     */
    boolean onSingleTapUp(MotionEvent event) {
        if (!enabled()) {
            return false;
        }
        if (!NaConfig.INSTANCE.getVideoGesturesDoubleTapAnywhere().Bool()
                && !NaConfig.INSTANCE.getVideoGesturesDoubleTapToggle().Bool()) {
            return false;
        }
        return event != null && isVideo() && isCenterTap(event);
    }

    /** 触点是否落在画面中心区域（半径 50dp）。 */
    private boolean isCenterTap(MotionEvent event) {
        int width = photoViewer.getContainerViewWidth();
        int height = photoViewer.getContainerViewHeight();
        if (width <= 0 || height <= 0) {
            return false;
        }
        float radius = AndroidUtilities.dp(50);
        float centerX = width / 2.0f;
        float centerY = height / 2.0f;
        float x = event.getX();
        float y = event.getY();
        return x >= centerX - radius && x <= centerX + radius
                && y >= centerY - radius && y <= centerY + radius;
    }

    private boolean seekByDoubleTap(boolean forward) {
        int seekMillis = NaConfig.getDoubleTapSeekDurationMs();
        if (seekMillis <= 0 || photoViewer.videoPlayer == null) {
            return false;
        }
        long current = getCurrentPosition();
        long duration = getDuration();
        long target = forward ? current + seekMillis : current - seekMillis;
        if (duration > 0) {
            target = VideoGestureState.clamp(target, 0L, duration);
        } else if (target < 0) {
            target = 0;
        }
        if (target == current) {
            return false;
        }
        seekTo(target, false);
        showForwardIndicator(forward, seekMillis,
                duration > 0 ? target / (float) duration : -1.0f);
        return true;
    }

    /** 双击后显示快进箭头与目标进度。 */
    private void showForwardIndicator(boolean forward, int millis, float progress) {
        if (photoViewer.videoForwardDrawable != null) {
            photoViewer.videoForwardDrawable.setOneShootAnimation(true);
            photoViewer.videoForwardDrawable.setLeftSide(!forward);
            photoViewer.videoForwardDrawable.addTime(millis);
            if (photoViewer.containerView != null) {
                photoViewer.containerView.invalidate();
            }
        }
        if (progress >= 0.0f && photoViewer.videoPlayerSeekbar != null) {
            photoViewer.videoPlayerSeekbar.setProgress(progress, true);
            if (photoViewer.videoPlayerSeekbarView != null) {
                photoViewer.videoPlayerSeekbarView.invalidate();
            }
        }
        photoViewer.updateVideoPlayerTime();
    }

    // ---------------------------------------------------------------- 长按

    /** onLongPress 的 before 阶段：把长按位置改成"任意区域正向"，并临时复位缩放。 */
    void onLongPressBefore() {
        VideoGestureState.realLongPressX = -1.0f;
        if (!enabled()) {
            return;
        }
        VideoGestureState.realLongPressX = photoViewer.longPressX;
        boolean speedEnabled = getDuration() > 180000L
                ? NaConfig.INSTANCE.getVideoGesturesLongPressSpeedLong().Bool()
                : NaConfig.INSTANCE.getVideoGesturesLongPressSpeedShort().Bool();
        if (speedEnabled) {
            photoViewer.longPressX = AndroidUtilities.displaySize.x * 0.9f;
        }
        if (speedEnabled || NaConfig.INSTANCE.getVideoGesturesLongPressZoom().Bool()) {
            VideoGestureState.savedScale = 0.0f;
            if (photoViewer.scale > 1.35f) {
                VideoGestureState.savedScale = photoViewer.scale;
                photoViewer.scale = 1.0f;
            }
        }
    }

    /** onLongPress 的 after 阶段：还原缩放、隐藏圆环、震动反馈。 */
    void onLongPressAfter() {
        if (VideoGestureState.savedScale > 0.0f) {
            photoViewer.scale = VideoGestureState.savedScale;
            VideoGestureState.savedScale = 0.0f;
        }
        boolean hideDisc = flag(NaConfig.INSTANCE.getVideoGesturesLongPressDisc().Bool());
        if (photoViewer.videoForwardDrawable != null) {
            photoViewer.videoForwardDrawable.hideBackgroundCircle = hideDisc;
        }
        if (flag(NaConfig.INSTANCE.getVideoGesturesVibrateRewind().Bool()) && isRewinding()) {
            vibrate(40);
        }
        VideoGestureState.realLongPressX = -1.0f;
    }

    /** 长按开始时把真实横坐标传给短视频倍速器，让"任意区域正向"落在正确位置。 */
    float adjustInitialX(VideoPlayerRewinder rewinder, float initialX) {
        if (!enabled() || VideoGestureState.realLongPressX < 0.0f) {
            return initialX;
        }
        if (!NaConfig.INSTANCE.getVideoGesturesLongPressSpeedShort().Bool()) {
            return initialX;
        }
        if (rewinder != photoViewer.videoPlayerRewinder) {
            return initialX;
        }
        return VideoGestureState.realLongPressX;
    }

    /** 短视频倍速锁定：倍速期间忽略 setX 带来的位置漂移。 */
    boolean shouldBlockSetX(VideoPlayerRewinder rewinder) {
        if (!flag(NaConfig.INSTANCE.getVideoGesturesShortSpeedLock().Bool())) {
            return false;
        }
        return rewinder == photoViewer.videoPlayerRewinder && rewinder.rewinding;
    }

    /**
     * 是否应该拦截一次左右切换。
     *
     * <p>两种情况拦截：正在倍速（切换会打断倍速），或者目标下标越界
     * （避免原生切到空白页）。
     *
     * @param delta 切换步长，正数向后、负数向前
     * @return true 表示调用方应直接返回、不执行切换
     */
    boolean shouldBlockSwitch(int delta) {
        if (!enabled()) {
            return false;
        }
        if (isRewinding()) {
            return true;
        }
        return !canSwitchMedia(delta);
    }

    /** 左右切换是否还有目标。 */
    private boolean canSwitchMedia(int delta) {
        int target = photoViewer.currentIndex + delta;
        if (!photoViewer.imagesArr.isEmpty()) {
            return target >= 0 && target < photoViewer.imagesArr.size();
        }
        if (!photoViewer.imagesArrLocations.isEmpty()) {
            return target >= 0 && target < photoViewer.imagesArrLocations.size();
        }
        // 其它来源（页面块、分组列表）不在这里判定，交给原生逻辑
        return true;
    }

    /**
     * 长视频倍速改用短视频逻辑（带位置跟随）。
     *
     * @param player 当前播放器
     * @param x      长按时的横坐标
     * @return true 表示已改走短视频倍速器，调用方不应再走原生长视频分支
     */
    boolean redirectLongRewind(VideoPlayer player, float x) {
        if (!flag(NaConfig.INSTANCE.getVideoGesturesLongShortLogic().Bool())
                || player == null || photoViewer.videoPlayerRewinder == null) {
            return false;
        }
        float startX = VideoGestureState.realLongPressX >= 0.0f
                ? VideoGestureState.realLongPressX : x;
        photoViewer.videoPlayerRewinder.startRewind(
                player, true, startX, photoViewer.currentVideoSpeed, photoViewer.seekSpeedDrawable);
        VideoGestureState.longRedirectActive = true;
        return true;
    }

    /** 长按重定向后抬手要取消短视频倍速器，否则会一直倍速。 */
    void releaseLongRedirect() {
        if (!VideoGestureState.longRedirectActive) {
            return;
        }
        VideoGestureState.longRedirectActive = false;
        if (photoViewer.videoPlayerRewinder != null) {
            photoViewer.videoPlayerRewinder.cancelRewind();
        }
    }

    /** 倍速进行中。 */
    private boolean isRewinding() {
        if (photoViewer.videoPlayerRewinder != null && photoViewer.videoPlayerRewinder.rewinding) {
            return true;
        }
        return photoViewer.longVideoPlayerRewinder != null
                && photoViewer.longVideoPlayerRewinder.rewindCount > 0;
    }

    // ---------------------------------------------------------------- 滑动应用

    private void applyBrightness(float deltaY) {
        Activity activity = photoViewer.parentActivity;
        if (VideoGestureState.startBrightness < 0.0f || activity == null) {
            return;
        }
        WindowManager.LayoutParams attributes = activity.getWindow().getAttributes();
        if (!VideoGestureState.brightnessChanged) {
            VideoGestureState.originalBrightness = attributes.screenBrightness;
            VideoGestureState.brightnessChanged = true;
            VideoGestureState.brightnessActivity = activity;
        }
        float target = VideoGestureState.clamp(
                VideoGestureState.startBrightness
                        + (-deltaY / AndroidUtilities.displaySize.y) * 0.8f,
                0.05f, 1.0f);
        attributes.screenBrightness = target;
        activity.getWindow().setAttributes(attributes);
        showMeter(VideoGestureOverlay.KIND_BRIGHTNESS, (target - 0.05f) / 0.95f);
    }

    /**
     * 是否跳过"放大填满屏幕"。
     *
     * @return true 表示保持完整显示
     */
    boolean shouldSkipScaleToFill() {
        return flag(NaConfig.INSTANCE.getVideoGesturesVideoFit().Bool()) && isVideo();
    }

    /** 还原手势改过的亮度。 */
    void restoreBrightness() {
        if (!VideoGestureState.brightnessChanged) {
            return;
        }
        try {
            Activity activity = photoViewer.parentActivity;
            if (activity == null) {
                activity = VideoGestureState.brightnessActivity;
            }
            if (activity != null) {
                WindowManager.LayoutParams attributes = activity.getWindow().getAttributes();
                attributes.screenBrightness = VideoGestureState.originalBrightness;
                activity.getWindow().setAttributes(attributes);
            }
        } catch (Throwable ignored) {
        } finally {
            VideoGestureState.brightnessChanged = false;
            VideoGestureState.originalBrightness = -1.0f;
            VideoGestureState.brightnessActivity = null;
        }
    }

    private void applyVolume(float deltaY) {
        AudioManager audio = audioManager();
        if (VideoGestureState.startVolume < 0 || audio == null) {
            return;
        }
        int target = (int) VideoGestureState.clamp(
                VideoGestureState.startVolume
                        + (-deltaY / AndroidUtilities.displaySize.y)
                        * VideoGestureState.maxVolume * 1.2f,
                0.0f, VideoGestureState.maxVolume);
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        showMeter(VideoGestureOverlay.KIND_VOLUME,
                VideoGestureState.maxVolume > 0
                        ? target / (float) VideoGestureState.maxVolume : 0.0f);
    }

    private void applySeek(float deltaX) {
        if (VideoGestureState.videoDuration <= 0 || photoViewer.videoPlayer == null) {
            return;
        }
        float seekScale = NaConfig.INSTANCE.getVideoGesturesSeekScale().Float();
        seekScale = VideoGestureState.clamp(seekScale, 0.1f, 8.0f);
        long target = VideoGestureState.clamp(
                VideoGestureState.startPosition
                        + (long) ((deltaX / AndroidUtilities.displaySize.x)
                        * VideoGestureState.videoDuration * seekScale),
                0L, VideoGestureState.videoDuration);
        VideoGestureState.lastSeekPos = target;
        long now = SystemClock.elapsedRealtime();
        if (now - VideoGestureState.lastSeekTime >= 50) {
            VideoGestureState.lastSeekTime = now;
            seekTo(target, true);
        }
        updateOverlay(formatTime(target) + " / " + formatTime(VideoGestureState.videoDuration));
        syncSeekbar(target, VideoGestureState.videoDuration);
    }

    private void syncSeekbar(long position, long duration) {
        if (duration <= 0 || photoViewer.videoPlayerSeekbar == null) {
            return;
        }
        photoViewer.videoPlayerSeekbar.setProgress(position / (float) duration);
        if (photoViewer.videoPlayerSeekbarView != null) {
            photoViewer.videoPlayerSeekbarView.invalidate();
        }
    }

    /** 调进度开始时暂停播放，结束后按原状态恢复。 */
    private void beginSeekPreview() {
        if (VideoGestureState.seekPreviewing) {
            return;
        }
        VideoGestureState.seekPreviewing = true;
        VideoGestureState.seekPhotoViewer = photoViewer;
        if (flag(NaConfig.INSTANCE.getVideoGesturesSeekControls().Bool())) {
            startSeekControls();
        }
        VideoPlayer player = photoViewer.videoPlayer;
        if (player == null) {
            return;
        }
        if (player.isPlaying()) {
            VideoGestureState.seekWasPlaying = true;
            player.pause();
        } else if (!photoViewer.manuallyPaused) {
            VideoGestureState.seekWasPlaying = true;
        }
    }

    /** 结束进度预览：恢复播放与控制栏。 */
    void restoreSeekPlayback() {
        if (!VideoGestureState.seekPreviewing) {
            return;
        }
        VideoGestureState.seekPreviewing = false;
        if (VideoGestureState.seekWasPlaying && photoViewer.videoPlayer != null) {
            photoViewer.videoPlayer.play();
        }
        if (flag(NaConfig.INSTANCE.getVideoGesturesSeekControls().Bool())) {
            stopSeekControls();
        }
        VideoGestureState.seekWasPlaying = false;
        VideoGestureState.seekPhotoViewer = null;
    }

    private void startSeekControls() {
        seekFieldVisible = photoViewer.videoPlayerControlVisible;
        seekBarProgress = photoViewer.videoPlayerControlFrameLayout != null
                ? photoViewer.videoPlayerControlFrameLayout.getProgress() : 1.0f;
        forceControlsVisible();
        if (seekControlsRunnable != null) {
            handler.removeCallbacks(seekControlsRunnable);
        }
        seekControlsRunnable = new Runnable() {
            @Override
            public void run() {
                if (VideoGestureState.seekPreviewing) {
                    forceControlsVisible();
                    handler.postDelayed(this, 250L);
                } else {
                    seekControlsRunnable = null;
                }
            }
        };
        handler.postDelayed(seekControlsRunnable, 250L);
    }

    private void stopSeekControls() {
        if (seekControlsRunnable != null) {
            handler.removeCallbacks(seekControlsRunnable);
            seekControlsRunnable = null;
        }
        if (photoViewer.videoPlayerControlFrameLayout != null) {
            photoViewer.videoPlayerControlFrameLayout.setProgress(seekBarProgress);
        }
        photoViewer.videoPlayerControlVisible = seekFieldVisible;
    }

    private void forceControlsVisible() {
        if (photoViewer.videoPlayerControlFrameLayout != null) {
            photoViewer.videoPlayerControlFrameLayout.setVisibility(View.VISIBLE);
            photoViewer.videoPlayerControlFrameLayout.setAlpha(1.0f);
            photoViewer.videoPlayerControlFrameLayout.setTranslationY(0.0f);
            photoViewer.videoPlayerControlFrameLayout.invalidate();
            photoViewer.videoPlayerControlFrameLayout.setProgress(1.0f);
        }
        photoViewer.videoPlayerControlVisible = true;
        photoViewer.setVideoPlayerControlVisible(true, false);
    }

    private float currentBrightness() {
        try {
            Activity activity = photoViewer.parentActivity;
            if (activity == null) {
                return -1.0f;
            }
            float value = activity.getWindow().getAttributes().screenBrightness;
            if (value >= 0.0f) {
                return value;
            }
            return Settings.System.getInt(activity.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, 128) / 255.0f;
        } catch (Throwable failure) {
            return -1.0f;
        }
    }

    private AudioManager audioManager() {
        Activity activity = photoViewer.parentActivity;
        if (activity == null) {
            return null;
        }
        return (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
    }

    /** 触点是否落在进度条上（此时不接管滑动）。 */
    private boolean isOnSeekBar(MotionEvent event) {
        View seekbar = photoViewer.videoPlayerSeekbarView;
        View controls = photoViewer.videoPlayerControlFrameLayout;
        if (seekbar == null || controls == null
                || controls.getVisibility() != View.VISIBLE
                || seekbar.getVisibility() != View.VISIBLE) {
            return false;
        }
        int[] location = new int[2];
        seekbar.getLocationOnScreen(location);
        float rawX = event.getRawX();
        float rawY = event.getRawY();
        int margin = AndroidUtilities.dp(24);
        if (rawY < location[1] - margin
                || rawY > location[1] + seekbar.getHeight() + margin) {
            return false;
        }
        return rawX >= location[0] && rawX <= location[0] + seekbar.getWidth();
    }

    private void cancelLongPress() {
        if (photoViewer.longPressRunnable != null) {
            AndroidUtilities.cancelRunOnUIThread(photoViewer.longPressRunnable);
        }
    }

    // ---------------------------------------------------------------- 播放器操作

    private long getCurrentPosition() {
        return photoViewer.videoPlayer != null
                ? Math.max(0L, photoViewer.videoPlayer.getCurrentPosition()) : 0L;
    }

    private long getDuration() {
        if (photoViewer.currentMessageObject != null) {
            double seconds = photoViewer.currentMessageObject.getDuration();
            long millis = (long) (seconds * 1000.0d);
            if (millis > 0) {
                return millis;
            }
        }
        return photoViewer.videoPlayer != null
                ? Math.max(0L, photoViewer.videoPlayer.getDuration()) : 0L;
    }

    private void seekTo(long position, boolean fast) {
        if (photoViewer.videoPlayer != null) {
            photoViewer.videoPlayer.seekTo(position, fast);
        }
    }

    private void vibrate(int millis) {
        Activity activity = photoViewer.parentActivity;
        if (activity == null) {
            return;
        }
        try {
            android.os.Vibrator vibrator =
                    (android.os.Vibrator) activity.getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(millis, -1));
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 浮层

    void showOverlay(String text) {
        VideoGestureOverlay overlay = attachOverlay();
        if (overlay == null) {
            return;
        }
        overlay.showText(text);
        keepOverlay();
    }

    private void showMeter(int kind, float progress) {
        VideoGestureOverlay overlay = attachOverlay();
        if (overlay == null) {
            return;
        }
        overlay.showMeter(kind, progress);
        keepOverlay();
    }

    private void updateOverlay(String text) {
        showOverlay(text);
    }

    private void keepOverlay() {
        handler.removeCallbacks(hideOverlayRunnable);
        handler.postDelayed(hideOverlayRunnable, HIDE_OVERLAY_DELAY_MS);
    }

    private VideoGestureOverlay attachOverlay() {
        try {
            if (photoViewer.containerView == null) {
                return null;
            }
            Context context = photoViewer.containerView.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            if (VideoGestureState.overlay == null) {
                VideoGestureState.overlay = new VideoGestureOverlay(context, density);
                GradientDrawable background = new GradientDrawable();
                background.setColor(0xCC000000);
                background.setCornerRadius(density * 12.0f);
                VideoGestureState.overlay.setBackground(background);
            }
            VideoGestureOverlay overlay = VideoGestureState.overlay;
            if (overlay.getParent() != photoViewer.containerView) {
                ViewParent parent = overlay.getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(overlay);
                }
                photoViewer.containerView.addView(overlay, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            }
            overlay.setTranslationY(-photoViewer.containerView.getHeight() * 0.22f);
            return overlay;
        } catch (Throwable failure) {
            return null;
        }
    }

    void removeOverlay() {
        try {
            if (VideoGestureState.overlay != null
                    && VideoGestureState.overlay.getParent() != null) {
                ((ViewGroup) VideoGestureState.overlay.getParent())
                        .removeView(VideoGestureState.overlay);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 切换按钮

    private void ensureToggleSync() {
        toggleSyncIdle = 0;
        handler.removeCallbacks(toggleSyncRunnable);
        handler.postDelayed(toggleSyncRunnable, 200L);
    }

    /**
     * 控制栏进度变化时同步右下角按钮。
     *
     * <p>由 {@code VideoPlayerControlFrameLayout.onProgressChanged} 调用，
     * 因此按钮的显示、淡入淡出、可点状态都跟着进度条走，和原生控件一致。
     *
     * @param progress 0 完全隐藏，1 完全显示
     */
    void onControlsProgressChanged(float progress) {
        if (!masterEnabled() || !NaConfig.INSTANCE.getVideoGesturesGestureButton().Bool()
                || !isVideo()) {
            removeToggleButton();
            return;
        }
        if (progress <= 0.01f) {
            // 完全隐藏时移出视图树，避免残影
            removeToggleButton();
            return;
        }
        updateToggleButton();
        VideoGestureOverlay.ToggleView button = VideoGestureState.toggleButton;
        if (button != null) {
            button.setAlpha(progress);
            button.setClickable(progress >= 0.6f);
        }
    }

    /** 维护右下角的"手势/原生"切换按钮。 */
    void updateToggleButton() {
        try {
            if (!masterEnabled() || !NaConfig.INSTANCE.getVideoGesturesGestureButton().Bool() || !isVideo()) {
                removeToggleButton();
                return;
            }
            VideoGestureState.togglePhotoViewer = photoViewer;
            View host = photoViewer.containerView instanceof ViewGroup
                    ? photoViewer.containerView : photoViewer.videoPlayerControlFrameLayout;
            if (!(host instanceof ViewGroup)) {
                removeToggleButton();
                return;
            }
            View durationView = findDurationView();
            float progress = photoViewer.videoPlayerControlFrameLayout != null
                    ? photoViewer.videoPlayerControlFrameLayout.getProgress() : 1.0f;
            boolean durationVisible = durationView != null
                    && durationView.getVisibility() == View.VISIBLE
                    && isTimeText(durationView)
                    && durationView.isShown()
                    && durationView.getAlpha() > 0.1f;
            if (progress <= 0.01f && !durationVisible) {
                removeToggleButton();
                return;
            }
            Context context = host.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            if (VideoGestureState.toggleButton == null) {
                VideoGestureOverlay.ToggleView button =
                        new VideoGestureOverlay.ToggleView(context, density);
                button.setOnToggle(() -> toggleGestureMode());
                VideoGestureState.toggleButton = button;
            }
            int size = AndroidUtilities.dp(40);
            ViewGroup group = (ViewGroup) host;
            if (VideoGestureState.toggleButton.getParent() != group) {
                ViewParent parent = VideoGestureState.toggleButton.getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(VideoGestureState.toggleButton);
                }
                group.addView(VideoGestureState.toggleButton, new FrameLayout.LayoutParams(
                        size, size, Gravity.BOTTOM | Gravity.END));
            }
            if (durationView == null || durationView.getWidth() == 0
                    || durationView.getHeight() == 0
                    || host.getWidth() <= 0 || host.getHeight() <= 0) {
                scheduleToggleRetry();
                return;
            }
            FrameLayout.LayoutParams params = placeNearDuration(host, durationView, size);
            VideoGestureState.toggleButton.setLayoutParams(params);
            VideoGestureState.toggleButton.setVisibility(View.VISIBLE);
            VideoGestureState.toggleButton.setActiveMode(!VideoGestureState.sessionPaused);
            VideoGestureState.toggleButton.setAlpha(1.0f);
            VideoGestureState.toggleButton.setClickable(true);
            VideoGestureState.toggleButton.setFocusable(false);
        } catch (Throwable ignored) {
        }
    }

    /** 计算按钮位置：贴着时长文字右侧，并限制在可见区域内。 */
    private FrameLayout.LayoutParams placeNearDuration(View host, View durationView, int size) {
        int[] durationLocation = new int[2];
        int[] hostLocation = new int[2];
        durationView.getLocationOnScreen(durationLocation);
        host.getLocationOnScreen(hostLocation);
        int paddingLeft = host.getPaddingLeft();
        int paddingTop = host.getPaddingTop();
        int paddingRight = host.getPaddingRight();
        int paddingBottom = host.getPaddingBottom();
        Rect visible = new Rect();
        host.getWindowVisibleDisplayFrame(visible);
        int left;
        int right;
        int top;
        int bottom;
        if (visible.width() >= size && visible.height() >= size) {
            left = (visible.left - hostLocation[0]) - paddingLeft;
            right = ((visible.right - hostLocation[0]) - paddingLeft) - size;
            top = (visible.top - hostLocation[1]) - paddingTop;
            bottom = ((visible.bottom - hostLocation[1]) - paddingTop) - size;
        } else {
            right = ((host.getWidth() - paddingLeft) - paddingRight) - size;
            bottom = ((host.getHeight() - paddingTop) - paddingBottom) - size;
            left = 0;
            top = 0;
        }
        left = Math.max(left, 0);
        top = Math.max(top, 0);
        right = Math.max(right, left);
        bottom = Math.max(bottom, top);
        int x = right - AndroidUtilities.dp(10);
        int y = (((durationLocation[1] - hostLocation[1]) - paddingTop) - size)
                - AndroidUtilities.dp(8);
        x = Math.min(Math.max(x, left), right);
        y = Math.min(Math.max(y, top), bottom);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                size, size, Gravity.TOP | Gravity.START);
        params.leftMargin = x;
        params.topMargin = y;
        return params;
    }

    private void scheduleToggleRetry() {
        if (toggleRetryRunnable != null) {
            handler.removeCallbacks(toggleRetryRunnable);
        }
        toggleRetryRunnable = this::updateToggleButton;
        handler.postDelayed(toggleRetryRunnable, 60L);
    }

    void removeToggleButton() {
        try {
            if (VideoGestureState.toggleButton != null
                    && VideoGestureState.toggleButton.getParent() != null) {
                ((ViewGroup) VideoGestureState.toggleButton.getParent())
                        .removeView(VideoGestureState.toggleButton);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 判断按下点是否落在切换按钮上，是则直接切换并消费事件。 */
    private boolean consumeTogglePress(MotionEvent event) {
        View button = VideoGestureState.toggleButton;
        if (!masterEnabled() || !NaConfig.INSTANCE.getVideoGesturesGestureButton().Bool()
                || button == null || button.getParent() == null
                || button.getVisibility() != View.VISIBLE
                || !isVideo() || button.getAlpha() < 0.6f) {
            return false;
        }
        int[] location = new int[2];
        button.getLocationOnScreen(location);
        int width = button.getWidth();
        int height = button.getHeight();
        if (width <= 0 || height <= 0) {
            return false;
        }
        float x = event.getX();
        float y = event.getY();
        if (x < location[0] || x > location[0] + width
                || y < location[1] || y > location[1] + height) {
            return false;
        }
        if (SystemClock.elapsedRealtime() - VideoGestureState.lastToggleAt < 400L) {
            return true;
        }
        toggleGestureMode();
        return true;
    }

    /** 在"启用手势"和"交还原生"之间切换。 */
    private void toggleGestureMode() {
        // 只切换本次会话的临时状态，不改动设置里的总开关
        VideoGestureState.sessionPaused = !VideoGestureState.sessionPaused;
        VideoGestureState.lastToggleAt = SystemClock.elapsedRealtime();
        if (VideoGestureState.toggleButton != null) {
            VideoGestureState.toggleButton.setActiveMode(!VideoGestureState.sessionPaused);
        }
        // 切到暂停时把正在进行的预览收尾，避免残留
        if (VideoGestureState.sessionPaused) {
            restoreBrightness();
            restoreSeekPlayback();
            removeOverlay();
            VideoGestureState.reset();
        }
        vibrate(30);
    }

    /** 找显示时长的那个文本控件。 */
    private View findDurationView() {
        if (photoViewer.videoPlayerSeekbarView != null) {
            ViewParent parent = photoViewer.videoPlayerSeekbarView.getParent();
            if (parent instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) parent;
                for (int i = group.getChildCount() - 1; i >= 0; i--) {
                    View child = group.getChildAt(i);
                    if (child != photoViewer.videoPlayerSeekbarView
                            && child.getVisibility() == View.VISIBLE && isTimeText(child)) {
                        return child;
                    }
                }
            }
        }
        View found = findTimeTextView(photoViewer.videoPlayerControlFrameLayout);
        if (found != null) {
            return found;
        }
        return findTimeTextView(photoViewer.containerView);
    }

    /** 递归找最靠右下、内容是时间的文本控件。 */
    private View findTimeTextView(View view) {
        if (!(view instanceof ViewGroup)) {
            return null;
        }
        ViewGroup group = (ViewGroup) view;
        View best = null;
        long bestScore = -1L;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE) {
                continue;
            }
            View candidate = isTimeText(child) ? child : findTimeTextView(child);
            if (candidate == null) {
                continue;
            }
            long score = ((long) (candidate.getTop() + candidate.getHeight()) * 1000000L)
                    + candidate.getLeft() + candidate.getWidth();
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    /** 内容形如 "01:23" / "1:02:03" 的控件。 */
    private boolean isTimeText(View view) {
        if (!(view instanceof TextView)) {
            return false;
        }
        CharSequence text = ((TextView) view).getText();
        if (text == null) {
            return false;
        }
        String trimmed = text.toString().trim();
        return trimmed.length() >= 3 && trimmed.length() <= 17
                && trimmed.indexOf(':') >= 0 && trimmed.matches("[0-9:/ ]+");
    }

    // ---------------------------------------------------------------- 生命周期

    /** 播放器关闭时清理所有残留。 */
    void cleanup() {
        try {
            handler.removeCallbacks(hideOverlayRunnable);
            handler.removeCallbacks(toggleSyncRunnable);
            if (seekControlsRunnable != null) {
                handler.removeCallbacks(seekControlsRunnable);
                seekControlsRunnable = null;
            }
            if (toggleRetryRunnable != null) {
                handler.removeCallbacks(toggleRetryRunnable);
                toggleRetryRunnable = null;
            }
            toggleSyncIdle = 25;
            removeToggleButton();
            if (VideoGestureState.toggleButton != null) {
                VideoGestureState.toggleButton.setOnToggle(null);
            }
            VideoGestureState.toggleButton = null;
            VideoGestureState.togglePhotoViewer = null;
            restoreBrightness();
            restoreSeekPlayback();
            removeOverlay();
            VideoGestureState.overlay = null;
        } catch (Throwable ignored) {
        }
        VideoGestureState.longRedirectActive = false;
        VideoGestureState.realLongPressX = -1.0f;
        VideoGestureState.reset();
    }

    /** 把毫秒格式化成 mm:ss 或 h:mm:ss。 */
    static String formatTime(long millis) {
        long seconds = millis / 1000L;
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long remaining = seconds % 60L;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remaining);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, remaining);
    }
}
