package org.telegram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.radolyn.ayugram.ui.DummyView;

import org.junit.Test;
import org.telegram.messenger.LegacyTLNames;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.Cells.Messages.ChatItemType;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import tw.nekomimi.nekogram.ErrorDatabase;
import tw.nekomimi.nekogram.menu.ayugram.AyuGramMenuPopupWrapper;
import tw.nekomimi.nekogram.parts.PollTransUpdatesKt;

public class Upstream135PortTest {
    private static final class Chat extends ChatActivity {
        Chat() throws Exception {
            super(new Bundle());
            currentChat = new TLGen_Chat_channel();
            currentChat.id = 900231;
            currentChat.megagroup = true;
            field("dialog_id").setLong(this, -currentChat.id);
        }

        @Override public Activity getParentActivity() { return CanaryRegressionTest.activity; }

        MessageObject row(int id) {
            TLRPC.TL_message message = new TLRPC.TL_message();
            message.id = id;
            message.date = 1700000000 + id;
            message.message = "Row " + id;
            message.dialog_id = getDialogId();
            message.peer_id = new TLGen_Peer_peerChannel();
            message.peer_id.channel_id = currentChat.id;
            message.from_id = new TLGen_Peer_peerUser();
            message.from_id.user_id = 900232;
            message.flags |= TLRPC.MESSAGE_FLAG_HAS_FROM_ID;
            MessageObject result = new MessageObject(0, message, false, false);
            messages.add(result);
            messagesDict[0].put(id, result);
            return result;
        }

        void bind() throws Exception {
            chatAdapter = new ChatActivityAdapter(getParentActivity());
            Method rows = ChatActivityAdapter.class.getDeclaredMethod("updateRowsInternal");
            rows.setAccessible(true);
            rows.invoke(chatAdapter);
        }

        ChatItemType type(int offset) {
            return ChatItemType.of(chatAdapter.getItemViewType(chatAdapter.messagesStartRow + offset));
        }

        AyuGramMenuPopupWrapper menu(boolean regex) {
            return new AyuGramMenuPopupWrapper(this, null, getDialogId(), getResourceProvider(), null, false, true, regex, false, false);
        }
    }

    private static Field field(String name) throws Exception {
        Field f = ChatActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static ActionBarMenuSubItem find(View view, int id) {
        if (view instanceof ActionBarMenuSubItem item && LocaleController.getString(id).contentEquals(item.getTextView().getText())) return item;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); ++i) {
                ActionBarMenuSubItem item = find(group.getChildAt(i), id);
                if (item != null) return item;
            }
        }
        return null;
    }

    private static void click(AyuGramMenuPopupWrapper menu, int text) {
        ActionBarMenuSubItem item = find(menu.swipeBack, text);
        assertNotNull(item);
        assertEquals(View.VISIBLE, item.getVisibility());
        assertTrue(item.performClick());
    }

    @Test public void deletedVisibilityUsesTheMenuAndLeavesArchiveAndOtherFiltersAlone() throws Exception {
        CanaryRegressionTest.onUi(() -> {
            Chat chat = new Chat();
            MessageObject saved = chat.row(104);
            saved.messageOwner.ayuDeleted = true;
            saved.messageOwner.ayuDeleteDate = 1700000300;
            chat.row(103).contentType = ChatItemType.UNREAD;
            MessageObject manual = chat.row(102);
            manual.messageOwner.hide = true;
            MessageObject normal = chat.row(101);
            chat.bind();
            AyuGramMenuPopupWrapper menu = chat.menu(false);
            assertNull(menu.showFilteredItem);
            assertNull(find(menu.swipeBack, R.string.ViewDeleted));
            assertNull(find(menu.swipeBack, R.string.ClearDeleted));
            Method between = ChatActivity.class.getDeclaredMethod("canSelectBetween", MessageObject.class, int.class, int.class);
            between.setAccessible(true);
            for (int i = 0; i < 2; ++i) {
                assertEquals(ChatItemType.MESSAGE, chat.type(0));
                assertEquals(ChatItemType.UNREAD, chat.type(1));
                click(menu, R.string.HideDeletedMessages);
                assertTrue(chat.areAyuDeletedMessagesHidden());
                assertEquals(ChatItemType.HIDDEN, chat.type(0));
                assertEquals(ChatItemType.HIDDEN, chat.type(1));
                assertEquals(ChatItemType.HIDDEN, chat.type(2));
                assertEquals(ChatItemType.MESSAGE, chat.type(3));
                assertFalse((Boolean) between.invoke(chat, saved, 100, 105));
                assertTrue(chat.chatAdapter.onCreateViewHolder(new FrameLayout(chat.getParentActivity()), chat.type(0).viewType()).itemView instanceof DummyView);
                click(menu, R.string.ShowDeletedMessages);
                assertEquals(ChatItemType.MESSAGE, chat.type(0));
                assertEquals(ChatItemType.HIDDEN, chat.type(2));
                assertTrue(saved.isAyuDeleted());
                assertFalse(saved.messageOwner.hide);
                assertEquals(1700000300, saved.messageOwner.ayuDeleteDate);
                assertSame(normal, chat.messages.get(3));
                assertEquals(4, chat.messages.size());
            }
            return null;
        });
    }

    @Test public void deletionWhileHiddenAndSwitchingTopicsDoNotLeakVisibility() throws Exception {
        CanaryRegressionTest.onUi(() -> {
            Chat chat = new Chat();
            MessageObject old = chat.row(120);
            chat.bind();
            chat.isTopic = true;
            field("threadMessageId").setLong(chat, 31);
            AyuGramMenuPopupWrapper menu = chat.menu(true);
            assertNotNull(menu.showFilteredItem);
            click(menu, R.string.HideDeletedMessages);
            assertEquals(ChatItemType.MESSAGE, chat.type(0));
            Method archive = ChatActivity.class.getDeclaredMethod("markArchivedMessage", MessageObject.class, int.class);
            archive.setAccessible(true);
            archive.invoke(chat, old, 1700000400);
            assertTrue(field("hideFilteredMessages").getBoolean(chat));
            assertEquals(ChatItemType.HIDDEN, chat.type(0));
            field("hideFilteredMessages").setBoolean(chat, false);
            assertEquals(ChatItemType.HIDDEN, chat.type(0));
            field("threadMessageId").setLong(chat, 32);
            assertNotNull(find(chat.menu(false).swipeBack, R.string.HideDeletedMessages));
            assertEquals(ChatItemType.MESSAGE, chat.type(0));
            assertFalse(new Chat().areAyuDeletedMessagesHidden());
            field("threadMessageId").setLong(chat, 31);
            assertEquals(ChatItemType.HIDDEN, chat.type(0));
            AyuGramMenuPopupWrapper noSaving = new AyuGramMenuPopupWrapper(chat, null, chat.getDialogId(), chat.getResourceProvider(), null,
                    false, false, false, false, false);
            assertNull(find(noSaving.swipeBack, R.string.SaveDeletedExclusionMenu));
            click(noSaving, R.string.ShowDeletedMessages);
            assertEquals(ChatItemType.MESSAGE, chat.type(0));
            assertFalse(field("hideFilteredMessages").getBoolean(chat));
            return null;
        });
    }

    @Test public void generatedProtocolKeepsEventKeysMethodNamesAndLocalPollTranslation() {
        TLMethod_messages_getHistory history = new TLMethod_messages_getHistory();
        assertEquals("messages.getHistory", ErrorDatabase.getMethodName(history));
        assertEquals("TL_messages_getHistory", LegacyTLNames.simpleName(history));
        assertEquals("initPasskeyLogin", LegacyTLNames.simpleName(new TLMethod_auth_initPasskeyLogin()));
        assertEquals("TL_updateNewMessage", LegacyTLNames.simpleName(new TLGen_Update_updateNewMessage()));
        assertEquals("TL_updateShort", LegacyTLNames.simpleName(new TLGen_Updates_updateShort()));
        assertEquals("TL_message", LegacyTLNames.simpleName(new TLRPC.TL_message()));
        TLRPC.TL_messageMediaPoll media = new TLRPC.TL_messageMediaPoll();
        media.poll = new TLGen_Poll_poll();
        media.poll.translatedQuestion = "local";
        TLGen_Poll poll = new TLGen_Poll_poll();
        poll.question.text = "original";
        PollTransUpdatesKt.postPollTrans(media, poll);
        assertEquals("local", poll.translatedQuestion);
        assertEquals("original", poll.question.text);
    }

    @Test public void legacyBinaryNamesResolveToCanonicalProtocolClasses() throws Exception {
        String owner = "org.telegram.tgnet.TLRPC$";
        assertSame(TLGen_User.class, TLClassAliases.lookup(owner + "User"));
        assertSame(TLGen_Chat.class, TLClassAliases.lookup(owner + "Chat"));
        assertSame(TLMethod_messages_getHistory.class, TLClassAliases.lookup(owner + "TL_messages_getHistory"));
        Class<?> updates = Class.forName("org.telegram.tgnet.tl.TL_update");
        assertSame(TLGen_Update_updateNewMessage.class, TLClassAliases.lookup(updates.getName() + "$TL_updateNewMessage"));
        assertNull(TLClassAliases.lookup(owner + "TL_updateNewMessage"));
        assertNull(TLClassAliases.lookup(owner + "TL_message"));
        assertSame(TLRPC.TL_message.class, Class.forName(owner + "TL_message"));
        assertNull(TLClassAliases.lookup(owner + "TL_boolTrue"));
        assertNull(TLClassAliases.lookup("other.tgnet.TLRPC$User"));
        Class<?> peer = TLClassAliases.lookup(owner + "TL_peerUser");
        assertSame(TLGen_Peer_peerUser.class, peer);
        TLGen_Peer instance = (TLGen_Peer) peer.getDeclaredConstructor().newInstance();
        peer.getField("user_id").setLong(instance, 900270L);
        SerializedData writer = new SerializedData();
        instance.serializeToStream(writer);
        SerializedData reader = new SerializedData(writer.toByteArray());
        try {
            TLGen_Peer copy = TLGen_Peer.TLdeserialize(reader, reader.readInt32(true), true);
            assertSame(peer, copy.getClass());
            assertEquals(900270L, copy.user_id);
        } finally {
            reader.cleanup();
            writer.cleanup();
        }
    }

    @Test public void folderIconsSurviveSerializationOfOrdinaryAndSharedFolders() {
        for (TLGen_DialogFilter filter : new TLGen_DialogFilter[] { new TLGen_DialogFilter_dialogFilter(), new TLGen_DialogFilter_dialogFilterChatlist() }) {
            filter.id = 12;
            filter.title.text = "Test";
            filter.flags |= (1 << 25) | (1 << 27);
            filter.emoticon = "📚";
            filter.color = 3;
            SerializedData writer = new SerializedData();
            filter.serializeToStream(writer);
            SerializedData reader = new SerializedData(writer.toByteArray());
            try {
                TLGen_DialogFilter copy = TLGen_DialogFilter.TLdeserialize(reader, reader.readInt32(true), true);
                assertEquals(filter.getClass(), copy.getClass());
                assertEquals(filter.emoticon, copy.emoticon);
                assertEquals(filter.color, copy.color);
                assertEquals(filter.title.text, copy.title.text);
            } finally {
                reader.cleanup();
                writer.cleanup();
            }
        }
    }
}
