package com.exteragram.messenger.utils.chats;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.View;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import tw.nekomimi.nekogram.NekoConfig;
import xyz.nextalone.nagram.NaConfig;

public class SwipeActionsHelper {
    private static final float ACTIVATE_THRESHOLD_DP = 50f;
    private static final float STEP_DISTANCE_DP = 32f;

    private final View parent;
    private final Theme.ResourcesProvider resourcesProvider;
    private final List<SwipeAction> actions = new ArrayList<>();
    private final Map<SwipeAction, Drawable> iconCache = new EnumMap<>(SwipeAction.class);

    private float animatedIndex;
    private float animatedStep;
    private int selectedIndex;
    private float anchorY;
    private boolean scrubActive;
    private boolean activated;
    private int direction;

    private final SpringAnimation indexSpring;
    private final SpringAnimation stepSpring;
    private boolean detached;

    public SwipeActionsHelper(View parent, Theme.ResourcesProvider resourcesProvider) {
        this.parent = parent;
        this.resourcesProvider = resourcesProvider;

        FloatValueHolder indexHolder = new FloatValueHolder(0f);
        indexSpring = new SpringAnimation(indexHolder);
        SpringForce indexForce = new SpringForce(0f);
        indexForce.setStiffness(420f);
        indexForce.setDampingRatio(0.85f);
        indexSpring.setSpring(indexForce);
        indexSpring.setMinimumVisibleChange(0.005f);
        indexSpring.addUpdateListener((animation, value, velocity) -> {
            animatedIndex = value;
            parent.invalidate();
        });

        FloatValueHolder stepHolder = new FloatValueHolder(0f);
        stepSpring = new SpringAnimation(stepHolder);
        SpringForce stepForce = new SpringForce(0f);
        stepForce.setStiffness(320f);
        stepForce.setDampingRatio(0.9f);
        stepSpring.setSpring(stepForce);
        stepSpring.setMinimumVisibleChange(0.005f);
        stepSpring.addUpdateListener((animation, value, velocity) -> {
            animatedStep = value;
            parent.invalidate();
        });
    }

    public void start(List<SwipeAction> available) {
        actions.clear();
        if (available != null) {
            actions.addAll(available);
        }
        selectedIndex = 0;
        animatedIndex = 0f;
        animatedStep = 0f;
        scrubActive = false;
        activated = false;
        direction = 0;
        indexSpring.cancel();
        stepSpring.cancel();
    }

    public int size() {
        return actions.size();
    }

    public SwipeAction getSelected() {
        if (actions.isEmpty()) {
            return null;
        }
        int idx = Math.max(0, Math.min(selectedIndex, actions.size() - 1));
        return actions.get(idx);
    }

    public void select(int index) {
        if (actions.isEmpty()) {
            return;
        }
        int clamped = Math.max(0, Math.min(index, actions.size() - 1));
        if (clamped == selectedIndex) {
            return;
        }
        selectedIndex = clamped;
        if (!detached) {
            indexSpring.setStartValue(animatedIndex);
            indexSpring.animateToFinalPosition(selectedIndex);
        } else {
            animatedIndex = selectedIndex;
        }
        parent.invalidate();
    }

    public void update(float translationX, float touchX, float touchY) {
        if (actions.isEmpty()) {
            return;
        }
        float absTx = Math.abs(translationX);
        boolean nowActivated = absTx >= AndroidUtilities.dp(ACTIVATE_THRESHOLD_DP);
        if (nowActivated && !activated) {
            activated = true;
            anchorY = touchY;
            scrubActive = actions.size() > 1;
            animateStepTo(scrubActive ? 1f : 0f);
        } else if (!nowActivated && activated) {
            activated = false;
            scrubActive = false;
            animateStepTo(0f);
        }

        if (scrubActive && actions.size() > 1) {
            int dir = direction != 0 ? direction : 1;
            float dy = (touchY - anchorY) * dir * (NaConfig.INSTANCE.getSwipeActionsReversed().Bool() ? -1 : 1);
            float stepPx = AndroidUtilities.dp(STEP_DISTANCE_DP);
            int steps = (int) (dy / stepPx);
            if (steps != 0) {
                int count = actions.size();
                int nextIndex;
                if (NaConfig.INSTANCE.getSwipeActionsLoop().Bool()) {
                    nextIndex = ((selectedIndex + steps) % count + count) % count;
                } else {
                    nextIndex = Math.max(0, Math.min(count - 1, selectedIndex + steps));
                }
                if (nextIndex != selectedIndex) {
                    selectedIndex = nextIndex;
                    anchorY = touchY;
                    if (!NekoConfig.disableVibration.Bool()) {
                        try {
                            parent.performHapticFeedback(
                                    HapticFeedbackConstants.CLOCK_TICK,
                                    HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
                            );
                        } catch (Exception ignored) {
                        }
                    }
                    if (!detached) {
                        indexSpring.setStartValue(animatedIndex);
                        indexSpring.animateToFinalPosition(selectedIndex);
                    } else {
                        animatedIndex = selectedIndex;
                    }
                }
            }
        }
    }

    private int chooseDirection(float centerY) {
        float needed = AndroidUtilities.dp(44f) + Math.max(0, actions.size() - 2) * AndroidUtilities.dp(38f);
        float below = parent.getHeight() - centerY;
        return (below >= needed || below >= centerY) ? 1 : -1;
    }

    private void animateStepTo(float target) {
        if (detached) {
            animatedStep = target;
            return;
        }
        stepSpring.setStartValue(animatedStep);
        stepSpring.animateToFinalPosition(target);
    }

    public void draw(Canvas canvas, float translationX, boolean isOut, float centerY, float bubbleRight) {
        if (actions.isEmpty() || translationX >= 0f) {
            return;
        }
        float absTx = Math.abs(translationX);
        float progress = Math.min(1f, absTx / AndroidUtilities.dp(ACTIVATE_THRESHOLD_DP));
        if (progress <= 0.01f) {
            return;
        }

        float sizePx = AndroidUtilities.dp(33);
        float halfSize = sizePx / 2f;
        float cx;
        if (isOut) {
            cx = parent.getMeasuredWidth() - AndroidUtilities.dp(24) + (1f - progress) * AndroidUtilities.dp(16);
        } else {
            cx = Math.min(
                    parent.getMeasuredWidth() - AndroidUtilities.dp(24),
                    bubbleRight + AndroidUtilities.dp(24)
            );
        }

        if (direction == 0) {
            direction = chooseDirection(centerY);
        }

        int count = actions.size();
        float spread = actions.size() > 1 ? animatedStep : 0f;
        float spacing = AndroidUtilities.dp(38) * spread;

        for (int i = 0; i < count; i++) {
            float delta = i - animatedIndex;
            if (Math.abs(delta) > 2.2f) {
                continue;
            }
            if (spread <= 0.01f && i != selectedIndex) {
                continue;
            }
            float yOffset = delta * spacing * direction;
            float dist = Math.abs(delta);
            float scale = progress * (1f - Math.min(1f, dist) * 0.25f);
            float alpha = progress * (i == selectedIndex ? 1f : Math.max(0f, (1f - dist * 0.45f) * spread));
            if (alpha <= 0.02f || scale <= 0.05f) {
                continue;
            }
            drawBubble(canvas, actions.get(i), cx, centerY + yOffset, halfSize, scale, alpha, i == selectedIndex);
        }
    }

    private void drawBubble(Canvas canvas, SwipeAction action, float cx, float cy, float radius, float scale, float alpha, boolean selected) {
        int alphaInt = Math.max(0, Math.min(255, (int) (alpha * 255f)));
        float r = radius * scale;

        canvas.save();
        Paint bgPaint = Theme.getThemePaint(Theme.key_paint_chatActionBackground, resourcesProvider);
        if (bgPaint != null) {
            int oldAlpha = bgPaint.getAlpha();
            bgPaint.setAlpha((int) (oldAlpha * alpha));
            canvas.drawCircle(cx, cy, r, bgPaint);
            bgPaint.setAlpha(oldAlpha);
            boolean hasGradient = resourcesProvider != null ? resourcesProvider.hasGradientService() : Theme.hasGradientService();
            if (hasGradient && Theme.chat_actionBackgroundGradientDarkenPaint != null) {
                int oldDarkAlpha = Theme.chat_actionBackgroundGradientDarkenPaint.getAlpha();
                Theme.chat_actionBackgroundGradientDarkenPaint.setAlpha((int) (oldDarkAlpha * alpha));
                canvas.drawCircle(cx, cy, r, Theme.chat_actionBackgroundGradientDarkenPaint);
                Theme.chat_actionBackgroundGradientDarkenPaint.setAlpha(oldDarkAlpha);
            }
        }

        Drawable icon = getIcon(action);
        if (icon != null) {
            int iconColor = Theme.getColor(Theme.key_chat_serviceText, resourcesProvider);
            if (!selected) {
                iconColor = ColorUtils.setAlphaComponent(iconColor, (int) (alpha * 210f));
            }
            icon.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
            icon.setAlpha(alphaInt);
            int iconSize = (int) (AndroidUtilities.dp(19) * scale);
            int halfIcon = iconSize / 2;
            icon.setBounds((int) (cx - halfIcon), (int) (cy - halfIcon), (int) (cx + halfIcon), (int) (cy + halfIcon));
            icon.draw(canvas);
        }
        canvas.restore();
    }

    private Drawable getIcon(SwipeAction action) {
        Drawable cached = iconCache.get(action);
        if (cached != null) {
            return cached;
        }
        Drawable d = ContextCompat.getDrawable(parent.getContext(), action.iconRes);
        if (d != null) {
            d = d.mutate();
            iconCache.put(action, d);
        }
        return d;
    }

    public void detach() {
        detached = true;
        indexSpring.cancel();
        stepSpring.cancel();
    }
}
