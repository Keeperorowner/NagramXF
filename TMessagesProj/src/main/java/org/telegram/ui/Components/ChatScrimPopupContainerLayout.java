package org.telegram.ui.Components;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;

import java.util.ArrayList;
import java.util.List;

public class ChatScrimPopupContainerLayout extends LinearLayout {
    private float bottomViewReactionsOffset;
    private float bottomViewYOffset;
    private final List<FrameLayout> bottomViews = new ArrayList<>();
    private float currentPopupAlpha = 1.0f;
    private float expandSize;
    private float lastReactionsTransitionProgress;
    private int maxHeight;
    private float popupLayoutLeftOffset;
    private ActionBarPopupWindow.ActionBarPopupWindowLayout popupWindowLayout;
    private float progressToSwipeBack;
    private ReactionsContainerLayout reactionsLayout;

    public ChatScrimPopupContainerLayout(Context context) {
        super(context);
        setOrientation(VERTICAL);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        updateBottomViewPosition();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        final int constrainedHeightSpec = maxHeight > 0 && heightMode != MeasureSpec.EXACTLY
                ? MeasureSpec.makeMeasureSpec(heightMode == MeasureSpec.AT_MOST
                        ? Math.min(maxHeight, MeasureSpec.getSize(heightMeasureSpec)) : maxHeight, MeasureSpec.AT_MOST)
                : heightMeasureSpec;
        if (popupWindowLayout == null) {
            super.onMeasure(widthMeasureSpec, constrainedHeightSpec);
            return;
        }

        final boolean popupVisible = popupWindowLayout.getVisibility() != View.GONE;
        final LayoutParams popupParams = (LayoutParams) popupWindowLayout.getLayoutParams();
        final int popupMargins = popupParams.leftMargin + popupParams.rightMargin;
        final boolean tooSmall;
        if (popupVisible && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST) {
            // The caller may retry with a wider limit if the menu does not fit.
            popupWindowLayout.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), constrainedHeightSpec);
            tooSmall = popupWindowLayout.getMeasuredWidth() + popupMargins + getPaddingLeft() + getPaddingRight()
                    > MeasureSpec.getSize(widthMeasureSpec);
        } else {
            tooSmall = false;
        }
        if (reactionsLayout != null) {
            reactionsLayout.getLayoutParams().width = LayoutHelper.WRAP_CONTENT;
            ((LayoutParams) reactionsLayout.getLayoutParams()).rightMargin = 0;
        }

        int adjustedWidthSpec = widthMeasureSpec;
        super.onMeasure(adjustedWidthSpec, constrainedHeightSpec);
        final int fallbackPopupWidth = AndroidUtilities.dp(220);
        final int fallbackForegroundWidth = AndroidUtilities.dp(204);
        int popupWidth = popupVisible ? popupWindowLayout.getMeasuredWidth() : fallbackPopupWidth;
        int maxWidth = Math.max(reactionsLayout != null ? reactionsLayout.getMeasuredWidth() : 0,
                popupWidth + popupMargins);
        if (popupVisible && popupWindowLayout.getSwipeBack() != null) {
            maxWidth = Math.max(maxWidth, popupWindowLayout.getSwipeBack().getMeasuredWidth());
        }
        if (reactionsLayout != null && reactionsLayout.showCustomEmojiReaction()) {
            final int widthMode = MeasureSpec.getMode(widthMeasureSpec);
            final int widthLimit = MeasureSpec.getSize(widthMeasureSpec);
            final int adjustedWidth = maxWidth + getPaddingLeft() + getPaddingRight();
            adjustedWidthSpec = MeasureSpec.makeMeasureSpec(widthMode == MeasureSpec.EXACTLY ? widthLimit
                    : widthMode == MeasureSpec.AT_MOST ? Math.min(adjustedWidth, widthLimit) : adjustedWidth,
                    MeasureSpec.EXACTLY);
        }

        boolean needsRemeasure = adjustedWidthSpec != widthMeasureSpec;
        int foregroundWidth = popupVisible
                ? (popupWindowLayout.getSwipeBack() != null ? popupWindowLayout.getSwipeBack() : popupWindowLayout).getChildAt(0).getMeasuredWidth()
                : fallbackForegroundWidth;
        if (reactionsLayout != null) {
            reactionsLayout.measureHint();
            int totalWidth = reactionsLayout.getTotalWidth();
            int maxReactionsLayoutWidth = foregroundWidth + AndroidUtilities.dp(16) + AndroidUtilities.dp(16) + AndroidUtilities.dp(36);
            int hintTextWidth = reactionsLayout.getHintTextWidth();
            if (hintTextWidth > maxReactionsLayoutWidth) {
                maxReactionsLayoutWidth = hintTextWidth;
            } else if (maxReactionsLayoutWidth > maxWidth) {
                maxReactionsLayoutWidth = maxWidth;
            }
            reactionsLayout.bigCircleOffset = AndroidUtilities.dp(36);
            if (reactionsLayout.showCustomEmojiReaction()) {
                if (reactionsLayout.getLayoutParams().width != totalWidth) {
                    reactionsLayout.getLayoutParams().width = totalWidth;
                    needsRemeasure = true;
                }
                reactionsLayout.bigCircleOffset = Math.max(totalWidth - foregroundWidth - AndroidUtilities.dp(36), AndroidUtilities.dp(36));
            } else if (totalWidth > maxReactionsLayoutWidth) {
                int maxFullCount = ((maxReactionsLayoutWidth - AndroidUtilities.dp(16)) / AndroidUtilities.dp(36)) + 1;
                int newWidth = maxFullCount * AndroidUtilities.dp(36) + AndroidUtilities.dp(8);
                if (hintTextWidth + AndroidUtilities.dp(24) > newWidth) {
                    newWidth = hintTextWidth + AndroidUtilities.dp(24);
                }
                if (newWidth <= totalWidth && maxFullCount != reactionsLayout.getItemsCount()) {
                    totalWidth = newWidth;
                }
                if (reactionsLayout.getLayoutParams().width != totalWidth) {
                    reactionsLayout.getLayoutParams().width = totalWidth;
                    needsRemeasure = true;
                }
            } else if (reactionsLayout.getLayoutParams().width != LayoutHelper.WRAP_CONTENT) {
                reactionsLayout.getLayoutParams().width = LayoutHelper.WRAP_CONTENT;
                needsRemeasure = true;
            }

            if (reactionsLayout.getMeasuredWidth() != maxWidth || !reactionsLayout.showCustomEmojiReaction()) {
                int widthDiff = popupVisible && popupWindowLayout.getSwipeBack() != null ? popupWindowLayout.getSwipeBack().getMeasuredWidth() - popupWindowLayout.getSwipeBack().getChildAt(0).getMeasuredWidth() : 0;
                if (reactionsLayout.getLayoutParams().width != LayoutHelper.WRAP_CONTENT && reactionsLayout.getLayoutParams().width + widthDiff > maxWidth) {
                    widthDiff = maxWidth - reactionsLayout.getLayoutParams().width + AndroidUtilities.dp(8);
                }
                if (widthDiff < 0) {
                    widthDiff = 0;
                }
                LinearLayout.LayoutParams reactionsParams = (LinearLayout.LayoutParams) reactionsLayout.getLayoutParams();
                if (reactionsParams.rightMargin != widthDiff) {
                    reactionsParams.rightMargin = widthDiff;
                    needsRemeasure = true;
                }
                popupLayoutLeftOffset = 0.0f;
            } else {
                float offset = (maxWidth - foregroundWidth) * 0.25f;
                popupLayoutLeftOffset = offset;
                reactionsLayout.bigCircleOffset -= (int) offset;
                if (reactionsLayout.bigCircleOffset < AndroidUtilities.dp(36)) {
                    popupLayoutLeftOffset = 0.0f;
                    reactionsLayout.bigCircleOffset = AndroidUtilities.dp(36);
                }
            }
        }

        int swipeBackWidthDiff = popupVisible && popupWindowLayout.getSwipeBack() != null ? popupWindowLayout.getSwipeBack().getMeasuredWidth() - foregroundWidth : 0;
        int safeSwipeBackWidthDiff = Math.max(0, swipeBackWidthDiff);
        for (FrameLayout view : bottomViews) {
            if (view == null) {
                continue;
            }
            LinearLayout.LayoutParams layoutParams = (LinearLayout.LayoutParams) view.getLayoutParams();
            int newWidth;
            if ((reactionsLayout == null || !reactionsLayout.showCustomEmojiReaction()) && view.getTag(R.id.fit_width_tag) == null) {
                newWidth = LayoutHelper.MATCH_PARENT;
            } else {
                newWidth = foregroundWidth + AndroidUtilities.dp(16);
                if (popupWidth > 0 && newWidth > popupWidth) {
                    newWidth = popupWidth;
                }
            }
            int newSideMargin = popupWindowLayout.getSwipeBack() != null ? AndroidUtilities.dp(36) + safeSwipeBackWidthDiff : AndroidUtilities.dp(36);
            int currentSideMargin = LocaleController.isRTL ? layoutParams.leftMargin : layoutParams.rightMargin;
            if (layoutParams.width != newWidth || currentSideMargin != newSideMargin) {
                layoutParams.width = newWidth;
                if (LocaleController.isRTL) {
                    layoutParams.leftMargin = newSideMargin;
                } else {
                    layoutParams.rightMargin = newSideMargin;
                }
                needsRemeasure = true;
            }
            if (progressToSwipeBack > 0.0f) {
                view.setAlpha((1.0f - progressToSwipeBack) * ((reactionsLayout == null || reactionsLayout.getItemsCount() <= 0 || reactionsLayout.getVisibility() != VISIBLE) ? 1.0f : lastReactionsTransitionProgress) * currentPopupAlpha);
            }
        }

        updatePopupTranslation();
        if (needsRemeasure) {
            super.onMeasure(adjustedWidthSpec, constrainedHeightSpec);
        }
        if (tooSmall) {
            setMeasuredDimension(getMeasuredWidthAndState() | MEASURED_STATE_TOO_SMALL, getMeasuredHeightAndState());
        }
    }

    private void updatePopupTranslation() {
        float translationX = (1.0f - progressToSwipeBack) * popupLayoutLeftOffset;
        popupWindowLayout.setTranslationX(translationX);
        float bottomAlpha = (reactionsLayout == null || reactionsLayout.getItemsCount() <= 0 || reactionsLayout.getVisibility() != VISIBLE) ? 1.0f : lastReactionsTransitionProgress;
        for (FrameLayout view : bottomViews) {
            if (view != null) {
                view.setTranslationX(translationX);
                view.setAlpha((1.0f - progressToSwipeBack) * bottomAlpha * currentPopupAlpha);
            }
        }
    }

    public void applyViewBottom(FrameLayout bottomView) {
        if (bottomView != null) {
            bottomViews.add(bottomView);
            if (popupWindowLayout != null) {
                updateBottomOffset();
            }
        }
    }

    public void setReactionsLayout(ReactionsContainerLayout reactionsLayout) {
        this.reactionsLayout = reactionsLayout;
        if (reactionsLayout != null) {
            reactionsLayout.setChatScrimView(this);
        }
    }

    private void updateBottomOffset() {
        bottomViewYOffset = popupWindowLayout.getVisibility() == View.GONE
                ? 0
                : popupWindowLayout.getVisibleHeight() - popupWindowLayout.getMeasuredHeight();
        updateBottomViewPosition();
    }

    public void setPopupWindowLayout(ActionBarPopupWindow.ActionBarPopupWindowLayout popupWindowLayout) {
        this.popupWindowLayout = popupWindowLayout;
        popupWindowLayout.setOnSizeChangedListener(this::updateBottomOffset);
        if (popupWindowLayout.getSwipeBack() != null) {
            popupWindowLayout.getSwipeBack().addOnSwipeBackProgressListener((layout, toProgress, progress) -> {
                float bottomAlpha = (reactionsLayout == null || reactionsLayout.getItemsCount() <= 0 || reactionsLayout.getVisibility() != VISIBLE) ? 1.0f : lastReactionsTransitionProgress;
                for (FrameLayout view : bottomViews) {
                    if (view != null) {
                        view.setAlpha((1.0f - progress) * bottomAlpha * currentPopupAlpha);
                    }
                }
                progressToSwipeBack = progress;
                updatePopupTranslation();
            });
        }
    }

    private void updateBottomViewPosition() {
        float bottomAlpha = (reactionsLayout == null || reactionsLayout.getItemsCount() <= 0 || reactionsLayout.getVisibility() != VISIBLE) ? 1.0f : lastReactionsTransitionProgress;
        for (FrameLayout view : bottomViews) {
            if (view == null) {
                continue;
            }
            if (bottomAlpha < 1.0f && view.getMeasuredHeight() > 0) {
                bottomViewReactionsOffset = -view.getMeasuredHeight() * (1.0f - bottomAlpha);
            } else {
                bottomViewReactionsOffset = 0.0f;
            }
            float alpha = bottomAlpha < 1.0f ? bottomAlpha : 1.0f;
            if (progressToSwipeBack > 0.0f) {
                alpha *= 1.0f - progressToSwipeBack;
            }
            view.setAlpha(alpha * currentPopupAlpha);
            view.setTranslationY(bottomViewYOffset + expandSize + bottomViewReactionsOffset);
        }
    }

    public void setMaxHeight(int maxHeight) {
        if (this.maxHeight != maxHeight) {
            this.maxHeight = maxHeight;
            requestLayout();
        }
    }

    public void setExpandSize(float expandSize) {
        popupWindowLayout.setTranslationY(expandSize);
        this.expandSize = expandSize;
        updateBottomViewPosition();
    }

    public void setPopupAlpha(float alpha) {
        currentPopupAlpha = alpha;
        popupWindowLayout.setAlpha(alpha);
        for (FrameLayout view : bottomViews) {
            if (view != null) {
                view.setAlpha(alpha);
            }
        }
    }

    public void setReactionsTransitionProgress(float progress) {
        lastReactionsTransitionProgress = progress;
        popupWindowLayout.setReactionsTransitionProgress(progress);
        float visibleProgress = reactionsLayout == null || reactionsLayout.getItemsCount() <= 0 ? 1.0f : progress;
        for (FrameLayout view : bottomViews) {
            if (view != null) {
                if (progressToSwipeBack == 0.0f) {
                    view.setAlpha(visibleProgress);
                }
                float scale = visibleProgress * 0.5f + 0.5f;
                view.setPivotX(view.getMeasuredWidth());
                view.setPivotY(0.0f);
                view.setScaleX(scale);
                view.setScaleY(scale);
            }
        }
        updateBottomViewPosition();
    }
}
