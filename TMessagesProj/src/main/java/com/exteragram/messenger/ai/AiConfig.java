package com.exteragram.messenger.ai;

import android.content.SharedPreferences;

import com.exteragram.messenger.ai.data.Message;
import com.exteragram.messenger.ai.data.Role;
import com.exteragram.messenger.ai.data.Service;
import com.exteragram.messenger.ai.data.Suggestions;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Objects;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.ConfigItem;

public abstract class AiConfig {

    public static final Service DEFAULT_SERVICE = new Service(
            "https://chenhai.shop/v1",
            "kimi-k2.6",
            null
    );

    private static final Gson GSON = new Gson();
    private static final Object sync = new Object();

    public static SharedPreferences preferences;
    public static SharedPreferences.Editor editor;

    public static final ConfigItem saveHistoryConfig = new ConfigItem("aiChat_saveHistory", ConfigItem.configTypeBool, true);
    public static final ConfigItem useLlmProviderConfig = new ConfigItem("aiChat_useLlmProvider", ConfigItem.configTypeBool, false);
    public static final ConfigItem responseStreamingConfig = new ConfigItem("aiChat_responseStreaming", ConfigItem.configTypeBool, true);
    public static final ConfigItem showResponseOnlyConfig = new ConfigItem("aiChat_showResponseOnly", ConfigItem.configTypeBool, false);
    public static final ConfigItem insertAsQuoteConfig = new ConfigItem("aiChat_insertAsQuote", ConfigItem.configTypeBool, true);
    public static final ConfigItem temperatureConfig = new ConfigItem("aiChat_temperature", ConfigItem.configTypeInt, 10);
    public static final ConfigItem webSearchConfig = new ConfigItem("aiChat_webSearch", ConfigItem.configTypeBool, false);
    public static final ConfigItem searchProviderConfig = new ConfigItem("aiChat_searchProvider", ConfigItem.configTypeInt, 0);




    public static boolean saveHistory;
    public static boolean useLlmProvider;
    public static boolean responseStreaming;
    public static boolean showResponseOnly;
    public static boolean insertAsQuote;
    public static int temperature;
    public static boolean webSearch;
    public static int searchProvider;

    private static boolean configLoaded;

    static {
        loadConfig();
    }

    public static void loadConfig() {
        synchronized (sync) {
            if (configLoaded) return;
            SharedPreferences prefs = ApplicationLoader.applicationContext.getSharedPreferences("aichatconfig", 0);
            preferences = prefs;
            editor = prefs.edit();

            SharedPreferences nekoPrefs = NekoConfig.getPreferences();
            saveHistoryConfig.value = nekoPrefs.getBoolean(saveHistoryConfig.key, (boolean) saveHistoryConfig.defaultValue);
            useLlmProviderConfig.value = nekoPrefs.getBoolean(useLlmProviderConfig.key, (boolean) useLlmProviderConfig.defaultValue);
            responseStreamingConfig.value = nekoPrefs.getBoolean(responseStreamingConfig.key, (boolean) responseStreamingConfig.defaultValue);
            showResponseOnlyConfig.value = nekoPrefs.getBoolean(showResponseOnlyConfig.key, (boolean) showResponseOnlyConfig.defaultValue);
            insertAsQuoteConfig.value = nekoPrefs.getBoolean(insertAsQuoteConfig.key, (boolean) insertAsQuoteConfig.defaultValue);
            temperatureConfig.value = nekoPrefs.getInt(temperatureConfig.key, (int) temperatureConfig.defaultValue);
            webSearchConfig.value = nekoPrefs.getBoolean(webSearchConfig.key, (boolean) webSearchConfig.defaultValue);
            searchProviderConfig.value = nekoPrefs.getInt(searchProviderConfig.key, (int) searchProviderConfig.defaultValue);

            saveHistory = saveHistoryConfig.Bool();
            useLlmProvider = useLlmProviderConfig.Bool();
            responseStreaming = responseStreamingConfig.Bool();
            showResponseOnly = showResponseOnlyConfig.Bool();
            insertAsQuote = insertAsQuoteConfig.Bool();
            temperature = temperatureConfig.Int();
            webSearch = webSearchConfig.Bool();
            searchProvider = searchProviderConfig.Int();

            configLoaded = true;
        }
    }

    public static void syncFields() {
        synchronized (sync) {
            boolean enabled = saveHistoryConfig.Bool();
            if (saveHistory != enabled) historyRequestId++;
            saveHistory = enabled;
        }
        useLlmProvider = useLlmProviderConfig.Bool();
        responseStreaming = responseStreamingConfig.Bool();
        showResponseOnly = showResponseOnlyConfig.Bool();
        insertAsQuote = insertAsQuoteConfig.Bool();
        temperature = temperatureConfig.Int();
        webSearch = webSearchConfig.Bool();
        searchProvider = searchProviderConfig.Int();
    }

    private static final int REQUEST_MESSAGES = 32, REQUEST_CHARS = 24000;
    private static final int SAVED_MESSAGES = 64, SAVED_CHARS = 64000;
    private static long historyRevision;
    private static long historyRequestId;
    private static String activeHistoryContext;

    public static final class HistorySnapshot {
        public final String context;
        public final long revision;
        public final ArrayList<Message> messages;
        private final long requestId;

        private HistorySnapshot(String context, long revision, ArrayList<Message> messages) {
            this.context = context;
            this.revision = revision;
            this.messages = messages;
            this.requestId = historyRequestId;
        }

        public ArrayList<Message> requestMessages() {
            return textWindow(messages, REQUEST_MESSAGES, REQUEST_CHARS, false);
        }

        public PendingTurn prepareTurn(String prompt, String response) {
            if (prompt == null || prompt.isEmpty() || response == null || response.trim().isEmpty()) return null;
            ArrayList<Message> history = new ArrayList<>(messages);
            history.add(new Message("user", prompt));
            history.add(new Message("assistant", response));
            return new PendingTurn(this, history);
        }
    }

    private static boolean isTurn(Message user, Message assistant) {
        return user != null && assistant != null && "user".equals(user.role()) && "assistant".equals(assistant.role());
    }

    private static ArrayList<Message> textWindow(ArrayList<Message> history, int messageLimit, int charLimit, boolean keepLatest) {
        ArrayList<Message> result = new ArrayList<>();
        long chars = 0;
        for (int i = history.size() - 1; i > 0 && result.size() + 2 <= messageLimit; i--) {
            Message user = history.get(i - 1), assistant = history.get(i);
            if (!isTurn(user, assistant) || user.content() == null || user.content().isEmpty()
                    || assistant.content() == null || assistant.content().isEmpty()) continue;
            chars += (long) user.content().length() + assistant.content().length();
            if (chars > charLimit && (!keepLatest || !result.isEmpty())) break;
            result.add(0, new Message("assistant", assistant.content()));
            result.add(0, new Message("user", user.content()));
            i--;
        }
        return result;
    }

    /** Inspect the stored conversation without selecting a context or starting a request. */
    public static HistorySnapshot getConversationSnapshot() {
        synchronized (sync) {
            return new HistorySnapshot(preferences.getString("conversationHistoryContext", null),
                    historyRevision, getConversationHistory());
        }
    }

    public static HistorySnapshot beginConversation(String context) {
        synchronized (sync) {
            if (!context.equals(activeHistoryContext)) {
                activeHistoryContext = context;
                historyRevision++;
            }
            // A newer request supersedes an older one, but does not invalidate an unchanged editor.
            historyRequestId++;
            ArrayList<Message> messages = context.equals(preferences.getString("conversationHistoryContext", null))
                    ? getConversationHistory() : new ArrayList<>();
            return new HistorySnapshot(context, historyRevision, messages);
        }
    }

    /** Serialize off the UI thread; publish only when delivering the still-active response. */
    public static final class PendingTurn {
        private final HistorySnapshot snapshot;
        private final String json;

        private PendingTurn(HistorySnapshot snapshot, ArrayList<Message> history) {
            this.snapshot = snapshot;
            json = GSON.toJson(textWindow(history, SAVED_MESSAGES, SAVED_CHARS, true));
        }

        public HistorySnapshot save() {
            synchronized (sync) {
                if (snapshot.requestId != historyRequestId || snapshot.revision != historyRevision
                        || snapshot.context == null || !snapshot.context.equals(activeHistoryContext)
                        || !saveHistoryConfig.Bool()) {
                    return null;
                }
                historyRevision++;
                preferences.edit().putString("conversationHistory", json)
                        .putString("conversationHistoryContext", snapshot.context).apply();
                return new HistorySnapshot(snapshot.context, historyRevision, new ArrayList<>());
            }
        }
    }

    public static HistorySnapshot saveConversationHistory(HistorySnapshot snapshot, ArrayList<Message> history) {
        return new PendingTurn(snapshot, history).save();
    }

    private static boolean isCurrentHistory(HistorySnapshot page) {
        return page != null && page.revision == historyRevision
                && Objects.equals(page.context, preferences.getString("conversationHistoryContext", null));
    }

    public static HistorySnapshot deleteConversationTurn(HistorySnapshot page, int index) {
        synchronized (sync) {
            if (!isCurrentHistory(page) || index < 0 || index >= page.messages.size()) return null;
            ArrayList<Message> remaining = new ArrayList<>(page.messages);
            if (index > 0 && isTurn(remaining.get(index - 1), remaining.get(index))) {
                remaining.remove(index - 1);
                index--;
            } else if (index + 1 < remaining.size() && isTurn(remaining.get(index), remaining.get(index + 1))) {
                remaining.remove(index + 1);
            }
            remaining.remove(index);
            historyRevision++;
            preferences.edit().putString("conversationHistory", GSON.toJson(remaining)).apply();
            return new HistorySnapshot(page.context, historyRevision, remaining);
        }
    }

    public static boolean clearConversationHistory(HistorySnapshot page) {
        synchronized (sync) {
            if (!isCurrentHistory(page)) return false;
            clearConversationHistory();
            return true;
        }
    }

    public static boolean removeLastFromHistory(HistorySnapshot savedTurn) {
        synchronized (sync) {
            if (savedTurn == null || savedTurn.requestId != historyRequestId || savedTurn.revision != historyRevision
                    || savedTurn.context == null || !savedTurn.context.equals(activeHistoryContext)
                    || !savedTurn.context.equals(preferences.getString("conversationHistoryContext", null))) {
                return false;
            }
            removeLastFromHistory();
            return true;
        }
    }

    public static void saveConversationHistory(ArrayList<Message> history) {
        synchronized (sync) {
            historyRevision++;
            preferences.edit().putString("conversationHistory", GSON.toJson(history))
                    .remove("conversationHistoryContext").commit();
        }
    }

    public static ArrayList<Message> getConversationHistory() {
        synchronized (sync) {
            Type type = new TypeToken<ArrayList<Message>>() {}.getType();
            String json = preferences.getString("conversationHistory", null);
            if (json == null) return new ArrayList<>();
            try {
                ArrayList<Message> list = GSON.fromJson(json, type);
                if (list != null) list.removeIf(message -> message == null || message.content() == null || message.role() == null);
                return list != null ? list : new ArrayList<>();
            } catch (Exception e) {
                FileLog.e(e);
                return new ArrayList<>();
            }
        }
    }

    public static void clearConversationHistory() {
        synchronized (sync) {
            historyRevision++;
            preferences.edit().remove("conversationHistory").remove("conversationHistoryContext").commit();
        }
    }

    public static void removeLastFromHistory() {
        synchronized (sync) {
            ArrayList<Message> history = getConversationHistory();
            if (history.size() >= 2 && isTurn(history.get(history.size() - 2), history.get(history.size() - 1))) {
                history.remove(history.size() - 1);
                history.remove(history.size() - 1);
                historyRevision++;
                preferences.edit().putString("conversationHistory", GSON.toJson(history)).commit();
            }
        }
    }

    public static void saveRoles(ArrayList<Role> roles) {
        editor.putString("roles", GSON.toJson(roles)).commit();
    }

    public static ArrayList<Role> getRoles() {
        Type type = new TypeToken<ArrayList<Role>>() {}.getType();
        String json = preferences.getString("roles", null);
        if (json == null) return new ArrayList<>();
        try {
            ArrayList<Role> list = GSON.fromJson(json, type);
            return list != null ? list : new ArrayList<>();
        } catch (Exception e) {
            FileLog.e(e);
            return new ArrayList<>();
        }
    }

    public static String getSelectedRole() {
        return preferences.getString("selectedRole", Suggestions.values()[0].getRole().getName());
    }

    public static void setSelectedRole(Role role) {
        editor.putString("selectedRole", role.getName()).commit();
        clearConversationHistory();
    }

    public static int getSelectedService() {
        return preferences.getInt("selectedService", DEFAULT_SERVICE.getLegacyHash());
    }

    public static String getSelectedServiceId() {
        return preferences.getString("selectedServiceId", null);
    }

    public static void setSelectedServices(Service service) {
        if (service == null) return;
        editor.putString("selectedServiceId", service.getId())
                .putInt("selectedService", service.getLegacyHash())
                .commit();
        clearConversationHistory();
    }

    public static void clearSelectedService() {
        editor.remove("selectedServiceId")
                .remove("selectedService")
                .commit();
        clearConversationHistory();
    }

    public static ArrayList<Service> getServices() {
        Type type = new TypeToken<ArrayList<Service>>() {}.getType();
        String json = preferences.getString("services", null);
        if (json == null) return new ArrayList<>();
        try {
            ArrayList<Service> list = GSON.fromJson(json, type);
            if (list == null) return new ArrayList<>();
            boolean migrated = false;
            for (Service s : list) {
                if (s != null && s.ensureId()) {
                    migrated = true;
                }
            }
            if (migrated) {
                saveServices(list);
            }
            return list;
        } catch (Exception e) {
            FileLog.e(e);
            return new ArrayList<>();
        }
    }

    public static void saveServices(ArrayList<Service> services) {
        editor.putString("services", GSON.toJson(services)).commit();
    }
}
