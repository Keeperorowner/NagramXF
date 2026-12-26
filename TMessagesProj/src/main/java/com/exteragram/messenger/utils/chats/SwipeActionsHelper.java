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
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble.VisibleReaction;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import tw.nekomimi.nekogram.NekoConfig;
import xyz.nextalone.nagram.NaConfig;

public class SwipeActionsHelper implements View.OnAttachStateChangeListener {
    private static final float ACTIVATE_THRESHOLD_DP = 50f;
    private static final float FIRST_STEP_DP = 44f;
    private static final float NEXT_STEP_DP = 36f;

    private final View parent;
    private final Theme.ResourcesProvider resourcesProvider;
    private final int currentAccount;
    private final List<SwipeAction> actions = new ArrayList<>();
    private final Map<SwipeAction, Drawable> iconCache = new EnumMap<>(SwipeAction.class);
    private ImageReceiver reactionImage;
    private AnimatedEmojiDrawable animatedReaction;
    private boolean reactionPrepared;

    private float animatedIndex;
    private float animatedStep;
    private int selectedIndex;
    private float lastX, lastY;
    private float driftX, driftY;
    private float anchorY;
    private boolean scrubActive;
    private boolean activated;
    private boolean stepped;
    private int direction;

    private final SpringAnimation indexSpring;
    private final SpringAnimation stepSpring;

    public SwipeActionsHelper(View parent, Theme.ResourcesProvider resourcesProvider) {
        this(parent, resourcesProvider, UserConfig.selectedAccount);
    }

    public SwipeActionsHelper(View parent, Theme.ResourcesProvider resourcesProvider, int currentAccount) {
        this.parent = parent;
        this.resourcesProvider = resourcesProvider;
        this.currentAccount = currentAccount;
        parent.addOnAttachStateChangeListener(this);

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
        stop();
        if (available != null) {
            actions.addAll(available);
        }
    }

    public void start(List<SwipeAction> available, float centerY) {
        start(available);
        // A fast move can arrive before the first draw of the action bubbles.
        direction = chooseDirection(centerY);
    }

    public void stop() {
        actions.clear();
        selectedIndex = 0;
        animatedIndex = 0f;
        animatedStep = 0f;
        scrubActive = false;
        activated = false;
        stepped = false;
        direction = 0;
        indexSpring.cancel();
        stepSpring.cancel();
        releaseReaction();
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
        if (parent.isAttachedToWindow()) {
            indexSpring.setStartValue(animatedIndex);
            indexSpring.animateToFinalPosition(selectedIndex);
        } else {
            animatedIndex = selectedIndex;
        }
        parent.invalidate();
    }

    public void update(float translationX, float touchX, float touchY) {
        if (actions.size() < 2) {
            return;
        }
        if (Math.abs(translationX) < AndroidUtilities.dp(ACTIVATE_THRESHOLD_DP)) {
            if (activated) {
                activated = false;
                scrubActive = false;
                animateStepTo(0f);
            }
            return;
        }
        if (!activated) {
            activated = true;
            lastX = touchX;
            lastY = touchY;
            driftX = driftY = 0f;
            animateStepTo(1f);
            return;
        }

        if (!scrubActive) {
            // Only count travel after the finger turns from swiping to vertical scrubbing.
            driftX = driftX * 0.7f + Math.abs(touchX - lastX) * 0.3f;
            driftY = driftY * 0.7f + Math.abs(touchY - lastY) * 0.3f;
            lastX = touchX;
            lastY = touchY;
            if (driftY >= AndroidUtilities.dp(0.5f) && driftY > driftX * 1.5f) {
                scrubActive = true;
                anchorY = touchY;
            }
            return;
        }

        float dy = touchY - anchorY;
        if (Math.abs(dy) < AndroidUtilities.dp(stepped ? NEXT_STEP_DP : FIRST_STEP_DP)) {
            return;
        }
        // Consume the whole sample, including overshoot at either end of a non-looping list.
        anchorY = touchY;
        stepped = true;
        int move = dy > 0 ? 1 : -1;
        if ((direction < 0) != NaConfig.INSTANCE.getSwipeActionsReversed().Bool()) {
            move = -move;
        }
        int previous = selectedIndex;
        int next = previous + move;
        if (NaConfig.INSTANCE.getSwipeActionsLoop().Bool()) {
            next = (next + actions.size()) % actions.size();
        }
        select(next);
        if (selectedIndex != previous && !NekoConfig.disableVibration.Bool()) {
            try {
                parent.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Exception ignored) {
            }
        }
    }

    private int chooseDirection(float centerY) {
        float needed = AndroidUtilities.dp(44f) + Math.max(0, actions.size() - 2) * AndroidUtilities.dp(38f);
        float below = parent.getHeight() - centerY;
        return (below >= needed || below >= centerY) ? 1 : -1;
    }

    private void animateStepTo(float target) {
        if (!parent.isAttachedToWindow()) {
            animatedStep = target;
            return;
        }
        stepSpring.setStartValue(animatedStep);
        stepSpring.animateToFinalPosition(target);
    }

    public void draw(Canvas canvas, float translationX, boolean isOut, float centerY, float bubbleRight) {
        if (actions.isEmpty() || translationX >= 0f) {
            releaseReaction();
            return;
        }
        float absTx = Math.abs(translationX);
        float progress = Math.min(1f, absTx / AndroidUtilities.dp(ACTIVATE_THRESHOLD_DP));
        if (progress <= 0.01f) {
            releaseReaction();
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

        boolean reactionVisible = false;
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
            SwipeAction action = actions.get(i);
            reactionVisible |= action == SwipeAction.REACTION;
            drawBubble(canvas, action, cx, centerY + yOffset, halfSize, scale, alpha, i == selectedIndex);
        }
        if (!reactionVisible) {
            releaseReaction();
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

        if (action == SwipeAction.REACTION && drawReaction(canvas, cx, cy, scale, alpha)) {
            canvas.restore();
            return;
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

    private void prepareReaction() {
        reactionPrepared = true;
        MediaDataController media = MediaDataController.getInstance(currentAccount);
        VisibleReaction reaction = VisibleReaction.fromEmojicon(media.getDoubleTapReaction());
        if (reaction.documentId != 0) {
            animatedReaction = new AnimatedEmojiDrawable(AnimatedEmojiDrawable.CACHE_TYPE_ALERT_PREVIEW, currentAccount, reaction.documentId);
            animatedReaction.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_chat_serviceText, resourcesProvider), PorterDuff.Mode.SRC_IN));
            animatedReaction.addView(parent);
            return;
        }
        TLRPC.TL_availableReaction available = media.getReactionsMap().get(reaction.emojicon);
        if (available == null || available.center_icon == null && available.static_icon == null) {
            return;
        }
        reactionImage = new ImageReceiver(parent);
        reactionImage.setCurrentAccount(currentAccount);
        reactionImage.setAllowLoadingOnAttachedOnly(true);
        reactionImage.setAspectFit(true);
        reactionImage.onAttachedToWindow();
        boolean hasCenter = available.center_icon != null;
        reactionImage.setImage(ImageLocation.getForDocument(hasCenter ? available.center_icon : available.static_icon),
                hasCenter ? "40_40_lastreactframe" : "40_40", null, "webp", available, 1);
    }

    private boolean drawReaction(Canvas canvas, float cx, float cy, float scale, float alpha) {
        if (!parent.isAttachedToWindow()) {
            return false;
        }
        if (!reactionPrepared) {
            prepareReaction();
        }
        ImageReceiver image = animatedReaction != null ? animatedReaction.getImageReceiver() : reactionImage;
        if (image == null) {
            return false;
        }
        float size = AndroidUtilities.dp(21) * scale;
        image.setImageCoords(cx - size / 2f, cy - size / 2f, size, size);
        image.setAlpha(alpha);
        return image.hasImageLoaded() && image.draw(canvas);
    }

    private void releaseReaction() {
        if (reactionImage != null) {
            reactionImage.onDetachedFromWindow();
            reactionImage.setParentView(null);
            reactionImage = null;
        }
        if (animatedReaction != null) {
            animatedReaction.removeView(parent);
            animatedReaction = null;
        }
        reactionPrepared = false;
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

    @Override
    public void onViewAttachedToWindow(View view) {
    }

    @Override
    public void onViewDetachedFromWindow(View view) {
        stop();
    }

    public void detach() {
        parent.removeOnAttachStateChangeListener(this);
        stop();
    }
}
