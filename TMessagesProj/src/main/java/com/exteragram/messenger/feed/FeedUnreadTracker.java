package com.exteragram.messenger.feed;

import androidx.collection.LongSparseArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Tracks read state for feed posts: exposes unread counts, detects the first
 * unread row and flushes locally-seen read positions to the server.
 */
public final class FeedUnreadTracker {
    public interface ReadSink {
        void markRead(long dialogId, int realId, int count);
    }

    private static final class ChannelRead {
        int maxRead;
        // Negative: cache gap; zero: no outstanding boundary; positive: real post id.
        int firstUnread = -1;
        // A closed hole can leave posts between two rows already in the window.
        int unmergedHoleEnd;
        HashSet<Integer> deferred;
    }

    private final int currentAccount;
    private final FeedStore store;
    private final ReadSink sink;
    private boolean flushScheduled;
    private final ArrayList<MessageObject> timeline;
    private LongSparseArray<ChannelRead> channels = new LongSparseArray<>();
    private final LongSparseArray<Integer> pendingMaxReadId = new LongSparseArray<>();
    private final Runnable flushRunnable = this::flush;

    public FeedUnreadTracker(int account, FeedStore store, ReadSink sink) {
        this.currentAccount = account;
        this.store = store;
        this.timeline = store.getMessages();
        this.sink = sink;
    }

    public void clear() {
        flush();
        channels.clear();
    }

    public HashSet<Long> applySnapshots(ArrayList<FeedTimelineLoader.ChannelSnapshot> snapshots) {
        return applySnapshots(snapshots, Collections.emptySet());
    }

    public HashSet<Long> applySnapshots(ArrayList<FeedTimelineLoader.ChannelSnapshot> snapshots, Set<Long> mergedWindows) {
        HashSet<Long> repaired = new HashSet<>();
        LongSparseArray<ChannelRead> updated = new LongSparseArray<>(snapshots.size());
        for (FeedTimelineLoader.ChannelSnapshot snapshot : snapshots) {
            long dialogId = snapshot.dialogId;
            ChannelRead state = channels.get(dialogId);
            if (state == null) {
                state = new ChannelRead();
            }
            int start = snapshot.unreadStartUnknown ? -1 : snapshot.firstUnread == null ? 0 : snapshot.firstUnread.mid;
            if (snapshot.readInboxMax >= state.maxRead || start > state.maxRead || start < 0 && snapshot.topMessage > state.maxRead) {
                state.maxRead = Math.max(state.maxRead, snapshot.readInboxMax);
                state.firstUnread = start;
                if (start < 0) {
                    // Follow normal older paging unless a previous hole was already inside the window.
                    if (snapshot.holeEnd >= state.unmergedHoleEnd || !store.windowExtendsBelow(dialogId, state.unmergedHoleEnd)) {
                        state.unmergedHoleEnd = snapshot.holeEnd;
                    }
                } else if (start == 0 || mergedWindows.contains(dialogId)) {
                    state.unmergedHoleEnd = 0;
                } else {
                    boolean inside = store.isInsideWindow(snapshot.firstUnread);
                    boolean missingStart = inside && !store.hasVisiblePost(dialogId, start);
                    // A missing first post already blocks reads. Otherwise the window can
                    // straddle a hole even when both endpoints have the same timestamp.
                    if (missingStart || state.unmergedHoleEnd <= start + 1L
                            || !inside && !store.windowExtendsBelow(dialogId, state.unmergedHoleEnd)) {
                        state.unmergedHoleEnd = 0;
                    }
                    if (missingStart || state.unmergedHoleEnd != 0) {
                        repaired.add(dialogId);
                    }
                }
            }
            if (state.deferred != null) {
                int read = state.maxRead;
                state.deferred.removeIf(id -> id <= read || !store.hasVisiblePost(dialogId, id));
            }
            updated.put(dialogId, state);
        }
        channels = updated;
        for (int i = pendingMaxReadId.size() - 1; i >= 0; i--) {
            long dialogId = pendingMaxReadId.keyAt(i);
            ChannelRead state = channels.get(dialogId);
            if (state == null || pendingMaxReadId.valueAt(i) <= state.maxRead || !canAdvance(dialogId, state)) {
                pendingMaxReadId.removeAt(i);
            }
        }
        return repaired;
    }

    boolean hasUnloadedStarts() {
        for (int i = 0; i < channels.size(); i++) {
            if (!canAdvance(channels.keyAt(i), channels.valueAt(i))) {
                return true;
            }
        }
        return false;
    }

    private boolean canAdvance(long dialogId, ChannelRead state) {
        return state.unmergedHoleEnd == 0 && (state.firstUnread == 0 || state.firstUnread > 0 && store.hasVisiblePost(dialogId, state.firstUnread));
    }

    public boolean isUnread(MessageObject message) {
        if (message == null || message.isSponsored()) {
            return false;
        }
        long dialogId = message.getDialogId();
        ChannelRead state = channels.get(dialogId);
        int id = message.getRealId();
        return state != null && id > Math.max(state.maxRead, pendingMaxReadId.get(dialogId, 0))
                && (state.deferred == null || !state.deferred.contains(id));
    }

    public int findFirstUnreadIndex(ArrayList<MessageObject> messages) {
        if (messages != null && !channels.isEmpty()) {
            for (int i = messages.size() - 1; i >= 0; i--) {
                if (isUnread(messages.get(i))) {
                    return i;
                }
            }
        }
        return -1;
    }

    public int countUnreadBelow(ArrayList<MessageObject> messages, int index) {
        if (messages == null || channels.isEmpty()) {
            return 0;
        }
        int limit = Math.min(index, messages.size());
        int count = 0;
        for (int i = 0; i < limit; i++) {
            MessageObject message = messages.get(i);
            if (message != null && !message.isDateObject && message.type != MessageObject.TYPE_LOADING && !message.isSponsored() && isUnread(message)) {
                count++;
            }
        }
        return count;
    }

    public void onPostSeen(long dialogId, int messageId) {
        ChannelRead state = channels.get(dialogId);
        if (state == null || messageId <= Math.max(state.maxRead, pendingMaxReadId.get(dialogId, 0)) || !store.hasVisiblePost(dialogId, messageId)) {
            return;
        }
        if (!canAdvance(dialogId, state)) {
            if (state.deferred == null) {
                state.deferred = new HashSet<>();
            }
            state.deferred.add(messageId);
            return;
        }
        // Only another visibility event may promote deferred posts, never a page load alone.
        if (state.deferred != null) {
            for (int id : state.deferred) {
                if (id > messageId && store.hasVisiblePost(dialogId, id)) {
                    messageId = id;
                }
            }
            state.deferred = null;
        }
        pendingMaxReadId.put(dialogId, messageId);
        if (!flushScheduled) {
            flushScheduled = true;
            AndroidUtilities.runOnUIThread(flushRunnable, 1000L);
        }
    }

    public void flush() {
        if (flushScheduled) {
            AndroidUtilities.cancelRunOnUIThread(flushRunnable);
            flushScheduled = false;
        }
        for (int i = 0; i < pendingMaxReadId.size(); i++) {
            long dialogId = pendingMaxReadId.keyAt(i);
            ChannelRead state = channels.get(dialogId);
            int pending = pendingMaxReadId.valueAt(i);
            if (state != null && pending > state.maxRead && canAdvance(dialogId, state) && store.hasVisiblePost(dialogId, pending)) {
                int count = countTimelineRows(dialogId, state.maxRead, pending);
                state.maxRead = pending;
                state.firstUnread = pending;
                sink.markRead(dialogId, pending, Math.max(count, 1));
            }
        }
        pendingMaxReadId.clear();
    }

    private int countTimelineRows(long dialogId, int fromId, int toId) {
        int count = 0;
        for (int i = 0; i < timeline.size(); i++) {
            MessageObject message = timeline.get(i);
            if (message != null && message.getDialogId() == dialogId) {
                int realId = message.getRealId();
                if (realId > fromId && realId <= toId) {
                    count++;
                }
            }
        }
        return count;
    }

    public void markAllRead() {
        MessagesController messagesController = MessagesController.getInstance(currentAccount);
        ArrayList<TLRPC.Dialog> unreadDialogs = collectUnreadFeedDialogs();
        for (int i = 0; i < unreadDialogs.size(); i++) {
            TLRPC.Dialog dialog = unreadDialogs.get(i);
            messagesController.markMentionsAsRead(dialog.id, 0L);
            messagesController.markDialogAsRead(dialog.id, dialog.top_message, dialog.top_message, dialog.last_message_date, false, 0L, 0, true, 0);
            applyMarkedAllRead(dialog.id, dialog.top_message);
        }
        FeedConfig feedConfig = FeedConfig.getInstance(currentAccount);
        boolean includeArchived = feedConfig.getIncludeArchived();
        for (int i = 0; i < timeline.size(); i++) {
            MessageObject message = timeline.get(i);
            if (message != null) {
                long dialogId = message.getDialogId();
                if (!feedConfig.isExcluded(dialogId) && (includeArchived || messagesController.dialogs_dict.get(dialogId) == null || messagesController.dialogs_dict.get(dialogId).folder_id != 1)) {
                    applyMarkedAllRead(dialogId, message.getRealId());
                }
            }
        }
    }

    public void applyMarkedAllRead(long dialogId, int topMessage) {
        ChannelRead state = channels.get(dialogId);
        if (state == null) {
            state = new ChannelRead();
            channels.put(dialogId, state);
        }
        state.maxRead = Math.max(state.maxRead, topMessage);
        state.firstUnread = 0;
        state.unmergedHoleEnd = 0;
        state.deferred = null;
        pendingMaxReadId.remove(dialogId);
        if (pendingMaxReadId.isEmpty() && flushScheduled) {
            AndroidUtilities.cancelRunOnUIThread(flushRunnable);
            flushScheduled = false;
        }
    }

    public int getUnreadCount() {
        ArrayList<TLRPC.Dialog> unreadDialogs = collectUnreadFeedDialogs();
        int count = 0;
        for (int i = 0; i < unreadDialogs.size(); i++) {
            count += unreadDialogs.get(i).unread_count;
        }
        return count;
    }

    private ArrayList<TLRPC.Dialog> collectUnreadFeedDialogs() {
        MessagesController messagesController = MessagesController.getInstance(currentAccount);
        FeedConfig feedConfig = FeedConfig.getInstance(currentAccount);
        boolean includeArchived = feedConfig.getIncludeArchived();
        LongSparseArray<TLRPC.Dialog> dialogs = messagesController.dialogs_dict;
        ArrayList<TLRPC.Dialog> result = new ArrayList<>();
        for (int i = 0; i < dialogs.size(); i++) {
            TLRPC.Dialog dialog = dialogs.valueAt(i);
            if (dialog != null && dialog.unread_count > 0) {
                long dialogId = dialog.id;
                if (DialogObject.isChatDialog(dialogId) && !feedConfig.isExcluded(dialogId) && (includeArchived || dialog.folder_id != 1) && FeedController.isEligibleChannel(messagesController.getChat(Long.valueOf(-dialogId)))) {
                    result.add(dialog);
                }
            }
        }
        return result;
    }
}
