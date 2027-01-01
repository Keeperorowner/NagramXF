package com.exteragram.messenger.preferences.chats.components;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import com.exteragram.messenger.utils.chats.SwipeAction;
import com.exteragram.messenger.utils.chats.SwipeActionsHelper;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.BackgroundGradientDrawable;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;

import java.util.ArrayList;
import java.util.List;

import xyz.nextalone.nagram.NaConfig;

@SuppressLint("ViewConstructor")
public class SwipeActionsCell extends LinearLayout {
    private static final float SLIDE_OFFSET_DP = -64f;
    private static final long STEP_DELAY_MS = 850L;
    private static final long HOLD_END_MS = 650L;
    private static final long RESTART_DELAY_MS = 700L;

    private final Drawable monetBackgroundDrawable;
    private final Drawable shadowDrawable;
    private final ChatMessageCell cell;
    private final SwipeActionsHelper helper;
    private final List<SwipeAction> actions = new ArrayList<>();

    private Drawable backgroundDrawable;
    private BackgroundGradientDrawable.Disposable backgroundGradientDisposable;
    private float slideOffset;
    private int currentStep;
    private ValueAnimator slideAnimator;
    private boolean attached;

    private final Runnable stepRunnable = this::advanceStep;
    private final Runnable finishRunnable = this::finishCycle;
    private final Runnable restartRunnable = this::startCycle;

    public SwipeActionsCell(Context context) {
        super(context);
        setWillNotDraw(false);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(0, AndroidUtilities.dp(20), 0, AndroidUtilities.dp(20));

        monetBackgroundDrawable = new ColorDrawable(Theme.getColor(Theme.key_windowBackgroundGray));
        shadowDrawable = Theme.getThemedDrawable(context, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow);
        int currentAccount = UserConfig.selectedAccount;
        helper = new SwipeActionsHelper(this, null, currentAccount);
        int now = (int) (System.currentTimeMillis() / 1000);
        String quoteText = LocaleController.getString(R.string.SwipeActionsPreviewQuote);

        TLRPC.TL_message replyMessage = new TLRPC.TL_message();
        replyMessage.message = quoteText;
        replyMessage.date = now - 180;
        replyMessage.dialog_id = 1;
        replyMessage.flags = 257;
        replyMessage.id = 1;
        replyMessage.from_id = new TLGen_Peer_peerUser();
        replyMessage.from_id.user_id = UserConfig.getInstance(currentAccount).getClientUserId();
        replyMessage.media = new TLRPC.TL_messageMediaEmpty();
        replyMessage.out = true;
        replyMessage.peer_id = new TLGen_Peer_peerUser();
        replyMessage.peer_id.user_id = 1;
        MessageObject replyMessageObject = new MessageObject(currentAccount, replyMessage, true, false);
        replyMessageObject.skipAyuFiltering = true;

        TLRPC.TL_message message = new TLRPC.TL_message();
        message.message = LocaleController.getString(R.string.SwipeActionsPreviewMessage);
        message.date = now - 60;
        message.dialog_id = 1;
        message.flags = 257 | 8;
        message.id = 2;
        message.from_id = new TLGen_Peer_peerUser();
        message.from_id.user_id = 1;
        message.media = new TLRPC.TL_messageMediaEmpty();
        message.out = false;
        message.peer_id = new TLGen_Peer_peerUser();
        message.peer_id.user_id = UserConfig.getInstance(currentAccount).getClientUserId();
        message.reply_to = new TLRPC.TL_messageReplyHeader();
        message.reply_to.flags = 16 | 64 | 1024;
        message.reply_to.reply_to_msg_id = 1;
        message.reply_to.quote = true;
        message.reply_to.quote_text = quoteText;

        MessageObject messageObject = new MessageObject(currentAccount, message, true, false);
        messageObject.skipAyuFiltering = true;
        messageObject.customReplyName = LocaleController.getString(R.string.SwipeActionsPreviewAuthor);
        messageObject.replyMessageObject = replyMessageObject;
        cell = new ChatMessageCell(context, currentAccount);
        cell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {});
        cell.isChat = false;
        cell.setFullyDraw(true);
        cell.setMessageObject(messageObject, null, false, false, false);
        addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        updateActions();
    }

    public void updateActions() {
        actions.clear();
        actions.addAll(SwipeAction.enabled());
        if (attached) {
            restartCycle();
        } else {
            slideOffset = 0f;
            cell.setTranslationX(0f);
            invalidate();
        }
    }

    private void restartCycle() {
        cancelCycle();
        slideOffset = 0f;
        cell.setTranslationX(0f);
        currentStep = 0;
        invalidate();
        if (!actions.isEmpty()) {
            postDelayed(restartRunnable, 350L);
        }
    }

    private void cancelCycle() {
        removeCallbacks(stepRunnable);
        removeCallbacks(finishRunnable);
        removeCallbacks(restartRunnable);
        if (slideAnimator != null) {
            slideAnimator.cancel();
            slideAnimator = null;
        }
        helper.stop();
    }

    private void startCycle() {
        if (!attached || actions.isEmpty()) {
            return;
        }
        currentStep = 0;
        helper.start(actions, cell.getTop() + cell.getMeasuredHeight() / 2f);
        animateSlideTo(AndroidUtilities.dp(SLIDE_OFFSET_DP), 320L, () -> {
            if (!attached || actions.isEmpty()) {
                return;
            }
            if (actions.size() > 1) {
                postDelayed(stepRunnable, STEP_DELAY_MS);
            } else {
                postDelayed(finishRunnable, HOLD_END_MS);
            }
        });
    }

    private void advanceStep() {
        if (!attached || actions.isEmpty()) {
            return;
        }
        int next = currentStep + 1;
        if (next < actions.size()) {
            currentStep = next;
            helper.select(currentStep);
            postDelayed(stepRunnable, STEP_DELAY_MS);
        } else if (NaConfig.INSTANCE.getSwipeActionsLoop().Bool() && actions.size() > 1 && currentStep < actions.size()) {
            currentStep = actions.size();
            helper.select(0);
            postDelayed(finishRunnable, HOLD_END_MS);
        } else {
            postDelayed(finishRunnable, HOLD_END_MS);
        }
    }

    private void finishCycle() {
        if (!attached) {
            return;
        }
        animateSlideTo(0f, 240L, () -> {
            helper.stop();
            if (attached && !actions.isEmpty()) {
                postDelayed(restartRunnable, RESTART_DELAY_MS);
            }
        });
    }

    private void animateSlideTo(float target, long duration, Runnable onEnd) {
        if (slideAnimator != null) {
            slideAnimator.cancel();
        }
        final float start = slideOffset;
        slideAnimator = ValueAnimator.ofFloat(start, target);
        slideAnimator.setDuration(duration);
        slideAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        slideAnimator.addUpdateListener(anim -> {
            slideOffset = (float) anim.getAnimatedValue();
            cell.setTranslationX(slideOffset);
            helper.update(slideOffset, 0f, 0f);
            invalidate();
        });
        slideAnimator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                slideAnimator = null;
                if (!cancelled && onEnd != null) {
                    onEnd.run();
                }
            }
        });
        slideAnimator.start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        restartCycle();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        attached = false;
        cancelCycle();
        if (backgroundGradientDisposable != null) {
            backgroundGradientDisposable.dispose();
            backgroundGradientDisposable = null;
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        );
        int desiredHeight = Math.max(getMeasuredHeight(), AndroidUtilities.dp(186));
        if (desiredHeight != getMeasuredHeight()) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(desiredHeight, MeasureSpec.EXACTLY)
            );
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        boolean isMonetTheme = Theme.getActiveTheme() != null && Theme.getActiveTheme().isMonet();
        Drawable newBackground = isMonetTheme ? monetBackgroundDrawable : Theme.getCachedWallpaperNonBlocking();
        if (newBackground != backgroundDrawable && newBackground != null) {
            if (backgroundGradientDisposable != null) {
                backgroundGradientDisposable.dispose();
                backgroundGradientDisposable = null;
            }
            backgroundDrawable = newBackground;
        }
        Drawable drawable = backgroundDrawable != null ? backgroundDrawable : monetBackgroundDrawable;
        drawable.setAlpha(drawable == monetBackgroundDrawable ? 150 : 255);
        if (drawable instanceof ColorDrawable || drawable instanceof GradientDrawable || drawable instanceof MotionBackgroundDrawable) {
            drawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
            if (drawable instanceof BackgroundGradientDrawable) {
                backgroundGradientDisposable = ((BackgroundGradientDrawable) drawable).drawExactBoundsSize(canvas, this);
            } else {
                drawable.draw(canvas);
            }
        } else if (drawable instanceof BitmapDrawable) {
            BitmapDrawable bitmapDrawable = (BitmapDrawable) drawable;
            if (bitmapDrawable.getTileModeX() == Shader.TileMode.REPEAT) {
                canvas.save();
                float scale = 2.0f / AndroidUtilities.density;
                canvas.scale(scale, scale);
                drawable.setBounds(0, 0, (int) Math.ceil(getMeasuredWidth() / scale), (int) Math.ceil(getMeasuredHeight() / scale));
            } else {
                int viewHeight = getMeasuredHeight();
                float scaleX = (float) getMeasuredWidth() / (float) drawable.getIntrinsicWidth();
                float scaleY = (float) viewHeight / (float) drawable.getIntrinsicHeight();
                float scale = Math.max(scaleX, scaleY);
                int width = (int) Math.ceil(drawable.getIntrinsicWidth() * scale);
                int height = (int) Math.ceil(drawable.getIntrinsicHeight() * scale);
                int x = (getMeasuredWidth() - width) / 2;
                int y = (viewHeight - height) / 2;
                canvas.save();
                canvas.clipRect(0, 0, width, getMeasuredHeight());
                drawable.setBounds(x, y, x + width, y + height);
            }
            drawable.draw(canvas);
            canvas.restore();
        } else {
            monetBackgroundDrawable.setAlpha(150);
            monetBackgroundDrawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
            monetBackgroundDrawable.draw(canvas);
        }

        if (shadowDrawable != null) {
            shadowDrawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
            shadowDrawable.draw(canvas);
        }
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        super.dispatchDraw(canvas);
        if (slideOffset < 0f && !actions.isEmpty()) {
            float centerY = cell.getTop() + cell.getMeasuredHeight() / 2f;
            float bubbleRight = cell.getBackgroundDrawableRight() + slideOffset;
            helper.draw(canvas, slideOffset, false, centerY, bubbleRight);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        return false;
    }
}
