package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_Peer_peerUser;
import org.telegram.ui.SelectedMessageCombiner.Part;
import org.telegram.ui.SelectedMessageCombiner.Receipt;

import java.util.ArrayList;
import java.util.Arrays;

/** Synthetic messages and receipts only; no fragment, account, dispatch or deletion. */
public final class SelectionCombinePortTest {
    private static final long SELF = 771, CHAT = 882;

    private static Part part(long dialog, int id, String text) {
        return new Part(dialog, id, 123, 0, text, false);
    }

    private static String combine(boolean chinese, int limit, Part... parts) {
        return SelectedMessageCombiner.combine(new ArrayList<>(Arrays.asList(parts)), CHAT, chinese, limit);
    }

    @Test
    public void migratedBucketPrecedesCurrentAndKeepsCollidingIds() {
        assertEquals("old,older?first,last", combine(false, 50, part(CHAT, 31, "last"),
                part(553, 32, "older?"), part(CHAT, 30, "first"), part(553, 31, "old")));
        assertNull(combine(false, 50, part(CHAT, 31, "a"), part(CHAT, 31, "b")));
    }

    @Test
    public void punctuationIsPreservedAndLimitIncludesTheJoiner() {
        for (char ending : ",.!?:;()，。！？：；（）".toCharArray()) {
            assertEquals("a" + ending + "b", combine(true, 3, part(CHAT, 1, "a" + ending), part(CHAT, 2, "b")));
        }
        assertEquals("甲，乙", combine(true, 3, part(CHAT, 1, "甲"), part(CHAT, 2, "乙")));
        assertEquals("a,b", combine(false, 3, part(CHAT, 2, "b"), part(CHAT, 1, "a")));
        assertNull(combine(false, 2, part(CHAT, 1, "a"), part(CHAT, 2, "b")));
        assertNull(combine(false, 5, part(CHAT, 1, "a")));
        assertNull(combine(false, 5, part(CHAT, 1, "a"), part(CHAT, 2, "")));
    }

    private static TLRPC.TL_message message() {
        TLRPC.TL_message m = new TLRPC.TL_message();
        m.from_id = new TLGen_Peer_peerUser();
        m.from_id.user_id = SELF;
        m.peer_id = new TLGen_Peer_peerUser();
        m.peer_id.user_id = m.dialog_id = CHAT;
        m.out = true;
        m.id = 98;
        m.message = "body";
        m.media = new TLRPC.TL_messageMediaEmpty();
        return m;
    }

    @Test
    public void mediaProtectionWrongSenderAndEditedTextNeverQualify() {
        TLRPC.TL_message m = message();
        assertTrue(SelectedMessageCombiner.ownText(m, SELF, CHAT, "body"));
        assertFalse(SelectedMessageCombiner.ownText(m, SELF + 1, CHAT, "body"));
        assertFalse(SelectedMessageCombiner.ownText(m, SELF, CHAT + 1, "body"));
        assertFalse(SelectedMessageCombiner.ownText(m, SELF, CHAT, "old"));
        m.out = false;
        assertFalse(SelectedMessageCombiner.ownText(m, SELF, CHAT, "body"));
        m.out = true;
        m.noforwards = true;
        assertFalse(SelectedMessageCombiner.ownText(m, SELF, CHAT, "body"));
        m.noforwards = false;
        m.ayuDeleted = true;
        assertFalse(SelectedMessageCombiner.ownText(m, SELF, CHAT, "body"));
        m.ayuDeleted = false;
        m.media = new TLRPC.TL_messageMediaPhoto();
        assertFalse(SelectedMessageCombiner.ownText(m, SELF, CHAT, "body"));
        m.media = null;
        m.peer_id.user_id++;
        assertFalse(SelectedMessageCombiner.ownText(m, SELF, CHAT, "body"));
    }

    @Test
    public void topicRootAndThreadMustBelongToTheSameDestination() {
        TLRPC.TL_message m = message();
        assertTrue(SelectedMessageCombiner.inThread(m, 0, false));
        assertTrue(SelectedMessageCombiner.inThread(m, 1, true));
        assertFalse(SelectedMessageCombiner.inThread(m, 52, true));
        m.reply_to = new TLRPC.TL_messageReplyHeader();
        m.reply_to.forum_topic = true;
        m.reply_to.reply_to_msg_id = 51;
        assertTrue(SelectedMessageCombiner.inThread(m, 51, true));
        assertFalse(SelectedMessageCombiner.inThread(m, 0, false));
        m.reply_to.reply_to_top_id = 50;
        assertTrue(SelectedMessageCombiner.inThread(m, 50, true));
        assertFalse(SelectedMessageCombiner.inThread(m, 51, true));
        assertFalse(SelectedMessageCombiner.inThread(m, 1, true));
    }

    private static TLRPC.TL_message queued(Receipt receipt) {
        TLRPC.TL_message m = message();
        m.params = receipt.tag;
        m.id = -7;
        m.random_id = 3123;
        receipt.bind(m);
        return m;
    }

    @Test
    public void onlyMatchingServerReceiptIsConsumedExactlyOnce() {
        Receipt receipt = new Receipt(2, CHAT), other = new Receipt(2, CHAT);
        TLRPC.TL_message m = queued(receipt);
        other.bind(m);
        m.id = 99;
        assertFalse(other.confirm(2, CHAT, -7, 99, m, false));
        assertFalse(receipt.confirm(1, CHAT, -7, 99, m, false));
        assertFalse(receipt.confirm(2, CHAT + 1, -7, 99, m, false));
        assertFalse(receipt.confirm(2, CHAT, -8, 99, m, false));
        receipt.fail(-8);
        assertTrue(receipt.confirm(2, CHAT, -7, 99, m, false));
        assertFalse(receipt.confirm(2, CHAT, -7, 99, m, false));
    }

    @Test
    public void failuresScheduledAndMismatchedReceiptsCannotBeRetriedForDeletion() {
        for (int kind = 0; kind < 8; kind++) {
            Receipt receipt = new Receipt(2, CHAT);
            TLRPC.TL_message m = queued(receipt);
            m.id = 99;
            if (kind == 0) receipt.fail(-7);
            if (kind == 1) m.random_id++;
            if (kind == 2) m.params = null;
            if (kind == 3) m.send_state = 2;
            if (kind == 6) receipt.cancel();
            TLRPC.TL_message copy = message();
            copy.id = 99;
            copy.params = receipt.tag;
            copy.random_id = 3123;
            assertFalse(receipt.confirm(2, CHAT, -7, kind == 4 ? 0 : 99, kind == 7 ? copy : m, kind == 5));
            m.random_id = 3123;
            m.params = receipt.tag;
            m.send_state = 0;
            assertFalse(receipt.confirm(2, CHAT, -7, 99, m, false));
        }
    }
}
