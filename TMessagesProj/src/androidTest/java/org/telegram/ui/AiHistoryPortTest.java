package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import com.exteragram.messenger.ai.AiConfig;
import com.exteragram.messenger.ai.data.Message;
import com.exteragram.messenger.ai.data.Role;
import com.exteragram.messenger.ai.data.Service;
import com.exteragram.messenger.ai.network.Client;
import com.exteragram.messenger.ai.network.GenerationCallback;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.messenger.UserConfig;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AiHistoryPortTest {
    private static final String SESSION = "account-a/model-a/role-a";
    private final String name = "canary_ai_history_" + UUID.randomUUID();
    private Context context;
    private SharedPreferences temporary, original;
    private SharedPreferences.Editor originalEditor;
    private boolean originalEnabled;
    private Object originalConfig;
    private Field revision, requestId, activeContext;
    private long originalRevision, originalRequestId;
    private String originalContext;

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method clientMethod(String name, Class<?>... parameters) throws Exception {
        Method method = Client.class.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    @Before
    public void isolateHistory() throws Exception {
        assertEquals("Use an empty test device", 0, UserConfig.getActivatedAccountsCount());
        context = CanaryRegressionTest.instrumentation.getTargetContext();
        temporary = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        revision = field(AiConfig.class, "historyRevision");
        requestId = field(AiConfig.class, "historyRequestId");
        activeContext = field(AiConfig.class, "activeHistoryContext");
        originalRevision = revision.getLong(null);
        originalRequestId = requestId.getLong(null);
        originalContext = (String) activeContext.get(null);
        originalEditor = AiConfig.editor;
        originalConfig = AiConfig.saveHistoryConfig.value;
        originalEnabled = AiConfig.saveHistory;
        original = AiConfig.preferences;
        AiConfig.preferences = temporary;
        AiConfig.editor = temporary.edit();
        AiConfig.saveHistoryConfig.value = true;
        AiConfig.saveHistory = true;
    }

    @After
    public void restoreHistory() throws Exception {
        if (original == null) return;
        AiConfig.preferences = original;
        AiConfig.editor = originalEditor;
        AiConfig.saveHistoryConfig.value = originalConfig;
        AiConfig.saveHistory = originalEnabled;
        revision.setLong(null, originalRevision);
        requestId.setLong(null, originalRequestId);
        activeContext.set(null, originalContext);
        temporary.edit().clear().commit();
        if (Build.VERSION.SDK_INT >= 24) context.deleteSharedPreferences(name);
    }

    private static AiConfig.HistorySnapshot append(String question) {
        AiConfig.HistorySnapshot saved = AiConfig.beginConversation(SESSION).prepareTurn(question, "reply-" + question).save();
        assertNotNull(saved);
        return saved;
    }

    private static void assertTurns(List<Message> messages, String... questions) {
        assertEquals(2 * questions.length, messages.size());
        for (int i = 0; i < questions.length; i++) {
            Message user = messages.get(i * 2), assistant = messages.get(i * 2 + 1);
            assertEquals("user", user.role());
            assertEquals(questions[i], user.content());
            assertEquals("assistant", assistant.role());
            assertEquals("reply-" + questions[i], assistant.content());
        }
    }

    @Test
    public void deletingEitherSideOfATurnPreservesContextAndRejectsStaleEdits() {
        append("A");
        append("B");
        AiConfig.HistorySnapshot last = append("C");
        AiConfig.HistorySnapshot page = AiConfig.getConversationSnapshot();
        AiConfig.PendingTurn late = AiConfig.beginConversation(SESSION).prepareTurn("late", "answer");
        AiConfig.HistorySnapshot edited = AiConfig.deleteConversationTurn(page, 3);
        assertNotNull(edited);
        assertEquals(SESSION, edited.context);
        assertTrue(edited.revision > page.revision);
        assertNull(late.save());
        assertFalse(AiConfig.removeLastFromHistory(last));
        assertNull(AiConfig.deleteConversationTurn(page, 0));
        assertFalse(AiConfig.clearConversationHistory(page));
        assertTurns(AiConfig.beginConversation(SESSION).requestMessages(), "A", "C");
        append("D");
        assertTurns(AiConfig.getConversationHistory(), "A", "C", "D");
        assertNull(AiConfig.deleteConversationTurn(edited, 0));
        AiConfig.saveHistoryConfig.value = false;
        AiConfig.syncFields();
        assertNotNull(AiConfig.deleteConversationTurn(AiConfig.getConversationSnapshot(), 2));
        assertTurns(AiConfig.getConversationHistory(), "A", "D");
    }

    @Test
    public void olderRequestsAndOtherContextsCannotReplaceANewerConversation() {
        AiConfig.HistorySnapshot first = append("A");
        AiConfig.PendingTurn older = AiConfig.beginConversation(SESSION).prepareTurn("stale", "answer");
        AiConfig.PendingTurn current = AiConfig.beginConversation(SESSION).prepareTurn("B", "reply-B");
        assertFalse(AiConfig.removeLastFromHistory(first));
        assertNull(older.save());
        AiConfig.HistorySnapshot saved = current.save();
        assertNotNull(saved);
        assertNull(current.save());
        assertTrue(AiConfig.removeLastFromHistory(saved));
        assertTurns(AiConfig.getConversationHistory(), "A");
        AiConfig.HistorySnapshot page = AiConfig.getConversationSnapshot();
        AiConfig.PendingTurn late = AiConfig.beginConversation(SESSION).prepareTurn("late", "answer");
        for (String other : new String[]{"account-b/model-a/role-a", "account-a/model-b/role-a", "account-a/model-a/role-b"}) {
            assertTrue(AiConfig.beginConversation(other).messages.isEmpty());
        }
        assertNotNull(AiConfig.beginConversation("new").prepareTurn("new", "reply-new").save());
        assertNull(late.save());
        assertNull(AiConfig.deleteConversationTurn(page, 0));
        assertFalse(AiConfig.clearConversationHistory(page));
        assertTurns(AiConfig.getConversationHistory(), "new");
        assertTrue(AiConfig.beginConversation(SESSION).messages.isEmpty());
        AiConfig.PendingTurn pending = AiConfig.beginConversation("new").prepareTurn("late", "answer");
        assertTrue(AiConfig.clearConversationHistory(AiConfig.getConversationSnapshot()));
        assertNull(pending.save());
        assertTrue(AiConfig.getConversationHistory().isEmpty());
    }

    @Test
    public void unscopedHistoryNeverAcquiresTheNextRequestIdentity() {
        append("A");
        append("B");
        temporary.edit().remove("conversationHistoryContext").apply();
        assertNotNull(AiConfig.deleteConversationTurn(AiConfig.getConversationSnapshot(), 0));
        assertTurns(AiConfig.getConversationHistory(), "B");
        assertNull(AiConfig.getConversationSnapshot().context);
        assertTrue(AiConfig.beginConversation(SESSION).requestMessages().isEmpty());
        AiConfig.PendingTurn pending = AiConfig.beginConversation(SESSION).prepareTurn("late", "reply");
        AiConfig.saveHistoryConfig.value = false;
        AiConfig.syncFields();
        AiConfig.saveHistoryConfig.value = true;
        AiConfig.syncFields();
        assertNull(pending.save());
        assertTurns(AiConfig.getConversationHistory(), "B");
    }

    @Test
    public void requestAndStorageUseIndependentWholeTurnLimits() {
        for (int i = 1; i <= 34; i++) {
            append("q" + i);
            if (i == 18) assertEquals(36, AiConfig.getConversationHistory().size());
        }
        AiConfig.HistorySnapshot base = AiConfig.beginConversation(SESSION);
        assertEquals(64, base.messages.size());
        assertEquals("q3", base.messages.get(0).content());
        ArrayList<Message> request = base.requestMessages();
        assertEquals(32, request.size());
        assertEquals("q19", request.get(0).content());
        assertEquals("reply-q34", request.get(31).content());
        request.clear();
        assertNotNull(base.prepareTurn("q35", "reply-q35").save());
        assertEquals("q4", AiConfig.getConversationHistory().get(0).content());
        assertEquals(64, AiConfig.getConversationHistory().size());
    }

    private static String text(int length) {
        char[] data = new char[length];
        Arrays.fill(data, 'x');
        return new String(data);
    }

    @Test
    public void characterLimitsKeepExactlyFittingPairsAndAtLeastTheLatestStoredTurn() {
        assertNotNull(AiConfig.beginConversation(SESSION).prepareTurn("a", text(23999)).save());
        assertEquals(2, AiConfig.getConversationSnapshot().requestMessages().size());
        assertNotNull(AiConfig.beginConversation(SESSION).prepareTurn("b", text(39999)).save());
        AiConfig.HistorySnapshot exact = AiConfig.getConversationSnapshot();
        assertEquals(4, exact.messages.size());
        assertTrue(exact.requestMessages().isEmpty());
        append("c");
        assertEquals(4, AiConfig.getConversationHistory().size());
        assertEquals("b", AiConfig.getConversationHistory().get(0).content());
        assertTurns(AiConfig.getConversationSnapshot().requestMessages(), "c");
        assertNotNull(AiConfig.beginConversation(SESSION).prepareTurn("last", text(64001)).save());
        AiConfig.HistorySnapshot oversized = AiConfig.getConversationSnapshot();
        assertEquals(2, oversized.messages.size());
        assertEquals("last", oversized.messages.get(0).content());
        assertEquals(64001, oversized.messages.get(1).content().length());
    }

    @Test
    public void imageAndSearchInputAreOnlyInTheCurrentWireMessageAcrossProtocols() throws Exception {
        AiConfig.HistorySnapshot base = AiConfig.beginConversation(SESSION);
        byte[] image = {1, 2, 3};
        base.messages.add(new Message("system", "not-history"));
        base.messages.add(new Message("user", "A", image, "image/png"));
        base.messages.add(new Message("assistant", "reply-A"));
        List<Message> window = Collections.unmodifiableList(base.requestMessages());
        assertTurns(window, "A");
        assertNull(window.get(0).getImageData());
        assertNull(window.get(0).getMimeType());
        Message current = new Message("user", "B\nsearch-only", image, "image/png");
        Method compat = clientMethod("createRequestJson", Service.class, Role.class, String.class, Message.class, boolean.class, List.class);
        Method nativeJson = clientMethod("createNativeRequestJson", Service.class, Role.class, Message.class, boolean.class, List.class);
        for (int protocol : new int[]{Service.PROTOCOL_OPENAI, Service.PROTOCOL_CLAUDE, Service.PROTOCOL_GEMINI}) {
            Service service = new Service("https://canary.invalid/v1", "test", null, protocol, true);
            Client client = new Client.Builder().serviceOverride(service).build();
            String json = protocol == Service.PROTOCOL_OPENAI
                    ? (String) compat.invoke(client, service, null, service.getUrl(), current, true, window)
                    : (String) nativeJson.invoke(client, service, null, current, true, window);
            assertNotNull(json);
            boolean gemini = protocol == Service.PROTOCOL_GEMINI;
            JSONArray messages = new JSONObject(json).getJSONArray(gemini ? "contents" : "messages");
            assertEquals(3, messages.length());
            assertEquals(gemini ? "model" : "assistant", messages.getJSONObject(1).getString("role"));
            assertFalse(messages.getJSONObject(0).toString().contains("AQID"));
            assertTrue(messages.getJSONObject(2).toString().contains("AQID"));
            assertTrue(messages.getJSONObject(2).toString().contains("search-only"));
        }
        assertNotNull(base.prepareTurn("B", "reply-B").save());
        assertTurns(AiConfig.getConversationHistory(), "A", "B");
        assertFalse(temporary.getString("conversationHistory", "").contains("search-only"));
    }

    @Test
    public void onlyTheGoogleHostUsesTheDefaultCompatibilityPath() throws Exception {
        Method resolve = clientMethod("resolveBaseUrl", Service.class);
        String host = "generativelanguage.googleapis.com";
        assertEquals("https://" + host + "/v1beta/openai", resolve.invoke(null, new Service(host + "/v1", "test", null)));
        for (String url : new String[]{"https://" + host + ".invalid/v1", "https://proxy.invalid/v1?target=" + host,
                "https://" + host + "/v1/agent", "https://" + host + "/v1/responses?version=1"}) {
            assertEquals(url, resolve.invoke(null, new Service(url, "test", null)));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void blankCompletionsFailOnceAndCancellationBeforeDeliveryDoesNotSave() throws Exception {
        Service service = new Service("https://canary.invalid/v1", "test", null);
        Client client = new Client.Builder().serviceOverride(service).build();
        String identity = (String) clientMethod("getHistoryContext", Service.class, Role.class).invoke(client, service, null);
        Method complete = clientMethod("notifyResponseAndFinish", String.class, GenerationCallback.class,
                AiConfig.HistorySnapshot.class, String.class, String.class);
        Map<String, ExecutorService> active = (Map<String, ExecutorService>) field(Client.class, "activeRequests").get(client);
        ArrayList<String> events = new ArrayList<>();
        GenerationCallback callback = new GenerationCallback() {
            @Override public void onResponse(String response) { events.add(response); }
            @Override public void onChunk(String chunk) { events.add("chunk"); }
            @Override public void onError(int code, String message) { events.add("error:" + code); }
        };
        for (String content : new String[]{null, "", " \n\t\u3000", "cancel", "success"}) {
            String id = UUID.randomUUID().toString();
            ExecutorService executor = Executors.newSingleThreadExecutor();
            events.clear();
            try {
                CanaryRegressionTest.onUi(() -> {
                    AiConfig.HistorySnapshot snapshot = AiConfig.beginConversation(identity);
                    active.put(id, executor);
                    complete.invoke(client, id, callback, snapshot, "question", content);
                    complete.invoke(client, id, callback, snapshot, "question", "duplicate");
                    if ("cancel".equals(content)) client.stopRequest(id);
                    return null;
                });
                CanaryRegressionTest.instrumentation.runOnMainSync(() -> {});
                assertFalse(client.isGenerating());
                if ("success".equals(content)) {
                    assertEquals(Collections.singletonList("success"), events);
                    assertTrue(client.hasSavedTurn(id));
                    assertEquals("success", AiConfig.getConversationHistory().get(1).content());
                } else {
                    if ("cancel".equals(content)) assertTrue(events.isEmpty());
                    else assertEquals(Collections.singletonList("error:500"), events);
                    assertFalse(client.hasSavedTurn(id));
                    assertTrue(AiConfig.getConversationHistory().isEmpty());
                }
            } finally {
                client.stopRequest(id);
                executor.shutdownNow();
            }
        }
    }
}
