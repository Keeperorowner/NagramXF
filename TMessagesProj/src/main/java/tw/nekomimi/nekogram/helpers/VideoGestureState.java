package tw.nekomimi.nekogram.helpers;

import android.app.Activity;
import android.widget.FrameLayout;

/**
 * 视频手势的一次触摸内的临时状态。
 *
 * <p>手指按下时写入，抬起时由 {@link #reset()} 清空。开关本身不缓存，每次都从
 * {@link VideoGesturesHelper} 读配置，保证设置改动立即生效。
 */
public final class VideoGestureState {

    public static final int MODE_NONE = 0;
    public static final int MODE_BRIGHTNESS = 1;
    public static final int MODE_VOLUME = 2;
    public static final int MODE_SEEK = 3;
    public static final int MODE_BLOCK = 4;
    public static final int MODE_SWITCH = 5;

    /** 是否处于一次有效滑动中。 */
    public static boolean active;
    /** 本次触摸是否已经移动过（决定抬手时是否吃掉事件）。 */
    public static boolean moved;
    public static int mode = MODE_NONE;

    public static float downX;
    public static float downY;
    public static float startBrightness = -1.0f;
    public static int startVolume = -1;
    public static int maxVolume = MODE_BRIGHTNESS;
    public static long startPosition;
    public static long videoDuration;
    public static long lastSeekPos = -1L;
    public static long lastSeekTime;

    /** 上下滑动切换的方向，避免每次移动都刷新浮层文字。 */
    public static int switchDir = MODE_NONE;
    public static float switchThreshold;

    /** 调进度期间是否在预览（此时可暂停播放并常显控制栏）。 */
    public static boolean seekPreviewing;
    public static boolean seekWasPlaying;
    public static Object seekPhotoViewer;

    /** 长按倍速重定向到短视频逻辑后，抬手需要取消倍速。 */
    public static boolean longRedirectActive;
    /** 长按发生时的真实横坐标，用于"任意区域正向倍速"。 */
    public static float realLongPressX = -1.0f;
    /** 长按前被临时复位的缩放值，长按结束后还原。 */
    public static float savedScale;

    /** 亮度是否被本次手势改过，需要还原。 */
    public static boolean brightnessChanged;
    public static float originalBrightness = -1.0f;
    public static Activity brightnessActivity;

    /** 手势浮层与右下角切换按钮（跨 PhotoViewer 复用同一个实例）。 */
    public static VideoGestureOverlay overlay;
    public static VideoGestureOverlay.ToggleView toggleButton;
    public static Object togglePhotoViewer;
    public static long lastToggleAt;

    /**
     * 本次会话是否被右下角按钮临时切到"原生手势"。
     *
     * <p>只在内存里，不写入设置：按钮是快速临时切换，重启应用或重开播放器即恢复。
     * 设置里的总开关才是持久化的开关。
     */
    public static boolean sessionPaused;

    private VideoGestureState() {
    }

    /** 清空一次触摸的所有临时量。 */
    public static void reset() {
        active = false;
        moved = false;
        mode = MODE_NONE;
        startBrightness = -1.0f;
        startVolume = -1;
        startPosition = 0L;
        videoDuration = 0L;
        lastSeekPos = -1L;
        lastSeekTime = 0L;
        switchDir = MODE_NONE;
        switchThreshold = 0.0f;
    }

    public static float clamp(float value, float min, float max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }

    public static long clamp(long value, long min, long max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }
}
