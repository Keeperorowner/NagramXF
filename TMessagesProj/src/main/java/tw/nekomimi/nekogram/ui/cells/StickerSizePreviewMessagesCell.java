package tw.nekomimi.nekogram.ui.cells;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.BackgroundGradientDrawable;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;
import org.telegram.ui.Stories.recorder.HintView2;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.helpers.MessageHelper;

@SuppressLint("ViewConstructor")
public class StickerSizePreviewMessagesCell extends LinearLayout {

    private BackgroundGradientDrawable.Disposable backgroundGradientDisposable;
    private BackgroundGradientDrawable.Disposable oldBackgroundGradientDisposable;
    private Drawable backgroundDrawable;
    private Drawable oldBackgroundDrawable;

    private final FrameLayout fragmentView;
    private final INavigationLayout parentLayout;
    private final ChatMessageCell[] cells = new ChatMessageCell[2];
    private final MessageObject[] messageObjects = new MessageObject[2];
    private final Drawable monetBackgroundDrawable;
    private final Drawable shadowDrawable;

    private boolean isInvalidating;

    private int progress = -1;
    private final Runnable cancelProgress = () -> {
        progress = -1;
        for (ChatMessageCell cell : cells) {
            if (cell != null) {
                cell.invalidate();
            }
        }
    };

    public StickerSizePreviewMessagesCell(Context context, BaseFragment fragment) {
        super(context);

        var resourcesProvider = fragment.getResourceProvider();
        fragmentView = (FrameLayout) fragment.getFragmentView();
        parentLayout = fragment.getParentLayout();

        setWillNotDraw(false);
        setOrientation(LinearLayout.VERTICAL);
        setPadding(0, dp(11), 0, dp(11));

        monetBackgroundDrawable = new ColorDrawable(Theme.getColor(Theme.key_windowBackgroundGray, resourcesProvider));
        shadowDrawable = Theme.getThemedDrawable(context, R.drawable.greydivider_bottom, Theme.getColor(Theme.key_windowBackgroundGrayShadow, resourcesProvider));

        int date = (int) (System.currentTimeMillis() / 1000) - 60 * 60;
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.date = date + 10;
        message.dialog_id = 1;
        message.flags = 257;
        message.from_id = new TLGen_Peer_peerUser();
        message.from_id.user_id = UserConfig.getInstance(UserConfig.selectedAccount).getClientUserId();
        message.id = 1;
        message.media = new TLRPC.TL_messageMediaDocument();
        message.media.flags = 1;
        message.media.document = new TLRPC.TL_document();
        message.media.document.mime_type = "image/webp";
        message.media.document.file_reference = new byte[0];
        message.media.document.access_hash = 0;
        message.media.document.date = date;
        TLRPC.TL_documentAttributeSticker attributeSticker = new TLRPC.TL_documentAttributeSticker();
        attributeSticker.alt = "🐱";
        message.media.document.attributes.add(attributeSticker);
        TLRPC.TL_documentAttributeImageSize attributeImageSize = new TLRPC.TL_documentAttributeImageSize();
        attributeImageSize.h = 512;
        attributeImageSize.w = 512;
        message.media.document.attributes.add(attributeImageSize);
        message.message = "";
        message.out = true;
        message.peer_id = new TLGen_Peer_peerUser();
        message.peer_id.user_id = 0;
        messageObjects[0] = new MessageObject(UserConfig.selectedAccount, message, true, false);
        messageObjects[0].useCustomPhoto = true;
        messageObjects[0].skipAyuFiltering = true;

        message = new TLRPC.TL_message();
        message.message = getString(R.string.StickerSizeDialogMessageReplyTo);
        message.date = date + 1270;
        message.dialog_id = -1;
        message.flags = 259;
        message.id = 2;
        message.media = new TLRPC.TL_messageMediaEmpty();
        message.out = false;
        message.peer_id = new TLGen_Peer_peerUser();
        message.peer_id.user_id = 1;
        messageObjects[0].customReplyName = getString(R.string.StickerSizeDialogName);
        messageObjects[0].replyMessageObject = new MessageObject(UserConfig.selectedAccount, message, true, false);
        messageObjects[0].replyMessageObject.skipAyuFiltering = true;

        message = new TLRPC.TL_message();
        message.message = NekoConfig.stickerSize.Float() < 9 ? getString(R.string.StickerSizeDialogMessageSmallOne) : getString(R.string.StickerSizeDialogMessageBigOne);
        message.date = date + 1270;
        message.dialog_id = -1;
        message.flags = 259;
        message.id = 3;
        message.reply_to = new TLRPC.TL_messageReplyHeader();
        message.reply_to.flags |= 16;
        message.reply_to.reply_to_msg_id = 2;
        message.media = new TLRPC.TL_messageMediaEmpty();
        message.out = false;
        message.peer_id = new TLGen_Peer_peerUser();
        message.peer_id.user_id = 1;
        messageObjects[1] = new MessageObject(UserConfig.selectedAccount, message, true, false);
        messageObjects[1].skipAyuFiltering = true;
        messageObjects[1].replyMessageObject = messageObjects[0];

        // Give the sample opaque corners so the same clipping as in chat is visible in the preview.
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        options.inMutable = true;
        Bitmap sample = BitmapFactory.decodeResource(getResources(), R.drawable.sticker, options);
        if (sample != null) {
            new Canvas(sample).drawColor(Theme.getColor(Theme.key_chat_outBubble, resourcesProvider) | 0xff000000, PorterDuff.Mode.DST_OVER);
        }
        BitmapDrawable sticker = sample == null ? null : new BitmapDrawable(getResources(), sample);
        for (int a = 0; a < cells.length; a++) {
            cells[a] = new ChatMessageCell(context, UserConfig.selectedAccount, false, null, resourcesProvider) {
                @Override protected Drawable getStickerPreviewDrawable() {
                    return sticker != null ? sticker : super.getStickerPreviewDrawable();
                }
            };
            cells[a].setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {

                @Override
                public boolean canPerformActions() {
                    return true;
                }

                @Override
                public void didPressImage(ChatMessageCell cell, float x, float y, boolean fullPreview) {
                    BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.Nya), resourcesProvider).show();
                }

                @Override
                public void didPressTime(ChatMessageCell cell) {
                    showTimeHint(cell);
                }

                @Override
                public void didPressReplyMessage(ChatMessageCell cell, int id, float x, float y, boolean longpress) {
                    progress = 0;
                    cell.invalidate();
                    AndroidUtilities.cancelRunOnUIThread(cancelProgress);
                    AndroidUtilities.runOnUIThread(cancelProgress, 5000L);
                }

                @Override
                public boolean isProgressLoading(ChatMessageCell cell, int type) {
                    return type == progress;
                }
            });
            cells[a].isChat = false;
            cells[a].setFullyDraw(true);
            cells[a].setMessageObject(messageObjects[a], null, false, false, false);
            addView(cells[a], LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
    }

    private HintView2 timeHint;

    private void showTimeHint(ChatMessageCell cell) {
        if (cell == null || cell.timeLayout == null || cell.getMessageObject() == null ||
                cell.getMessageObject().messageOwner == null ||
                (NekoConfig.hideTimeForSticker.Bool() && cell.getMessageObject().isAnyKindOfSticker())
        ) {
            return;
        }
        if (timeHint != null) {
            var hint = timeHint;
            hint.setOnHiddenListener(() -> fragmentView.removeView(hint));
            hint.hide();
            timeHint = null;
        }
        timeHint = new HintView2(getContext(), HintView2.DIRECTION_BOTTOM)
                .setMultilineText(true)
                .setDuration(2000);

        timeHint.setText(MessageHelper.getTimeHintText(cell.getMessageObject()));
        timeHint.setMaxWidthPx(fragmentView.getMeasuredWidth());
        timeHint.bringToFront();
        fragmentView.addView(timeHint, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 120, Gravity.TOP | Gravity.FILL_HORIZONTAL, 16, 0, 16, 0));
        fragmentView.post(() -> {
            var loc = new int[2];
            cell.getLocationInWindow(loc);
            timeHint.setTranslationY(loc[1] - timeHint.getTop() - ActionBar.getCurrentActionBarHeight() - AndroidUtilities.statusBarHeight - dp(120) + cell.getTimeY());
            timeHint.setJointPx(0, -dp(16) + loc[0] + cell.timeX + cell.timeWidth - cell.timeTextWidth / 2f + cell.signWidth / 2f);
            timeHint.show();
        });
    }

    @Override
    public void invalidate() {
        super.invalidate();
        if (isInvalidating) {
            return;
        }
        isInvalidating = true;
        try {
            for (int a = 0; a < cells.length; a++) {
                if (a == 1) {
                    messageObjects[a].messageOwner.message = NekoConfig.stickerSize.Float() < 9 ? getString(R.string.StickerSizeDialogMessageSmallOne) : getString(R.string.StickerSizeDialogMessageBigOne);
                    messageObjects[a].applyNewText();
                    messageObjects[a].resetLayout();
                }
                messageObjects[a].forceUpdate = true;
                cells[a].setMessageObject(messageObjects[a], null, false, false, false);
                cells[a].invalidate();
            }
        } finally {
            isInvalidating = false;
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        boolean isMonetTheme = Theme.getActiveTheme() != null && Theme.getActiveTheme().isMonet();
        Drawable newBackground = isMonetTheme ? monetBackgroundDrawable : Theme.getCachedWallpaperNonBlocking();
        if (newBackground != backgroundDrawable && newBackground != null) {
            if (Theme.isAnimatingColor()) {
                oldBackgroundDrawable = backgroundDrawable;
                oldBackgroundGradientDisposable = backgroundGradientDisposable;
            } else if (backgroundGradientDisposable != null) {
                backgroundGradientDisposable.dispose();
                backgroundGradientDisposable = null;
            }
            backgroundDrawable = newBackground;
        }
        if (backgroundDrawable == null && oldBackgroundDrawable == null) {
            canvas.drawColor(Theme.getColor(Theme.key_windowBackgroundGray));
        } else {
            float themeAnimationValue = parentLayout != null ? parentLayout.getThemeAnimationValue() : 1f;
            for (int i = 0; i < 2; i++) {
                Drawable drawable = i == 0 ? oldBackgroundDrawable : backgroundDrawable;
                if (drawable == null) {
                    continue;
                }
                int baseAlpha = drawable == monetBackgroundDrawable ? 150 : 255;
                if (i == 1 && oldBackgroundDrawable != null) {
                    drawable.setAlpha((int) (baseAlpha * themeAnimationValue));
                } else {
                    drawable.setAlpha(baseAlpha);
                }
                if (drawable instanceof ColorDrawable || drawable instanceof GradientDrawable || drawable instanceof MotionBackgroundDrawable) {
                    drawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
                    if (drawable instanceof BackgroundGradientDrawable backgroundGradientDrawable) {
                        backgroundGradientDisposable = backgroundGradientDrawable.drawExactBoundsSize(canvas, this);
                    } else {
                        drawable.draw(canvas);
                    }
                } else if (drawable instanceof BitmapDrawable bitmapDrawable) {
                    if (bitmapDrawable.getTileModeX() == Shader.TileMode.REPEAT) {
                        canvas.save();
                        float scale = 2.0f / AndroidUtilities.density;
                        canvas.scale(scale, scale);
                        drawable.setBounds(0, 0, (int) Math.ceil(getMeasuredWidth() / scale), (int) Math.ceil(getMeasuredHeight() / scale));
                    } else {
                        int viewHeight = getMeasuredHeight();
                        float scaleX = (float) getMeasuredWidth() / (float) drawable.getIntrinsicWidth();
                        float scaleY = (float) (viewHeight) / (float) drawable.getIntrinsicHeight();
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
                }
                if (i == 0 && oldBackgroundDrawable != null && themeAnimationValue >= 1f) {
                    if (oldBackgroundGradientDisposable != null) {
                        oldBackgroundGradientDisposable.dispose();
                        oldBackgroundGradientDisposable = null;
                    }
                    oldBackgroundDrawable = null;
                    invalidate();
                }
            }
        }
        shadowDrawable.setBounds(0, 0, getMeasuredWidth(), getMeasuredHeight());
        shadowDrawable.draw(canvas);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (backgroundGradientDisposable != null) {
            backgroundGradientDisposable.dispose();
            backgroundGradientDisposable = null;
        }
        if (oldBackgroundGradientDisposable != null) {
            oldBackgroundGradientDisposable.dispose();
            oldBackgroundGradientDisposable = null;
        }
        AndroidUtilities.cancelRunOnUIThread(cancelProgress);
    }

    @Override
    protected void dispatchSetPressed(boolean pressed) {

    }
}
