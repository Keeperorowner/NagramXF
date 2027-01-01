package com.radolyn.ayugram.utils;

import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tlgen.*;

import java.util.ArrayList;

import tw.nekomimi.nekogram.helpers.PasscodeHelper;

public class PeekOnlineHelper {

    public interface Callback {
        void onSuccess(TLGen_User user, String formattedStatus, int sourceAccount);

        void onError(TLRPC.TL_error error);

        void onExactStatusUnavailable();

        void onRestoreFailed(TLRPC.TL_error error, int account);
    }

    public static void peekOnline(int currentAccount, TLGen_User user, Callback callback) {
        if (callback == null) {
            return;
        }
        if (user == null || user.bot || UserObject.isDeleted(user) || UserObject.isUserSelf(user)) {
            callback.onError(null);
            return;
        }
        if (isUserVisibleAsOnline(currentAccount, user)) {
            callback.onSuccess(user, LocaleController.formatUserStatus(currentAccount, user), currentAccount);
            return;
        }

        MessagesController messagesController = MessagesController.getInstance(currentAccount);
        TLGen_InputUser targetInputUser = messagesController.getInputUser(user);
        if (targetInputUser instanceof TLGen_InputUser_inputUserEmpty) {
            callback.onError(null);
            return;
        }

        attemptPeek(collectProbeAccounts(currentAccount), 0, user, null, callback);
    }

    private static boolean isUserVisibleAsOnline(int currentAccount, TLGen_User user) {
        TLGen_UserStatus status = user.status;
        if (status == null) {
            return false;
        }
        int currentTime = ConnectionsManager.getInstance(currentAccount).getCurrentTime();
        if (status instanceof TLGen_UserStatus_userStatusOnline && status.expires > currentTime) {
            return true;
        }
        if (status.expires <= 0) {
            return MessagesController.getInstance(currentAccount).onlinePrivacy.containsKey(user.id);
        }
        return false;
    }

    private static void attemptPeek(ArrayList<Integer> probeAccounts, int index, TLGen_User originalUser, TLRPC.TL_error lastError, Callback callback) {
        if (index >= probeAccounts.size()) {
            if (lastError != null) {
                callback.onError(lastError);
            } else {
                callback.onExactStatusUnavailable();
            }
            return;
        }

        int probeAccount = probeAccounts.get(index);
        resolveUserForAccount(probeAccount, originalUser, resolvedUser -> {
            if (resolvedUser == null) {
                attemptPeek(probeAccounts, index + 1, originalUser, lastError, callback);
                return;
            }

            peekOnlineSingleAccount(probeAccount, resolvedUser, new SingleAccountCallback() {
                @Override
                public void onSuccess(TLGen_User user) {
                    callback.onSuccess(user, LocaleController.formatUserStatus(probeAccount, user), probeAccount);
                }

                @Override
                public void onContinue(TLRPC.TL_error error) {
                    attemptPeek(probeAccounts, index + 1, originalUser, error != null ? error : lastError, callback);
                }

                @Override
                public void onRestoreFailed(TLRPC.TL_error error) {
                    callback.onRestoreFailed(error, probeAccount);
                }
            });
        });
    }

    private static ArrayList<Integer> collectProbeAccounts(int currentAccount) {
        ArrayList<Integer> accounts = new ArrayList<>();
        if (UserConfig.getInstance(currentAccount).isClientActivated()) {
            accounts.add(currentAccount);
        }
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            if (account == currentAccount || !UserConfig.getInstance(account).isClientActivated() || PasscodeHelper.isAccountHidden(account)) {
                continue;
            }
            accounts.add(account);
        }
        return accounts;
    }

    private static void resolveUserForAccount(int account, TLGen_User originalUser, ResolvedUserCallback callback) {
        MessagesController messagesController = MessagesController.getInstance(account);
        TLGen_User resolvedUser = messagesController.getUser(originalUser.id);
        if (resolvedUser == null) {
            resolvedUser = MessagesStorage.getInstance(account).getUserSync(originalUser.id);
            if (resolvedUser != null) {
                messagesController.putUser(resolvedUser, true, true);
            }
        }
        if (resolvedUser != null) {
            callback.onResolved(resolvedUser);
            return;
        }
        if (TextUtils.isEmpty(originalUser.username)) {
            callback.onResolved(null);
            return;
        }
        messagesController.getUserNameResolver().resolve(originalUser.username, peerId -> {
            if (peerId == null || peerId <= 0 || peerId != originalUser.id) {
                callback.onResolved(null);
                return;
            }
            TLGen_User user = messagesController.getUser(peerId);
            if (user == null) {
                user = MessagesStorage.getInstance(account).getUserSync(peerId);
                if (user != null) {
                    messagesController.putUser(user, true, true);
                }
            }
            callback.onResolved(user);
        });
    }

    private static void peekOnlineSingleAccount(int currentAccount, TLGen_User user, SingleAccountCallback callback) {
        MessagesController messagesController = MessagesController.getInstance(currentAccount);
        TLGen_InputUser targetInputUser = messagesController.getInputUser(user);
        if (targetInputUser instanceof TLGen_InputUser_inputUserEmpty) {
            callback.onContinue(null);
            return;
        }

        TLMethod_account_getPrivacy request = new TLMethod_account_getPrivacy();
        request.key = TLGen_InputPrivacyKey.inputPrivacyKeyStatusTimestamp;
        ConnectionsManager.getInstance(currentAccount).sendRequest(request, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error != null) {
                callback.onContinue(error);
                return;
            }
            if (!(response instanceof TLGen_account_PrivacyRules)) {
                callback.onContinue(null);
                return;
            }

            TLGen_account_PrivacyRules privacyRules = (TLGen_account_PrivacyRules) response;
            messagesController.putUsers(privacyRules.users, false);
            messagesController.putChats(privacyRules.chats, false);
            ContactsController.getInstance(currentAccount).setPrivacyRules(privacyRules.rules, ContactsController.PRIVACY_RULES_TYPE_LASTSEEN);

            ArrayList<TLGen_PrivacyRule> originalRules = privacyRules.rules != null ? privacyRules.rules : new ArrayList<>();

            Boolean alreadyAllowed = evaluateTargetAllowed(originalRules, user);
            if (Boolean.TRUE.equals(alreadyAllowed)) {
                fetchUserStatus(currentAccount, user, targetInputUser, (fetchedUser, fetchError) -> {
                    if (fetchError != null) {
                        callback.onContinue(fetchError);
                    } else if (isExactStatusAvailable(fetchedUser)) {
                        callback.onSuccess(fetchedUser);
                    } else {
                        callback.onContinue(null);
                    }
                });
                return;
            }

            ArrayList<TLGen_InputPrivacyRule> originalInputRules = buildInputRules(messagesController, originalRules, targetInputUser, user.id, false);
            ArrayList<TLGen_InputPrivacyRule> temporaryInputRules = buildInputRules(messagesController, originalRules, targetInputUser, user.id, true);
            if (originalInputRules == null || temporaryInputRules == null) {
                callback.onContinue(null);
                return;
            }

            applyPrivacyRules(currentAccount, temporaryInputRules, (temporaryResponse, temporaryError) -> {
                if (temporaryError != null || temporaryResponse == null) {
                    callback.onContinue(temporaryError);
                    return;
                }
                messagesController.putUsers(temporaryResponse.users, false);
                messagesController.putChats(temporaryResponse.chats, false);
                ContactsController.getInstance(currentAccount).setPrivacyRules(temporaryResponse.rules, ContactsController.PRIVACY_RULES_TYPE_LASTSEEN);

                fetchUserStatus(currentAccount, user, targetInputUser, (fetchedUser, fetchError) ->
                    restorePrivacyRules(currentAccount, originalInputRules, () -> {
                        if (fetchError != null) {
                            callback.onContinue(fetchError);
                        } else if (isExactStatusAvailable(fetchedUser)) {
                            callback.onSuccess(fetchedUser);
                        } else {
                            callback.onContinue(null);
                        }
                    }, callback)
                );
            });
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void restorePrivacyRules(int currentAccount, ArrayList<TLGen_InputPrivacyRule> originalInputRules, Runnable onRestoreSuccess, SingleAccountCallback callback) {
        applyPrivacyRules(currentAccount, originalInputRules, (restoreResponse, restoreError) -> {
            if (restoreError != null || restoreResponse == null) {
                FileLog.e("PeekOnline: failed to restore privacy rules" + (restoreError != null ? ": " + restoreError.text : ""));
                callback.onRestoreFailed(restoreError);
                return;
            }
            MessagesController.getInstance(currentAccount).putUsers(restoreResponse.users, false);
            MessagesController.getInstance(currentAccount).putChats(restoreResponse.chats, false);
            ContactsController.getInstance(currentAccount).setPrivacyRules(restoreResponse.rules, ContactsController.PRIVACY_RULES_TYPE_LASTSEEN);
            if (onRestoreSuccess != null) {
                onRestoreSuccess.run();
            }
        });
    }

    private static void fetchUserStatus(int currentAccount, TLGen_User user, TLGen_InputUser targetInputUser, UserStatusCallback callback) {
        TLMethod_users_getUsers request = new TLMethod_users_getUsers();
        request.id.add(targetInputUser);
        ConnectionsManager.getInstance(currentAccount).sendRequest(request, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error != null) {
                callback.onComplete(null, error);
                return;
            }

            TLGen_User fetchedUser = extractUser(response, user.id);
            if (fetchedUser != null) {
                ArrayList<TLGen_User> users = new ArrayList<>(1);
                users.add(fetchedUser);
                MessagesController.getInstance(currentAccount).putUsers(users, false);
                if (fetchedUser.status instanceof TLGen_UserStatus_userStatusOffline && fetchedUser.status.expires > 0) {
                    LastSeenHelper.saveLastSeen(currentAccount, fetchedUser.id, fetchedUser.status.expires);
                }
            }
            callback.onComplete(fetchedUser, null);
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static TLGen_User extractUser(TLObject response, long userId) {
        if (!(response instanceof Vector)) {
            return null;
        }
        ArrayList<Object> objects = ((Vector) response).objects;
        for (int i = 0; i < objects.size(); i++) {
            Object object = objects.get(i);
            if (object instanceof TLGen_User) {
                TLGen_User fetchedUser = (TLGen_User) object;
                if (fetchedUser.id == userId) {
                    return fetchedUser;
                }
            }
        }
        return null;
    }

    private static boolean isExactStatusAvailable(TLGen_User user) {
        if (user == null || user.status == null || user.status.expires == 0 || UserObject.isDeleted(user) || user instanceof TLGen_User_userEmpty) {
            return false;
        }
        int expires = user.status.expires;
        return expires != -1 && expires != -100 && expires != -101 && expires != -102;
    }

    private static Boolean evaluateTargetAllowed(ArrayList<TLGen_PrivacyRule> privacyRules, TLGen_User targetUser) {
        if (privacyRules == null || targetUser == null) {
            return null;
        }
        for (int i = 0; i < privacyRules.size(); i++) {
            TLGen_PrivacyRule rule = privacyRules.get(i);
            if (rule instanceof TLGen_PrivacyRule_privacyValueAllowUsers) {
                if (((TLGen_PrivacyRule_privacyValueAllowUsers) rule).users.contains(targetUser.id)) {
                    return Boolean.TRUE;
                }
            } else if (rule instanceof TLGen_PrivacyRule_privacyValueDisallowUsers) {
                if (((TLGen_PrivacyRule_privacyValueDisallowUsers) rule).users.contains(targetUser.id)) {
                    return Boolean.FALSE;
                }
            } else if (rule instanceof TLGen_PrivacyRule_privacyValueAllowAll) {
                return Boolean.TRUE;
            } else if (rule instanceof TLGen_PrivacyRule_privacyValueDisallowAll) {
                return Boolean.FALSE;
            } else if (rule instanceof TLGen_PrivacyRule_privacyValueAllowContacts) {
                if (targetUser.contact) {
                    return Boolean.TRUE;
                }
            } else if (rule instanceof TLGen_PrivacyRule_privacyValueDisallowContacts) {
                if (targetUser.contact) {
                    return Boolean.FALSE;
                }
            } else {
                return null;
            }
        }
        return null;
    }

    private static ArrayList<TLGen_InputPrivacyRule> buildInputRules(MessagesController messagesController, ArrayList<TLGen_PrivacyRule> privacyRules, TLGen_InputUser targetInputUser, long targetUserId, boolean injectTarget) {
        ArrayList<TLGen_InputPrivacyRule> inputRules = new ArrayList<>();
        TLGen_InputPrivacyRule_inputPrivacyValueAllowUsers allowUsersRule = null;
        boolean targetAlreadyAllowed = false;

        for (int i = 0; i < privacyRules.size(); i++) {
            TLGen_PrivacyRule privacyRule = privacyRules.get(i);
            if (privacyRule instanceof TLGen_PrivacyRule_privacyValueAllowUsers) {
                TLGen_InputPrivacyRule_inputPrivacyValueAllowUsers inputRule = new TLGen_InputPrivacyRule_inputPrivacyValueAllowUsers();
                ArrayList<Long> users = ((TLGen_PrivacyRule_privacyValueAllowUsers) privacyRule).users;
                for (int j = 0; j < users.size(); j++) {
                    long userId = users.get(j);
                    if (!addResolvedUser(inputRule.users, messagesController, userId)) {
                        FileLog.e("PeekOnline: failed to resolve allow user " + userId);
                        return null;
                    }
                    if (injectTarget && userId == targetUserId) {
                        targetAlreadyAllowed = true;
                    }
                }
                if (!inputRule.users.isEmpty()) {
                    if (allowUsersRule == null) {
                        allowUsersRule = inputRule;
                    }
                    inputRules.add(inputRule);
                }
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueDisallowUsers) {
                TLGen_InputPrivacyRule_inputPrivacyValueDisallowUsers inputRule = new TLGen_InputPrivacyRule_inputPrivacyValueDisallowUsers();
                ArrayList<Long> users = ((TLGen_PrivacyRule_privacyValueDisallowUsers) privacyRule).users;
                for (int j = 0; j < users.size(); j++) {
                    long userId = users.get(j);
                    if (injectTarget && userId == targetUserId) {
                        continue;
                    }
                    if (!addResolvedUser(inputRule.users, messagesController, userId)) {
                        FileLog.e("PeekOnline: failed to resolve disallow user " + userId);
                        return null;
                    }
                }
                if (!inputRule.users.isEmpty()) {
                    inputRules.add(inputRule);
                }
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueAllowChatParticipants) {
                TLGen_InputPrivacyRule_inputPrivacyValueAllowChatParticipants inputRule = new TLGen_InputPrivacyRule_inputPrivacyValueAllowChatParticipants();
                inputRule.chats.addAll(((TLGen_PrivacyRule_privacyValueAllowChatParticipants) privacyRule).chats);
                if (!inputRule.chats.isEmpty()) {
                    inputRules.add(inputRule);
                }
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueDisallowChatParticipants) {
                TLGen_InputPrivacyRule_inputPrivacyValueDisallowChatParticipants inputRule = new TLGen_InputPrivacyRule_inputPrivacyValueDisallowChatParticipants();
                inputRule.chats.addAll(((TLGen_PrivacyRule_privacyValueDisallowChatParticipants) privacyRule).chats);
                if (!inputRule.chats.isEmpty()) {
                    inputRules.add(inputRule);
                }
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueAllowAll) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueAllowAll());
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueDisallowAll) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueDisallowAll());
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueAllowContacts) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueAllowContacts());
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueDisallowContacts) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueDisallowContacts());
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueAllowCloseFriends) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueAllowCloseFriends());
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueAllowPremium) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueAllowPremium());
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueAllowBots) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueAllowBots());
            } else if (privacyRule instanceof TLGen_PrivacyRule_privacyValueDisallowBots) {
                inputRules.add(new TLGen_InputPrivacyRule_inputPrivacyValueDisallowBots());
            } else {
                FileLog.e("PeekOnline: unsupported privacy rule " + privacyRule.getClass().getName());
                return null;
            }
        }

        if (injectTarget && !targetAlreadyAllowed) {
            if (allowUsersRule == null) {
                allowUsersRule = new TLGen_InputPrivacyRule_inputPrivacyValueAllowUsers();
                inputRules.add(findAllowUsersInsertionIndex(inputRules), allowUsersRule);
            }
            allowUsersRule.users.add(targetInputUser);
        }

        return inputRules;
    }

    private static int findAllowUsersInsertionIndex(ArrayList<TLGen_InputPrivacyRule> inputRules) {
        for (int i = 0; i < inputRules.size(); i++) {
            if (isBaseRule(inputRules.get(i))) {
                return i;
            }
        }
        return inputRules.size();
    }

    private static boolean isBaseRule(TLGen_InputPrivacyRule rule) {
        return rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueAllowAll
            || rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueDisallowAll
            || rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueAllowContacts
            || rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueDisallowContacts
            || rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueAllowCloseFriends
            || rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueAllowPremium
            || rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueAllowBots
            || rule instanceof TLGen_InputPrivacyRule_inputPrivacyValueDisallowBots;
    }

    private static boolean addResolvedUser(ArrayList<TLGen_InputUser> users, MessagesController messagesController, long userId) {
        TLGen_InputUser inputUser = messagesController.getInputUser(userId);
        if (inputUser instanceof TLGen_InputUser_inputUserEmpty) {
            return false;
        }
        users.add(inputUser);
        return true;
    }

    private static void applyPrivacyRules(int currentAccount, ArrayList<TLGen_InputPrivacyRule> rules, PrivacyRulesCallback callback) {
        TLMethod_account_setPrivacy request = new TLMethod_account_setPrivacy();
        request.key = TLGen_InputPrivacyKey.inputPrivacyKeyStatusTimestamp;
        request.rules.addAll(rules);
        ConnectionsManager.getInstance(currentAccount).sendRequest(request, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error != null) {
                callback.onComplete(null, error);
            } else if (response instanceof TLGen_account_PrivacyRules) {
                callback.onComplete((TLGen_account_PrivacyRules) response, null);
            } else {
                callback.onComplete(null, null);
            }
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private interface PrivacyRulesCallback {
        void onComplete(TLGen_account_PrivacyRules privacyRules, TLRPC.TL_error error);
    }

    private interface UserStatusCallback {
        void onComplete(TLGen_User user, TLRPC.TL_error error);
    }

    private interface ResolvedUserCallback {
        void onResolved(TLGen_User user);
    }

    private interface SingleAccountCallback {
        void onSuccess(TLGen_User user);

        void onContinue(TLRPC.TL_error error);

        void onRestoreFailed(TLRPC.TL_error error);
    }
}
