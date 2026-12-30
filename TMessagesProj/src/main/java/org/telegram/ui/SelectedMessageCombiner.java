package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.os.SystemClock;

import com.radolyn.ayugram.controllers.AyuGhostController;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_Chat;
import org.telegram.tlgen.TLGen_User;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.BulletinFactory;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;

import tw.nekomimi.nekogram.NekoConfig;
import xyz.nextalone.nagram.NaConfig;

/** Previews a single text message. Removing originals is a separate, one-shot opt-in. */
final class SelectedMessageCombiner {
    private static final String PUNCTUATION = ",.!?:;()，。！？：；（）";

    private SelectedMessageCombiner() {}

    record Part(long dialog, int id, int date, int edited, String text, boolean removable) {}

    private record Preview(int account, long self, long dialog, long thread, int guid,
                           ArrayList<Part> parts, String text, MessageObject reply) {
        boolean current(ChatActivity chat) {
            return chat != null && !chat.isFinished && !chat.isRemovingFromStack() && !chat.isPaused()
                    && chat.getClassGuid() == guid && chat.getCurrentAccount() == account
                    && UserConfig.selectedAccount == account && chat.getUserConfig().getClientUserId() == self
                    && chat.getDialogId() == dialog && chat.getThreadId() == thread;
        }
    }

    static boolean canCombine(ChatActivity chat, ArrayList<MessageObject> selected) {
        return preview(chat, selected) != null;
    }

    static void show(ChatActivity chat, ArrayList<MessageObject> selected) {
        Preview preview = preview(chat, selected);
        if (preview == null || !chat.checkSlowModeAlert()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(chat.getParentActivity(), chat.getResourceProvider());
        builder.setTitle(getString(R.string.CombineMessage));
        builder.setMessage(preview.text);
        int count = 0;
        for (Part part : preview.parts) if (part.removable) count++;
        final CheckBoxCell delete;
        if (count > 0 && count <= 100 && !NekoConfig.useScheduledMessages.Bool()) {
            delete = new CheckBoxCell(chat.getParentActivity(), CheckBoxCell.TYPE_CHECK_BOX_DEFAULT, 24, chat.getResourceProvider());
            delete.setMultiline(true);
            delete.setText(getString(R.string.CombineDeleteOriginals) + " (" + count + ")", "", false, false);
            delete.setBackground(Theme.getSelectorDrawable(false));
            delete.setOnClickListener(v -> delete.setChecked(!delete.isChecked(), true));
            builder.setView(delete);
            builder.setCustomViewOffset(8);
        } else {
            delete = null;
        }
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.Send), (dialog, which) -> {
            if (!preview.current(chat)) return;
            if (!preview.equals(preview(chat, selected))) {
                BulletinFactory.of(chat).createErrorBulletin(getString(R.string.ErrorOccurred)).show();
                return;
            }
            if (!chat.checkSlowModeAlert()) return;
            boolean remove = delete != null && delete.isChecked() && !NekoConfig.useScheduledMessages.Bool();
            Pending pending = remove ? new Pending(chat, preview) : null;
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                    preview.text, preview.dialog, preview.reply, chat.getThreadMessage(), null, false,
                    null, null, remove ? pending.receipt.tag : null,
                    !AyuGhostController.getInstance(preview.account).isSendWithoutSound(), 0, 0, null, false);
            params.canUsePangu = false;
            params.canSendGames = false;
            params.sendMessageChatArguments = chat.getMessageChatSendParams();
            params.monoForumPeer = chat.getSendMonoForumPeerId();
            if (pending != null) pending.start(chat.getNotificationCenter());
            try {
                chat.getSendMessagesHelper().sendMessage(params);
            } catch (RuntimeException e) {
                if (pending != null) pending.stop();
                BulletinFactory.of(chat).createErrorBulletin(getString(R.string.ErrorOccurred)).show();
                return;
            }
            chat.clearSelectionMode();
        });
        chat.showDialog(builder.create());
    }

    private static boolean writable(ChatActivity chat) {
        if (chat == null || chat.getParentActivity() == null || chat.isFinished || chat.isPaused()
                || chat.isRemovingFromStack() || chat.isInPreviewMode() || chat.isReport()
                || chat.getChatMode() != ChatActivity.MODE_DEFAULT || chat.isSecretChat() || !chat.canSendMessage()
                || chat.getChatActivityEnterView() == null || chat.isPeerNoForwards()
                || chat.getCurrentAccount() != UserConfig.selectedAccount || chat.getUserConfig().getClientUserId() == 0) return false;
        long dialog = chat.getDialogId();
        MessagesController controller = chat.getMessagesController();
        MessageObject root = chat.getThreadMessage();
        if (root != null && (root.currentAccount != chat.getCurrentAccount() || root.messageOwner == null
                || root.getId() != chat.getThreadId() || root.deleted || root.isAyuDeleted() || root.messageOwner.noforwards)) return false;
        if (DialogObject.isUserDialog(dialog)) {
            TLGen_User user = chat.getCurrentUser();
            return user != null && user.id == dialog && !UserObject.isDeleted(user) && !UserObject.isReplyUser(user)
                    && dialog != UserObject.VERIFY && !controller.isUserNoForwards(dialog) && controller.blockePeers.indexOfKey(dialog) < 0
                    && (!chat.isInBotForumMode() || chat.getThreadId() > 0 && chat.getThreadMessage() != null);
        }
        if (!DialogObject.isChatDialog(dialog)) return false;
        TLGen_Chat group = controller.getChat(-dialog);
        if (group == null || group.noforwards || chat.getCurrentChat() == null || chat.getCurrentChat().id != -dialog || chat.getCurrentChat().noforwards
                || group.migrated_to != null || ChatObject.isNotInChat(group) || !ChatObject.canWriteToChat(group)
                || !ChatObject.canSendMessages(group) || !ChatObject.canSendPlain(group)) return false;
        if (ChatObject.isMonoForum(group)) {
            return chat.getThreadId() != 0 && chat.getThreadId() == chat.getSendMonoForumPeerId();
        }
        if (ChatObject.isForum(group)) {
            if (!chat.isTopic || chat.getThreadMessage() == null) return false;
            TLRPC.TL_forumTopic topic = controller.getTopicsController().findTopic(group.id, chat.getThreadId());
            if (topic == null || topic.closed && !ChatObject.canManageTopic(chat.getCurrentAccount(), group, topic)) return false;
        }
        return chat.getThreadId() == 0 || root != null;
    }

    static boolean inThread(TLRPC.Message message, long thread, boolean forum) {
        TLRPC.MessageReplyHeader reply = message.reply_to;
        if (thread == 0) return !forum && (reply == null || !reply.forum_topic);
        if (message.id == thread) return true;
        if (reply == null || forum && !reply.forum_topic) return forum && thread == 1;
        return (reply.reply_to_top_id != 0 ? reply.reply_to_top_id : reply.reply_to_msg_id) == thread;
    }

    private static boolean sameThread(ChatActivity chat, TLRPC.Message message) {
        if (ChatObject.isMonoForum(chat.getCurrentChat())) {
            return chat.getThreadId() != 0 && MessageObject.getMonoForumTopicId(message) == chat.getThreadId();
        }
        return inThread(message, chat.getThreadId(), ChatObject.isForum(chat.getCurrentChat()) || chat.isInBotForumMode());
    }

    private static boolean usable(ChatActivity chat, MessageObject obj) {
        return obj != null && obj.currentAccount == chat.getCurrentAccount() && obj.messageOwner != null
                && obj.getId() > 0 && !obj.scheduled && !obj.deleted && !obj.isAyuDeleted() && !obj.messageOwner.hide
                && !obj.messageOwner.noforwards && !obj.isSecret() && !obj.isSecretMedia() && !obj.isEphemeral()
                && obj.messageOwner.ttl == 0 && obj.messageOwner.destroyTime == 0 && !(obj.messageOwner.media instanceof TLRPC.TL_messageMediaPaidMedia)
                && !obj.isSponsored() && !obj.isQuickReply() && !obj.isVoiceOnce() && !obj.isRoundOnce()
                && !obj.isPaidSuggestedPostProtected() && !obj.isHiddenSensitive() && !obj.needDrawBluredPreview()
                && obj.messageOwner.send_state == MessageObject.MESSAGE_SEND_STATE_SENT && sameThread(chat, obj.messageOwner);
    }

    private static Preview preview(ChatActivity chat, ArrayList<MessageObject> selected) {
        if (!writable(chat) || selected == null || selected.size() < 2
                || selected.size() != chat.selectedMessagesIds[0].size() + chat.selectedMessagesIds[1].size()) return null;
        long dialog = chat.getDialogId();
        long self = chat.getUserConfig().getClientUserId();
        int limit = chat.getMessagesController().getMaxMessageLength();
        int remaining = limit;
        ArrayList<Part> parts = new ArrayList<>(selected.size());
        for (MessageObject obj : selected) {
            if (!usable(chat, obj) || obj.messageOwner.action != null || obj.isDateObject) return null;
            long source = obj.getDialogId();
            int bucket = source == dialog ? 0 : 1;
            if (bucket == 1) {
                if (source == 0 || source != chat.getMergeDialogId() || chat.getThreadId() != 0) return null;
                TLGen_Chat previous = chat.getMessagesController().getChat(-source);
                if (previous == null || previous.noforwards) return null;
            }
            if (chat.selectedMessagesIds[bucket].get(obj.getId()) != obj || chat.selectedMessagesCanCopyIds[bucket].get(obj.getId()) != obj
                    || chat.messagesDict[bucket].get(obj.getId()) != obj) return null;
            CharSequence text = obj.caption != null ? obj.caption : obj.messageText;
            if (text == null || text.length() == 0 || text.length() > remaining) return null;
            remaining -= text.length();
            String value = text.toString();
            parts.add(new Part(source, obj.getId(), obj.messageOwner.date, obj.messageOwner.edit_date, value,
                    bucket == 0 && canRemove(chat, obj, self, value)));
        }
        String text = combine(parts, dialog, "zh".equals(LocaleController.getInstance().getCurrentLocale().getLanguage()), limit);
        if (text == null) return null;
        MessageObject reply = chat.getThreadMessage();
        if (NaConfig.INSTANCE.getCombineMessage().Int() == 0) {
            for (Part part : parts) {
                if (part.dialog != dialog) continue;
                MessageObject first = chat.messagesDict[0].get(part.id);
                MessageObject target = first.replyMessageObject;
                if (usable(chat, target) && target.getDialogId() == dialog && first.getReplyMsgId() == target.getId()) reply = target;
                break;
            }
        }
        return new Preview(chat.getCurrentAccount(), self, dialog, chat.getThreadId(), chat.getClassGuid(), parts, text, reply);
    }

    /** Migrated history precedes the current chat; IDs are local to each dialog. */
    static String combine(ArrayList<Part> parts, long dialog, boolean chinese, int limit) {
        if (parts.size() < 2) return null;
        parts.sort((a, b) -> {
            int bucket = Boolean.compare(a.dialog == dialog, b.dialog == dialog);
            if (bucket != 0) return bucket;
            return Integer.compare(a.id, b.id);
        });
        StringBuilder result = new StringBuilder();
        Part previous = null;
        for (Part part : parts) {
            if (part.text == null || part.text.isEmpty() || previous != null && previous.dialog == part.dialog && previous.id == part.id) return null;
            if (result.length() > 0 && PUNCTUATION.indexOf(result.charAt(result.length() - 1)) < 0) result.append(chinese ? '，' : ',');
            if (part.text.length() > limit - result.length()) return null;
            result.append(part.text);
            previous = part;
        }
        return result.toString();
    }

    static boolean ownText(TLRPC.Message m, long self, long dialog, String text) {
        return self > 0 && dialog != 0 && m instanceof TLRPC.TL_message && m.out && !m.post && !m.noforwards && !m.ayuDeleted
                && m.from_id != null && m.from_id.user_id == self && m.dialog_id == dialog && DialogObject.getPeerDialogId(m.peer_id) == dialog
                && m.action == null && m.fwd_from == null && m.via_bot_id == 0 && m.via_business_bot_id == 0 && m.grouped_id == 0
                && m.rich_message == null && m.ephemeralReceiverBotId == 0 && m.suggested_post == null && m.reply_markup == null
                && (m.media == null || m.media instanceof TLRPC.TL_messageMediaEmpty) && text != null && text.equals(m.message);
    }

    private static boolean canRemove(ChatActivity chat, MessageObject obj, long self, String text) {
        TLRPC.Message m = obj.messageOwner;
        if (!ownText(m, self, chat.getDialogId(), text) || m.id <= 0 || m.pinned || m.paid_message_stars != 0 || m.entities != null && !m.entities.isEmpty()
                || self == chat.getDialogId() || ChatObject.isMonoForum(chat.getCurrentChat()) || !obj.canDeleteMessage(false, chat.getCurrentChat())) return false;
        TLGen_User user = chat.getCurrentUser();
        if (user != null && (user.bot || UserObject.isService(user.id))) return false;
        if (ChatObject.isChannel(chat.getCurrentChat())) return ChatObject.isMegagroup(chat.getCurrentChat());
        int limit = user != null ? chat.getMessagesController().revokeTimePmLimit : chat.getMessagesController().revokeTimeLimit;
        long age = (long) chat.getConnectionsManager().getCurrentTime() - m.date;
        return m.date > 0 && limit > 0 && age >= 0 && age <= limit;
    }

    /** The per-send params map is an identity tag, not a key saved with the message. */
    static final class Receipt {
        final HashMap<String, String> tag = new HashMap<>();
        private final int account;
        private final long dialog;
        private TLRPC.Message outgoing;
        private int localId;
        private long randomId;
        private boolean closed;

        Receipt(int account, long dialog) {
            this.account = account;
            this.dialog = dialog;
        }

        void bind(TLRPC.Message message) {
            if (closed || message == null || message.params != tag) return;
            if (outgoing != null || message.id >= 0 || message.random_id == 0 || message.dialog_id != dialog) {
                closed = true;
                return;
            }
            outgoing = message;
            localId = message.id;
            randomId = message.random_id;
        }

        void fail(int failedId) {
            if (failedId == localId) closed = true;
        }

        void cancel() {
            closed = true;
            outgoing = null;
        }

        boolean confirm(int account, long dialog, int oldId, int newId, TLRPC.Message message, boolean scheduled) {
            if (closed || this.account != account || this.dialog != dialog || outgoing == null || oldId != localId) return false;
            closed = true;
            return !scheduled && message == outgoing && message.dialog_id == dialog && message.params == tag && message.random_id == randomId
                    && newId > 0 && message.id == newId && message.send_state == MessageObject.MESSAGE_SEND_STATE_SENT;
        }
    }

    private static final class Pending implements NotificationCenter.NotificationCenterDelegate {
        private static final long TIMEOUT = 60_000L;
        final Receipt receipt;
        private final WeakReference<ChatActivity> owner;
        private final Preview preview;
        private final Runnable timeout = this::stop;
        private final long deadline = SystemClock.elapsedRealtime() + TIMEOUT;
        private NotificationCenter.ObserversGroup observers;

        Pending(ChatActivity chat, Preview preview) {
            owner = new WeakReference<>(chat);
            this.preview = preview;
            receipt = new Receipt(preview.account, preview.dialog);
        }

        void start(NotificationCenter center) {
            observers = center.createObserversGroup(this).add(NotificationCenter.didReceiveNewMessages)
                    .add(NotificationCenter.messageReceivedByServer2).add(NotificationCenter.messageSendError).add(NotificationCenter.appDidLogout);
            AndroidUtilities.runOnUIThread(timeout, TIMEOUT);
        }

        void stop() {
            receipt.cancel();
            observers.removeAllObservers();
            AndroidUtilities.cancelRunOnUIThread(timeout);
        }

        @Override
        public void didReceivedNotification(int id, int account, Object... args) {
            if (receipt.closed || account != preview.account) return;
            ChatActivity chat = owner.get();
            if (id == NotificationCenter.appDidLogout || SystemClock.elapsedRealtime() >= deadline || !preview.current(chat)) {
                stop();
            } else if (id == NotificationCenter.didReceiveNewMessages && args.length >= 4 && Long.valueOf(preview.dialog).equals(args[0])
                    && args[1] instanceof ArrayList<?> batch && Boolean.FALSE.equals(args[2]) && Integer.valueOf(ChatActivity.MODE_DEFAULT).equals(args[3])) {
                for (Object obj : batch) {
                    if (obj instanceof MessageObject message && message.currentAccount == account) receipt.bind(message.messageOwner);
                }
                if (receipt.closed) stop();
            } else if (id == NotificationCenter.messageSendError && args.length > 0 && args[0] instanceof Integer failedId) {
                receipt.fail(failedId);
                if (receipt.closed) stop();
            } else if (id == NotificationCenter.messageReceivedByServer2 && args.length >= 7 && args[0] instanceof Integer oldId
                    && args[1] instanceof Integer newId && args[2] instanceof TLRPC.Message sent && args[3] instanceof Long dialogId) {
                boolean success = receipt.confirm(account, dialogId, oldId, newId, sent, !Boolean.FALSE.equals(args[6]));
                if (receipt.closed) stop();
                if (success && ownText(sent, preview.self, preview.dialog, preview.text) && sameThread(chat, sent)) {
                    removeUnchanged(chat, newId);
                }
            }
        }

        private void removeUnchanged(ChatActivity chat, int sentId) {
            if (!writable(chat)) return;
            ArrayList<Integer> ids = new ArrayList<>();
            for (Part part : preview.parts) {
                if (!part.removable) continue;
                MessageObject obj = chat.messagesDict[0].get(part.id);
                if (part.dialog != preview.dialog || part.id == sentId || !usable(chat, obj) || obj.getId() != part.id
                        || obj.messageOwner.date != part.date || obj.messageOwner.edit_date != part.edited
                        || !canRemove(chat, obj, preview.self, part.text)) return;
                ids.add(part.id);
            }
            if (!ids.isEmpty()) chat.getMessagesController().deleteMessages(ids, null, null, preview.dialog, (int) chat.getTopicId(), true, ChatActivity.MODE_DEFAULT);
        }
    }
}
