package com.radolyn.ayugram.utils;

import com.radolyn.ayugram.controllers.AyuGhostController;
import com.radolyn.ayugram.AyuWorker;
import com.radolyn.ayugram.utils.network.TLRPCWrappedBypass;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.TLMethod;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.tgnet.TLEnumObject;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Stories.StoriesController;

public class AyuGhostUtils {

    private static final int OFFLINE_DELAY_MS = 1000;

    public static Long getDialogId(TLGen_InputPeer peer) {
        long dialogId;
        if (peer.chat_id != 0) {
            dialogId = -peer.chat_id;
        } else if (peer.channel_id != 0) {
            dialogId = -peer.channel_id;
        } else {
            dialogId = peer.user_id;
        }

        return dialogId;
    }

    public static Long getDialogId(TLGen_InputChannel peer) {
        return -peer.channel_id;
    }

    public static Long getDialogId(TLGen_InputEncryptedChat peer) {
        if (peer == null) {
            return null;
        }
        return (long) DialogObject.getEncryptedChatId(peer.chat_id);
    }

    public static ConnectionsManager getConnectionsManager() {
        return ConnectionsManager.getInstance(UserConfig.selectedAccount);
    }

    public static MessagesController getMessagesController() {
        return MessagesController.getInstance(UserConfig.selectedAccount);
    }

    public static MessagesStorage getMessagesStorage() {
        return MessagesStorage.getInstance(UserConfig.selectedAccount);
    }

    public static void markReadOnServer(int messageId, TLGen_InputPeer peer, boolean internal) {
        markReadOnServer(UserConfig.selectedAccount, messageId, peer, internal);
    }

    public static void markReadOnServer(int account, int messageId, TLGen_InputPeer peer, boolean internal) {
        TLMethod<?> req;
        if (peer instanceof TLGen_InputPeer_inputPeerChannel) {
            TLMethod_channels_readHistory request = new TLMethod_channels_readHistory();
            request.channel = MessagesController.getInputChannel(peer);
            request.max_id = messageId;
            req = request;
        } else {
            TLMethod_messages_readHistory request = new TLMethod_messages_readHistory();
            request.peer = peer;
            request.max_id = messageId;
            req = request;
        }

        AyuState.setAllowReadPacket(true, 1);
        ConnectionsManager.getInstance(account).sendRequest(new TLRPCWrappedBypass(req), (response, error) -> {
            if (error == null) {
                if (response instanceof TLGen_messages_AffectedMessages res) {
                    MessagesController.getInstance(account).processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                }
                if (internal) FileLog.d("GhostMode: Read-after-send request completed.");
                if (AyuGhostController.getInstance(account).isSendOfflinePacketAfterOnline() && !internal) {
                    AyuWorker.setOnline(account, true);
                }
            }
        });
    }

    public static void markReadOnServer(MessageObject message, boolean internal) {
        markReadOnServer(UserConfig.selectedAccount, message, internal);
    }

    public static void markReadOnServer(int account, MessageObject message, boolean internal) {
        int messageId = message.getId();
        long dialogId = message.getDialogId();
        MessagesController messagesController = MessagesController.getInstance(account);
        TLRPC.EncryptedChat encryptedChat = messagesController.getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
        TLGen_InputPeer inputPeer = messagesController.getInputPeer(message.messageOwner.peer_id);
        boolean readMessageContents = message.isVoice() || message.isRoundVideo();
        TLMethod<?> req;
        if (inputPeer instanceof TLGen_InputPeer_inputPeerChannel) {
            if (readMessageContents) {
                TLMethod_channels_readMessageContents request = new TLMethod_channels_readMessageContents();
                request.channel = MessagesController.getInputChannel(inputPeer);
                request.id.add(messageId);
                req = request;
            } else {
                TLMethod_channels_readHistory request = new TLMethod_channels_readHistory();
                request.channel = MessagesController.getInputChannel(inputPeer);
                request.max_id = messageId;
                req = request;
            }
        } else if (encryptedChat != null) {
            TLMethod_messages_readEncryptedHistory request = new TLMethod_messages_readEncryptedHistory();
            request.peer = new TLGen_InputEncryptedChat();
            request.peer.chat_id = encryptedChat.id;
            request.peer.access_hash = encryptedChat.access_hash;
            request.max_date = message.messageOwner.date != 0 ? message.messageOwner.date : ConnectionsManager.getInstance(account).getCurrentTime();
            req = request;
        } else if (readMessageContents) {
            TLMethod_messages_readMessageContents request = new TLMethod_messages_readMessageContents();
            request.id.add(messageId);
            req = request;
        } else {
            TLMethod_messages_readHistory request = new TLMethod_messages_readHistory();
            request.peer = inputPeer;
            request.max_id = messageId;
            req = request;
        }

        AyuState.setAllowReadPacket(true, 1);
        ConnectionsManager.getInstance(account).sendRequest(new TLRPCWrappedBypass(req), (response, error) -> {
            if (error == null) {
                if (response instanceof TLGen_messages_AffectedMessages res) {
                    messagesController.processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                }
                if (internal) FileLog.d("GhostMode: Read-after-send request completed.");
                if (AyuGhostController.getInstance(account).isSendOfflinePacketAfterOnline() && !internal) {
                    AyuWorker.setOnline(account, true);
                }
            }
        });
    }

    public static void performStatusRequest(Boolean offline) {
        performStatusRequest(UserConfig.selectedAccount, offline);
    }

    public static void performStatusRequest(int account, Boolean offline) {
        TLMethod_account_updateStatus offlineRequest = new TLMethod_account_updateStatus();
        offlineRequest.offline = offline;

        ConnectionsManager.getInstance(account).sendRequest(new TLRPCWrappedBypass(offlineRequest), (response, error) -> FileLog.d("GhostMode: Status request completed."));
    }


    public static InterceptResult interceptRequest(TLObject object, RequestDelegate onCompleteOrig) {
        return interceptRequest(object, onCompleteOrig, UserConfig.selectedAccount);
    }


    public static InterceptResult interceptRequest(TLObject object, RequestDelegate onCompleteOrig, int account) {
        if (object instanceof TLRPCWrappedBypass) {
            return InterceptResult.Proceed(onCompleteOrig);
        }

        Long dialogId = extractDialogId(object);
        int readType = dialogId != null ? AyuGhostPreferences.getReadException(dialogId) : AyuGhostPreferences.TYPE_DEFAULT;
        int typingType = dialogId != null ? AyuGhostPreferences.getTypingException(dialogId) : AyuGhostPreferences.TYPE_DEFAULT;

        if (object instanceof TLMethod_messages_setTyping || object instanceof TLMethod_messages_setEncryptedTyping) {
            boolean block;
            if (!AyuGhostController.getInstance(account).isSendUploadProgress()) {
                block = AyuGhostPreferences.shouldBlockWhenGlobalDisabled(typingType);
            } else {
                block = AyuGhostPreferences.shouldBlockWhenGlobalEnabled(typingType);
            }
            if (block) {
                FileLog.d("GhostMode: Blocking typing status request.");
                return InterceptResult.Blocked(onCompleteOrig);
            }
        }

        if (isReadMessageRequest(object)) {
            boolean block;
            if (!AyuGhostController.getInstance(account).isSendReadMessagePackets()) {
                block = !AyuState.getAllowReadPacket() && AyuGhostPreferences.shouldBlockWhenGlobalDisabled(readType);
            } else {
                block = AyuGhostPreferences.shouldBlockWhenGlobalEnabled(readType);
            }
            if (block) {
                FileLog.d("GhostMode: Blocking read status request and sending fake response.");
                sendFakeReadResponse(object, onCompleteOrig);
                return InterceptResult.Blocked(onCompleteOrig);
            }
        }
        if (isReadStoriesRequest(object)) {
            boolean block;
            if (!AyuGhostController.getInstance(account).isSendReadStoriesPackets()) {
                block = AyuGhostPreferences.shouldBlockWhenGlobalDisabled(readType);
            } else {
                block = AyuGhostPreferences.shouldBlockWhenGlobalEnabled(readType);
            }
            if (block) {
                FileLog.d("GhostMode: Blocking story read request.");
                return InterceptResult.Blocked(onCompleteOrig);
            }
        }

        if (!AyuGhostController.getInstance(account).isSendOnlinePackets() && object instanceof TLMethod_account_updateStatus updateStatus) {
            FileLog.d("GhostMode: Forcing offline status in updateStatus request.");
            updateStatus.offline = true;
        }

        RequestDelegate effectiveOnComplete = wrapOnComplete(object, onCompleteOrig, account);

        return InterceptResult.Proceed(effectiveOnComplete);
    }

    private static RequestDelegate wrapOnComplete(TLObject object, RequestDelegate onCompleteOrig, int account) {
        boolean markReadAfter = shouldHandleReadAfterSend(object, account);
        boolean goOfflineAfter = shouldHandleOfflineAfterSend(object, account);
        if (!markReadAfter && !goOfflineAfter) {
            return onCompleteOrig;
        }

        TLGen_InputPeer peer = extractPeerFromSendObject(object);
        return (response, error) -> {
            if (onCompleteOrig != null) {
                Utilities.stageQueue.postRunnable(() -> onCompleteOrig.run(response, error));
            }
            if (markReadAfter && peer != null) {
                var dialogId = AyuGhostUtils.getDialogId(peer);
                MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() ->
                        MessagesStorage.getInstance(account).getDialogMaxMessageId(dialogId, maxId ->
                                markReadOnServer(account, maxId, peer, true)
                        )
                );
            }
            if (goOfflineAfter) {
                FileLog.d("GhostMode: Triggering AyuWorker periodic offline schedule.");
                AyuWorker.setOnline(account, true);
            }
        };
    }

    private static boolean shouldHandleReadAfterSend(TLObject object, int account) {
        return AyuGhostController.getInstance(account).isMarkReadAfterSend()
                && !AyuGhostController.getInstance(account).isSendReadMessagePackets()
                && isAfterActionRequest(object);
    }

    private static boolean shouldHandleOfflineAfterSend(TLObject object, int account) {
        if (!AyuGhostController.getInstance(account).isSendOfflinePacketAfterOnline() || !isOnlineActivityRequest(object, account)) {
            return false;
        }
        TLGen_InputPeer peer = extractPeerFromSendObject(object);
        if (peer != null && AyuGhostPreferences.getTypingException(getDialogId(peer)) == AyuGhostPreferences.TYPE_FORCE_ALLOW) {
            return false;
        }
        FileLog.d("GhostMode: Wrapping callback for offline-after-send via AyuWorker.");
        return true;
    }

    /**
     * 判定请求是否会在服务端留下活动痕迹（可能把账号标为在线）。
     * 命中的请求完成后由 AyuWorker 在数秒内补发 offline 包，避免 ghost 模式下残留在线状态。
     */
    private static boolean isOnlineActivityRequest(TLObject object, int account) {
        if (isMessageSendRequest(object) || isReadMessageRequest(object)) {
            return true;
        }
        if (AyuGhostController.getInstance(account).isMarkReadAfterSend()
                && (object instanceof TLMethod_messages_sendReaction
                || object instanceof TLMethod_messages_sendPaidReaction
                || object instanceof TLMethod_messages_sendVote)) {
            return true;
        }
        return object instanceof TLMethod_messages_createChat
                || object instanceof TLMethod_channels_createChannel
                || object instanceof TLMethod_messages_createForumTopic
                || object instanceof TLMethod_messages_deleteTopicHistory
                || object instanceof TLMethod_messages_editForumTopic
                || object instanceof TLMethod_channels_leaveChannel
                || object instanceof TLMethod_messages_updatePinnedMessage
                || object instanceof TLMethod_phone_requestCall
                || object instanceof TLMethod_phone_acceptCall
                || object instanceof TLMethod_phone_confirmCall
                || object instanceof TLMethod_stories_sendStory
                || object instanceof TLMethod_stories_sendReaction
                || object instanceof TLMethod_stories_readStories;
    }

    private static boolean isAfterActionRequest(TLObject object) {
        return isMessageSendRequest(object)
                || object instanceof TLMethod_messages_sendReaction
                || object instanceof TLMethod_messages_sendVote;
    }

    private static Long extractDialogId(TLObject object) {
        if (object instanceof TLMethod_messages_setTyping obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_setEncryptedTyping obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readHistory obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readEncryptedHistory obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readDiscussion obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_sendMessage obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_sendMedia obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_sendMultiMedia obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_forwardMessages obj) {
            return getDialogId(obj.to_peer);
        } else if (object instanceof TLMethod_messages_sendInlineBotResult obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_sendReaction obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_sendVote obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_editMessage obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readSavedHistory obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_markDialogUnread obj) {
            if (obj.peer instanceof TLGen_InputDialogPeer_inputDialogPeer dialogPeer) {
                return getDialogId(dialogPeer.peer);
            }
            return null;
        } else if (object instanceof TLMethod_stories_readStories obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_stories_incrementStoryViews obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_channels_readHistory obj) {
            return getDialogId(obj.channel);
        } else if (object instanceof TLMethod_channels_readMessageContents obj) {
            return getDialogId(obj.channel);
        } else if (object instanceof TLMethod_messages_getMessagesViews obj) {
            return getDialogId(obj.peer);
        }
        return null;
    }

    private static void sendFakeReadResponse(TLObject object, RequestDelegate onCompleteOrig) {
        final TLObject fakeRes;
        if (object instanceof TLMethod_messages_getMessagesViews) {
            // The view counter casts the response to messages.messageViews, so the fake reply has
            // to match that type; empty vectors make the caller skip every message.
            fakeRes = new TLGen_messages_MessageViews();
        } else if (object instanceof TLMethod_channels_readMessageContents
                || object instanceof TLMethod_channels_readHistory
                || object instanceof TLMethod_messages_readEncryptedHistory
                || object instanceof TLMethod_messages_markDialogUnread) {
            fakeRes = new TLEnumObject<>(TLGen_Bool.boolTrue);
        } else {
            var affected = new TLGen_messages_AffectedMessages();
            affected.pts = -1;
            affected.pts_count = 0;
            fakeRes = affected;
        }
        Utilities.stageQueue.postRunnable(() -> {
            try {
                if (onCompleteOrig != null) {
                    onCompleteOrig.run(fakeRes, null);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    private static TLGen_InputPeer extractPeerFromSendObject(TLObject object) {
        if (object instanceof TLRPC.TL_messages_sendMessage) {
            return ((TLRPC.TL_messages_sendMessage) object).peer;
        } else if (object instanceof TLRPC.TL_messages_sendMedia) {
            return ((TLRPC.TL_messages_sendMedia) object).peer;
        } else if (object instanceof TLMethod_messages_sendMultiMedia) {
            return ((TLMethod_messages_sendMultiMedia) object).peer;
        } else if (object instanceof TLMethod_messages_forwardMessages) {
            return ((TLMethod_messages_forwardMessages) object).to_peer;
        } else if (object instanceof TLMethod_messages_sendInlineBotResult) {
            return ((TLMethod_messages_sendInlineBotResult) object).peer;
        } else if (object instanceof TLMethod_messages_sendReaction) {
            return ((TLMethod_messages_sendReaction) object).peer;
        } else if (object instanceof TLMethod_messages_sendVote) {
            return ((TLMethod_messages_sendVote) object).peer;
        } else if (object instanceof TLMethod_messages_editMessage) {
            return ((TLMethod_messages_editMessage) object).peer;
        }
        return null;
    }

    private static boolean isReadMessageRequest(TLObject object) {
        return object instanceof TLMethod_messages_readHistory ||
                object instanceof TLMethod_messages_readEncryptedHistory ||
                object instanceof TLMethod_messages_readDiscussion ||
                object instanceof TLMethod_messages_readMessageContents ||
                object instanceof TLMethod_channels_readMessageContents ||
                object instanceof TLMethod_channels_readHistory ||
                object instanceof TLMethod_messages_readSavedHistory ||
                object instanceof TLMethod_messages_markDialogUnread ||
                object instanceof TLMethod_messages_getMessagesViews obj && obj.increment;
    }

    private static boolean isReadStoriesRequest(TLObject object) {
        return object instanceof TLMethod_stories_readStories ||
                object instanceof TLMethod_stories_incrementStoryViews;
    }

    private static boolean isMessageSendRequest(TLObject object) {
        return object instanceof TLRPC.TL_messages_sendMessage ||
                object instanceof TLRPC.TL_messages_sendMedia ||
                object instanceof TLMethod_messages_sendMultiMedia ||
                object instanceof TLMethod_messages_forwardMessages ||
                (object instanceof TLMethod<?> method && "messages.forwardMessage".equals(method.getName())) ||
                object instanceof TLMethod_messages_sendInlineBotResult ||
                object instanceof TLMethod_messages_sendEncrypted ||
                object instanceof TLMethod_messages_sendEncryptedFile ||
                object instanceof TLRPC.TL_messages_sendEncryptedMultiMedia ||
                object instanceof TLMethod_messages_sendEncryptedService ||
                object instanceof TLMethod_messages_editMessage;
    }

    public record InterceptResult(boolean blockRequest, RequestDelegate effectiveOnComplete) {

        public static InterceptResult Blocked(RequestDelegate originalOnComplete) {
                return new InterceptResult(true, originalOnComplete);
            }

            public static InterceptResult Proceed(RequestDelegate effectiveOnComplete) {
                return new InterceptResult(false, effectiveOnComplete);
            }
        }

    public static boolean maybeSuggestGhostBeforeStory(android.content.Context context, int account, long dialogId, Runnable onProceed) {
        if (!AyuGhostController.getInstance(account).isSuggestGhostModeBeforeViewingStory()) {
            return false;
        }
        if (AyuGhostController.getInstance(account).isGhostModeActive()) {
            return false;
        }
        long selfUserId = UserConfig.getInstance(account).getClientUserId();
        if (dialogId == selfUserId || dialogId == 0) {
            return false;
        }
        StoriesController storiesController = MessagesController.getInstance(account).getStoriesController();
        if (storiesController == null || !storiesController.hasUnreadStories(dialogId)) {
            return false;
        }
        if (context == null) {
            return false;
        }

        AlertDialog dlg = new AlertDialog(context, 0);
        dlg.setTitle(LocaleController.getString(R.string.SuggestGhostModeBeforeStoryTitle));
        dlg.setMessage(LocaleController.getString(R.string.SuggestGhostModeBeforeStoryMessage));
        dlg.setPositiveButton(LocaleController.getString(R.string.SuggestGhostModeBeforeStoryEnable), (d, w) -> {
            AyuGhostController.getInstance(account).setGhostMode(true);
            if (onProceed != null) {
                onProceed.run();
            }
        });
        dlg.setNegativeButton(LocaleController.getString(R.string.SuggestGhostModeBeforeStorySkip), (d, w) -> {
            if (onProceed != null) {
                onProceed.run();
            }
        });
        dlg.setOnCancelListener(d -> {
        });
        dlg.show();
        return true;
    }
}
