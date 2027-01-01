package org.telegram.ui;

import android.os.Bundle;

import org.junit.Test;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;

import static org.junit.Assert.*;
import static org.telegram.ui.CanaryRegressionTest.onUi;

public class MentionQueryPortTest {
    private static final long DIALOG = -920403;

    private static final class Chat extends ChatActivity {
        private final Field count = ChatActivity.class.getDeclaredField("newMentionsCount");
        private long topic;

        Chat() throws Exception {
            super(new Bundle());
            Field dialog = ChatActivity.class.getDeclaredField("dialog_id");
            dialog.setAccessible(true);
            dialog.setLong(this, DIALOG);
            count.setAccessible(true);
            count.setInt(this, 2);
        }

        @Override public long getTopicId() { return topic; }
        @Override public MessagesStorage getMessagesStorage() { throw new AssertionError("unexpected mention write"); }
        @Override public ConnectionsManager getConnectionsManager() { throw new AssertionError("unexpected network request"); }
        @Override public void scrollToMessageId(int id, int from, boolean select, int index, boolean force, int pin) {
            throw new AssertionError("stale jump to " + id);
        }
    }

    private static TLGen_messages_Messages_messagesSlice result() {
        TLGen_messages_Messages_messagesSlice page = new TLGen_messages_Messages_messagesSlice();
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.id = 101;
        message.peer_id = new TLGen_Peer_peerChannel();
        message.peer_id.channel_id = -DIALOG;
        message.dialog_id = DIALOG;
        message.message = "";
        message.mentioned = message.media_unread = true;
        page.messages.add(message);
        page.count = 2;
        return page;
    }

    @Test
    public void staleMentionLookupCannotUndoAContentReadOrDoubleDecrement() throws Exception {
        onUi(() -> {
            Chat chat = new Chat();
            MessageObject message = new MessageObject(0, result().messages.get(0), false, false);
            chat.messagesDict[0].put(101, message);
            ChatActivity.MentionQuery query = chat.beginMentionQuery();
            ArrayList<Integer> ids = new ArrayList<>(Collections.singletonList(101));
            chat.didReceivedNotification(NotificationCenter.messagesReadContent, 0, DIALOG, ids);
            chat.didReceivedNotification(NotificationCenter.messagesReadContent, 0, DIALOG, ids);
            assertEquals(1, chat.count.getInt(chat));
            assertFalse(message.isContentUnread());
            // Another mention arrived before the older query: count equality alone is insufficient.
            chat.count.setInt(chat, 2);
            chat.applyMentionResult(query, result(), true);
            assertFalse(message.isContentUnread());
            assertEquals(2, chat.count.getInt(chat));
            return null;
        });
    }

    @Test
    public void mentionResultsAreSingleUseAndBoundToTheOriginalChatPage() throws Exception {
        onUi(() -> {
            Chat chat = new Chat();
            ChatActivity.MentionQuery first = chat.beginMentionQuery();
            ChatActivity.MentionQuery next = chat.beginMentionQuery();
            chat.applyMentionResult(first, result(), true);
            chat.applyMentionResult(next, null, true);
            chat.applyMentionResult(next, result(), true);
            assertEquals(2, chat.count.getInt(chat));
            chat.applyMentionResult(chat.beginMentionQuery(), new TLGen_messages_Messages_messagesNotModified(), true);
            ChatActivity.MentionQuery previousTopic = chat.beginMentionQuery();
            chat.topic = 44;
            chat.applyMentionResult(previousTopic, result(), true);
            ChatActivity.MentionQuery closed = chat.beginMentionQuery();
            chat.isFinished = true;
            chat.applyMentionResult(closed, result(), true);
            assertEquals(2, chat.count.getInt(chat));
            return null;
        });
    }

    @Test
    public void emptyMentionPagesCannotRepeatTheSameOffsetOrRetryForever() {
        ChatActivity.MentionQuery query = new ChatActivity.MentionQuery(7, DIALOG, 0, 4);
        assertTrue(query.retryEmptyPage(2, true));
        assertFalse(query.retryEmptyPage(4, true));
        assertFalse(query.retryEmptyPage(0, true));
        assertFalse(query.retryEmptyPage(1, false));
    }
}
