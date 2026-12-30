package com.exteragram.messenger.feed;

import android.text.TextUtils;

import androidx.collection.LongSparseArray;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.SQLite.SQLiteException;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Loads the merged feed timeline directly from the messages database.
 * Enumerates eligible channel dialogs, then pages messages across them with
 * tuple-style (date, uid, mid) cursors. All queries run on the caller thread
 * (must be invoked from the storage queue).
 */
public final class FeedTimelineLoader {
    private final AtomicInteger channelCacheEpoch = new AtomicInteger();
    private volatile ChannelSet channelSetCache;
    private final int currentAccount;

    public static final class ChannelEnumeration {
        int cacheEpoch;
        int configGeneration;
        boolean failed;
        boolean hasChannels;
        final ArrayList<ChannelSnapshot> included = new ArrayList<>();
        final ArrayList<TLGen_Chat> channels = new ArrayList<>();
    }

    public static final class NewerPage {
        boolean failed;
        boolean hasMore;
        final ArrayList<TLRPC.Message> messages = new ArrayList<>();
        final ArrayList<TLGen_User> users = new ArrayList<>();
        final ArrayList<TLGen_Chat> chats = new ArrayList<>();
        final Cursor first = new Cursor();
    }

    public static final class OlderPage {
        boolean failed;
        boolean hasIncomplete;
        int lastChunkRowCount;
        final ArrayList<TLRPC.Message> messages = new ArrayList<>();
        final ArrayList<TLGen_User> users = new ArrayList<>();
        final ArrayList<TLGen_Chat> chats = new ArrayList<>();
        final ArrayList<long[]> backfillCandidates = new ArrayList<>();
        final Cursor last = new Cursor();
        final Cursor first = new Cursor();
    }

    public static final class WindowPage {
        boolean failed;
        boolean truncated;
        final ArrayList<TLRPC.Message> messages = new ArrayList<>();
        final ArrayList<TLGen_User> users = new ArrayList<>();
        final ArrayList<TLGen_Chat> chats = new ArrayList<>();
    }

    public FeedTimelineLoader(int account) {
        this.currentAccount = account;
    }

    public static final class Cursor {
        int date;
        int mid;
        long uid;

        public boolean isEmpty() {
            return date == 0;
        }

        public void set(int date, long uid, int mid) {
            this.date = date;
            this.uid = uid;
            this.mid = mid;
        }
    }

    public static final class ChannelSnapshot {
        int depthDate;
        int depthMid;
        final long dialogId;
        boolean hasCached;
        int holeEnd;
        final int readInboxMax;
        final int topMessage;
        // A missing cache range is not an empty unread range.
        Cursor firstUnread;
        boolean unreadStartUnknown;

        private ChannelSnapshot(long dialogId, int readInboxMax, int unreadCount, int topMessage, int holeEnd) {
            this.dialogId = dialogId;
            this.readInboxMax = Math.max(0, readInboxMax <= 0 && unreadCount <= 0 ? topMessage : readInboxMax);
            this.topMessage = topMessage;
            this.holeEnd = holeEnd;
        }
    }

    public static final class ChannelSet {
        final int configGen;
        boolean failed;
        boolean hasChannels;
        final int sessionGen;
        final ArrayList<Long> includedIds = new ArrayList<>();
        final ArrayList<TLGen_Chat> channels = new ArrayList<>();

        public ChannelSet(int sessionGen, int configGen) {
            this.sessionGen = sessionGen;
            this.configGen = configGen;
        }
    }

    public synchronized void invalidateChannelCache() {
        channelCacheEpoch.incrementAndGet();
        channelSetCache = null;
    }

    public ChannelEnumeration enumerateChannels(FeedConfig feedConfig, int sessionGen, boolean forceRebuild) {
        ChannelSet channelSet;
        int epoch;
        boolean rebuild = forceRebuild;
        int attempts = 0;
        while (true) {
            synchronized (this) {
                channelSet = channelSetCache;
                epoch = channelCacheEpoch.get();
            }
            int generation = feedConfig.getGeneration();
            if (rebuild || channelSet == null || channelSet.sessionGen != sessionGen || channelSet.configGen != generation) {
                channelSet = buildChannelSet(feedConfig.getIncludeArchived(), new HashSet<>(feedConfig.getExcludedSnapshot()), sessionGen, generation);
                if (!channelSet.failed) {
                    synchronized (this) {
                        if (epoch == channelCacheEpoch.get()) {
                            channelSetCache = channelSet;
                        }
                    }
                }
            }
            if (channelSet.failed || attempts >= 3) {
                break;
            }
            synchronized (this) {
                if (epoch == channelCacheEpoch.get()) {
                    break;
                }
            }
            attempts++;
            rebuild = true;
        }
        ChannelEnumeration enumeration = new ChannelEnumeration();
        enumeration.hasChannels = channelSet.hasChannels;
        enumeration.failed = channelSet.failed;
        enumeration.configGeneration = channelSet.configGen;
        enumeration.cacheEpoch = epoch;
        enumeration.channels.addAll(channelSet.channels);
        if (!enumeration.failed && !channelSet.includedIds.isEmpty()) {
            try {
                // Membership can be cached, but reads and cache holes change between pages.
                enumeration.included.addAll(loadChannelSnapshots(MessagesStorage.getInstance(currentAccount).getDatabase(), channelSet.includedIds));
            } catch (Exception e) {
                FileLog.e(e);
                enumeration.failed = true;
            }
        }
        return enumeration;
    }

    public synchronized int getChannelCacheEpoch() {
        return channelCacheEpoch.get();
    }

    public synchronized boolean isEnumerationCurrent(ChannelEnumeration enumeration) {
        return enumeration != null && enumeration.cacheEpoch == channelCacheEpoch.get();
    }

    private ChannelSet buildChannelSet(boolean includeArchived, HashSet<Long> excludedDialogs, int sessionGen, int configGen) {
        MessagesStorage storage = MessagesStorage.getInstance(currentAccount);
        ChannelSet channelSet = new ChannelSet(sessionGen, configGen);
        ArrayList<Long> chatIds = new ArrayList<>();
        try {
            SQLiteCursor cursor = storage.getDatabase().queryFinalized("SELECT did, folder_id FROM dialogs WHERE did < 0");
            while (cursor.next()) {
                long dialogId = cursor.longValue(0);
                if (DialogObject.isChatDialog(dialogId) && (includeArchived || cursor.intValue(1) != 1)) {
                    chatIds.add(-dialogId);
                }
            }
            cursor.dispose();
            if (!chatIds.isEmpty()) {
                ArrayList<TLGen_Chat> chats = new ArrayList<>();
                try {
                    storage.getChatsInternal(TextUtils.join(",", chatIds), chats);
                    LongSparseArray<TLGen_Chat> chatsById = new LongSparseArray<>();
                    for (int i = 0; i < chats.size(); i++) {
                        chatsById.put(chats.get(i).id, chats.get(i));
                    }
                    for (int i = 0; i < chatIds.size(); i++) {
                        long dialogId = -chatIds.get(i);
                        TLGen_Chat chat = chatsById.get(-dialogId);
                        if (FeedController.isEligibleChannel(chat)) {
                            channelSet.hasChannels = true;
                            channelSet.channels.add(chat);
                            if (!excludedDialogs.contains(dialogId)) {
                                channelSet.includedIds.add(dialogId);
                            }
                        }
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                    channelSet.failed = true;
                    return channelSet;
                }
            }
            return channelSet;
        } catch (Exception e) {
            FileLog.e(e);
            channelSet.failed = true;
            return channelSet;
        }
    }

    public OlderPage loadOlderPage(ArrayList<ChannelSnapshot> channels, Cursor oldestCursor, HashSet<Long> exhaustedDialogs) {
        OlderPage page = new OlderPage();
        boolean initialLoad = oldestCursor.isEmpty();
        page.last.set(oldestCursor.date, oldestCursor.uid, oldestCursor.mid);
        try {
            ArrayList<Long> dialogIds = new ArrayList<>(channels.size());
            for (int i = 0; i < channels.size(); i++) {
                dialogIds.add(channels.get(i).dialogId);
            }
            String dialogIdsSql = TextUtils.join(",", dialogIds);
            MessagesStorage storage = MessagesStorage.getInstance(currentAccount);
            ArrayList<Long> usersToLoad = new ArrayList<>();
            ArrayList<Long> chatsToLoad = new ArrayList<>();
            loadChannelDepths(storage, channels);
            // Lower date bound shared by all incomplete channels. Stays 0 when every
            // channel already has its full local history, which means "no date filter".
            int minDepthDate = 0;
            Cursor unreadBoundary = null;
            for (int i = 0; i < channels.size(); i++) {
                ChannelSnapshot snapshot = channels.get(i);
                boolean incomplete = !snapshot.hasCached || snapshot.holeEnd > 1
                        || snapshot.unreadStartUnknown && snapshot.topMessage > snapshot.readInboxMax;
                if (incomplete && !exhaustedDialogs.contains(snapshot.dialogId)) {
                    page.hasIncomplete = true;
                    minDepthDate = Math.max(minDepthDate, snapshot.depthDate);
                    long backfillMid;
                    if (snapshot.hasCached && (!snapshot.unreadStartUnknown || snapshot.depthMid > snapshot.readInboxMax)) {
                        backfillMid = snapshot.depthMid;
                    } else {
                        int maxKnownId = Math.max(snapshot.holeEnd, snapshot.topMessage);
                        backfillMid = maxKnownId <= 0 || maxKnownId == Integer.MAX_VALUE ? 0L : maxKnownId + 1L;
                    }
                    page.backfillCandidates.add(new long[]{snapshot.dialogId, backfillMid, snapshot.depthDate});
                }
                if (initialLoad) {
                    Cursor target = snapshot.firstUnread;
                    if (snapshot.unreadStartUnknown && snapshot.hasCached) {
                        target = new Cursor();
                        target.set(snapshot.depthDate, snapshot.dialogId, snapshot.depthMid);
                    }
                    if (target != null && (unreadBoundary == null || compareDesc(target, unreadBoundary) > 0)) {
                        unreadBoundary = target;
                    }
                }
            }
            page.backfillCandidates.sort(Comparator.comparingLong((long[] row) -> row[2]).reversed());
            // An incomplete channel without any cached message reports MAX_VALUE depth:
            // nothing can be paged locally until the backfill round brings history in.
            if (minDepthDate == Integer.MAX_VALUE) {
                return page;
            }
            int loadedRows = 0;
            do {
                int chunkRows = loadChunk(storage, dialogIdsSql, minDepthDate, page, usersToLoad, chatsToLoad);
                page.lastChunkRowCount = chunkRows;
                loadedRows += chunkRows;
                if (chunkRows < 30 || unreadBoundary == null || loadedRows >= 200) {
                    break;
                }
            } while (compareDesc(page.last, unreadBoundary) < 0);
            completeTrailingAlbum(storage, page, usersToLoad, chatsToLoad);
            for (int i = 0; i < dialogIds.size(); i++) {
                long chatId = -dialogIds.get(i);
                if (!chatsToLoad.contains(chatId)) {
                    chatsToLoad.add(chatId);
                }
            }
            if (!usersToLoad.isEmpty()) {
                storage.getUsersInternal(usersToLoad, page.users);
            }
            if (!chatsToLoad.isEmpty()) {
                storage.getChatsInternal(TextUtils.join(",", chatsToLoad), page.chats);
            }
        } catch (Exception e) {
            FileLog.e(e);
            page.failed = true;
        }
        clusterGroupedMessages(page.messages);
        return page;
    }

    private int loadChunk(MessagesStorage storage, String dialogIdsSql, int minDepthDate, OlderPage page, ArrayList<Long> usersToLoad, ArrayList<Long> chatsToLoad) throws SQLiteException {
        StringBuilder sb = new StringBuilder("SELECT data, mid, date, uid FROM messages_v2 WHERE uid IN (");
        sb.append(dialogIdsSql);
        sb.append(") AND mid > 0");
        if (minDepthDate > 0) {
            sb.append(" AND date >= ");
            sb.append(minDepthDate);
        }
        if (!page.last.isEmpty()) {
            appendCursorBound(sb, page.last, true, false);
        }
        sb.append(" ORDER BY date DESC, uid DESC, mid DESC LIMIT ");
        sb.append(30);
        int rowCount = 0;
        SQLiteCursor cursor = storage.getDatabase().queryFinalized(sb.toString(), new Object[0]);
        while (cursor.next()) {
            rowCount++;
            page.last.set(cursor.intValue(2), cursor.longValue(3), cursor.intValue(1));
            if (page.first.isEmpty()) {
                page.first.set(page.last.date, page.last.uid, page.last.mid);
            }
            TLRPC.Message message = readMessage(cursor);
            if (message != null) {
                page.messages.add(message);
                MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null);
            }
        }
        cursor.dispose();
        return rowCount;
    }

    /** Read the first post of each unread range independently of the merged page's date limit. */
    public static ArrayList<ChannelSnapshot> loadChannelSnapshots(SQLiteDatabase db, ArrayList<Long> ids) throws SQLiteException {
        ArrayList<ChannelSnapshot> result = new ArrayList<>(ids.size());
        SQLiteCursor rows = db.queryFinalized("SELECT d.did, d.inbox_max, d.unread_count, d.last_mid, "
                + "(SELECT max(end) FROM messages_holes WHERE uid = d.did), m.mid, m.date, m.data "
                + "FROM dialogs d LEFT JOIN messages_v2 m ON m.uid = d.did AND m.mid = "
                + "(SELECT mid FROM messages_v2 WHERE uid = d.did AND mid > max(0, ifnull(d.inbox_max, 0)) ORDER BY mid LIMIT 1) "
                + "WHERE d.did IN (" + TextUtils.join(",", ids) + ")");
        try {
            while (rows.next()) {
                int count = rows.intValue(2);
                ChannelSnapshot channel = new ChannelSnapshot(rows.longValue(0), rows.intValue(1), count, rows.intValue(3), rows.intValue(4));
                result.add(channel);
                int first = rows.intValue(5);
                int read = channel.readInboxMax;
                if (channel.topMessage <= read && first <= read) {
                    channel.unreadStartUnknown = count > 0;
                    continue;
                }
                // Hole endpoints are cached; (1, 1) denotes complete history.
                if (first <= read || channel.holeEnd > read + 1L) {
                    channel.unreadStartUnknown = true;
                    if (first <= read) {
                        channel.holeEnd = Math.max(channel.holeEnd, channel.topMessage);
                    }
                    continue;
                }
                if (!setUnreadStart(channel, rows, 5)) {
                    // A service row is never inserted into the feed. Find the next displayable post.
                    int last = first;
                    SQLiteCursor next = db.queryFinalized("SELECT mid, date, data FROM messages_v2 WHERE uid = ? AND mid > ? ORDER BY mid", channel.dialogId, first);
                    try {
                        while (next.next()) {
                            last = next.intValue(0);
                            if (setUnreadStart(channel, next, 0)) {
                                break;
                            }
                        }
                    } finally {
                        next.dispose();
                    }
                    if (channel.firstUnread == null && last < channel.topMessage) {
                        channel.unreadStartUnknown = true;
                        channel.holeEnd = channel.topMessage;
                    }
                }
                // A short cache can expose a gap missing from the hole table. Do not
                // move the backfill origin behind that gap, even with older isolated rows.
                if (channel.firstUnread != null && channel.firstUnread.mid > read + 1L && count > 1
                        && db.executeInt("SELECT 1 FROM messages_v2 WHERE uid = ? AND mid > ? LIMIT 1 OFFSET ?", channel.dialogId, read, count - 1) == null) {
                    channel.holeEnd = channel.firstUnread.mid;
                    channel.firstUnread = null;
                    channel.unreadStartUnknown = true;
                }
            }
        } finally {
            rows.dispose();
        }
        return result;
    }

    private static boolean setUnreadStart(ChannelSnapshot channel, SQLiteCursor row, int column) throws SQLiteException {
        NativeByteBuffer data = row.byteBufferValue(column + 2);
        if (data == null) {
            channel.unreadStartUnknown = true;
            return true;
        }
        try {
            // Avoid decoding every ordinary post's text, media and entities on every page.
            int constructor = data.readInt32(false);
            if (constructor != TLRPC.TL_message.constructor) {
                TLRPC.Message message = TLRPC.Message.TLdeserialize(data, constructor, false);
                if (message == null) {
                    channel.unreadStartUnknown = true;
                    return true;
                }
                if (message instanceof TLRPC.TL_messageEmpty || message.action != null) {
                    return false;
                }
            }
        } finally {
            data.reuse();
        }
        channel.firstUnread = new Cursor();
        channel.firstUnread.set(row.intValue(column + 1), channel.dialogId, row.intValue(column));
        return true;
    }

    private static void appendCursorBound(StringBuilder sb, Cursor cursor, boolean olderBound, boolean inclusive) {
        String operator = olderBound ? "<" : ">";
        sb.append(" AND (date ");
        sb.append(operator);
        sb.append(' ');
        sb.append(cursor.date);
        sb.append(" OR date = ");
        sb.append(cursor.date);
        sb.append(" AND (uid ");
        sb.append(operator);
        sb.append(' ');
        sb.append(cursor.uid);
        sb.append(" OR uid = ");
        sb.append(cursor.uid);
        sb.append(" AND mid ");
        sb.append(operator);
        sb.append(inclusive ? "= " : " ");
        sb.append(cursor.mid);
        sb.append("))");
    }

    private static int compareDesc(Cursor cursor, Cursor other) {
        if (cursor.date != other.date) {
            return cursor.date > other.date ? -1 : 1;
        }
        if (cursor.uid != other.uid) {
            return cursor.uid > other.uid ? -1 : 1;
        }
        return -Integer.compare(cursor.mid, other.mid);
    }

    public NewerPage loadNewerPage(ArrayList<ChannelSnapshot> channels, Cursor newestCursor) {
        NewerPage page = new NewerPage();
        page.first.set(newestCursor.date, newestCursor.uid, newestCursor.mid);
        try {
            ArrayList<Long> dialogIds = new ArrayList<>(channels.size());
            for (int i = 0; i < channels.size(); i++) {
                dialogIds.add(channels.get(i).dialogId);
            }
            MessagesStorage storage = MessagesStorage.getInstance(currentAccount);
            ArrayList<Long> usersToLoad = new ArrayList<>();
            ArrayList<Long> chatsToLoad = new ArrayList<>();
            StringBuilder sb = new StringBuilder("SELECT data, mid, date, uid FROM messages_v2 WHERE uid IN (");
            sb.append(TextUtils.join(",", dialogIds));
            sb.append(") AND mid > 0");
            appendCursorBound(sb, newestCursor, false, false);
            sb.append(" ORDER BY date ASC, uid ASC, mid ASC LIMIT ");
            sb.append(50);
            SQLiteCursor cursor = storage.getDatabase().queryFinalized(sb.toString(), new Object[0]);
            int rowCount = 0;
            while (cursor.next()) {
                rowCount++;
                page.first.set(cursor.intValue(2), cursor.longValue(3), cursor.intValue(1));
                TLRPC.Message message = readMessage(cursor);
                if (message != null) {
                    page.messages.add(message);
                    MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null);
                }
            }
            cursor.dispose();
            page.hasMore = rowCount == 50;
            if (!usersToLoad.isEmpty()) {
                storage.getUsersInternal(usersToLoad, page.users);
            }
            if (!chatsToLoad.isEmpty()) {
                storage.getChatsInternal(TextUtils.join(",", chatsToLoad), page.chats);
            }
        } catch (Exception e) {
            FileLog.e(e);
            page.failed = true;
        }
        clusterGroupedMessages(page.messages);
        return page;
    }

    public WindowPage loadChannelWindow(ArrayList<Long> dialogIds, Cursor newestCursor, Cursor oldestCursor) {
        WindowPage page = new WindowPage();
        if (dialogIds.isEmpty() || newestCursor.isEmpty() || oldestCursor.isEmpty()) {
            return page;
        }
        try {
            MessagesStorage storage = MessagesStorage.getInstance(currentAccount);
            ArrayList<Long> usersToLoad = new ArrayList<>();
            ArrayList<Long> chatsToLoad = new ArrayList<>();
            SQLiteCursor cursor = queryChannelWindow(storage.getDatabase(), dialogIds, newestCursor, oldestCursor);
            int rowCount = 0;
            while (true) {
                if (!cursor.next()) {
                    break;
                }
                rowCount++;
                if (rowCount > 500) {
                    page.truncated = true;
                    break;
                }
                TLRPC.Message message = readMessage(cursor);
                if (message != null) {
                    page.messages.add(message);
                    MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null);
                }
            }
            cursor.dispose();
            if (!usersToLoad.isEmpty()) {
                storage.getUsersInternal(usersToLoad, page.users);
            }
            if (!chatsToLoad.isEmpty()) {
                storage.getChatsInternal(TextUtils.join(",", chatsToLoad), page.chats);
            }
        } catch (Exception e) {
            FileLog.e(e);
            page.failed = true;
            page.messages.clear();
            page.users.clear();
            page.chats.clear();
        }
        clusterGroupedMessages(page.messages);
        return page;
    }

    /** Window rows go directly to the forward-only merge, unlike incremental newer pages. */
    public static SQLiteCursor queryChannelWindow(SQLiteDatabase db, ArrayList<Long> dialogIds, Cursor newest, Cursor oldest) throws SQLiteException {
        StringBuilder sql = new StringBuilder("SELECT data, mid, date, uid FROM messages_v2 WHERE uid IN (");
        sql.append(TextUtils.join(",", dialogIds)).append(") AND mid > 0");
        appendCursorBound(sql, newest, true, true);
        appendCursorBound(sql, oldest, false, true);
        sql.append(" ORDER BY date DESC, uid DESC, mid DESC LIMIT 501");
        return db.queryFinalized(sql.toString());
    }

    private void completeTrailingAlbum(MessagesStorage storage, OlderPage page, ArrayList<Long> usersToLoad, ArrayList<Long> chatsToLoad) throws SQLiteException {
        if (page.messages.isEmpty()) {
            return;
        }
        TLRPC.Message last = page.messages.get(page.messages.size() - 1);
        if (last.grouped_id == 0) {
            return;
        }
        SQLiteCursor cursor = storage.getDatabase().queryFinalized("SELECT data, mid, date, uid FROM messages_v2 WHERE uid = " + last.dialog_id + " AND mid > 0 AND mid < " + last.id + " ORDER BY date DESC, mid DESC LIMIT 9", new Object[0]);
        while (cursor.next()) {
            TLRPC.Message message = readMessage(cursor);
            if (message == null || message.grouped_id != last.grouped_id) {
                break;
            }
            page.messages.add(message);
            MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null);
        }
        cursor.dispose();
    }

    private TLRPC.Message readMessage(SQLiteCursor cursor) throws SQLiteException {
        NativeByteBuffer data = cursor.byteBufferValue(0);
        if (data == null) {
            return null;
        }
        TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
        if (message == null) {
            data.reuse();
            return null;
        }
        message.readAttachPath(data, UserConfig.getInstance(currentAccount).clientUserId);
        data.reuse();
        if (message instanceof TLRPC.TL_messageEmpty || message.action != null) {
            return null;
        }
        message.id = cursor.intValue(1);
        message.date = cursor.intValue(2);
        message.dialog_id = cursor.longValue(3);
        return message;
    }

    private static void loadChannelDepths(MessagesStorage storage, ArrayList<ChannelSnapshot> channels) throws SQLiteException {
        LongSparseArray<ChannelSnapshot> snapshotsByDialog = new LongSparseArray<>(channels.size());
        for (int i = 0; i < channels.size(); i++) {
            ChannelSnapshot snapshot = channels.get(i);
            snapshot.depthMid = 0;
            snapshot.depthDate = Integer.MAX_VALUE;
            snapshot.hasCached = false;
            snapshotsByDialog.put(snapshot.dialogId, snapshot);
        }
        int index = 0;
        while (index < channels.size()) {
            int end = Math.min(index + 64, channels.size());
            StringBuilder sb = new StringBuilder();
            while (index < end) {
                if (sb.length() > 0) {
                    sb.append(" UNION ALL ");
                }
                ChannelSnapshot snapshot = channels.get(index);
                sb.append("SELECT uid, mid, date FROM (SELECT uid, mid, date FROM messages_v2 WHERE uid = ");
                sb.append(snapshot.dialogId);
                sb.append(" AND mid >= ");
                sb.append(Math.max(snapshot.holeEnd, 1));
                sb.append(" ORDER BY date ASC, mid ASC LIMIT 1)");
                index++;
            }
            SQLiteCursor cursor = storage.getDatabase().queryFinalized(sb.toString(), new Object[0]);
            while (cursor.next()) {
                try {
                    ChannelSnapshot snapshot = snapshotsByDialog.get(cursor.longValue(0));
                    if (snapshot != null) {
                        snapshot.depthMid = cursor.intValue(1);
                        snapshot.depthDate = cursor.intValue(2);
                        snapshot.hasCached = true;
                    }
                } catch (Throwable th) {
                    cursor.dispose();
                    throw th;
                }
            }
            cursor.dispose();
        }
    }

    private static void clusterGroupedMessages(ArrayList<TLRPC.Message> messages) {
        if (messages.size() < 3) {
            return;
        }
        HashMap<Long, ArrayList<TLRPC.Message>> byGroup = new HashMap<>();
        boolean hasGroup = false;
        for (int i = 0; i < messages.size(); i++) {
            long groupedId = messages.get(i).grouped_id;
            if (groupedId != 0) {
                ArrayList<TLRPC.Message> group = byGroup.get(groupedId);
                if (group == null) {
                    group = new ArrayList<>();
                    byGroup.put(groupedId, group);
                } else {
                    hasGroup = true;
                }
                group.add(messages.get(i));
            }
        }
        if (hasGroup) {
            ArrayList<TLRPC.Message> clustered = new ArrayList<>(messages.size());
            HashSet<Long> emitted = new HashSet<>();
            for (int i = 0; i < messages.size(); i++) {
                TLRPC.Message message = messages.get(i);
                long groupedId = message.grouped_id;
                if (groupedId == 0) {
                    clustered.add(message);
                } else if (emitted.add(groupedId)) {
                    clustered.addAll(byGroup.get(groupedId));
                }
            }
            messages.clear();
            messages.addAll(clustered);
        }
    }
}
