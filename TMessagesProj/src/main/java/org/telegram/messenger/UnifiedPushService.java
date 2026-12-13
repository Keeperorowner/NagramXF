package org.telegram.messenger;

import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Base64;

import androidx.annotation.NonNull;

import org.telegram.tgnet.ConnectionsManager;
import org.unifiedpush.android.connector.FailedReason;
import org.unifiedpush.android.connector.PushService;
import org.unifiedpush.android.connector.UnifiedPush;
import org.unifiedpush.android.connector.data.PushEndpoint;
import org.unifiedpush.android.connector.data.PushMessage;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import it.belloworld.mercurygram.WebPushDecryptor;
import xyz.nextalone.nagram.NaConfig;

public class UnifiedPushService extends PushService {

    public static final String UP_GATEWAY_DEFAULT = "https://p2p.belloworld.it/"; // https://github.com/Mercurygram/Mercurygram?tab=readme-ov-file#unifiedpush-put-to-post-gateway
    // VAPID public key of UP_GATEWAY_DEFAULT, from Mercurygram's MgEmbeddedFcmDistributor
    public static final String UP_FCM_VAPID_DEFAULT = "BOocuINYMsroo0cng_bA3B1AhDGnfxkGuYE_J_gH5G3w_Ek1t_kAOXA8CZS1WtenzRFaGMwnTKGQ7Hp4h3Dmw1g";

    private static final String UP_FAILED = "__UNIFIEDPUSH_FAILED__";
    private static final String DISTRIBUTOR_NTFY = "io.heckel.ntfy";

    private static long lastReceivedNotification = 0;
    private static long numOfReceivedNotifications = 0;

    public static volatile byte[] webPushPrivateKey;    // PKCS#8-encoded P-256 private key
    public static volatile byte[] webPushPublicKey;     // Raw 65-byte uncompressed P-256 point (04||X||Y)
    public static volatile byte[] webPushAuthSecret;    // 16-byte random auth secret

    public static String getGateway() {
        String gateway = NaConfig.INSTANCE.getPushServiceTypeUnifiedGateway().String();
        if (gateway.isEmpty()) {
            return UP_GATEWAY_DEFAULT;
        }
        return gateway.endsWith("/") ? gateway : gateway + "/";
    }

    public static String getFcmVapidKey() {
        String key = NaConfig.INSTANCE.getPushServiceTypeUnifiedFcmVapidKey().String();
        return key.isEmpty() ? UP_FCM_VAPID_DEFAULT : key;
    }

    /** Endpoint the embedded FCM distributor hands out: the gateway signs pushes to it with its VAPID key. */
    public static String getFcmEndpoint(String token) {
        return getGateway() + "fcm/" + token;
    }

    public static long getLastReceivedNotification() {
        return lastReceivedNotification;
    }

    public static long getNumOfReceivedNotifications() {
        return numOfReceivedNotifications;
    }

    public static synchronized void loadWebPushKeys() {
        if (webPushPrivateKey != null && webPushPublicKey != null && webPushAuthSecret != null) {
            return;
        }

        // Imported settings may hold anything: load the three together or treat them as missing,
        // so registration generates new keys and pushes fall back to a wake-up
        try {
            byte[] priv = decodeKey(NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushPrivateKey().String());
            byte[] pub = decodeKey(NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushPublicKey().String());
            byte[] auth = decodeKey(NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushAuthSecret().String());
            if (priv == null || pub == null || pub.length != 65 || pub[0] != 0x04 || auth == null || auth.length != 16) {
                return;
            }
            if (!WebPushDecryptor.isKeyPair(priv, pub)) {
                return;
            }
            webPushPrivateKey = priv;
            webPushPublicKey = pub;
            webPushAuthSecret = auth;
        } catch (IllegalArgumentException e) {
            FileLog.e(e);
        }
    }

    private static byte[] decodeKey(String value) {
        return TextUtils.isEmpty(value) ? null : Base64.decode(value, Base64.DEFAULT);
    }

    public static synchronized boolean ensureWebPushKeys() {
        loadWebPushKeys();
        if (webPushPrivateKey != null && webPushPublicKey != null && webPushAuthSecret != null) {
            return true;
        }
        try {
            java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("EC");
            kpg.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            java.security.KeyPair keyPair = kpg.generateKeyPair();
            java.security.interfaces.ECPublicKey ecPub = (java.security.interfaces.ECPublicKey) keyPair.getPublic();

            byte[] pub = WebPushDecryptor.extractRawPublicKey(ecPub);
            byte[] priv = keyPair.getPrivate().getEncoded(); // PKCS#8
            byte[] secret = new byte[16];
            new java.security.SecureRandom().nextBytes(secret);
            String privValue = Base64.encodeToString(priv, Base64.DEFAULT);
            String pubValue = Base64.encodeToString(pub, Base64.DEFAULT);
            String secretValue = Base64.encodeToString(secret, Base64.DEFAULT);
            // All three on disk before a token is registered with them, so pushes still decrypt after a restart
            if (!NaConfig.INSTANCE.getPreferences().edit()
                    .putString(NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushPrivateKey().getKey(), privValue)
                    .putString(NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushPublicKey().getKey(), pubValue)
                    .putString(NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushAuthSecret().getKey(), secretValue)
                    .commit()) {
                FileLog.e("Failed to save the Web Push keys");
                return false;
            }
            NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushPrivateKey().setConfigString(privValue);
            NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushPublicKey().setConfigString(pubValue);
            NaConfig.INSTANCE.getPushServiceTypeUnifiedWebPushAuthSecret().setConfigString(secretValue);
            webPushPrivateKey = priv;
            webPushPublicKey = pub;
            webPushAuthSecret = secret;
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
        return true;
    }

    // Outside UnifiedPush modes the callbacks come from tearing down the previous mode
    // and must not touch the reg id or tokens of the current one
    private static boolean isActive() {
        return PushListenerController.getProvider() instanceof UnifiedPushListenerServiceProvider;
    }

    @Override
    public void onNewEndpoint(@NonNull PushEndpoint endpoint, @NonNull String instance) {
        if (!isActive()) {
            return;
        }
        // Read before queueing: the endpoint is for the distributor saved when it arrived. None is saved
        // after the subscription was dropped: the endpoint is from the dropped one.
        boolean fcm;
        try {
            String distributor = UnifiedPush.getSavedDistributor(this);
            if (distributor == null) {
                return;
            }
            fcm = getPackageName().equals(distributor);
        } catch (Throwable e) {
            FileLog.e(e);
            return;
        }
        afterInit(() -> {
            PushListenerController.IPushListenerServiceProvider provider = PushListenerController.getProvider();
            if (!(provider instanceof UnifiedPushListenerServiceProvider) || ((UnifiedPushListenerServiceProvider) provider).usesFcm() != fcm) {
                // From the subscription of the other mode, dropped on the switch: the current one delivers its own
                return;
            }
            SharedConfig.pushStringGetTimeEnd = SystemClock.elapsedRealtime();

            if (DISTRIBUTOR_NTFY.equals(UnifiedPush.getAckDistributor(this))) {
                // ntfy answers a Web Push with 200 instead of 201, which makes Telegram stop pushing, and the
                // default gateway does not forward to ntfy.sh: keep a wake-up only Simple Push to ntfy itself
                String previousSimplePushUrl = NaConfig.INSTANCE.getPushServiceTypeUnifiedSimple().String();
                if (!PushListenerController.markStale(PushListenerController.PUSH_TYPE_SIMPLE, previousSimplePushUrl)) {
                    return;
                }
                NaConfig.INSTANCE.getPushServiceTypeUnifiedSimple().setConfigString("");
                PushListenerController.retireToken(PushListenerController.PUSH_TYPE_SIMPLE, previousSimplePushUrl);
                PushListenerController.sendRegistrationToServer(PushListenerController.PUSH_TYPE_SIMPLE, endpoint.getUrl());
                return;
            }

            if (!ensureWebPushKeys()) {
                onRegistrationLost(false);
                return;
            }

            // All distributors route through the /aesgcm gateway which serializes
            // WebPush headers into the body (common-proxies compatible format)
            String gateway = getGateway();
            // The embedded FCM distributor already points at the gateway's /fcm route, which
            // folds the headers itself and signs the push for FCM.

            try {
                String gatewayUrl = fcm
                        ? endpoint.getUrl()
                        : gateway + "aesgcm?e=" + URLEncoder.encode(endpoint.getUrl(), StandardCharsets.UTF_8.name());

                // WebPush JSON token: endpoint + client keys for Telegram to encrypt payloads
                String p256dh = android.util.Base64.encodeToString(webPushPublicKey,
                        android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP);
                String auth = android.util.Base64.encodeToString(webPushAuthSecret,
                        android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP);

                // Simple Push (token_type=4) wakes the app for events Telegram sends without content
                // (e.g. secret chats); registerForPush() registers it after the Web Push token.
                String simplePushUrl = fcm
                        ? endpoint.getUrl()
                        : gateway + URLEncoder.encode(endpoint.getUrl(), StandardCharsets.UTF_8.name());
                String previousSimplePushUrl = NaConfig.INSTANCE.getPushServiceTypeUnifiedSimple().String();
                boolean replaced = !simplePushUrl.equals(previousSimplePushUrl);
                if (replaced && !PushListenerController.markStale(PushListenerController.PUSH_TYPE_SIMPLE, previousSimplePushUrl)) {
                    return;
                }
                // On disk before it becomes current and can be registered, so a restart does not lose track of it.
                // Otherwise the previous URL stays current and the endpoint is delivered again on the next start.
                if (replaced && !NaConfig.INSTANCE.getPreferences().edit().putString(NaConfig.INSTANCE.getPushServiceTypeUnifiedSimple().getKey(), simplePushUrl).commit()) {
                    FileLog.e("Failed to save the Simple Push URL");
                    return;
                }
                NaConfig.INSTANCE.getPushServiceTypeUnifiedSimple().setConfigString(simplePushUrl);
                if (replaced) {
                    PushListenerController.retireToken(PushListenerController.PUSH_TYPE_SIMPLE, previousSimplePushUrl);
                }

                org.json.JSONObject keys = new org.json.JSONObject();
                keys.put("p256dh", p256dh);
                keys.put("auth", auth);
                org.json.JSONObject tokenObj = new org.json.JSONObject();
                tokenObj.put("endpoint", gatewayUrl);
                tokenObj.put("keys", keys);
                PushListenerController.sendRegistrationToServer(PushListenerController.PUSH_TYPE_WEB, tokenObj.toString());
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    @Override
    public void onMessage(@NonNull PushMessage message, @NonNull String instance) {
        final long receiveTime = SystemClock.elapsedRealtime();

        lastReceivedNotification = receiveTime;
        numOfReceivedNotifications++;

        // Held until the push has been handled on stageQueue, where onInternalPushReceived() queues
        // KeepAliveJob on globalQueue to keep the device awake for the network work, and the job has
        // been enqueued. The timeout is only a fallback.
        PowerManager.WakeLock wakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nagram:wp");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire(30_000);

        // A push may cold-start the process, before any endpoint callback loaded the keys
        loadWebPushKeys();

        // Simple Push wake-ups carry no aesgcm body
        if (webPushPrivateKey != null && webPushPublicKey != null && webPushAuthSecret != null && WebPushDecryptor.looksLikeWebPush(message.getContent())) {
            try {
                byte[] plaintext = WebPushDecryptor.decrypt(
                        message.getContent(),
                        webPushPrivateKey,
                        webPushPublicKey,
                        webPushAuthSecret
                );
                // Decrypted payload is JSON {"p":"<base64url-mtproto>"}, same as FCM
                org.json.JSONObject payloadJson = new org.json.JSONObject(new String(plaintext, StandardCharsets.UTF_8));
                String encoded = payloadJson.getString("p");
                if (BuildVars.LOGS_ENABLED) {
                    FileLog.d("WP START PROCESSING (decrypted)");
                }
                // processRemoteMessage() can block on the first push of the process: keep it off the
                // main thread and shared queues. Time is epoch, it becomes messageOwner.date.
                new Thread(() -> {
                    PushListenerController.processRemoteMessage(
                            PushListenerController.PUSH_TYPE_WEB, encoded, System.currentTimeMillis());
                    // processRemoteMessage() queued its work on the UI thread and then on stageQueue,
                    // so the release queued the same way runs after it
                    AndroidUtilities.runOnUIThread(() -> Utilities.stageQueue.postRunnable(() -> releaseAfterKeepAlive(wakeLock)));
                }, "WebPush").start();
                return;
            } catch (Exception e) {
                if (BuildVars.LOGS_ENABLED) {
                    FileLog.d("WP DECRYPT ERROR, falling back to wake-up: " + e.getMessage());
                }
                // Fall through to wake-up behavior
            }
        }

        // Fallback: wake up the app to fetch updates via MTProto
        AndroidUtilities.runOnUIThread(() -> {
            if (BuildVars.LOGS_ENABLED) {
                FileLog.d("UP PRE INIT APP");
            }
            ApplicationLoader.postInitApplication();
            if (BuildVars.LOGS_ENABLED) {
                FileLog.d("UP POST INIT APP");
            }
            Utilities.stageQueue.postRunnable(() -> {
                if (BuildVars.LOGS_ENABLED) {
                    FileLog.d("UP START PROCESSING (wake-up fallback)");
                }
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    if (UserConfig.getInstance(a).isClientActivated()) {
                        ConnectionsManager.onInternalPushReceived(a);
                        ConnectionsManager.getInstance(a).resumeNetworkMaybe();
                    }
                }
                releaseAfterKeepAlive(wakeLock);
            });
        });
    }

    private static void releaseAfterKeepAlive(PowerManager.WakeLock wakeLock) {
        // KeepAliveJob.startJob() enqueues the job on globalQueue
        Utilities.globalQueue.postRunnable(wakeLock::release);
    }

    @Override
    public void onRegistrationFailed(@NonNull FailedReason reason, @NonNull String instance) {
        if (BuildVars.LOGS_ENABLED) {
            FileLog.d("Failed to get endpoint: " + reason);
        }
        // The connector keeps the registration, so its endpoint may still deliver
        onRegistrationLost(false);
    }

    @Override
    public void onUnregistered(@NonNull String instance) {
        if (BuildVars.LOGS_ENABLED) {
            FileLog.d("UnifiedPush unregistered");
        }
        onRegistrationLost(true);
    }

    // A distributor may start the process: load the settings and the current tokens, then run on the global queue
    private static void afterInit(Runnable runnable) {
        AndroidUtilities.runOnUIThread(() -> {
            ApplicationLoader.postInitApplication();
            Utilities.globalQueue.postRunnable(runnable);
        });
    }

    private static void onRegistrationLost(boolean unregistered) {
        if (!isActive()) {
            return;
        }
        afterInit(() -> {
            SharedConfig.pushStringStatus = UP_FAILED;
            SharedConfig.pushStringGetTimeEnd = SystemClock.elapsedRealtime();
            if (unregistered) {
                PushListenerController.retireCurrentUnifiedPush();
            }
            PushListenerController.sendRegistrationToServer(PushListenerController.PUSH_TYPE_WEB, null);
        });
    }
}
