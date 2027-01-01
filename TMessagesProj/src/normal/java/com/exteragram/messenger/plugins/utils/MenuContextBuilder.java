package com.exteragram.messenger.plugins.utils;

import android.content.Context;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_BotInfo;
import org.telegram.tlgen.TLGen_Chat;
import org.telegram.tlgen.TLGen_ChatFull;
import org.telegram.tlgen.TLGen_User;
import org.telegram.tlgen.TLGen_UserFull;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.Collections;
import java.util.Map;

/**
 * No-op stand-in for the plugin runtime in the normal flavor.
 */
public class MenuContextBuilder {

    public static MenuContextBuilder create() {
        return new MenuContextBuilder();
    }

    public static MenuContextBuilder from(BaseFragment fragment) {
        return new MenuContextBuilder();
    }

    public MenuContextBuilder withAccount(int account) {
        return this;
    }

    public MenuContextBuilder withContext(Context context) {
        return this;
    }

    public MenuContextBuilder withEncryptedChat(TLRPC.EncryptedChat encryptedChat) {
        return this;
    }

    public MenuContextBuilder withChat(TLGen_Chat chat) {
        return this;
    }

    public MenuContextBuilder withChatFull(TLGen_ChatFull chatFull) {
        return this;
    }

    public MenuContextBuilder withUser(TLGen_User user) {
        return this;
    }

    public MenuContextBuilder withUserFull(TLGen_UserFull userFull) {
        return this;
    }

    public MenuContextBuilder withBotInfo(TLGen_BotInfo botInfo) {
        return this;
    }

    public MenuContextBuilder withDialogId(long dialogId) {
        return this;
    }

    public MenuContextBuilder withMessage(MessageObject message) {
        return this;
    }

    public MenuContextBuilder withGroupedMessage(MessageObject.GroupedMessages groupedMessages) {
        return this;
    }

    public MenuContextBuilder withCustom(String key, Object value) {
        return this;
    }

    public Map<String, Object> build() {
        return Collections.emptyMap();
    }
}
