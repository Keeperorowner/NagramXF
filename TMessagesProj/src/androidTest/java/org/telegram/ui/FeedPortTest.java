package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.telegram.ui.CanaryRegressionTest.instrumentation;
import static org.telegram.ui.CanaryRegressionTest.onUi;

import com.exteragram.messenger.feed.FeedStore;
import com.exteragram.messenger.feed.FeedTimelineLoader;
import com.exteragram.messenger.feed.FeedUnreadTracker;

import org.junit.Test;
import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

public final class FeedPortTest {
    private static final long A = -910001L, B = -910002L, C = -910003L;

    private static TLRPC.Message post(long dialog, int id, int date) {
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.id = id;
        message.dialog_id = dialog;
        message.peer_id = new TLGen_Peer_peerChannel();
        message.peer_id.channel_id = -dialog;
        message.date = date;
        message.post = true;
        message.message = "Post " + id;
        return message;
    }

    private static final class Feed implements AutoCloseable {
        final SQLiteDatabase db;
        final FeedStore store = new FeedStore();
        final ArrayList<String> reads = new ArrayList<>();
        final FeedUnreadTracker tracker = new FeedUnreadTracker(0, store,
                (dialog, id, count) -> reads.add(dialog + ":" + id + ":" + count));

        Feed() throws Exception {
            db = new SQLiteDatabase(":memory:");
            sql("CREATE TABLE dialogs(did INTEGER PRIMARY KEY, inbox_max INTEGER, unread_count INTEGER, last_mid INTEGER)");
            sql("CREATE TABLE messages_holes(uid INTEGER, start INTEGER, end INTEGER, PRIMARY KEY(uid, start))");
            sql("CREATE TABLE messages_v2(uid INTEGER, mid INTEGER, date INTEGER, data BLOB, PRIMARY KEY(uid, mid))");
        }

        void sql(String sql) throws Exception {
            db.executeFast(sql).stepThis().dispose();
        }

        void cache(TLRPC.Message message) throws Exception {
            NativeByteBuffer data = new NativeByteBuffer(message.getObjectSize());
            try {
                message.serializeToStream(data);
                var statement = db.executeFast("INSERT INTO messages_v2 VALUES(?, ?, ?, ?)");
                try {
                    statement.bindLong(1, message.dialog_id);
                    statement.bindInteger(2, message.id);
                    statement.bindInteger(3, message.date);
                    statement.bindByteBuffer(4, data);
                    statement.step();
                } finally {
                    statement.dispose();
                }
            } finally {
                data.reuse();
            }
        }

        HashSet<Long> refresh(Long... dialogs) throws Exception {
            return tracker.applySnapshots(FeedTimelineLoader.loadChannelSnapshots(db, new ArrayList<>(Arrays.asList(dialogs))));
        }

        ArrayList<MessageObject> window(int newest, int oldest, Long... dialogs) throws Exception {
            FeedTimelineLoader.Cursor high = new FeedTimelineLoader.Cursor(), low = new FeedTimelineLoader.Cursor();
            high.set(newest, A, Integer.MAX_VALUE);
            low.set(oldest, C, 0);
            SQLiteCursor rows = FeedTimelineLoader.queryChannelWindow(db, new ArrayList<>(Arrays.asList(dialogs)), high, low);
            try {
                ArrayList<MessageObject> result = new ArrayList<>();
                while (rows.next()) {
                    TLRPC.Message source = rows.tlObjectValue(0, TLRPC.Message::TLdeserialize, true);
                    source.dialog_id = rows.longValue(3);
                    result.add(new MessageObject(0, source, false, false));
                }
                return result;
            } finally {
                rows.dispose();
            }
        }

        @Override public void close() {
            tracker.clear();
            db.close();
        }
    }

    @Test
    public void firstUnreadMustBeInTheStoreBeforeTheReadCursorCanAdvance() throws Exception {
        onUi(() -> {
            try (Feed f = new Feed()) {
                f.sql("INSERT INTO dialogs VALUES(" + A + ",100,300,400)");
                for (int id = 101; id <= 400; id++) f.cache(post(A, id, id));
                f.refresh(A);
                f.store.appendMessages(f.window(400, 191, A), false);
                f.store.getNewestCursor().set(400, A, 400);
                f.store.getOldestCursor().set(191, A, 191);
                assertEquals(210, f.store.getMessages().size());
                assertTrue("The first unread is still on an older page", f.refresh(A).isEmpty());
                f.tracker.onPostSeen(A, 191);
                f.tracker.flush();
                assertTrue(f.reads.isEmpty());
                assertFalse(f.tracker.isUnread(f.store.getMessage(A, 191)));
                assertTrue(f.tracker.isUnread(f.store.getMessage(A, 192)));
                f.store.appendMessages(f.window(190, 102, A), false);
                f.store.getOldestCursor().set(102, A, 102);
                assertTrue(f.refresh(A).isEmpty());
                f.tracker.onPostSeen(A, 102);
                f.tracker.flush();
                assertTrue(f.reads.isEmpty());
                f.store.appendMessages(f.window(101, 101, A), false);
                f.tracker.flush();
                assertTrue("Loading is not a visibility event", f.reads.isEmpty());
                f.tracker.onPostSeen(A, 101);
                f.tracker.flush();
                assertEquals(Collections.singletonList(A + ":191:91"), f.reads);
                instrumentation.checkpoint("feed 210/300 + 89: no read; boundary and visibility: " + f.reads);
            }
            return null;
        });
    }

    @Test
    public void cacheHoleBlocksOnlyItsChannelEvenAtLocalEndAndRecoversAfterBackfill() throws Exception {
        onUi(() -> {
            try (Feed f = new Feed()) {
                f.sql("INSERT INTO dialogs VALUES(" + A + ",100,3,192),(" + B + ",0,1,191)");
                f.sql("INSERT INTO messages_holes VALUES(" + A + ",0,191),(" + B + ",1,1)");
                f.cache(post(A, 191, 191));
                f.cache(post(A, 192, 192));
                f.cache(post(B, 191, 191));
                f.store.appendMessages(f.window(192, 191, A, B), false);
                f.store.getNewestCursor().set(192, A, 192);
                f.store.getOldestCursor().set(90, B, 1);
                f.store.setEndReached(true);
                f.refresh(A, B);
                f.tracker.onPostSeen(A, 192);
                f.tracker.onPostSeen(B, 191);
                f.tracker.flush();
                assertEquals(Collections.singletonList(B + ":191:1"), f.reads);
                f.cache(post(A, 101, 101));
                f.sql("UPDATE messages_holes SET end=101 WHERE uid=" + A);
                assertEquals(Collections.singleton(A), f.refresh(A, B));
                f.tracker.onPostSeen(A, 191);
                f.tracker.flush();
                assertEquals(1, f.reads.size());
                assertEquals("A failed window query must be retried on refresh", Collections.singleton(A), f.refresh(A, B));
                f.store.mergeRows(f.window(192, 90, A));
                assertTrue(f.refresh(A, B).isEmpty());
                f.tracker.onPostSeen(A, 101);
                f.tracker.flush();
                assertEquals(Arrays.asList(B + ":191:1", A + ":192:3"), f.reads);
                instrumentation.checkpoint("feed isolated cache gap, endpoint=read+1, resolved=" + f.reads);
            }
            return null;
        });
    }

    @Test
    public void successiveBackfillsBelowTheOldestCursorDoNotRescanTheWindow() throws Exception {
        onUi(() -> {
            try (Feed f = new Feed()) {
                f.sql("INSERT INTO dialogs VALUES(" + A + ",100,5,105)");
                f.sql("INSERT INTO messages_holes VALUES(" + A + ",0,105)");
                f.cache(post(A, 105, 105));
                f.refresh(A);
                f.store.appendMessages(f.window(105, 105, A), false);
                f.store.getNewestCursor().set(105, A, 105);
                f.store.getOldestCursor().set(105, A, 105);
                f.tracker.onPostSeen(A, 105);
                for (int oldest : new int[]{103, 101}) {
                    f.cache(post(A, oldest, oldest));
                    f.cache(post(A, oldest + 1, oldest + 1));
                    f.sql("UPDATE messages_holes SET end=" + oldest);
                    assertTrue(f.refresh(A).isEmpty());
                    f.store.appendMessages(f.window(oldest + 1, oldest, A), false);
                    f.store.getOldestCursor().set(oldest, A, oldest);
                }
                f.tracker.flush();
                assertTrue(f.reads.isEmpty());
                f.tracker.onPostSeen(A, 101);
                f.tracker.flush();
                assertEquals(Collections.singletonList(A + ":105:5"), f.reads);
                instrumentation.checkpoint("feed normal backfill without window reload=" + f.reads);
            }
            return null;
        });
    }

    @Test
    public void closedHoleBetweenSameSecondPostsBlocksReadsUntilTheWindowIsMerged() throws Exception {
        onUi(() -> {
            try (Feed f = new Feed()) {
                f.sql("INSERT INTO dialogs VALUES(" + A + ",100,2,103)");
                f.cache(post(A, 101, 500));
                f.cache(post(A, 103, 500));
                f.store.appendMessages(f.window(500, 500, A), false);
                f.store.getNewestCursor().set(500, A, 103);
                f.store.getOldestCursor().set(500, A, 101);
                assertTrue(f.refresh(A).isEmpty());
                f.tracker.onPostSeen(A, 103);
                assertFalse("Sparse ids alone do not imply a gap", f.tracker.isUnread(f.store.getMessage(A, 101)));

                f.sql("UPDATE dialogs SET unread_count=3");
                f.sql("INSERT INTO messages_holes VALUES(" + A + ",101,103)");
                f.refresh(A);
                assertTrue("The gap invalidates the pending read", f.tracker.isUnread(f.store.getMessage(A, 103)));
                f.tracker.onPostSeen(A, 103);
                f.cache(post(A, 102, 500));
                f.sql("DELETE FROM messages_holes");
                assertEquals(Collections.singleton(A), f.refresh(A));
                f.tracker.onPostSeen(A, 101);
                f.tracker.flush();
                assertTrue("The first post is present, but 102 has not been merged", f.reads.isEmpty());
                assertEquals(Collections.singleton(A), f.refresh(A));

                ArrayList<MessageObject> inserted = f.store.mergeRows(f.window(500, 500, A));
                assertEquals(1, inserted.size());
                assertEquals(102, inserted.get(0).getRealId());
                assertTrue(f.tracker.applySnapshots(FeedTimelineLoader.loadChannelSnapshots(f.db,
                        new ArrayList<>(Collections.singletonList(A))), Collections.singleton(A)).isEmpty());
                assertTrue(f.refresh(A).isEmpty());
                f.tracker.flush();
                assertTrue("Merging is not a visibility event", f.reads.isEmpty());
                f.tracker.onPostSeen(A, 101);
                f.tracker.flush();
                assertEquals(Collections.singletonList(A + ":103:3"), f.reads);
                instrumentation.checkpoint("feed same-second window merged before read=" + f.reads);
            }
            return null;
        });
    }

    @Test
    public void pendingReadsRecheckTrimAndRefreshAndManualReadClearsDeferredState() throws Exception {
        onUi(() -> {
            try (Feed f = new Feed()) {
                f.sql("INSERT INTO dialogs VALUES(" + A + ",100,2,102)");
                f.cache(post(A, 101, 101));
                f.cache(post(A, 102, 102));
                f.store.appendMessages(f.window(102, 101, A), false);
                f.refresh(A);
                f.tracker.onPostSeen(A, 102);
                int oldId = f.store.getMessage(A, 101).getId();
                assertTrue(f.store.trim(1));
                f.tracker.flush();
                assertTrue(f.reads.isEmpty());
                f.store.appendMessages(f.window(101, 101, A), false);
                assertEquals(oldId, f.store.getMessage(A, 101).getId());
                f.tracker.onPostSeen(A, 102);
                f.sql("INSERT INTO messages_holes VALUES(" + A + ",0,102)");
                f.refresh(A);
                f.tracker.flush();
                assertTrue(f.reads.isEmpty());
                f.tracker.onPostSeen(A, 102);
                f.tracker.applyMarkedAllRead(A, 102);
                f.refresh(A);
                assertEquals(-1, f.tracker.findFirstUnreadIndex(f.store.getMessages()));
                f.sql("UPDATE dialogs SET inbox_max=102, unread_count=1, last_mid=103");
                f.cache(post(A, 103, 103));
                f.store.appendMessages(f.window(103, 103, A), true);
                f.refresh(A);
                f.tracker.onPostSeen(A, 103);
                f.tracker.flush();
                assertEquals(Collections.singletonList(A + ":103:1"), f.reads);
                instrumentation.checkpoint("feed trim + pending gap cancelled, manual and new post=" + f.reads);
            }
            return null;
        });
    }

    @Test
    public void missingHoleMetadataAndFilteredServiceRowsDoNotCreateFalseStarts() throws Exception {
        onUi(() -> {
            try (Feed f = new Feed()) {
                f.sql("INSERT INTO dialogs VALUES(" + A + ",100,3,109),(" + B + ",0,0,109)");
                f.cache(post(A, 109, 109));
                f.cache(post(B, 109, 109));
                f.store.appendMessages(f.window(109, 109, A, B), false);
                f.refresh(A, B);
                assertFalse(f.tracker.isUnread(f.store.getMessage(B, 109)));
                f.tracker.onPostSeen(A, 109);
                f.tracker.flush();
                assertTrue(f.reads.isEmpty());
                f.tracker.clear();
                TLRPC.TL_messageService service = new TLRPC.TL_messageService();
                service.id = service.date = 103;
                service.dialog_id = A;
                service.peer_id = post(A, 103, 103).peer_id;
                service.action = new TLGen_MessageAction_messageActionPinMessage();
                f.cache(service);
                f.cache(post(A, 105, 105));
                f.refresh(A, B);
                assertTrue(f.tracker.isUnread(f.store.getMessage(A, 109)));
                f.store.appendMessages(f.window(105, 105, A), false);
                f.tracker.onPostSeen(A, 105);
                f.tracker.flush();
                assertEquals(Collections.singletonList(A + ":105:1"), f.reads);
                instrumentation.checkpoint("feed missing cache, sparse ids, service skipped, cleared deferred=" + f.reads);
            }
            return null;
        });
    }

    @Test
    public void reIncludedWindowMergesDescendingWithTiesAlbumsAndIncrementalRows() throws Exception {
        onUi(() -> {
            try (Feed f = new Feed()) {
                f.cache(post(A, 1, 1000));
                f.cache(post(A, 2, 1200));
                f.cache(post(B, 1, 1100));
                f.cache(post(B, 2, 1130));
                f.cache(post(B, 3, 1130));
                f.cache(post(C, 1, 1130));
                f.cache(post(C, 2, 1300));
                f.store.appendMessages(f.window(1200, 1000, A), false);
                ArrayList<MessageObject> window = f.window(1200, 1000, B, C);
                assertEquals(4, window.size());
                for (MessageObject row : window) {
                    if (row.getDialogId() == B && row.getRealId() >= 2) {
                        row.messageOwner.grouped_id = 71;
                        row.type = MessageObject.TYPE_PHOTO;
                    }
                }
                f.store.mergeRows(window);
                assertTrue(f.store.mergeRows(f.window(1200, 1000, B, C)).isEmpty());
                assertTrue(f.store.getMessage(B, 3).isPrimaryGroupMessage);
                ArrayList<MessageObject> newer = new ArrayList<>();
                newer.add(new MessageObject(0, post(C, 2, 1300), false, false));
                newer.add(new MessageObject(0, post(C, 3, 1400), false, false));
                f.store.appendMessages(newer, true);
                ArrayList<String> order = new ArrayList<>();
                for (MessageObject row : f.store.getMessages()) order.add(row.getDialogId() + ":" + row.getRealId());
                assertEquals(Arrays.asList(C + ":3", C + ":2", A + ":2", B + ":3", B + ":2", C + ":1", B + ":1", A + ":1"), order);
                instrumentation.checkpoint("feed merged timeline=" + order);
            }
            return null;
        });
    }
}
