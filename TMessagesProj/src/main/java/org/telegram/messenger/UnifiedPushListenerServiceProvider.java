package org.telegram.messenger;

import android.content.Context;
import android.os.SystemClock;
import android.text.TextUtils;

import org.unifiedpush.android.connector.UnifiedPush;

public class UnifiedPushListenerServiceProvider implements PushListenerController.IPushListenerServiceProvider {
    private static final String INSTANCE = "default";

    // Use the built-in FCM distributor instead of a distributor app
    private final boolean fcm;

    public UnifiedPushListenerServiceProvider(boolean fcm) {
        this.fcm = fcm;
    }

    @Override
    public boolean hasServices() {
        Context context = ApplicationLoader.applicationContext;
        if (fcm) {
            return UnifiedPushFcmDistributor.isAvailable(context);
        }
        for (String distributor : UnifiedPush.getDistributors(context)) {
            if (!context.getPackageName().equals(distributor)) {
                return true;
            }
        }
        return false;
    }

    public boolean usesFcm() {
        return fcm;
    }

    @Override
    public String getLogTitle() {
        return "UnifiedPush";
    }

    @Override
    public void onRequestPushToken() {
        if (!TextUtils.isEmpty(SharedConfig.pushString)) {
            FileLog.d("UnifiedPush endpoint found"); // the Web Push token carries the auth secret
        } else {
            FileLog.d("No UnifiedPush string found");
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                SharedConfig.pushStringGetTimeStart = SystemClock.elapsedRealtime();
                SharedConfig.saveConfig();
                Context context = ApplicationLoader.applicationContext;
                String self = context.getPackageName();
                // Also a distributor that has not answered yet: its registration may be pending
                String current = UnifiedPush.getSavedDistributor(context);
                if (fcm) {
                    if (!self.equals(current)) {
                        UnifiedPush.saveDistributor(context, self);
                    }
                } else if (current == null || self.equals(current)) {
                    // Our own package is listed too, as the built-in FCM distributor
                    for (String distributor : UnifiedPush.getDistributors(context)) {
                        if (!self.equals(distributor)) {
                            UnifiedPush.saveDistributor(context, distributor);
                            break;
                        }
                    }
                }
                UnifiedPush.register(
                        ApplicationLoader.applicationContext,
                        INSTANCE,
                        "Telegram Web Push",
                        null
                );
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    /**
     * Drops the subscription of the other UnifiedPush mode after a switch between a distributor app and the
     * built-in FCM distributor, even when the new one cannot be set up, then runs requestToken on the global
     * queue. Its tokens are retired and written to disk first; if that fails the subscription is kept, the token
     * is not requested (registering would drop it too) and the next start tries again. Without a subscription,
     * the tokens left from an earlier one are retired the same way.
     */
    public void dropOtherDistributor(Runnable requestToken) {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                Context context = ApplicationLoader.applicationContext;
                // Also a distributor that has not answered yet: its registration may be pending
                String current = UnifiedPush.getSavedDistributor(context);
                if (current == null) {
                    // No subscription, e.g. the distributor dropped it before the process died: its tokens are dead
                    PushListenerController.retireUnifiedPushTokens(requestToken);
                    return;
                }
                if (fcm == context.getPackageName().equals(current)) {
                    requestToken.run();
                    return;
                }
            } catch (Throwable e) {
                FileLog.e(e);
                return;
            }
            PushListenerController.retireUnifiedPushTokens(() -> {
                unregister();
                requestToken.run();
            });
        });
    }

    public static void unregister() {
        try {
            UnifiedPush.unregister(ApplicationLoader.applicationContext, INSTANCE);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    @Override
    public int getPushType() {
        return PushListenerController.PUSH_TYPE_WEB;
    }
}
