package com.exteragram.messenger.plugins.ui.components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.exteragram.messenger.plugins.ui.PluginSettingsTranslation;
import com.google.android.material.loadingindicator.LoadingIndicator;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedFloat;
import org.telegram.ui.Components.CubicBezierInterpolator;

/** Displays the shared translation state in the settings header. */
public class PluginTranslateButton extends View implements NotificationCenter.NotificationCenterDelegate {
    private static final int INDICATOR_SIZE_DP = 18;
    private static final int TRANSITION_TRAVEL_DP = 10;
    private static final int LOADING_TRANSITION_MS = 320;
    private static final int ICON_TRANSITION_MS = 250;

    private final Theme.ResourcesProvider resourcesProvider;
    private final Drawable translateIcon;
    private final Drawable originalIcon;
    private final LoadingIndicator loadingIndicator;
    private final Drawable progressDrawable;
    private final AnimatedFloat progressVisibility = new AnimatedFloat(this, LOADING_TRANSITION_MS, CubicBezierInterpolator.EASE_OUT_QUINT);
    private final AnimatedFloat iconTransition = new AnimatedFloat(1f, this, 0, ICON_TRANSITION_MS, CubicBezierInterpolator.EASE_OUT_QUINT);

    private PluginSettingsTranslation translation;
    private boolean loading;
    private boolean resetState;
    private boolean showingOriginalIcon;
    private boolean failed;
    private int iconColor;
    private int errorColor;
    private int filterColor;
    private PorterDuffColorFilter iconFilter;

    public PluginTranslateButton(Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        translateIcon = loadIcon(R.drawable.msg_translate);
        originalIcon = loadIcon(R.drawable.photo_undo2);
        loadingIndicator = new LoadingIndicator(context);
        loadingIndicator.setIndicatorSize(AndroidUtilities.dp(INDICATOR_SIZE_DP));
        loadingIndicator.setContainerColor(Color.TRANSPARENT);
        progressDrawable = loadingIndicator.getDrawable();
        progressDrawable.setVisible(false, false);
        progressDrawable.setCallback(this);
        setClickable(false);
        setFocusable(false);
        updateColors();
    }

    private Drawable loadIcon(int resourceId) {
        Drawable drawable = ContextCompat.getDrawable(getContext(), resourceId);
        return drawable == null ? null : drawable.mutate();
    }

    public void setTranslation(PluginSettingsTranslation translation) {
        this.translation = translation;
        updateState();
    }

    public void updateState() {
        final boolean enabled = translation != null && translation.getEnabled();
        loading = enabled && translation.isLoading();
        resetState = enabled && !loading;
        if (!loading && showingOriginalIcon != resetState) {
            showingOriginalIcon = resetState;
            iconTransition.force(isAttachedToWindow() ? 0f : 1f);
        }
        invalidate();
    }

    public boolean isLoading() {
        return loading;
    }

    public void setFailed(boolean failed) {
        if (this.failed != failed) {
            this.failed = failed;
            invalidate();
        }
    }

    /** True when the entry offers to show the original text. */
    public boolean isResetState() {
        return resetState;
    }

    public boolean isEntryVisible() {
        return translation != null && (translation.getEnabled() || !translation.isKnownSameLanguage());
    }

    public void updateColors() {
        iconColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        errorColor = Theme.getColor(Theme.key_text_RedRegular, resourcesProvider);
        loadingIndicator.setIndicatorColor(iconColor);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float progressAlpha = progressVisibility.set(loading);
        final int travel = AndroidUtilities.dp(TRANSITION_TRAVEL_DP);
        if (progressAlpha < 1f) {
            final float iconAlpha = 1f - progressAlpha;
            final float iconScale = AndroidUtilities.lerp(1f, .6f, progressAlpha);
            final float swap = iconTransition.set(1f);
            final Drawable currentIcon = showingOriginalIcon ? originalIcon : translateIcon;
            final Drawable outgoingIcon = showingOriginalIcon ? translateIcon : originalIcon;
            final int color = failed && !loading ? errorColor : iconColor;
            if (iconFilter == null || filterColor != color) {
                iconFilter = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
                filterColor = color;
            }
            final int save = canvas.save();
            canvas.translate(0, -travel * progressAlpha);
            drawIcon(canvas, outgoingIcon, iconAlpha * (1f - swap), iconScale * AndroidUtilities.lerp(1f, .4f, swap));
            drawIcon(canvas, currentIcon, iconAlpha * swap, iconScale * AndroidUtilities.lerp(.4f, 1f, swap));
            canvas.restoreToCount(save);
        }
        if (progressAlpha > 0f && canShowProgress()) {
            final int size = loadingIndicator.getIndicatorSize();
            final int left = (getWidth() - size) / 2;
            final int top = (getHeight() - size) / 2 + (int) (travel * (1f - progressAlpha));
            progressDrawable.setBounds(left, top, left + size, top + size);
            progressDrawable.setAlpha((int) (255 * progressAlpha));
            if (!progressDrawable.isVisible()) {
                progressDrawable.setVisible(true, false);
            }
            progressDrawable.draw(canvas);
        } else {
            stopProgress();
        }
    }

    private boolean canShowProgress() {
        return isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown();
    }

    private void stopProgress() {
        if (progressDrawable != null && progressDrawable.isVisible()) {
            progressDrawable.setVisible(false, false);
        }
    }

    @Override
    protected boolean verifyDrawable(@NonNull Drawable who) {
        return who == progressDrawable || super.verifyDrawable(who);
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            stopProgress();
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) {
            stopProgress();
        }
    }

    private void drawIcon(Canvas canvas, @Nullable Drawable icon, float alpha, float scale) {
        if (icon == null || alpha <= 0f) {
            return;
        }
        final int width = icon.getIntrinsicWidth();
        final int height = icon.getIntrinsicHeight();
        final int left = (getWidth() - width) / 2;
        final int top = (getHeight() - height) / 2;
        icon.setBounds(left, top, left + width, top + height);
        icon.setAlpha((int) (255 * alpha));
        icon.setColorFilter(iconFilter);
        final int save = canvas.save();
        canvas.scale(scale, scale, getWidth() / 2f, getHeight() / 2f);
        icon.draw(canvas);
        canvas.restoreToCount(save);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        updateColors();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopProgress();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onDetachedFromWindow();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme) {
            updateColors();
        }
    }
}
