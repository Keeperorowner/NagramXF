package org.telegram.ui;

import static org.junit.Assert.*;
import static org.telegram.ui.CanaryRegressionTest.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.collection.LongSparseArray;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_Peer_peerUser;
import org.telegram.tlgen.TLGen_User_user;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.chat.layouts.ChatActivityActionsButtonsLayout;
import org.telegram.utils.glass.source.GlassSourceColor;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

public class ChatGestureTest {
    private static Field field(String name) throws Exception {
        Field field = ChatActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static TextView label(View button) {
        return (TextView) ((ViewGroup) button).getChildAt(0);
    }

    @Test public void selectionIconsFollowTheDisplayedButtonsOnDrawAndRebind() throws Exception {
        onUi(() -> {
            class Palette implements Theme.ResourcesProvider {
                boolean dark, compact;
                @Override public boolean isDark() { return dark; }
                @Override public boolean isCompactMode() { return compact; }
                @Override public int getColor(int key) {
                    return (dark ? 0xFF333333 : 0xFFEEEEEE) ^ key;
                }
            }
            Palette palette = new Palette();
            ChatActivityActionsButtonsLayout bar = new ChatActivityActionsButtonsLayout(activity, palette,
                    BlurredBackgroundProviderImpl.topPanelChatActivity(null),
                    new BlurredBackgroundDrawableViewFactory(new GlassSourceColor()));
            int width = AndroidUtilities.dp(360), height = AndroidUtilities.dp(56);
            bar.setTotalVisibilityFactor(1f);
            bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            bar.layout(0, 0, width, height);
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(bitmap);
                bar.draw(canvas);
                TextView left = label(bar.getReplyButton()), right = label(bar.getForwardButton());
                assertNotNull(left.getCompoundDrawables()[2].getColorFilter());
                assertNotNull(right.getCompoundDrawables()[0].getColorFilter());
                for (int mode : new int[]{1, 3, 2, 0}) {
                    palette.dark = (mode & 1) != 0;
                    palette.compact = (mode & 2) != 0;
                    right.getCompoundDrawables()[0].clearColorFilter();
                    bar.draw(canvas);
                    int textKey = palette.compact ? Theme.key_windowBackgroundWhiteBlackText : Theme.key_glass_defaultText;
                    assertEquals(Theme.getColor(textKey, palette), left.getCurrentTextColor());
                    assertEquals(left.getCurrentTextColor(), right.getCurrentTextColor());
                    assertNotNull(right.getCompoundDrawables()[0].getColorFilter());
                }
                for (int icon : new int[]{R.drawable.msg_saved, R.drawable.msg_share, 0, R.drawable.input_reply}) {
                    bar.setReplyButtonTextAndIcon("Action", icon);
                    boolean before = icon == R.drawable.msg_saved || icon == R.drawable.msg_share;
                    Drawable displayed = left.getCompoundDrawables()[before ? 0 : 2];
                    assertNull(left.getCompoundDrawables()[before ? 2 : 0]);
                    if (icon == 0) assertNull(displayed);
                    else displayed.clearColorFilter();
                    bar.updateColors();
                    if (icon != 0) assertNotNull(displayed.getColorFilter());
                    bar.draw(canvas);
                }
            } finally {
                bitmap.recycle();
            }
            return null;
        });
    }

    private static ChatActivity openChat(long userId) {
        TLGen_User_user user = new TLGen_User_user();
        user.id = userId;
        user.first_name = "Test";
        user.contact = true;
        MessagesController.getInstance(0).putUser(user, false);
        Bundle args = new Bundle();
        args.putLong("user_id", userId);
        ChatActivity chat = new ChatActivity(args);
        chat.forceEmptyHistory();
        return chat;
    }

    private static void populate(ChatActivity chat, boolean hide) {
        for (int id = 109; id >= 101; --id) {
            TLRPC.TL_message row = new TLRPC.TL_message();
            row.dialog_id = chat.getDialogId();
            row.from_id = row.peer_id = new TLGen_Peer_peerUser();
            row.peer_id.user_id = row.dialog_id;
            row.flags |= TLRPC.MESSAGE_FLAG_HAS_FROM_ID;
            row.id = id;
            row.date = 1700000000 + id;
            row.message = "Ordinary text message " + id;
            row.ayuDeleted = hide && id == 105;
            MessageObject message = new MessageObject(0, row, true, false);
            chat.messages.add(message);
            chat.messagesDict[0].put(id, message);
        }
        if (hide) chat.toggleAyuDeletedMessages();
        else chat.chatAdapter.notifyDataSetChanged(false);
    }

    private static ChatMessageCell cell(ChatActivity chat, int id) {
        RecyclerListView list = chat.getChatListView();
        for (int i = 0; i < list.getChildCount(); ++i) {
            if (list.getChildAt(i) instanceof ChatMessageCell c && c.isShown() && c.getHeight() > 0
                    && c.getMessageObject() != null && c.getMessageObject().getId() == id) return c;
        }
        return null;
    }

    private static void touch(ChatActivity chat, int id, int action, long down) throws Exception {
        onUi(() -> {
            ChatMessageCell c = cell(chat, id);
            assertNotNull(c);
            float x = (c.getBackgroundDrawableLeft() + c.getBackgroundDrawableRight()) / 2f;
            float y = (c.getBackgroundDrawableTop() + c.getBackgroundDrawableBottom()) / 2f;
            assertTrue(c.isInsideBackground(x, y));
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, c.getX() + x, c.getY() + y, 0);
            try {
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                boolean handled = chat.getChatListView().dispatchTouchEvent(event);
                if (action == MotionEvent.ACTION_DOWN) assertTrue(handled);
            } finally {
                event.recycle();
            }
            return null;
        });
    }

    private static void select(ChatActivity chat, int from, int to) throws Exception {
        ChatActivityActionsButtonsLayout bar = onUi(() -> {
            field("textSelectionHintWasShowed").setBoolean(chat, true);
            assertFalse(chat.getActionBar().isActionModeShowed());
            assertEquals(0, chat.selectedMessagesIds[0].size());
            return (ChatActivityActionsButtonsLayout) field("actionsButtonsLayout").get(chat);
        });
        awaitStableFrames("ordinary messages visible", () -> cell(chat, from) != null && cell(chat, to) != null);
        long down = SystemClock.uptimeMillis();
        touch(chat, from, MotionEvent.ACTION_DOWN, down);
        instrumentation.checkpoint("chat DOWN delivered");
        awaitStableFrames("long press displayed selection actions", () -> chat.getActionBar().isActionModeShowed()
                && chat.selectedMessagesIds[0].get(from) != null && bar.isShown() && bar.getAlpha() > .95f
                && bar.getForwardButton().isShown() && bar.getForwardButton().getWidth() > 0);
        if (from != to) {
            touch(chat, from, MotionEvent.ACTION_MOVE, down);
            touch(chat, to, MotionEvent.ACTION_MOVE, down);
        }
        touch(chat, to, MotionEvent.ACTION_UP, down);
        onUi(() -> {
            assertNotNull(chat.selectedMessagesIds[0].get(from));
            assertNotNull(chat.selectedMessagesIds[0].get(to));
            assertTrue(bar.getForwardButton().isEnabled() && bar.getForwardButton().hasOnClickListeners());
            assertNotNull(label(bar.getForwardButton()).getCompoundDrawables()[0].getColorFilter());
            if (from != to) {
                assertNull("hidden row selected", chat.selectedMessagesIds[0].get(105));
                assertNull("hidden row copied", chat.selectedMessagesCanCopyIds[0].get(105));
                assertEquals(2, chat.selectedMessagesCanCopyIds[0].size());
                assertEquals(2, chat.selectedMessagesIds[0].size());
            } else assertEquals(1, chat.selectedMessagesIds[0].size());
            return null;
        });
        ItemOptions options = onUi(() -> {
            View count = (View) field("selectedMessagesCountTextView").get(chat);
            assertTrue(count.isShown() && count.performClick());
            return (ItemOptions) field("selectionOptions").get(chat);
        });
        assertNotNull(options);
        awaitStableFrames("selection menu visible", () -> options.isShown() && options.getLayout().isShown() && options.getLayout().getWidth() > 0);
        onUi(() -> { options.dismiss(); return null; });
        awaitStableFrames("selection menu closed", () -> !options.isShown());
        onUi(() -> { assertFalse(chat.onBackPressed(true)); return null; });
        awaitStableFrames("selection exited", () -> !chat.getActionBar().isActionModeShowed()
                && !bar.isShown() && chat.selectedMessagesIds[0].size() == 0 && chat.selectedMessagesCanCopyIds[0].size() == 0);
    }

    private static void exercise(boolean drag) throws Exception {
        assertEquals(0, UserConfig.getActivatedAccountsCount());
        ChatActivity chat = onUi(() -> openChat(drag ? 900261 : 900260));
        INavigationLayout nav = onUi(() -> attachStack(chat));
        try {
            onUi(() -> { populate(chat, drag); return null; });
            select(chat, 104, drag ? 106 : 104);
            select(chat, 106, drag ? 104 : 106);
        } finally {
            onUi(() -> { removeStack(nav); return null; });
        }
    }

    private static MessageObject photo(ChatActivity chat, int id, long album) {
        TLRPC.TL_message row = new TLRPC.TL_message();
        row.id = id;
        row.dialog_id = chat.getDialogId();
        row.from_id = row.peer_id = new TLGen_Peer_peerUser();
        row.peer_id.user_id = row.dialog_id;
        row.date = 1700000000 + id;
        row.message = "";
        row.grouped_id = album;
        row.flags = TLRPC.MESSAGE_FLAG_HAS_FROM_ID | TLRPC.MESSAGE_FLAG_HAS_MEDIA;
        row.media = new TLRPC.TL_messageMediaPhoto();
        row.media.flags = 1;
        row.media.photo = new TLRPC.TL_photo();
        row.media.photo.id = 900300 + id;
        TLRPC.TL_photoSize size = new TLRPC.TL_photoSize();
        // Match locally created photos. A location is required by both layout and file lookup.
        size.location = new TLRPC.TL_fileLocationToBeDeprecated();
        size.location.volume_id = Integer.MIN_VALUE;
        size.location.local_id = -id;
        size.location.dc_id = Integer.MIN_VALUE;
        size.type = "y";
        size.w = 540;
        size.h = 360;
        row.media.photo.sizes.add(size);
        return new MessageObject(0, row, true, false);
    }

    @Test public void albumPaginationAnnouncesOnlyInsertedRows() throws Exception {
        assertEquals(0, UserConfig.getActivatedAccountsCount());
        onUi(() -> {
            ChatActivity chat = openChat(900262);
            INavigationLayout nav = attachStack(chat);
            try {
                populate(chat, false);
                int before = chat.chatAdapter.getItemCount();
                int[] inserted = {0};
                chat.chatAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
                    @Override public void onItemRangeInserted(int start, int count) { inserted[0] += count; }
                    @Override public void onItemRangeRemoved(int start, int count) { inserted[0] -= count; }
                });
                ArrayList<MessageObject> page = new ArrayList<>();
                for (int id = 112; id >= 110; id--) page.add(photo(chat, id, 88001));
                @SuppressWarnings("unchecked")
                ArrayList<Integer> pending = (ArrayList<Integer>) field("waitingForLoad").get(chat);
                pending.add(42);
                chat.didReceivedNotification(NotificationCenter.messagesDidLoad, 0, chat.getDialogId(),
                        page.size(), page, true, 0, 0, 0, 0, MessagesController.LOAD_FORWARD,
                        false, chat.getClassGuid(), 42, 0, 0, 0);
                int added = chat.chatAdapter.getItemCount() - before;
                assertNotNull(chat.messagesDict[0].get(110));
                assertNotNull(chat.messagesDict[0].get(112));
                assertTrue(added >= 3);
                assertEquals("album adapter delta", added, inserted[0]);
            } finally {
                removeStack(nav);
            }
            return null;
        });
    }

    @Test public void ordinaryLongPressDrawsActionsOpensMenuExitsAndReenters() throws Exception {
        exercise(false);
    }

    @Test public void draggingAcrossHiddenDeletedRowSkipsItInBothDirections() throws Exception {
        exercise(true);
    }

    @Test public void tappingTextOpensMenuThenLongPressingPhotoSelectsIt() throws Exception {
        assertEquals(0, UserConfig.getActivatedAccountsCount());
        ChatActivity chat = onUi(() -> openChat(900263));
        INavigationLayout nav = onUi(() -> attachStack(chat));
        try {
            onUi(() -> { populate(chat, false); return null; });
            awaitStableFrames("text cell laid out", () -> cell(chat, 104) != null);
            long down = SystemClock.uptimeMillis();
            touch(chat, 104, MotionEvent.ACTION_DOWN, down);
            touch(chat, 104, MotionEvent.ACTION_UP, down);
            awaitStableFrames("message popup", () -> chat.scrimPopupWindow != null && chat.scrimPopupWindow.isShowing()
                    && chat.scrimPopupWindow.getContentView().isShown() && chat.scrimPopupWindow.getContentView().getWidth() > 0);
            onUi(() -> { assertFalse(chat.onBackPressed(true)); return null; });
            awaitStableFrames("message popup dismissed", () -> chat.scrimPopupWindow == null);
            onUi(() -> {
                MessageObject image = photo(chat, 106, 0);
                chat.messages.set(chat.messages.indexOf(chat.messagesDict[0].get(106)), image);
                chat.messagesDict[0].put(106, image);
                chat.chatAdapter.notifyDataSetChanged(false);
                return null;
            });
            awaitStableFrames("photo cell laid out", () -> cell(chat, 106) != null && cell(chat, 106).getMessageObject().isPhoto());
            select(chat, 106, 106);
        } finally {
            onUi(() -> { removeStack(nav); return null; });
        }
    }

    @Test public void loginThemeRefreshRepaintsTheActiveLoginLayout() throws Exception {
        assertEquals(0, UserConfig.getActivatedAccountsCount());
        onUi(() -> {
            LoginActivity login = new LoginActivity();
            INavigationLayout nav = attachStack(login);
            try {
                View root = login.getFragmentView();
                assertNotNull(root);
                int expected = Theme.getColor(Theme.key_windowBackgroundWhite);
                root.setBackgroundColor(expected ^ 0x00ffffff);
                login.onThemeColorsChanged();
                assertTrue(root.getBackground() instanceof android.graphics.drawable.ColorDrawable);
                assertEquals("login theme background", expected,
                        ((android.graphics.drawable.ColorDrawable) root.getBackground()).getColor());
            } finally {
                removeStack(nav);
            }
            return null;
        });
    }

    @Test public void albumCheckmarkTracksOnlyVisiblePhotosAndUpdatesAfterReveal() throws Exception {
        assertEquals(0, UserConfig.getActivatedAccountsCount());
        onUi(() -> {
            ChatActivity chat = openChat(900265);
            INavigationLayout nav = attachStack(chat);
            try {
                MessageObject.GroupedMessages group = new MessageObject.GroupedMessages();
                group.groupId = 88003;
                for (int id = 106; id >= 104; --id) {
                    MessageObject item = photo(chat, id, group.groupId);
                    item.messageOwner.ayuDeleted = id == 105;
                    group.messages.add(item);
                    chat.messages.add(item);
                    chat.messagesDict[0].put(id, item);
                }
                group.calculate();
                @SuppressWarnings("unchecked")
                LongSparseArray<MessageObject.GroupedMessages> groups =
                        (LongSparseArray<MessageObject.GroupedMessages>) field("groupedMessagesMap").get(chat);
                groups.put(group.groupId, group);
                MessageObject first = group.messages.get(0);
                assertSame(group, chat.getValidGroupedMessage(first));
                ChatMessageCell row = new ChatMessageCell(activity, 0);
                row.setMessageObject(first, group, false, false, false);
                row.setCheckBoxVisible(true, false);
                Field box = ChatMessageCell.class.getDeclaredField("checkBox");
                box.setAccessible(true);
                org.telegram.ui.Components.CheckBoxBase check =
                        (org.telegram.ui.Components.CheckBoxBase) box.get(row);
                Method paint = ChatActivity.class.getDeclaredMethod("setCellSelectionBackground",
                        MessageObject.class, ChatMessageCell.class, int.class, boolean.class);
                paint.setAccessible(true);
                Method toggle = ChatActivity.class.getDeclaredMethod("addToSelectedMessages", MessageObject.class, boolean.class);
                toggle.setAccessible(true);
                chat.toggleAyuDeletedMessages();
                toggle.invoke(chat, first, false);
                paint.invoke(chat, first, row, 0, false);
                assertFalse(check.isChecked());
                toggle.invoke(chat, first, true);
                assertEquals(2, chat.selectedMessagesIds[0].size());
                assertNull(chat.selectedMessagesIds[0].get(105));
                paint.invoke(chat, first, row, 0, false);
                assertTrue("visible album checkmark", check.isChecked());
                assertTrue(row.isDrawingSelectionBackground());
                chat.toggleAyuDeletedMessages();
                paint.invoke(chat, first, row, 0, false);
                assertFalse("revealed photo is unselected", check.isChecked());
                assertFalse(row.isDrawingSelectionBackground());
                toggle.invoke(chat, first, true);
                paint.invoke(chat, first, row, 0, false);
                assertEquals(3, chat.selectedMessagesIds[0].size());
                assertTrue(check.isChecked());
                assertTrue(row.isDrawingSelectionBackground());
            } finally {
                removeStack(nav);
            }
            return null;
        });
    }

    @Test public void albumSelectionTogglesOnlyVisibleMembers() throws Exception {
        assertEquals(0, UserConfig.getActivatedAccountsCount());
        onUi(() -> {
            ChatActivity chat = openChat(900264);
            INavigationLayout nav = attachStack(chat);
            try {
                MessageObject.GroupedMessages group = new MessageObject.GroupedMessages();
                group.groupId = 88002;
                for (int id = 106; id >= 104; --id) {
                    MessageObject item = photo(chat, id, group.groupId);
                    item.messageOwner.ayuDeleted = id == 105;
                    group.messages.add(item);
                    chat.messages.add(item);
                    chat.messagesDict[0].put(id, item);
                }
                @SuppressWarnings("unchecked")
                LongSparseArray<MessageObject.GroupedMessages> groups =
                        (LongSparseArray<MessageObject.GroupedMessages>) field("groupedMessagesMap").get(chat);
                groups.put(group.groupId, group);
                chat.toggleAyuDeletedMessages();
                assertTrue(chat.areAyuDeletedMessagesHidden());
                Method toggle = ChatActivity.class.getDeclaredMethod("addToSelectedMessages", MessageObject.class, boolean.class, boolean.class);
                toggle.setAccessible(true);
                toggle.invoke(chat, group.messages.get(0), false, false);
                toggle.invoke(chat, group.messages.get(0), true, true);
                assertNull("hidden row selected", chat.selectedMessagesIds[0].get(105));
                assertEquals(2, chat.selectedMessagesIds[0].size());
                toggle.invoke(chat, group.messages.get(2), true, true);
                assertEquals(0, chat.selectedMessagesIds[0].size());
                chat.toggleAyuDeletedMessages();
                toggle.invoke(chat, group.messages.get(2), true, true);
                assertEquals(3, chat.selectedMessagesIds[0].size());
            } finally {
                removeStack(nav);
            }
            return null;
        });
    }
}
