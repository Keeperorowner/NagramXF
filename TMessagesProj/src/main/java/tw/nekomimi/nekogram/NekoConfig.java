package tw.nekomimi.nekogram;

import static tw.nekomimi.nekogram.config.ConfigItem.configTypeBool;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeFloat;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeInt;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeLong;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeMapIntInt;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeSetInt;
import static tw.nekomimi.nekogram.config.ConfigItem.configTypeString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Pair;

import com.radolyn.ayugram.controllers.AyuGhostController;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

import java.io.ByteArrayInputStream;
import java.io.ObjectInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import tw.nekomimi.nekogram.config.ConfigItem;
import tw.nekomimi.nekogram.helpers.CloudSettingsHelper;

@SuppressLint("ApplySharedPref")
@SuppressWarnings("unused")
public class NekoConfig {

    public static final int TABLET_AUTO = 0;
    public static final int TABLET_ENABLE = 1;

    public static final int DIALOG_FILTER_EXCLUDE_NONE = 0;
    public static final int DIALOG_FILTER_EXCLUDE_MUTED = 1;
    public static final int DIALOG_FILTER_EXCLUDE_ALL = 2;

    public static final int MARKDOWN_PARSER_TELEGRAM = 0;
    public static final int MARKDOWN_PARSER_NEKO = 1;

    public static final int DRAWER_BACKGROUND_DEFAULT = 0;
    public static final int DRAWER_BACKGROUND_AVATAR = 1;
    public static final int DRAWER_BACKGROUND_BIG_AVATAR = 2;
    public static final int DRAWER_BACKGROUND_WALLPAPER = 3;

    public static final int DNS_TYPE_DEFAULT = 0;
    public static final int DNS_TYPE_NAX = 1;
    public static final int DNS_TYPE_SYSTEM = 2;
    public static final int DNS_TYPE_CUSTOM_DOH = 3;

    public static final int ID_TYPE_HIDDEN = 0;
    public static final int ID_TYPE_API = 1;
    public static final int ID_TYPE_BOT_API = 2;

    private static SharedPreferences preferences;

    public static SharedPreferences getPreferences() {
        if (preferences == null) {
            preferences = ApplicationLoader.applicationContext.getSharedPreferences("nkmrcfg", Context.MODE_PRIVATE);
        }
        return preferences;
    }

    public static final Object sync = new Object();

    private static boolean configLoaded = false;
    private static final ArrayList<ConfigItem> configs = new ArrayList<>();
    public static final ArrayList<DatacenterInfo> datacenterInfos = new ArrayList<>(5);

    // Configs
    public static ConfigItem unreadBadgeOnBackButton = addConfig("unreadBadgeOnBackButton", configTypeBool, false);
    public static ConfigItem useCustomEmoji = addConfig("useCustomEmoji", configTypeBool, false);
    public static ConfigItem repeatConfirm = addConfig("repeatConfirm", configTypeBool, true);
    public static ConfigItem showSeconds = addConfig("showSeconds", configTypeBool, false);

    // From NekoConfig
    public static ConfigItem useIPv6 = addConfig("IPv6", configTypeBool, false);
    public static ConfigItem hidePhone = addConfig("HidePhone", configTypeBool, true);
    public static ConfigItem ignoreBlocked = addConfig("IgnoreBlocked", configTypeBool, false);
    public static ConfigItem tabletMode = addConfig("TabletMode", configTypeInt, 0);

    public static ConfigItem typeface = addConfig("TypefaceUseDefault", configTypeBool, false);
    public static ConfigItem forceFontWeightFallback = addConfig("forceFontWeightFallback", configTypeBool, false);
    public static ConfigItem nameOrder = addConfig("NameOrder", configTypeInt, 1);
    public static ConfigItem mapPreviewProvider = addConfig("MapPreviewProvider", configTypeInt, 0);
    public static ConfigItem hideProxySponsorChannel = addConfig("HideProxySponsorChannel", configTypeBool, false);
    public static ConfigItem disableAds = addConfig("DisableAds", configTypeBool, false);
    public static ConfigItem showAddToSavedMessages = addConfig("showAddToSavedMessages", configTypeBool, false);
    public static ConfigItem showReport = addConfig("showReport", configTypeBool, false);
    public static ConfigItem showViewHistory = addConfig("showViewHistory", configTypeBool, false);
    public static ConfigItem showAdminActions = addConfig("showAdminActions", configTypeBool, false);
    public static ConfigItem showChangePermissions = addConfig("showChangePermissions", configTypeBool, false);
    public static ConfigItem showDeleteDownloadedFile = addConfig("showDeleteDownloadedFile", configTypeBool, true);
    public static ConfigItem showOpenFileInOtherApp = addConfig("showOpenFileInOtherApp", configTypeBool, true);
    public static ConfigItem showMessageDetails = addConfig("showMessageDetails", configTypeBool, false);
    public static ConfigItem showTranslate = addConfig("showTranslate", configTypeBool, false);
    public static ConfigItem showRepeat = addConfig("showRepeat", configTypeBool, false);
    public static ConfigItem showShareMessages = addConfig("showShareMessages", configTypeBool, false);
    public static ConfigItem showMessageHide = addConfig("showMessageHide", configTypeBool, false);

    public static ConfigItem actionBarDecoration = addConfig("ActionBarDecoration", configTypeInt, 0);
    public static ConfigItem stickerSize = addConfig("stickerSize", configTypeFloat, 14.0f);
    public static ConfigItem unlimitedFavedStickers = addConfig("UnlimitedFavoredStickers", configTypeBool, false);
    public static ConfigItem unlimitedPinnedDialogs = addConfig("UnlimitedPinnedDialogs", configTypeBool, false);
    public static ConfigItem openArchiveOnPull = addConfig("OpenArchiveOnPull", configTypeBool, false);
    public static ConfigItem hideKeyboardOnChatScroll = addConfig("HideKeyboardOnChatScroll", configTypeBool, false);
    public static ConfigItem iOSMessageInputField = addConfig("iOSMessageInputField", configTypeBool, false);
    public static ConfigItem useSystemEmoji = addConfig("EmojiUseDefault", configTypeBool, false);
    public static ConfigItem rearVideoMessages = addConfig("RearVideoMessages", configTypeBool, false);
    public static ConfigItem hideAllTab = addConfig("HideAllTab", configTypeBool, false);

    public static ConfigItem sortByUnread = addConfig("sort_by_unread", configTypeBool, false);
    public static ConfigItem sortByUnmuted = addConfig("sort_by_unmuted", configTypeBool, true);
    public static ConfigItem sortByUser = addConfig("sort_by_user", configTypeBool, true);
    public static ConfigItem sortByContacts = addConfig("sort_by_contacts", configTypeBool, true);

    public static ConfigItem disableSystemAccount = addConfig("DisableSystemAccount", configTypeBool, false);
    public static ConfigItem skipOpenLinkConfirm = addConfig("SkipOpenLinkConfirm", configTypeBool, false);

    public static ConfigItem showIdAndDc = addConfig("ShowIdAndDc", configTypeBool, true);

    public static ConfigItem cachePath = addConfig("cache_path", configTypeString, "");
    public static ConfigItem customSavePath = addConfig("customSavePath", configTypeString, "Nagram");

    public static ConfigItem translationProvider = addConfig("translationProvider", configTypeInt, 1);
    public static ConfigItem translateToLang = addConfig("TransToLang", configTypeString, ""); // "" -> translate to current language (MessageTrans.kt & Translator.kt)
    public static ConfigItem translateInputLang = addConfig("TransInputToLang", configTypeString, "en");
    public static ConfigItem googleCloudTranslateKey = addConfig("GoogleCloudTransKey", configTypeString, "");

    public static ConfigItem disableNotificationBubbles = addConfig("disableNotificationBubbles", configTypeBool, false);

    public static ConfigItem tabsTitleType = addConfig("TabTitleType", configTypeInt, NekoXConfig.TITLE_TYPE_TEXT);
    public static ConfigItem tabStyleStroke = addConfig("TabStyleStroke", configTypeBool, false);
    public static ConfigItem confirmAVMessage = addConfig("ConfirmAVMessage", configTypeBool, false);
    public static ConfigItem askBeforeCall = addConfig("AskBeforeCalling", configTypeBool, true);
    public static ConfigItem disableNumberRounding = addConfig("DisableNumberRounding", configTypeBool, false);

    public static ConfigItem dnsType = addConfig("DnsType", configTypeInt, DNS_TYPE_DEFAULT);
    public static ConfigItem customDoH = addConfig("CustomDoH", configTypeString, "");

    public static ConfigItem mediaPreview = addConfig("MediaPreview", configTypeBool, true);

    public static ConfigItem disableVibration = addConfig("DisableVibration", configTypeBool, false);
    public static ConfigItem autoPauseVideo = addConfig("AutoPauseVideo", configTypeBool, false);
    public static ConfigItem disableProximityEvents = addConfig("DisableProximityEvents", configTypeBool, false);

    public static ConfigItem ignoreContentRestrictions = addConfig("ignoreContentRestrictions", configTypeBool, true);
    public static ConfigItem useChatAttachMediaMenu = addConfig("UseChatAttachEnterMenu", configTypeBool, true);
    public static ConfigItem moveAttachCameraToBottom = addConfig("MoveAttachCameraToBottom", configTypeBool, true);
    public static ConfigItem disableLinkPreviewByDefault = addConfig("DisableLinkPreviewByDefault", configTypeBool, false);
    public static ConfigItem sendCommentAfterForward = addConfig("SendCommentAfterForward", configTypeBool, true);
    public static ConfigItem dontSendGreetingSticker = addConfig("DontSendGreetingSticker", configTypeBool, true);
    public static ConfigItem hideTimeForSticker = addConfig("HideTimeForSticker", configTypeBool, false);
    public static ConfigItem takeGIFasVideo = addConfig("TakeGIFasVideo", configTypeBool, false);
    public static ConfigItem maxRecentStickerCount = addConfig("maxRecentStickerCount", configTypeInt, 20);
    public static ConfigItem disableSwipeToNext = addConfig("disableSwipeToNextChannel", configTypeBool, false);
    public static ConfigItem disableChoosingSticker = addConfig("disableChoosingSticker", configTypeBool, false);
    public static ConfigItem hideGroupSticker = addConfig("hideGroupSticker", configTypeBool, false);
    public static ConfigItem hideSponsoredMessage = addConfig("hideSponsoredMessage", configTypeBool, false);
    public static ConfigItem rememberAllBackMessages = addConfig("rememberAllBackMessages", configTypeBool, false);
    public static ConfigItem hideSendAsChannel = addConfig("hideSendAsChannel", configTypeBool, false);
    public static ConfigItem showSpoilersDirectly = addConfig("showSpoilersDirectly", configTypeBool, false);

    public static ConfigItem disableAutoDownloadingWin32Executable = addConfig("Win32ExecutableFiles", configTypeBool, true);
    public static ConfigItem disableAutoDownloadingArchive = addConfig("ArchiveFiles", configTypeBool, true);
    public static ConfigItem noPreloadTrackIfRepeatOne = addConfig("NoPreloadTrackIfRepeatOne", configTypeBool, false);

    public static ConfigItem customAudioBitrate = addConfig("customAudioBitrate", configTypeInt, 32);
    public static ConfigItem enhancedFileLoader = addConfig("enhancedFileLoader", configTypeBool, false);
    public static ConfigItem uploadBoost = addConfig("uploadBoost", configTypeBool, false);
    public static ConfigItem useOpenFreeMap = addConfig("useOpenFreeMap", configTypeBool, true);

    public static ConfigItem localPremium = addConfig("localPremium", configTypeBool, false);

    public static ConfigItem usePersianCalendar = addConfig("UsePersianCalendar", configTypeBool, false);
    public static ConfigItem displayPersianCalendarByLatin = addConfig("DisplayPersianCalendarByLatin", configTypeBool, false);

    public static ConfigItem minimizedStickerCreator = addConfig("minimizedStickerCreator", configTypeBool, false);

    // --- Ghost Mode ---
    public static ConfigItem sendReadMessagePackets = ghostDelegate("sendReadMessagePackets", true,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendReadMessagePackets(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendReadMessagePackets(v));
    public static ConfigItem sendReadStoriesPackets = ghostDelegate("sendReadStoriesPackets", true,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendReadStoriesPackets(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendReadStoriesPackets(v));
    public static ConfigItem sendOnlinePackets = ghostDelegate("sendOnlinePackets", true,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendOnlinePackets(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendOnlinePackets(v));
    public static ConfigItem sendUploadProgress = ghostDelegate("sendUploadProgress", true,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendUploadProgress(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendUploadProgress(v));
    public static ConfigItem sendOfflinePacketAfterOnline = ghostDelegate("sendOfflinePacketAfterOnline", false,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendOfflinePacketAfterOnline(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendOfflinePacketAfterOnline(v));
    public static ConfigItem markReadAfterSend = ghostDelegate("markReadAfterSend", true,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isMarkReadAfterSend(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setMarkReadAfterSend(v));
    public static ConfigItem useScheduledMessages = ghostDelegate("useScheduledMessages", false,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isUseScheduledMessages(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setUseScheduledMessages(v));
    public static ConfigItem showGhostInDrawer = addConfig("showGhostInDrawer", configTypeBool, false);
    public static ConfigItem showGhostModeStatus = addConfig("showGhostModeStatus", configTypeBool, false);
    public static ConfigItem navigationDrawerEnabled = addConfig("navigationDrawerEnabled", configTypeBool, false);

    // --- Locked Status ---
    public static ConfigItem sendReadMessagePacketsLocked = ghostDelegate("sendReadMessagePacketsLocked", false,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendReadMessagePacketsLocked(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendReadMessagePacketsLocked(v));
    public static ConfigItem sendReadStoriesPacketsLocked = ghostDelegate("sendReadStoriesPacketsLocked", false,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendReadStoriesPacketsLocked(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendReadStoriesPacketsLocked(v));
    public static ConfigItem sendOnlinePacketsLocked = ghostDelegate("sendOnlinePacketsLocked", false,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendOnlinePacketsLocked(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendOnlinePacketsLocked(v));
    public static ConfigItem sendUploadProgressLocked = ghostDelegate("sendUploadProgressLocked", false,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendUploadProgressLocked(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendUploadProgressLocked(v));
    public static ConfigItem sendOfflinePacketAfterOnlineLocked = ghostDelegate("sendOfflinePacketAfterOnlineLocked", false,
            () -> AyuGhostController.getInstance(UserConfig.selectedAccount).isSendOfflinePacketAfterOnlineLocked(),
            v -> AyuGhostController.getInstance(UserConfig.selectedAccount).setSendOfflinePacketAfterOnlineLocked(v));
    // --- Ghost Mode ---

    private static ConfigItem ghostDelegate(String key, boolean defaultValue,
                                            java.util.function.BooleanSupplier getter,
                                            java.util.function.Consumer<Boolean> setter) {
        ConfigItem item = new ConfigItem(key, configTypeBool, defaultValue) {
            @Override
            public boolean Bool() {
                return getter.getAsBoolean();
            }

            @Override
            public void setConfigBool(boolean v) {
                setter.accept(v);
            }

            @Override
            public boolean toggleConfigBool() {
                boolean n = !Bool();
                setConfigBool(n);
                return n;
            }

            @Override
            public void saveConfig() {
            }

            @Override
            public void changed(Object o) {
                if (o instanceof Boolean) {
                    setConfigBool((boolean) o);
                }
            }
        };
        configs.add(item);
        return item;
    }

    static {
        init();
    }

    public static void init() {
        loadConfig(false);
    }

    public static ConfigItem addConfig(String k, int t, Object d) {
        ConfigItem a = new ConfigItem(k, t, d);
        configs.add(a);
        return a;
    }

    public static void loadConfig(boolean force) {
        synchronized (sync) {
            if (configLoaded && !force) {
                return;
            }
            if (ApplicationLoader.applicationContext == null) {
                return;
            }
            for (int i = 0; i < configs.size(); i++) {
                ConfigItem o = configs.get(i);

                try {
                    if (o.type == configTypeBool) {
                        o.value = getPreferences().getBoolean(o.key, (boolean) o.defaultValue);
                    }
                    if (o.type == configTypeInt) {
                        o.value = getPreferences().getInt(o.key, (int) o.defaultValue);
                    }
                    if (o.type == configTypeLong) {
                        o.value = getPreferences().getLong(o.key, (Long) o.defaultValue);
                    }
                    if (o.type == configTypeFloat) {
                        o.value = getPreferences().getFloat(o.key, (Float) o.defaultValue);
                    }
                    if (o.type == configTypeString) {
                        o.value = getPreferences().getString(o.key, (String) o.defaultValue);
                    }
                    if (o.type == configTypeSetInt) {
                        Set<String> ss = getPreferences().getStringSet(o.key, new HashSet<>());
                        HashSet<Integer> si = new HashSet<>();
                        for (String s : ss) {
                            si.add(Integer.parseInt(s));
                        }
                        o.value = si;
                    }
                    if (o.type == configTypeMapIntInt) {
                        String cv = getPreferences().getString(o.key, "");
                        if (cv.isEmpty()) {
                            o.value = new HashMap<Integer, Integer>();
                        } else {
                            try {
                                byte[] data = Base64.decode(cv, Base64.DEFAULT);
                                ObjectInputStream ois = new ObjectInputStream(
                                        new ByteArrayInputStream(data));
                                o.value = ois.readObject();
                                if (o.value == null) {
                                    o.value = new HashMap<Integer, Integer>();
                                }
                                ois.close();
                            } catch (Exception e) {
                                o.value = new HashMap<Integer, Integer>();
                            }
                        }
                    }
                } catch (ClassCastException e) {
                    // The stored value has another type (a key that changed type, an imported backup):
                    // reading it would throw on every start, so drop it and use the default.
                    o.value = o.defaultValue;
                    getPreferences().edit().remove(o.key).apply();
                }
            }
            if (!configLoaded)
                getPreferences().registerOnSharedPreferenceChangeListener(CloudSettingsHelper.listener);
            for (int a = 1; a <= 5; a++) {
                datacenterInfos.add(new DatacenterInfo(a));
            }
            configLoaded = true;
        }
    }

    public static class DatacenterInfo {

        public int id;

        public long pingId;
        public long ping;
        public boolean checking;
        public boolean available;
        public long availableCheckTime;

        public DatacenterInfo(int i) {
            id = i;
        }
    }


    public static boolean isGhostModeActive() {
        return AyuGhostController.getInstance(UserConfig.selectedAccount).isGhostModeActive();
    }

    public static void setGhostMode(boolean enabled) {
        AyuGhostController.getInstance(UserConfig.selectedAccount).setGhostMode(enabled);
    }

    public static void toggleGhostMode() {
        AyuGhostController.getInstance(UserConfig.selectedAccount).toggleGhostMode();
    }
    // --- Ghost Mode ---

    public static Set<String> getAllKeys() {
        synchronized (sync) {
            Set<String> keys = new HashSet<>();
            for (ConfigItem o : configs) {
                keys.add(o.getKey());
            }
            return keys;
        }
    }
}
