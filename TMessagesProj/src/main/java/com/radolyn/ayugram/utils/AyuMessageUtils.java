package com.radolyn.ayugram.utils;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Log;

import androidx.collection.LongSparseArray;
import androidx.core.util.Pair;

import com.radolyn.ayugram.AyuConstants;
import com.radolyn.ayugram.AyuUtils;
import com.radolyn.ayugram.controllers.AyuAttachments;
import com.radolyn.ayugram.database.entities.AyuMessageBase;
import com.radolyn.ayugram.messages.AyuMessagesController;
import com.radolyn.ayugram.messages.AyuSavePreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.secretmedia.EncryptedFileInputStream;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.ColoredImageSpan;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.function.Function;

import tw.nekomimi.nekogram.NekoConfig;
import xyz.nextalone.nagram.NaConfig;

public abstract class AyuMessageUtils {
    private static final String TAG = "AyuMessageUtils";

    /**
     * 已删除/已编辑消息是否还有可渲染内容。
     *
     * <p>比单纯判空严一些，因为库里的记录会"变空"：附件被裁剪清理后 mediaPath 会被置 NULL，
     * 但也存在文件被外部删掉而记录仍在的情况；序列化 blob 也可能是零长。放过这些记录
     * 会在聊天里留下一个点不开的空气泡。
     *
     * @return true 表示有内容值得显示
     */
    public static boolean hasContent(AyuMessageBase message) {
        if (message == null) {
            return false;
        }
        if (!TextUtils.isEmpty(message.text)) {
            return true;
        }
        if (message.documentSerialized != null && message.documentSerialized.length > 0) {
            return true;
        }
        if (message.richMessageSerialized != null && message.richMessageSerialized.length > 0) {
            return true;
        }
        if (TextUtils.isEmpty(message.mediaPath) || "/".equals(message.mediaPath)) {
            return false;
        }
        try {
            return new File(message.mediaPath).exists();
        } catch (Throwable ignored) {
            // 路径不合法（权限、非法字符等）时按无内容处理
            return false;
        }
    }

    /**
     * 比较两条消息的新旧，返回值 &lt; 0 表示 a 更新（应排在前）。
     *
     * <p>不能简单按 id 比：密聊和未发送成功的消息 id 是本地分配的负数，越新越小，
     * 直接用 {@code id >} 会把更旧的那条当成最新。规则：
     * <ul>
     *     <li>都是正 id：id 大的更新；
     *     <li>都是负 id：id 小的更新（密聊）；
     *     <li>正负混合：无法比较 id，改按 date。
     * </ul>
     */
    public static int compareMessages(TLRPC.Message a, TLRPC.Message b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return 1;
        }
        if (b == null) {
            return -1;
        }
        if (a.id > 0 && b.id > 0) {
            return Integer.compare(b.id, a.id);
        }
        if (a.id < 0 && b.id < 0) {
            return Integer.compare(a.id, b.id);
        }
        int byDate = Integer.compare(b.date, a.date);
        return byDate != 0 ? byDate : Integer.compare(b.id, a.id);
    }

    /**
     * candidate 是否比 existing 更新。existing 为空视为 true。
     */
    public static boolean isNewerMessage(MessageObject candidate, MessageObject existing) {
        if (candidate == null || candidate.messageOwner == null) {
            return false;
        }
        if (existing == null || existing.messageOwner == null) {
            return true;
        }
        return compareMessages(candidate.messageOwner, existing.messageOwner) < 0;
    }

    /**
     * 从本批更新里捞出被删除的消息本体。
     *
     * <p>删除更新常常和新消息更新同批到达（评论、bot 撤回等场景），
     * 此时消息还只在本次更新的对象里，内存索引和 messages_v2 都查不到。
     *
     * @param batchMessages 本批更新已构造出的 MessageObject，按 dialogId 分组
     * @param rawMessages   本批更新里的原始 TL 消息
     * @param pushMessages  本批更新构造的通知消息
     */
    public static MessageObject extractFromUpdates(int account, long dialogId, int messageId,
            LongSparseArray<ArrayList<MessageObject>> batchMessages,
            ArrayList<TLRPC.Message> rawMessages,
            ArrayList<MessageObject> pushMessages) {
        if (batchMessages != null) {
            for (int a = 0; a < batchMessages.size(); a++) {
                if (dialogId != 0 && batchMessages.keyAt(a) != dialogId) {
                    continue;
                }
                ArrayList<MessageObject> list = batchMessages.valueAt(a);
                if (list == null) continue;
                for (MessageObject obj : list) {
                    if (matchesDeletionMessage(account, dialogId, messageId, obj)) return obj;
                }
            }
        }
        if (rawMessages != null) {
            for (int i = 0; i < rawMessages.size(); i++) {
                TLRPC.Message message = rawMessages.get(i);
                if (message == null || message.id != messageId) {
                    continue;
                }
                long messageDialogId = MessageObject.getDialogId(message);
                if (messageDialogId == dialogId || (dialogId == 0 && messageId > 0
                        && !DialogObject.isEncryptedDialog(messageDialogId)
                        && message.peer_id != null && message.peer_id.channel_id == 0)) {
                    return new MessageObject(account, message, false, false);
                }
            }
        }
        if (pushMessages != null) {
            for (int i = 0; i < pushMessages.size(); i++) {
                MessageObject obj = pushMessages.get(i);
                if (matchesDeletionMessage(account, dialogId, messageId, obj)) {
                    return obj;
                }
            }
        }
        return null;
    }

    public static boolean matchesDeletionMessage(int account, long dialogId, int messageId, MessageObject message) {
        if (message == null || message.messageOwner == null || message.currentAccount != account || message.getId() != messageId) {
            return false;
        }
        long actualDialogId = message.getDialogId();
        if (actualDialogId == 0) return false;
        if (dialogId != 0) return actualDialogId == dialogId;
        return messageId > 0 && !DialogObject.isEncryptedDialog(actualDialogId)
                && message.messageOwner.peer_id != null && message.messageOwner.peer_id.channel_id == 0;
    }

    public static final class PseudoReplyResult {
        public final String text;
        public final String caption;

        public PseudoReplyResult(String text, String caption) {
            this.text = text;
            this.caption = caption;
        }
    }

    public static boolean isChatNoForwards(MessageObject messageObject) {
        if (messageObject == null || messageObject.currentAccount < 0) {
            return false;
        }
        return isChatNoForwards(messageObject.currentAccount, messageObject.getDialogId());
    }

    public static boolean isChatNoForwards(int currentAccount, long dialogId) {
        MessagesController controller = MessagesController.getInstance(currentAccount);
        TLGen_Chat chat = controller.getChat(dialogId);
        if (chat == null) {
            chat = controller.getChat(-dialogId);
        }
        if (chat == null) {
            if (DialogObject.isUserDialog(dialogId)) {
                TLGen_UserFull userFull = controller.getUserFull(dialogId);
                return userFull != null && (userFull.noforwards_peer_enabled || userFull.noforwards_my_enabled);
            }
            return false;
        }
        if (chat instanceof TLGen_Chat_channelForbidden || chat instanceof TLGen_Chat_chatForbidden) {
            return true;
        }
        if (chat.banned_rights != null && chat.banned_rights.view_messages) {
            return true;
        }
        if (chat.migrated_to != null) {
            TLGen_Chat migratedTo = controller.getChat(chat.migrated_to.channel_id);
            if (migratedTo != null) {
                if (migratedTo instanceof TLGen_Chat_channelForbidden || migratedTo instanceof TLGen_Chat_chatForbidden) {
                    return true;
                }
                if (migratedTo.banned_rights != null && migratedTo.banned_rights.view_messages) {
                    return true;
                }
                return migratedTo.noforwards;
            }
        }
        return chat.noforwards;
    }

    public static boolean isPeerNoForwards(MessageObject messageObject) {
        if (messageObject == null || messageObject.currentAccount < 0) {
            return false;
        }
        long dialogId = messageObject.getDialogId();
        if (dialogId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
            return false;
        }
        if (dialogId > 0) {
            MessagesController controller = MessagesController.getInstance(messageObject.currentAccount);
            if (controller.isUserNoForwards(dialogId)) {
                return true;
            }
            TLGen_UserFull userFull = controller.getUserFull(dialogId);
            return userFull != null && (userFull.noforwards_peer_enabled || userFull.noforwards_my_enabled);
        }
        return isChatNoForwards(messageObject);
    }

    public static boolean canForwardAyuDeletedMessage(MessageObject messageObject) {
        if (messageObject == null || !messageObject.isAyuDeleted() || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isQuickReply() || messageObject.needDrawBluredPreview() || messageObject.isLiveLocation() || messageObject.type == MessageObject.TYPE_PHONE_CALL || messageObject.isSponsored()) {
            return false;
        }
        if (messageObject.type == MessageObject.TYPE_TEXT || messageObject.isAnimatedEmoji()) {
            return !TextUtils.isEmpty(messageObject.messageOwner.message);
        }
        if (messageObject.isPhoto() || messageObject.isVideo() || messageObject.isGif() || messageObject.getDocument() != null) {
            return hasLocalForwardCopy(messageObject);
        }
        return false;
    }

    public static boolean isUnforwardable(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        TLRPC.Message message = messageObject.messageOwner;
        if (message.noforwards) {
            return true;
        }
        if (message instanceof TLRPC.TL_message_secret || message instanceof TLRPC.TL_message_secret_layer72 || messageObject.isSecretMedia()) {
            return true;
        }
        if (message.ttl != 0) {
            return true;
        }
        if (message.media != null && message.media.ttl_seconds != 0) {
            return true;
        }
        return messageObject.type == MessageObject.TYPE_PAID_MEDIA || message.media instanceof TLRPC.TL_messageMediaPaidMedia;
    }

    public static boolean isMediaDownloadable(MessageObject messageObject, boolean mediaOnly) {
        if (messageObject == null || messageObject.messageOwner == null || messageObject.messageOwner.media == null) {
            return false;
        }
        TLRPC.Message message = messageObject.messageOwner;
        TLRPC.MessageMedia media = message.media;
        if (media.photo instanceof TLRPC.TL_photoEmpty || media.document instanceof TLRPC.TL_documentEmpty || MessageObject.isMediaEmpty(message)) {
            return false;
        }
        if (media instanceof TLRPC.TL_messageMediaPaidMedia && ((TLRPC.TL_messageMediaPaidMedia) media).stars_amount != 0) {
            return true;
        }
        boolean downloadableMedia = (messageObject.isSecretMedia() && !messageObject.isVoice())
                || messageObject.isGif()
                || messageObject.isNewGif()
                || messageObject.isRoundVideo()
                || messageObject.isVideo()
                || messageObject.isPhoto()
                || messageObject.isSticker()
                || messageObject.isAnimatedSticker();
        return (mediaOnly || downloadableMedia)
                ? downloadableMedia
                : messageObject.isDocument() || messageObject.isMusic() || messageObject.isVoice();
    }

    public static boolean isFullAyuForwardsNeeded(MessageObject messageObject) {
        return isChatNoForwards(messageObject);
    }

    public static boolean isAyuForwardNeeded(MessageObject messageObject) {
        return canForwardAyuDeletedMessage(messageObject) || isUnforwardable(messageObject);
    }

    public static boolean isUnrepliable(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isAyuDeleted() || messageObject.messageOwner.noforwards) {
            return true;
        }
        return isPeerNoForwards(messageObject);
    }

    /**
     * Compute the schedule delay (in seconds) used by Ghost Mode "Schedule Messages".
     * Text/sticker/animated sticker/gif → ~12s.
     * Photo/document → 12s + ceil(sizeMB * 4.5s), with a minimum of 6s extra.
     */
    public static int getScheduleTime(TLRPC.TL_photo photo, TLRPC.TL_document document) {
        final float baseTime = 12.0f;
        if (document != null && document.access_hash != 0) {
            if (MessageObject.isStickerDocument(document) || MessageObject.isAnimatedStickerDocument(document, true)) {
                return (int) Math.ceil(baseTime);
            }
            if (MessageObject.isGifDocument(document)) {
                return (int) Math.ceil(baseTime);
            }
        }
        long photoSize = getPhotoSize(photo);
        long docSize = (document != null) ? document.size : 0L;
        long size = (photoSize != 0L) ? photoSize : docSize;
        if (size != 0L) {
            float sizeBased = (size / 1024f / 1024f) * 4.5f;
            int sizeBasedInt = Math.max(6, (int) Math.ceil(sizeBased));
            return (int) baseTime + sizeBasedInt;
        }
        return (int) baseTime;
    }

    private static long getPhotoSize(TLRPC.Photo photo) {
        if (photo == null) {
            return 0L;
        }
        TLRPC.PhotoSize closest = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true));
        return closest == null ? 0L : closest.size;
    }

    /**
     * Suppresses notifications for our own messages that came back via the scheduled
     * delivery mechanism in Ghost Mode "Schedule Messages". Saved Messages are exempted.
     */
    public static boolean shouldIgnoreNotification(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (!NekoConfig.useScheduledMessages.Bool()) {
            return false;
        }
        if (!messageObject.messageOwner.from_scheduled) {
            return false;
        }
        long currentUserId = UserConfig.getInstance(messageObject.currentAccount).getClientUserId();
        long dialogId = messageObject.getDialogId();
        return currentUserId != dialogId;
    }

    public static boolean hasLocalForwardCopy(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        messageObject.checkMediaExistance();
        if (messageObject.attachPathExists || messageObject.mediaExists()) {
            return true;
        }
        return !TextUtils.isEmpty(messageObject.messageOwner.attachPath) && new File(messageObject.messageOwner.attachPath).exists();
    }

    public static PseudoReplyResult prependPseudoReply(String text, String caption, TLRPC.TL_photo photoMarker, long targetDialogId, ChatActivity.ReplyQuote replyQuote, MessageObject messageObject, ArrayList<TLRPC.MessageEntity> entities) {
        if ((TextUtils.isEmpty(text) && TextUtils.isEmpty(caption) && photoMarker == null) || messageObject == null) {
            return new PseudoReplyResult(text, caption);
        }

        CharSequence messageText = messageObject.messageText;
        if (TextUtils.isEmpty(messageText) || "null".contentEquals(messageText)) {
            try {
                messageObject.updateMessageText();
                messageText = messageObject.messageText;
            } catch (Exception ignored) {
            }
            if (TextUtils.isEmpty(messageText) || "null".contentEquals(messageText)) {
                return new PseudoReplyResult(text, caption);
            }
        }

        String senderName = "";
        boolean isSelfChat = DialogObject.isUserDialog(targetDialogId)
                && Math.abs(messageObject.getDialogId()) == Math.abs(targetDialogId);
        if (!isSelfChat) {
            senderName = getSenderName(messageObject);
            if (!TextUtils.isEmpty(senderName)) {
                senderName = senderName + "\n";
            }
        }

        long senderId = replyQuote != null ? replyQuote.peerId : messageObject.getSenderId();
        CharSequence quoteText = replyQuote != null ? replyQuote.getText() : messageText;
        String summary = senderName + shortifyText(quoteText, 100);
        int shift;
        if (!TextUtils.isEmpty(text)) {
            text = summary + "\n" + text;
            shift = summary.length() + 1;
        } else if (!TextUtils.isEmpty(caption)) {
            caption = summary + "\n" + caption;
            shift = summary.length() + 1;
        } else if (photoMarker != null) {
            caption = summary;
            shift = summary.length();
        } else {
            return new PseudoReplyResult(text, caption);
        }

        shiftEntities(entities, shift);

        TLRPC.TL_messageEntityBold bold = new TLRPC.TL_messageEntityBold();
        bold.offset = 0;
        bold.length = senderName.length();
        entities.add(bold);

        TLRPC.TL_inputMessageEntityMentionName mention = new TLRPC.TL_inputMessageEntityMentionName();
        mention.user_id = MessagesController.getInstance(messageObject.currentAccount).getInputUser(senderId);
        mention.offset = 0;
        mention.length = senderName.length();
        entities.add(mention);

        TLRPC.TL_messageEntityBlockquote blockquote = new TLRPC.TL_messageEntityBlockquote();
        blockquote.offset = 0;
        blockquote.length = summary.length();
        entities.add(blockquote);

        return new PseudoReplyResult(text, caption);
    }

    private static void shiftEntities(ArrayList<TLRPC.MessageEntity> entities, int offset) {
        if (entities == null || entities.isEmpty() || offset == 0) {
            return;
        }
        for (int i = 0; i < entities.size(); i++) {
            entities.get(i).offset += offset;
        }
    }

    private static String shortifyText(CharSequence text, int maxLen) {
        if (TextUtils.isEmpty(text) || text.length() <= maxLen) {
            return text != null ? text.toString() : "";
        }
        return text.subSequence(0, maxLen - 1) + "...";
    }

    private static String getSenderName(MessageObject messageObject) {
        TLObject fromPeer = messageObject.getFromPeerObject();
        if (fromPeer instanceof TLGen_Chat) {
            return ((TLGen_Chat) fromPeer).title;
        }
        if (fromPeer instanceof TLGen_User) {
            TLGen_User user = (TLGen_User) fromPeer;
            return ContactsController.formatName(user.first_name, user.last_name);
        }
        return "";
    }

    public static <T extends TLObject> ArrayList<T> deserializeMultiple(byte[] serializedData, Function<NativeByteBuffer, T> deserializer) {
        ArrayList<T> deserializedList = new ArrayList<>();
        if (serializedData == null || serializedData.length == 0) {
            return deserializedList;
        }
        NativeByteBuffer data = null;
        try {
            data = new NativeByteBuffer(serializedData.length);
            data.buffer.put(serializedData);
            data.rewind();

            while (data.buffer.hasRemaining()) {
                T item = deserializer.apply(data);
                if (item != null) {
                    deserializedList.add(item);
                } else {
                    break;
                }
            }
        } catch (Exception e) {
            FileLog.e("Failed to deserializeMultiple", e);
        } finally {
            if (data != null) {
                data.reuse();
            }
        }
        return deserializedList;
    }

    public static void map(AyuMessageBase source, TLRPC.Message target, int accountId) {
        MessagesController messagesController = MessagesController.getInstance(accountId);
        TLGen_Chat dialogChat = source.dialogId < 0 ? messagesController.getChat(-source.dialogId) : null;
        int flags = source.flags;
        target.dialog_id = source.dialogId;
        target.grouped_id = source.groupedId;
        target.peer_id = messagesController.getPeer(source.peerId);
        target.from_id = getFromPeer(messagesController, source.fromId, dialogChat);
        int messageId = source.messageId;
        target.id = messageId;
        target.realId = messageId;
        target.date = source.date;
        target.flags = flags;
        target.unread = (flags & 1) != 0;
        target.out = (flags & 2) != 0;
        target.mentioned = (flags & 16) != 0;
        target.media_unread = (flags & 32) != 0;
        target.silent = (flags & LiteMode.FLAG_ANIMATED_EMOJI_REACTIONS_NOT_PREMIUM) != 0;
        target.post = (flags & 16384) != 0;
        target.from_scheduled = (262144 & flags) != 0;
        target.legacy = (524288 & flags) != 0;
        target.edit_hide = (2097152 & flags) != 0;
        target.pinned = (16777216 & flags) != 0;
        target.noforwards = false;
        target.invert_media = (134217728 & flags) != 0;
        target.edit_date = source.editDate;
        target.views = source.views;
        target.forwards = source.forwards;
        if ((flags & 4) != 0) {
            TLGen_MessageFwdHeader_messageFwdHeader forwardHeader = new TLGen_MessageFwdHeader_messageFwdHeader();
            target.fwd_from = forwardHeader;
            forwardHeader.flags = source.fwdFlags;
            if (source.fwdFromId != 0) {
                forwardHeader.from_id = messagesController.getPeer(source.fwdFromId);
            }
            forwardHeader.from_name = source.fwdName;
            forwardHeader.date = source.fwdDate;
            forwardHeader.post_author = source.fwdPostAuthor;
        }
        if ((target.flags & 8) != 0) {
            // 完整 header 的 BLOB 优先：手工重建只覆盖了部分字段，
            // quote_offset / reply_to_scheduled / todo_item_id 这类新字段会丢
            if (source.replySerialized != null && source.replySerialized.length > 0) {
                NativeByteBuffer data = null;
                try {
                    data = new NativeByteBuffer(source.replySerialized.length);
                    data.put(ByteBuffer.wrap(source.replySerialized));
                    data.rewind();
                    target.reply_to = TLRPC.MessageReplyHeader.TLdeserialize(data, data.readInt32(false), false);
                } catch (Exception e) {
                    FileLog.e("Failed to deserialize reply_to", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
            }
            if (target.reply_to == null) {
            TLRPC.MessageReplyHeader replyHeader = new TLRPC.TL_messageReplyHeader();
            target.reply_to = replyHeader;
            replyHeader.flags = source.replyFlags;
            replyHeader.reply_to_msg_id = source.replyMessageId;
            if (source.replyPeerId != 0) {
                replyHeader.reply_to_peer_id = messagesController.getPeer(source.replyPeerId);
            }
            replyHeader.reply_to_top_id = source.replyTopId;
            replyHeader.forum_topic = source.replyForumTopic;
            replyHeader.quote = source.replyQuote;
            replyHeader.quote_text = source.replyQuoteText;
            replyHeader.quote_entities = deserializeMultiple(
                    source.replyQuoteEntities,
                    (NativeByteBuffer data) ->
                            TLRPC.MessageEntity.TLdeserialize(
                                    data,
                                    data.readInt32(false),
                                    false
                            )
            );
            // deserialize reply_from for quotes
            if (source.replyFromSerialized != null && source.replyFromSerialized.length > 0) {
                NativeByteBuffer data = null;
                try {
                    data = new NativeByteBuffer(source.replyFromSerialized.length);
                    data.put(ByteBuffer.wrap(source.replyFromSerialized));
                    data.rewind();
                    replyHeader.reply_from = TLGen_MessageFwdHeader.TLdeserialize(data, data.readInt32(false), false);
                } catch (Exception e) {
                    FileLog.e("Failed to deserialize reply_from", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
            }
            }
        }
        target.post_author = source.postAuthor;
        target.message = source.text;
        target.entities = deserializeMultiple(
                source.textEntities,
                (NativeByteBuffer data) ->
                        TLRPC.MessageEntity.TLdeserialize(
                                data,
                                data.readInt32(false),
                                false
                        )
        );
        // deserialize reply_markup (inline keyboard)
        if (source.replyMarkupSerialized != null && source.replyMarkupSerialized.length > 0) {
            NativeByteBuffer data = null;
            try {
                data = new NativeByteBuffer(source.replyMarkupSerialized.length);
                data.put(ByteBuffer.wrap(source.replyMarkupSerialized));
                data.rewind();
                target.reply_markup = TLRPC.ReplyMarkup.TLdeserialize(data, data.readInt32(false), false);
            } catch (Exception e) {
                FileLog.e("Failed to deserialize reply_markup", e);
            } finally {
                if (data != null) {
                    data.reuse();
                }
            }
        }
        // deserialize rich_message (Instant View layout)
        if (source.richMessageSerialized != null && source.richMessageSerialized.length > 0) {
            NativeByteBuffer data = null;
            try {
                data = new NativeByteBuffer(source.richMessageSerialized.length);
                data.put(ByteBuffer.wrap(source.richMessageSerialized));
                data.rewind();
                target.rich_message = TLGen_RichMessage.TLdeserialize(data, data.readInt32(false), false);
            } catch (Exception e) {
                FileLog.e("Failed to deserialize rich_message", e);
            } finally {
                if (data != null) {
                    data.reuse();
                }
            }
        }
    }

    public static void map(AyuSavePreferences prefs, AyuMessageBase out) {
        TLRPC.Message message = prefs.getMessage();
        out.userId = prefs.getUserId();
        out.dialogId = prefs.getDialogId();
        out.groupedId = message.grouped_id;
        out.peerId = MessageObject.getPeerId(message.peer_id);
        out.fromId = MessageObject.getPeerId(message.from_id);
        out.topicId = prefs.getTopicId();
        out.messageId = message.id;
        out.date = message.date;
        out.flags = message.flags;
        out.editDate = message.edit_date;
        out.views = message.views;
        out.forwards = message.forwards;
        TLGen_MessageFwdHeader fwdHeader = message.fwd_from;
        if (fwdHeader != null) {
            out.fwdFlags = fwdHeader.flags;
            out.fwdFromId = MessageObject.getPeerId(fwdHeader.from_id);
            out.fwdName = fwdHeader.from_name;
            out.fwdDate = fwdHeader.date;
            out.fwdPostAuthor = fwdHeader.post_author;
        }
        TLRPC.MessageReplyHeader replyHeader = message.reply_to;
        if (replyHeader != null) {
            out.replyFlags = replyHeader.flags;
            out.replyMessageId = replyHeader.reply_to_msg_id;
            out.replyPeerId = MessageObject.getPeerId(replyHeader.reply_to_peer_id);
            out.replyTopId = replyHeader.reply_to_top_id;
            out.replyForumTopic = replyHeader.forum_topic;
            out.replyQuote = replyHeader.quote;
            out.replyQuoteText = replyHeader.quote_text;
            out.replyQuoteEntities = serializeMultiple(replyHeader.quote_entities);
            // 完整 header 兜底，便于与只存 BLOB 的实现互相导入
            NativeByteBuffer replyData = null;
            try {
                int replySize = replyHeader.getObjectSize();
                if (replySize > 0) {
                    replyData = new NativeByteBuffer(replySize);
                    replyHeader.serializeToStream(replyData);
                    replyData.rewind();
                    byte[] serialized = new byte[replyData.buffer.remaining()];
                    replyData.buffer.get(serialized);
                    out.replySerialized = serialized;
                }
            } catch (Exception e) {
                FileLog.e("Failed to serialize reply_to", e);
            } finally {
                if (replyData != null) {
                    replyData.reuse();
                }
            }
            // serialize reply_from for quotes
            if (replyHeader.reply_from != null) {
                NativeByteBuffer data = null;
                try {
                    int size = replyHeader.reply_from.getObjectSize();
                    if (size > 0) {
                        data = new NativeByteBuffer(size);
                        replyHeader.reply_from.serializeToStream(data);
                        data.rewind();
                        byte[] serialized = new byte[data.buffer.remaining()];
                        data.buffer.get(serialized);
                        out.replyFromSerialized = serialized;
                    }
                } catch (Exception e) {
                    FileLog.e("Failed to serialize reply_from", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
            }
        }
        out.entityCreateDate = prefs.getRequestCatchTime();
        out.postAuthor = message.post_author;
        out.text = message.message;
        out.textEntities = serializeMultiple(message.entities);
        // serialize reply_markup (inline keyboard)
        TLRPC.ReplyMarkup replyMarkup = message.reply_markup;
        if (replyMarkup != null) {
            NativeByteBuffer data = null;
            try {
                int size = replyMarkup.getObjectSize();
                if (size > 0) {
                    data = new NativeByteBuffer(size);
                    replyMarkup.serializeToStream(data);
                    data.rewind();
                    byte[] serialized = new byte[data.buffer.remaining()];
                    data.buffer.get(serialized);
                    out.replyMarkupSerialized = serialized;
                }
            } catch (Exception e) {
                FileLog.e("Failed to serialize reply_markup", e);
            } finally {
                if (data != null) {
                    data.reuse();
                }
            }
        }
        // serialize rich_message (Instant View layout)
        if (message.rich_message != null) {
            NativeByteBuffer data = null;
            try {
                int size = message.rich_message.getObjectSize();
                if (size > 0) {
                    data = new NativeByteBuffer(size);
                    message.rich_message.serializeToStream(data);
                    data.rewind();
                    byte[] serialized = new byte[data.buffer.remaining()];
                    data.buffer.get(serialized);
                    out.richMessageSerialized = serialized;
                }
            } catch (Exception e) {
                FileLog.e("Failed to serialize rich_message", e);
            } finally {
                if (data != null) {
                    data.reuse();
                }
            }
        }
    }

    public static void mapMedia(AyuMessageBase base, TLRPC.Message target, int accountId) {
        byte[] bytes;
        int documentType = base.documentType;
        byte[] serializedDocument = base.documentSerialized;
        String mediaPath = base.mediaPath;
        int messageDate = base.date;
        if (documentType != AyuConstants.DOCUMENT_TYPE_NONE) {
            // handle WebPage
            if (documentType == AyuConstants.DOCUMENT_TYPE_WEBPAGE && serializedDocument != null && serializedDocument.length > 0) {
                NativeByteBuffer data = null;
                try {
                    data = new NativeByteBuffer(serializedDocument.length);
                    data.put(ByteBuffer.wrap(serializedDocument));
                    data.rewind();
                    target.media = TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false);
                    if (BuildVars.LOGS_ENABLED) {
                        Log.d(TAG, "Restored webpage media for message " + target.id);
                    }
                } catch (Exception e) {
                    FileLog.e("Failed to deserialize webpage media", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
                return;
            }
            // handle Story
            if (documentType == AyuConstants.DOCUMENT_TYPE_STORY && serializedDocument != null && serializedDocument.length > 0) {
                NativeByteBuffer data = null;
                try {
                    data = new NativeByteBuffer(serializedDocument.length);
                    data.put(ByteBuffer.wrap(serializedDocument));
                    data.rewind();
                    TLRPC.MessageMedia deserialized = TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false);
                    if (deserialized instanceof TLRPC.TL_messageMediaStory story) {
                        target.media = deserialized;
                        if (!TextUtils.isEmpty(mediaPath)) {
                            target.attachPath = mediaPath;
                            if (story.storyItem != null) {
                                story.storyItem.attachPath = mediaPath;
                                if (story.storyItem.media != null && story.storyItem.media.document != null) {
                                    story.storyItem.media.document.localPath = mediaPath;
                                }
                            }
                        } else {
                            String resolvedPath = ensureAttachmentAndUpdateMediaPath(base, target, accountId);
                            if (!TextUtils.isEmpty(resolvedPath)) {
                                target.attachPath = resolvedPath;
                                if (story.storyItem != null) {
                                    story.storyItem.attachPath = resolvedPath;
                                    if (story.storyItem.media != null && story.storyItem.media.document != null) {
                                        story.storyItem.media.document.localPath = resolvedPath;
                                    }
                                }
                            }
                        }
                        return;
                    }
                    target.media = deserialized;
                } catch (Exception e) {
                    FileLog.e("Failed to deserialize story media", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
                return;
            }
            // If we have serialized media data (and no file path), deserialize it directly
            // This handles cases where the file wasn't downloaded when the message was deleted
            if (documentType != AyuConstants.DOCUMENT_TYPE_STICKER && serializedDocument != null && serializedDocument.length > 0 && TextUtils.isEmpty(mediaPath)) {
                NativeByteBuffer data = null;
                try {
                    data = new NativeByteBuffer(serializedDocument.length);
                    data.put(ByteBuffer.wrap(serializedDocument));
                    data.rewind();
                    target.media = TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false);
                    // handle legacy WebPage data saved as DOCUMENT_TYPE_FILE
                    if (target.media instanceof TLRPC.TL_messageMediaWebPage) {
                        if (BuildVars.LOGS_ENABLED) {
                            Log.d(TAG, "Restored legacy webpage media for message " + target.id);
                        }
                        return;
                    }
                    String resolvedPath = ensureAttachmentAndUpdateMediaPath(base, target, accountId);
                    if (!TextUtils.isEmpty(resolvedPath)) {
                        mediaPath = resolvedPath;
                        if (BuildVars.LOGS_ENABLED) {
                            Log.d(TAG, "mapMedia: found attachments copy for deserialized media: " + mediaPath);
                        }
                    }
                    if (BuildVars.LOGS_ENABLED) {
                        Log.d(TAG, "Restored media from serialized data for message " + target.id);
                    }
                    if (TextUtils.isEmpty(mediaPath)) {
                        return;
                    }
                } catch (Exception e) {
                    FileLog.e("Failed to deserialize media", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
            }

            if (documentType == AyuConstants.DOCUMENT_TYPE_STICKER || !TextUtils.isEmpty(mediaPath)) {
                if (documentType == AyuConstants.DOCUMENT_TYPE_STICKER && serializedDocument != null && serializedDocument.length > 0) {
                    NativeByteBuffer data = null;
                    try {
                        data = new NativeByteBuffer(serializedDocument.length);
                        data.put(ByteBuffer.wrap(serializedDocument));
                        data.rewind();
                        target.media = TLRPC.MessageMedia.TLdeserialize(data, data.readInt32(false), false);
                    } catch (Exception e) {
                        FileLog.e("fake news sticker..", e);
                    } finally {
                        if (data != null) {
                            data.reuse();
                        }
                    }
                    target.stickerVerified = 1;
                    return;
                }
                if (TextUtils.isEmpty(mediaPath)) {
                    return;
                }
                target.attachPath = mediaPath;
                File file = new File(mediaPath);
                if (documentType == AyuConstants.DOCUMENT_TYPE_PHOTO) {
                    Pair<Integer, Integer> sizePair = AyuUtils.extractImageSizeFromName(file.getName());
                    if (sizePair == null) {
                        sizePair = AyuUtils.extractImageSizeFromFile(file.getAbsolutePath());
                    }
                    if (sizePair == null) {
                        sizePair = new Pair<>(500, 500);
                    }
                    TLRPC.TL_messageMediaPhoto mediaPhoto = new TLRPC.TL_messageMediaPhoto();
                    target.media = mediaPhoto;
                    mediaPhoto.flags = 1;
                    mediaPhoto.photo = new TLRPC.TL_photo();
                    TLRPC.Photo photo = target.media.photo;
                    photo.has_stickers = false;
                    photo.date = messageDate;
                    TLRPC.TL_photoSize photoSize = new TLRPC.TL_photoSize();
                    photoSize.size = (int) file.length();
                    photoSize.w = sizePair.first;
                    photoSize.h = sizePair.second;
                    photoSize.type = "y";
                    photoSize.location = new AyuFileLocation(mediaPath);
                    target.media.photo.sizes.add(photoSize);
                } else if (documentType == AyuConstants.DOCUMENT_TYPE_FILE) {
                    TLRPC.TL_messageMediaDocument mediaDocument = new TLRPC.TL_messageMediaDocument();
                    target.media = mediaDocument;
                    mediaDocument.flags = 1;
                    mediaDocument.document = new TLRPC.TL_document();
                    TLRPC.Document doc = target.media.document;
                    doc.date = messageDate;
                    doc.localPath = mediaPath;
                    doc.file_name = AyuUtils.getReadableFilename(file.getName());
                    doc.file_name_fixed = AyuUtils.getReadableFilename(file.getName());
                    doc.size = file.length();
                    doc.mime_type = base.mimeType;
                    doc.attributes = deserializeMultiple(
                        base.documentAttributesSerialized,
                        (NativeByteBuffer data) ->
                            TLRPC.DocumentAttribute.TLdeserialize(
                                data,
                                data.readInt32(false),
                                false
                            )
                    );
                    for (TLRPC.PhotoSize photoSize : deserializeMultiple(
                            base.thumbsSerialized,
                            (NativeByteBuffer data) ->
                                    TLRPC.PhotoSize.TLdeserialize(
                                            0L,
                                            0L,
                                            0L,
                                            data,
                                            data.readInt32(false),
                                            false
                                    )
                    )) {
                        if (photoSize != null) {
                            if ((photoSize instanceof TLRPC.TL_photoSize) && !TextUtils.isEmpty(base.hqThumbPath) && ((bytes = photoSize.bytes) == null || bytes.length == 0)) {
                                photoSize.location = new AyuFileLocation(base.hqThumbPath);
                            }
                            byte[] thumbBytes = photoSize.bytes;
                            if ((thumbBytes != null && thumbBytes.length != 0) || photoSize.location != null) {
                                target.media.document.thumbs.add(photoSize);
                            }
                        }
                    }
                }
            }
        }
    }

    public static void mapMedia(AyuSavePreferences prefs, AyuMessageBase out, boolean copyFileToAttachments) {
        File processedAttachment;
        TLRPC.Message message = prefs.getMessage();
        if (shouldSaveMedia(prefs)) {
            TLRPC.MessageMedia media = message.media;
            if (media == null) {
                out.documentType = AyuConstants.DOCUMENT_TYPE_NONE;
            } else if ((media instanceof TLRPC.TL_messageMediaPhoto) && media.photo != null) {
                out.documentType = AyuConstants.DOCUMENT_TYPE_PHOTO;
            } else if (media instanceof TLRPC.TL_messageMediaStory) {
                out.documentType = AyuConstants.DOCUMENT_TYPE_STORY;
            } else if ((media instanceof TLRPC.TL_messageMediaDocument) && media.document != null && (MessageObject.isStickerMessage(message) || (media.document.mime_type != null && media.document.mime_type.equals("application/x-tgsticker")))) {
                out.documentType = AyuConstants.DOCUMENT_TYPE_STICKER;
                out.mimeType = message.media.document.mime_type;
                NativeByteBuffer data = null;
                try {
                    data = new NativeByteBuffer(message.media.getObjectSize());
                    message.media.serializeToStream(data);
                    data.buffer.rewind();
                    byte[] serialized = new byte[data.buffer.remaining()];
                    data.buffer.get(serialized);
                    out.documentSerialized = serialized;
                } catch (Exception e) {
                    FileLog.e("fake news sticker", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
            } else if (media instanceof TLRPC.TL_messageMediaWebPage && media.webpage != null) {
                out.documentType = AyuConstants.DOCUMENT_TYPE_WEBPAGE;
                NativeByteBuffer data = null;
                try {
                    data = new NativeByteBuffer(message.media.getObjectSize());
                    message.media.serializeToStream(data);
                    data.buffer.rewind();
                    byte[] serialized = new byte[data.buffer.remaining()];
                    data.buffer.get(serialized);
                    out.documentSerialized = serialized;
                    if (BuildVars.LOGS_ENABLED) {
                        Log.d(TAG, "Saved webpage media for message " + message.id);
                    }
                } catch (Exception e) {
                    FileLog.e("Failed to serialize webpage media", e);
                } finally {
                    if (data != null) {
                        data.reuse();
                    }
                }
                return; // webPage doesn't need file processing
            } else {
                out.documentType = AyuConstants.DOCUMENT_TYPE_FILE;
            }
            int docType = out.documentType;
            if (docType == AyuConstants.DOCUMENT_TYPE_PHOTO || docType == AyuConstants.DOCUMENT_TYPE_FILE || docType == AyuConstants.DOCUMENT_TYPE_STORY) {
                File finalFile = new File("/");
                try {
                    if (copyFileToAttachments) {
                        finalFile = processAttachment(prefs);
                        TLRPC.MessageMedia m = MessageObject.getMedia(prefs.getMessage());
                        if (m != null && MessageObject.isVideoDocument(m.document)) {
                            Iterator<TLRPC.PhotoSize> it = m.document.thumbs.iterator();
                            while (true) {
                                if (!it.hasNext()) {
                                    break;
                                }
                                TLRPC.PhotoSize next = it.next();
                                if ((next instanceof TLRPC.TL_photoSize) && (processedAttachment = processAttachment(prefs.getAccountId(), next)) != null && !processedAttachment.getAbsolutePath().equals("/")) {
                                    out.hqThumbPath = processedAttachment.getAbsolutePath();
                                    break;
                                }
                            }
                        }
                    } else {
                        finalFile = FileLoader.getInstance(prefs.getAccountId()).getPathToMessage(prefs.getMessage());
                    }
                    TLRPC.Document doc = message.media.document;
                    if (doc != null) {
                        out.documentAttributesSerialized = serializeMultiple(doc.attributes);
                        out.thumbsSerialized = serializeMultiple(doc.thumbs);
                        out.mimeType = doc.mime_type;
                    }
                } catch (Exception e) {
                    FileLog.e("failed to save media", e);
                }
                String absolutePath = finalFile.getAbsolutePath();
                if (absolutePath.equals("/")) {
                    absolutePath = null;
                }
                out.mediaPath = absolutePath;

                // Serialize media object to preserve metadata even if file doesn't exist
                // This allows showing file info, thumbnails, and attributes even without the actual file
                if ((out.mediaPath == null || docType == AyuConstants.DOCUMENT_TYPE_STORY) && message.media != null) {
                    NativeByteBuffer data = null;
                    try {
                        int size = message.media.getObjectSize();
                        if (size > 0) {
                            data = new NativeByteBuffer(size);
                            message.media.serializeToStream(data);
                            data.rewind();
                            byte[] serialized = new byte[data.buffer.remaining()];
                            data.buffer.get(serialized);
                            out.documentSerialized = serialized;
                            if (BuildVars.LOGS_ENABLED) {
                                Log.d(TAG, "Media file not found, saved metadata for message " + message.id);
                            }
                        }
                    } catch (Exception e) {
                        FileLog.e("Failed to serialize media metadata", e);
                    } finally {
                        if (data != null) {
                            data.reuse();
                        }
                    }
                }
            }
        }
    }

    private static File processAttachment(int accountId, TLObject object) {
        File pathToAttach = FileLoader.getInstance(accountId).getPathToAttach(object);
        if (!pathToAttach.exists()) {
            File pathToAttach2 = FileLoader.getInstance(accountId).getPathToAttach(object, true);
            if (!pathToAttach2.getAbsolutePath().endsWith("/cache")) {
                pathToAttach = pathToAttach2;
            }
        }
        return processAttachment(pathToAttach, new File(AyuMessagesController.attachmentsPath, AyuUtils.getFilename(object, pathToAttach)));
    }

    private static File processAttachment(AyuSavePreferences prefs) {
        TLRPC.Message message = prefs.getMessage();
        if (message == null) return new File("/");
        if (message.media instanceof TLRPC.TL_messageMediaStory story && story.storyItem != null && story.storyItem.media != null) {
            TLRPC.MessageMedia storyMedia = story.storyItem.media;
            if (storyMedia.document != null) {
                return processAttachment(prefs.getAccountId(), storyMedia.document);
            } else if (storyMedia.photo != null) {
                return processAttachment(prefs.getAccountId(), storyMedia.photo);
            }
        }
        // 允许按 Wi-Fi / 移动网络限额补下载：只找现有路径会让大部分附件退化成"仅元数据"
        String path = AyuAttachments.getInstance(prefs.getAccountId()).getExistingPath(message, true);
        File source = TextUtils.isEmpty(path) || "/".equals(path)
                ? FileLoader.getInstance(prefs.getAccountId()).getPathToMessage(message)
                : new File(path);
        return processAttachment(source, new File(AyuMessagesController.attachmentsPath, AyuUtils.getFilename(message, source)));
    }

    private static File processAttachment(File source, File target) {
        if (source.exists()) {
            boolean success = AyuUtils.moveOrCopyFile(source, target);
            if (!success && BuildVars.LOGS_ENABLED) {
                Log.e(TAG, "Failed to move/copy media file from " + source.getAbsolutePath() + " to " + target.getAbsolutePath());
            }
            if (success) {
                target.setLastModified(System.currentTimeMillis());
                AyuMessagesController.trimAttachmentsFolderToLimit(target);
                return new File(target.getAbsolutePath());
            }
            return new File("/");
        }

        File directory = FileLoader.getDirectory(4);
        File encryptedFile = new File(directory, source.getName() + ".enc");
        if (encryptedFile.exists()) {
            File internalCacheDir = FileLoader.getInternalCacheDir();
            File keyFile = new File(internalCacheDir, encryptedFile.getName() + ".key");
            if (BuildVars.LOGS_ENABLED) {
                Log.d(TAG, "Found encrypted file, checking for key: " + keyFile.getAbsolutePath() + " exists=" + keyFile.exists());
            }
            if (keyFile.exists()) {
                try (EncryptedFileInputStream inputStream = new EncryptedFileInputStream(encryptedFile, keyFile); FileOutputStream outputStream = new FileOutputStream(target)) {
                    byte[] buffer = new byte[4 * 1024];
                    int read;
                    while ((read = inputStream.read(buffer)) != -1) {
                        outputStream.write(buffer, 0, read);
                    }
                    target.setLastModified(System.currentTimeMillis());
                    AyuMessagesController.trimAttachmentsFolderToLimit(target);
                    if (BuildVars.LOGS_ENABLED) {
                        Log.d(TAG, "Successfully decrypted and saved media to " + target.getAbsolutePath());
                    }
                    return target;
                } catch (Exception e) {
                    FileLog.e("encrypted media copy failed", e);
                    if (target.exists() && !target.delete()) {
                        target.deleteOnExit();
                    }
                    return new File("/");
                }
            }
        }

        if (BuildVars.LOGS_ENABLED) {
            Log.d(TAG, "Media file not found at " + source.getAbsolutePath() + ", will save metadata only");
        }
        return new File("/");
    }

    public static byte[] serializeMultiple(ArrayList<? extends TLObject> arrayList) {
        if (arrayList == null || arrayList.isEmpty()) {
            return null;
        }
        NativeByteBuffer data = null;
        try {
            int totalSize = 0;
            for (TLObject obj : arrayList) {
                if (obj != null) {
                    totalSize += obj.getObjectSize();
                }
            }
            if (totalSize <= 0) {
                return null;
            }
            data = new NativeByteBuffer(totalSize);
            for (TLObject o : arrayList) {
                if (o != null) {
                    o.serializeToStream(data);
                }
            }
            data.rewind();
            byte[] serializedBytes = new byte[data.remaining()];
            data.buffer.get(serializedBytes);
            return serializedBytes;
        } catch (Exception e) {
            FileLog.e("Failed to allocate buffer for message entities", e);
            return null;
        } finally {
            if (data != null) {
                data.reuse();
            }
        }
    }

    private static boolean shouldSaveMedia(AyuSavePreferences prefs) {
        if (NaConfig.INSTANCE.getMessageSavingSaveMedia().Bool() && prefs.getMessage().media != null) {
            if (DialogObject.isUserDialog(prefs.getDialogId())) {
                return NaConfig.INSTANCE.getSaveMediaInPrivateChats().Bool();
            }
            TLGen_Chat chat = MessagesController.getInstance(prefs.getAccountId()).getChat(Math.abs(prefs.getDialogId()));
            if (chat == null) {
                Log.d(TAG, "chat is null so saving media just in case");
                return true;
            }
            boolean isPublic = ChatObject.isPublic(chat);
            if (ChatObject.isChannelAndNotMegaGroup(chat)) {
                if (isPublic && NaConfig.INSTANCE.getSaveMediaInPublicChannels().Bool()) {
                    return true;
                }
                return !isPublic && NaConfig.INSTANCE.getSaveMediaInPrivateChannels().Bool();
            } else if (isPublic && NaConfig.INSTANCE.getSaveMediaInPublicGroups().Bool()) {
                return true;
            } else {
                return !isPublic && NaConfig.INSTANCE.getSaveMediaInPrivateGroups().Bool();
            }
        }
        return false;
    }

    public static boolean shouldSaveMedia(int accountId, long dialogId) {
        if (NaConfig.INSTANCE.getEnableSaveDeletedMessages().Bool() && NaConfig.INSTANCE.getMessageSavingSaveMedia().Bool()) {
            if (DialogObject.isUserDialog(dialogId)) {
                return NaConfig.INSTANCE.getSaveMediaInPrivateChats().Bool();
            }
            TLGen_Chat chat = MessagesController.getInstance(accountId).getChat(Math.abs(dialogId));
            if (chat == null) {
                return true;
            }
            boolean isPublic = ChatObject.isPublic(chat);
            if (ChatObject.isChannelAndNotMegaGroup(chat)) {
                if (isPublic && NaConfig.INSTANCE.getSaveMediaInPublicChannels().Bool()) {
                    return true;
                }
                return !isPublic && NaConfig.INSTANCE.getSaveMediaInPrivateChannels().Bool();
            } else if (isPublic && NaConfig.INSTANCE.getSaveMediaInPublicGroups().Bool()) {
                return true;
            } else {
                return !isPublic && NaConfig.INSTANCE.getSaveMediaInPrivateGroups().Bool();
            }
        }
        return false;
    }

    public static File decryptAndSaveMedia(String fileName, File encryptedFile, MessageObject messageObject) {
        if (!NaConfig.INSTANCE.getEnableSaveDeletedMessages().Bool()) {
            return null;
        }
        File AttachmentsDir = AyuMessagesController.attachmentsPath;
        if (!AttachmentsDir.exists() && !AttachmentsDir.mkdirs()) {
            return null;
        }
        if (TextUtils.isEmpty(fileName)) {
            if (encryptedFile == null || !encryptedFile.exists()) {
                return null;
            }
            fileName = encryptedFile.getName();
            if (fileName.endsWith(".enc")) {
                fileName = fileName.substring(0, fileName.length() - 4);
            }
        }
        long dialogId = messageObject != null ? messageObject.getDialogId() : 0;
        int messageId = messageObject != null ? messageObject.getId() : 0;
        String outputFileName = "ttl_" + dialogId + "_" + messageId + "_" + fileName;
        File outputFile = new File(AyuMessagesController.attachmentsPath, outputFileName);
        // check if already exists
        if (outputFile.exists() && outputFile.length() > 0) {
            if (BuildVars.LOGS_ENABLED) {
                Log.d(TAG, "Decrypted file already exists: " + outputFile.getAbsolutePath());
            }
            return outputFile;
        }
        // check for files saved with different naming pattern
        File existingFile = findExistingFileByBaseName(fileName); // heavy operation, maybe remove later
        if (existingFile != null) {
            if (BuildVars.LOGS_ENABLED) {
                Log.d(TAG, "File already saved: " + existingFile.getAbsolutePath());
            }
            return existingFile;
        }
        // decrypt and save
        File keyFile = new File(FileLoader.getInternalCacheDir(), encryptedFile.getName() + ".key");
        if (!keyFile.exists()) {
            if (BuildVars.LOGS_ENABLED) {
                Log.d(TAG, "Key file not found: " + keyFile.getAbsolutePath());
            }
            return null;
        }
        try (EncryptedFileInputStream inputStream = new EncryptedFileInputStream(encryptedFile, keyFile); FileOutputStream outputStream = new FileOutputStream(outputFile)) {
            byte[] readBuffer = new byte[8 * 1024];
            int bytesRead;
            while ((bytesRead = inputStream.read(readBuffer)) != -1) {
                outputStream.write(readBuffer, 0, bytesRead);
            }
            outputFile.setLastModified(System.currentTimeMillis());
            AyuMessagesController.trimAttachmentsFolderToLimitAsync(outputFile, null);
            if (BuildVars.LOGS_ENABLED) {
                Log.d(TAG, "Successfully decrypted and saved media to: " + outputFile.getAbsolutePath());
            }
            return outputFile;
        } catch (Exception e) {
            FileLog.e("Failed to decrypt and save media", e);
            if (outputFile.exists() && !outputFile.delete()) {
                outputFile.deleteOnExit();
            }
            return null;
        }
    }

    public static File findExistingFileByBaseNameFast(String baseName) {
        File attachmentsDir = AyuMessagesController.attachmentsPath;
        if (!attachmentsDir.exists() && !attachmentsDir.mkdirs()) {
            return null;
        }
        File exactMatch = new File(attachmentsDir, baseName);
        if (exactMatch.exists() && exactMatch.length() > 0) {
            return exactMatch;
        }
        return null;
    }

    public static File findExistingFileByBaseName(String baseName) {
        File attachmentsDir = AyuMessagesController.attachmentsPath;
        if (!attachmentsDir.exists() && !attachmentsDir.mkdirs()) {
            return null;
        }
        File exactMatch = new File(attachmentsDir, baseName);
        if (exactMatch.exists()) {
            return exactMatch;
        }
        String nameWithoutExtension = AyuUtils.removeExtension(baseName);
        String extension = AyuUtils.getExtension(baseName);
        // match files that either have the random suffix after '@' (name@rand.ext)
        // or have a size specifier followed by @ (name#WxH@rand.ext).
        File[] matchingFiles = attachmentsDir.listFiles((dir, name) -> {
            if (!name.endsWith(extension)) {
                return false;
            }
            if (name.equals(baseName)) {
                return true;
            }
            if (!name.startsWith(nameWithoutExtension)) {
                return false;
            }
            int length = nameWithoutExtension.length();
            if (name.length() <= length) {
                return false;
            }
            char ch = name.charAt(length);
            return (ch == '@' || ch == '#');
        });
        if (matchingFiles == null || matchingFiles.length == 0) {
            return null;
        }
        return getLargestNonEmpty(matchingFiles);
    }

    public static File getLargestNonEmpty(File[] files) {
        if (files == null || files.length == 0) {
            return null;
        }
        File best = null;
        long bestSize = -1;
        for (File f : files) {
            long len = f == null ? 0 : f.length();
            if (len > bestSize) {
                best = f;
                bestSize = len;
            }
        }
        return (bestSize > 0) ? best : null;
    }

    public static File saveDownloadedMedia(File downloadedFile) {
        if (!NaConfig.INSTANCE.getEnableSaveDeletedMessages().Bool()) {
            return null;
        }
        if (downloadedFile == null) {
            return null;
        }
        String filename = downloadedFile.getName();
        File outputFile = new File(AyuMessagesController.attachmentsPath, filename);
        if (outputFile.exists()) {
            return outputFile;
        }
        if (!downloadedFile.exists()) {
            if (outputFile.exists()) {
                return outputFile;
            }
            return null;
        }
        File result = processAttachment(downloadedFile, outputFile);
        if (result != null && "/".equals(result.getAbsolutePath())) {
            return null;
        }
        return result;
    }

    private static String ensureAttachmentAndUpdateMediaPath(AyuMessageBase base, TLRPC.Message message, int accountId) {
        try {
            final long userId = base.userId;
            final long dialogId = base.dialogId;
            final int messageId = base.messageId;
            String baseName = AyuUtils.getBaseFilename(message);
            if (TextUtils.isEmpty(baseName)) {
                return null;
            }
            String filePath = AyuUtils.getPathToMessage(accountId, message);
            // check if the file exists in the telegram cache folder (successfully downloaded after deserialization and saved by DELETED_MEDIA_LOADED_NOTIFICATION)
            if (!TextUtils.isEmpty(filePath)) {
                File from = new File(filePath);
                String attachmentsPath = AyuMessagesController.attachmentsPath.getAbsolutePath();
                if (from.exists() && !from.getAbsolutePath().startsWith(attachmentsPath)) {
                    File to = new File(attachmentsPath, baseName);
                    Utilities.globalQueue.postRunnable(() -> {
                        File result = processAttachment(from, to);
                        File resolved;
                        if (result != null && !"/".equals(result.getAbsolutePath()) && result.exists()) {
                            resolved = result;
                        } else {
                            resolved = findExistingFileByBaseNameFast(baseName);
                        }
                        if (resolved != null && resolved.exists() && resolved.length() > 0) {
                            String newPath = resolved.getAbsolutePath();
                            AyuMessagesController.getInstance().updateMediaPath(userId, dialogId, messageId, newPath);
                        }
                    });
                    File found = findExistingFileByBaseNameFast(baseName);
                    return found != null ? found.getAbsolutePath() : null;
                }
            }
            File found = findExistingFileByBaseNameFast(baseName);
            if (found == null && !TextUtils.isEmpty(filePath)) {
                found = findExistingFileByBaseNameFast(new File(filePath).getName());
            }
            if (found != null) {
                // update mediaPath in db when we discover an attachments copy
                final String newPath = found.getAbsolutePath();
                Utilities.globalQueue.postRunnable(() -> AyuMessagesController.getInstance().updateMediaPath(userId, dialogId, messageId, newPath));
                return newPath;
            }
        } catch (Exception e) {
            FileLog.e("ensureAttachmentAndUpdateMediaPath", e);
            return null;
        }
        return null;
    }

    public static boolean isExpiredDocument(MessageObject msg) {
        if (msg == null || msg.messageOwner == null || msg.messageOwner.media == null) {
            return false;
        }
        return msg.messageOwner.media.document instanceof TLRPC.TL_documentEmpty
                || msg.messageOwner.media instanceof TLRPC.TL_messageMediaDocument
                && msg.messageOwner.media.document == null;
    }

    public static boolean isExpiredPhoto(MessageObject msg) {
        if (msg == null || msg.messageOwner == null || msg.messageOwner.media == null) {
            return false;
        }
        return msg.messageOwner.media instanceof TLRPC.TL_messageMediaPhoto
                && msg.messageOwner.media.photo instanceof TLRPC.TL_photoEmpty;
    }

    public static TLGen_Peer getFromPeer(MessagesController messagesController, long peerId, TLGen_Chat dialogChat) {
        if (peerId < 0) {
            TLGen_Chat chat = messagesController.getChat(-peerId);
            if (chat == null && dialogChat != null) {
                boolean isGroup = ChatObject.isChannel(dialogChat) && dialogChat.megagroup;
                if (isGroup) {
                    TLGen_Peer_peerChannel peerChannel = new TLGen_Peer_peerChannel();
                    peerChannel.channel_id = -peerId;
                    return peerChannel;
                }
            }
        }
        return messagesController.getPeer(peerId);
    }

    private static SpannableStringBuilder oneViewIcon;
    private static SpannableStringBuilder expiringIcon;
    private static SpannableStringBuilder burntIcon;

    private static void initializeIcons() {
        // 图标只替换占位字符，不能扩展到后续追加的 TTL 文本和时间。
        if (oneViewIcon == null) {
            oneViewIcon = new SpannableStringBuilder("\u200B");
            oneViewIcon.setSpan(new ColoredImageSpan(Theme.chat_oneViewDrawable), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (expiringIcon == null) {
            expiringIcon = new SpannableStringBuilder("\u200B");
            expiringIcon.setSpan(new ColoredImageSpan(Theme.chat_expiringDrawable), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (burntIcon == null) {
            burntIcon = new SpannableStringBuilder("\u200B");
            burntIcon.setSpan(new ColoredImageSpan(Theme.chat_burntDrawable), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static CharSequence getBurntIcon() {
        initializeIcons();
        return new SpannableStringBuilder().append(burntIcon);
    }

    private static int getBurntIconWidth() {
        initializeIcons();
        return Theme.chat_burntDrawable.getIntrinsicWidth();
    }

    /**
     * 阅后即毁 / 自动销毁消息的时间标识。
     * <ul>
     *   <li>{@code ttl == 0x7FFFFFFF}：阅后即毁。非语音/圆视频显示 "one view" + 眼睛/已毁图标；
     *       语音/圆视频仅在已毁时显示已毁图标。</li>
     *   <li>其它 {@code ttl > 0}：显示 {@code Ns} + 倒计时/已毁图标。</li>
     * </ul>
     */
    public static Triple formatTTL(MessageObject messageObject, boolean withIcon) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return null;
        }
        int ttl = messageObject.messageOwner.ttl;
        if (ttl == 0) {
            return null;
        }
        TLRPC.MessageMedia media = messageObject.messageOwner.media;
        if (media == null || media instanceof TLRPC.TL_messageMediaEmpty || messageObject.messageOwner.ayuDeleted) {
            return null;
        }
        if (ttl < 0) {
            ttl = 0;
        }
        initializeIcons();
        boolean burned = AyuState.isMessageBurned(messageObject.currentAccount, messageObject.getDialogId(), messageObject.getId());
        SpannableStringBuilder sb = new SpannableStringBuilder();

        if (ttl == 0x7FFFFFFF) {
            // 阅后即毁
            if (!messageObject.isVoice() && !messageObject.isRoundVideo()) {
                CharSequence icon = burned ? getBurntIcon() : oneViewIcon;
                int width = burned ? getBurntIconWidth() : Theme.chat_oneViewDrawable.getIntrinsicWidth();
                if (withIcon) {
                    sb = (SpannableStringBuilder) sb.append(icon).append(" ");
                }
                return new Triple(sb.append(LocaleController.getString(R.string.OneViewTTL)), width, true);
            }
            if (burned && withIcon) {
                return new Triple(sb.append(getBurntIcon()).append(" "), getBurntIconWidth(), false);
            }
            return null;
        }

        // 定时自动销毁
        CharSequence icon = burned ? getBurntIcon() : expiringIcon;
        int width = burned ? getBurntIconWidth() : Theme.chat_expiringDrawable.getIntrinsicWidth();
        if (withIcon) {
            sb = (SpannableStringBuilder) sb.append(icon).append(" ");
        }
        return new Triple(sb.append(String.valueOf(ttl)).append("s"), width, true);
    }

    /**
     * {@link #formatTTL} 的返回结构：标识文本（含图标）、图标宽度、是否用 " | " 与时间分隔。
     */
    public static final class Triple {
        public final CharSequence text;
        public final int width;
        public final boolean useSeparator;

        Triple(CharSequence text, int width, boolean useSeparator) {
            this.text = text;
            this.width = width;
            this.useSeparator = useSeparator;
        }
    }

}
