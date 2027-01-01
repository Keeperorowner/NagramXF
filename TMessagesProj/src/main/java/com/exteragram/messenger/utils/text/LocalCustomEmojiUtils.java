package com.exteragram.messenger.utils.text;

import android.content.SharedPreferences;
import android.text.TextUtils;

import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.Components.AnimatedEmojiDrawable;

import java.util.ArrayList;
import java.util.HashSet;

import xyz.nextalone.nagram.NaConfig;

public final class LocalCustomEmojiUtils {

    public static final int MODE_OFF = 0;
    public static final int MODE_STICKER = 1;
    public static final int MODE_LOCAL = 2;

    private static final String EMOJI_LINK_PREFIX = "tg://emoji?id=";
    private static final String PREF_HINT_SHOWN_PREFIX = "local_premium_emoji_hint_";

    private static volatile boolean legacyMigrated;

    private LocalCustomEmojiUtils() {
    }

    public static int getMode() {
        if (!legacyMigrated) {
            legacyMigrated = true;
            try {
                SharedPreferences prefs = NaConfig.INSTANCE.getPreferences();
                String key = NaConfig.INSTANCE.getSendPremiumEmojis().getKey();
                if (!prefs.contains(key)) {
                    if (prefs.contains("CustomEmojiMode")) {
                        NaConfig.INSTANCE.getSendPremiumEmojis().setConfigInt(prefs.getInt("CustomEmojiMode", MODE_LOCAL));
                    } else if (NaConfig.INSTANCE.getSendLockedCustomEmojiAsSticker().Bool()) {
                        NaConfig.INSTANCE.getSendPremiumEmojis().setConfigInt(MODE_STICKER);
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        return NaConfig.INSTANCE.getSendPremiumEmojis().Int();
    }

    public static boolean canSendAsSticker(int currentAccount) {
        return !UserConfig.getInstance(currentAccount).isPremium() && getMode() == MODE_STICKER;
    }

    public static boolean canUseLocalPremiumEmojis(int currentAccount) {
        return !UserConfig.getInstance(currentAccount).isPremium() && getMode() == MODE_LOCAL;
    }

    public static boolean canUseLocalPremiumEmojis() {
        return canUseLocalPremiumEmojis(UserConfig.selectedAccount);
    }

    public static boolean canInstallPremiumEmojiPacks() {
        return getMode() != MODE_OFF;
    }

    public static boolean isHintShown(int currentAccount) {
        return MessagesController.getGlobalMainSettings().getBoolean(PREF_HINT_SHOWN_PREFIX + currentAccount, false);
    }

    public static void markHintShown(int currentAccount) {
        MessagesController.getGlobalMainSettings().edit().putBoolean(PREF_HINT_SHOWN_PREFIX + currentAccount, true).apply();
    }

    public static boolean parseCustomEmojis(CharSequence text, ArrayList<TLRPC.MessageEntity> entities) {
        if (TextUtils.isEmpty(text) || entities == null || entities.isEmpty()) {
            return false;
        }
        boolean parsed = false;
        for (int i = 0; i < entities.size(); i++) {
            TLRPC.MessageEntity entity = entities.get(i);
            if (!(entity instanceof TLRPC.TL_messageEntityTextUrl)) {
                continue;
            }
            TLRPC.TL_messageEntityTextUrl textUrl = (TLRPC.TL_messageEntityTextUrl) entity;
            String url = textUrl.url;
            if (url == null || !url.startsWith(EMOJI_LINK_PREFIX)) {
                continue;
            }
            int offset = textUrl.offset;
            int length = textUrl.length;
            if (offset < 0 || length <= 0 || offset + length > text.length()) {
                continue;
            }
            try {
                long documentId = Long.parseLong(url.substring(EMOJI_LINK_PREFIX.length()));
                int[] count = new int[1];
                ArrayList<Emoji.EmojiSpanRange> emojis = Emoji.parseEmojis(
                        text.subSequence(offset, offset + length).toString(),
                        count
                );
                if (count[0] > 0 && emojis.size() == 1) {
                    TLRPC.TL_messageEntityCustomEmoji customEmoji = new TLRPC.TL_messageEntityCustomEmoji();
                    customEmoji.document_id = documentId;
                    customEmoji.offset = offset;
                    customEmoji.length = length;
                    customEmoji.local = true;
                    entities.set(i, customEmoji);
                    parsed = true;
                }
            } catch (NumberFormatException e) {
                FileLog.e("Failed to parse custom emoji id: " + url, e);
            }
        }
        return parsed;
    }

    public static boolean isCustomEmojiOnlyLinkMessage(TLRPC.Message message) {
        if (message == null || message.entities == null || message.entities.isEmpty() || !MessageObject.isMediaEmptyWebpage(message)) {
            return false;
        }
        boolean foundEmojiLink = false;
        for (int i = 0; i < message.entities.size(); i++) {
            TLRPC.MessageEntity entity = message.entities.get(i);
            if (entity instanceof TLRPC.TL_messageEntityTextUrl) {
                String url = ((TLRPC.TL_messageEntityTextUrl) entity).url;
                if (url == null || !url.startsWith(EMOJI_LINK_PREFIX)) {
                    return false;
                }
                foundEmojiLink = true;
            } else if (entity instanceof TLRPC.TL_messageEntityCustomEmoji) {
                if (((TLRPC.TL_messageEntityCustomEmoji) entity).local) {
                    foundEmojiLink = true;
                }
            } else if (entity instanceof TLRPC.TL_messageEntityUrl || entity instanceof TLRPC.TL_messageEntityEmail) {
                return false;
            }
        }
        return foundEmojiLink;
    }

    public static void replaceCustomEmojis(int currentAccount, long dialogId, ArrayList<TLRPC.MessageEntity> entities) {
        if (entities == null || entities.isEmpty() || !canUseLocalPremiumEmojis(currentAccount)) {
            return;
        }
        if (dialogId == UserConfig.getInstance(currentAccount).getClientUserId()) {
            return;
        }
        HashSet<Long> groupEmojiIds = null;
        if (dialogId < 0) {
            TLGen_ChatFull chatFull = MessagesController.getInstance(currentAccount).getChatFull(-dialogId);
            if (chatFull != null && chatFull.emojiset != null) {
                TLRPC.TL_messages_stickerSet set = MediaDataController.getInstance(currentAccount).getGroupStickerSetById(chatFull.emojiset);
                if (set != null && set.documents != null) {
                    groupEmojiIds = new HashSet<>(set.documents.size());
                    for (int i = 0; i < set.documents.size(); i++) {
                        groupEmojiIds.add(set.documents.get(i).id);
                    }
                }
            }
        }
        for (int i = 0; i < entities.size(); i++) {
            TLRPC.MessageEntity entity = entities.get(i);
            if (entity instanceof TLRPC.TL_messageEntityCustomEmoji) {
                TLRPC.TL_messageEntityCustomEmoji customEmoji = (TLRPC.TL_messageEntityCustomEmoji) entity;
                if (groupEmojiIds != null && groupEmojiIds.contains(customEmoji.document_id)) {
                    continue;
                }
                TLRPC.Document doc = customEmoji.document;
                if (doc == null) {
                    doc = AnimatedEmojiDrawable.findDocument(currentAccount, customEmoji.document_id);
                }
                if (!MessageObject.isFreeEmoji(doc)) {
                    entities.set(i, toCustomEmojiLink(customEmoji));
                }
            }
        }
    }

    public static void replaceLocalCustomEmojis(ArrayList<TLRPC.MessageEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        for (int i = 0; i < entities.size(); i++) {
            TLRPC.MessageEntity entity = entities.get(i);
            if (entity instanceof TLRPC.TL_messageEntityCustomEmoji) {
                TLRPC.TL_messageEntityCustomEmoji customEmoji = (TLRPC.TL_messageEntityCustomEmoji) entity;
                if (customEmoji.local) {
                    entities.set(i, toCustomEmojiLink(customEmoji));
                }
            }
        }
    }

    private static TLRPC.TL_messageEntityTextUrl toCustomEmojiLink(TLRPC.TL_messageEntityCustomEmoji customEmoji) {
        TLRPC.TL_messageEntityTextUrl textUrl = new TLRPC.TL_messageEntityTextUrl();
        textUrl.offset = customEmoji.offset;
        textUrl.length = customEmoji.length;
        textUrl.url = EMOJI_LINK_PREFIX + customEmoji.document_id;
        return textUrl;
    }
}
