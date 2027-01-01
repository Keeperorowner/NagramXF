package org.telegram.ui;

import static org.junit.Assert.*;

import org.junit.Test;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_Peer_peerChannel;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

public class RangeArchivePortTest {
    private static final long CHAT = -900257;
    private static final int DATE = 1700000000;

    private static void cache(SQLiteDatabase db, String table, long dialog, int mid, String columns, String values) throws Exception {
        TLRPC.TL_message row = new TLRPC.TL_message();
        row.id = mid;
        row.peer_id = new TLGen_Peer_peerChannel();
        row.peer_id.channel_id = -dialog;
        row.message = table + "-" + mid;
        row.date = DATE + mid;
        NativeByteBuffer data = new NativeByteBuffer(row.getObjectSize());
        try {
            row.serializeToStream(data);
            var insert = db.executeFast("INSERT INTO " + table + "(uid,mid,data" + columns + ") VALUES(" + dialog + "," + mid + ",?" + values + ")");
            try {
                insert.bindByteBuffer(1, data);
                insert.step();
            } finally {
                insert.dispose();
            }
        } finally {
            data.reuse();
        }
    }

    private static void verify(int topic, Integer... expected) throws Exception {
        assertEquals(0, UserConfig.getActivatedAccountsCount());
        CanaryRegressionTest.storage(() -> {
            MessagesStorage store = MessagesStorage.getInstance(0);
            SQLiteDatabase db = store.getDatabase();
            String[] tables = {"media_topics", "media_v4", "chat_pinned_v2", "messages_v2"};
            try {
                cache(db, "media_topics", CHAT, 11, ",topic_id,date,type", ",7,1234,0");
                cache(db, "media_topics", CHAT, 11, ",topic_id,date,type", ",7,1234,1");
                cache(db, "media_topics", CHAT, 12, ",topic_id,date,type", ",8,1235,0");
                cache(db, "media_v4", CHAT, 13, ",date,type", ",1236,0");
                cache(db, "chat_pinned_v2", CHAT, 14, "", "");
                cache(db, "messages_v2", CHAT, 15, ",date,ttl", ",1237,33");
                cache(db, "media_v4", CHAT, 15, ",date,type", ",1238,0");
                cache(db, "chat_pinned_v2", CHAT, 15, "", "");
                cache(db, "media_topics", CHAT, 16, ",topic_id,date,type", ",7,1239,0");
                cache(db, "media_topics", CHAT - 1, 10, ",topic_id,date,type", ",7,1240,0");
                Method collect = MessagesStorage.class.getDeclaredMethod("collectMessageIdsUpTo", long.class, int.class, int.class);
                collect.setAccessible(true);
                Object ids = collect.invoke(store, CHAT, topic, 15);
                assertEquals(Arrays.asList(expected), ids);
                Method read = MessagesStorage.class.getDeclaredMethod("readHistoryBatch", long.class, long.class, int.class, List.class);
                read.setAccessible(true);
                @SuppressWarnings("unchecked")
                ArrayList<TLRPC.Message> rows = (ArrayList<TLRPC.Message>) read.invoke(store, 900259L, CHAT, topic, ids);
                HashMap<Integer, TLRPC.Message> byId = new HashMap<>();
                for (TLRPC.Message row : rows) {
                    assertEquals(CHAT, row.dialog_id);
                    assertNull(byId.put(row.id, row));
                }
                assertEquals("archive count", expected.length, rows.size());
                for (int mid : expected) assertTrue(byId.containsKey(mid));
                assertEquals(1234, byId.get(11).date);
                if (topic == 0) {
                    assertEquals(1236, byId.get(13).date);
                    assertEquals(DATE + 14, byId.get(14).date);
                    assertEquals("messages_v2-15", byId.get(15).message);
                    assertEquals(1237, byId.get(15).date);
                    assertEquals(33, byId.get(15).ttl);
                }
                assertEquals(ids, store.deleteMessagesUpTo(CHAT, -CHAT, topic, 15));
                assertEquals(Arrays.asList(), collect.invoke(store, CHAT, topic, 15));
                assertEquals(Integer.valueOf(1), db.executeInt("SELECT COUNT(*) FROM media_topics WHERE uid=" + CHAT + " AND mid=16"));
                assertEquals(Integer.valueOf(1), db.executeInt("SELECT COUNT(*) FROM media_topics WHERE uid=" + (CHAT - 1)));
                if (topic != 0) assertEquals(Integer.valueOf(1), db.executeInt("SELECT COUNT(*) FROM media_topics WHERE uid=" + CHAT + " AND topic_id=8"));
            } finally {
                for (String table : tables) db.executeFast("DELETE FROM " + table + " WHERE uid IN (" + CHAT + "," + (CHAT - 1) + ")").stepThis().dispose();
            }
            return null;
        });
    }

    @Test public void archiveIncludesMediaAndPinsOnceBeforeRangeDeletion() throws Exception {
        verify(0, 11, 12, 13, 14, 15);
    }

    @Test public void archiveLimitsMediaToTheDeletedTopicAndBoundary() throws Exception {
        verify(7, 11);
    }
}
