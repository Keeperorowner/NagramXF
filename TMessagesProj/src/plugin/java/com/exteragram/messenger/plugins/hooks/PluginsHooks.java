package com.exteragram.messenger.plugins.hooks;

import org.telegram.messenger.SendMessagesHelper;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_Update;
import org.telegram.tlgen.TLGen_Updates;

public interface PluginsHooks {
    TLObject executePreRequestHook(String eventName, int account, TLObject request);

    PostRequestResult executePostRequestHook(String eventName, int account, TLObject response, TLRPC.TL_error error);

    TLGen_Update executeUpdateHook(String eventName, int account, TLGen_Update update);

    TLGen_Updates executeUpdatesHook(String eventName, int account, TLGen_Updates updates);

    SendMessagesHelper.SendMessageParams executeSendMessageHook(int account, SendMessagesHelper.SendMessageParams params);

    class PostRequestResult {
        public TLObject response;
        public TLRPC.TL_error error;

        public PostRequestResult(TLObject response, TLRPC.TL_error error) {
            this.response = response;
            this.error = error;
        }

        public TLObject getResponse() {
            return response;
        }

        public void setResponse(TLObject response) {
            this.response = response;
        }

        public TLRPC.TL_error getError() {
            return error;
        }

        public void setError(TLRPC.TL_error error) {
            this.error = error;
        }
    }
}
