package tw.nekomimi.nekogram.llm;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.exteragram.messenger.ai.ui.activities.ProviderPresets;

import org.junit.Test;
import org.telegram.messenger.R;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.Response;
import tw.nekomimi.nekogram.llm.net.OpenAICompatClient;
import tw.nekomimi.nekogram.llm.preset.LlmPresetRegistry;
import tw.nekomimi.nekogram.llm.utils.LlmModelUtil;
import tw.nekomimi.nekogram.utils.HttpClient;

public class AimlapiPresetTest {

    private static final String AIMLAPI_BASE_URL = "https://api.aimlapi.com/v1";
    private static final String CHAT_TYPE = "openai/chat-completions";

    @Test
    public void translatorPresetIsAppendedWithoutShiftingSavedIndexes() {
        assertEquals(8, LlmPresetRegistry.OPENROUTER);
        assertEquals(9, LlmPresetRegistry.VERCEL_AI_GATEWAY);
        assertEquals(10, LlmPresetRegistry.AIMLAPI);
        assertEquals(AIMLAPI_BASE_URL, LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.AIMLAPI));
        assertEquals(R.string.LlmProviderAimlapiModel, LlmPresetRegistry.getDefaultModelResId(LlmPresetRegistry.AIMLAPI));
        assertEquals("https://openrouter.ai/api/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENROUTER));
        assertEquals("https://ai-gateway.vercel.sh/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.VERCEL_AI_GATEWAY));
        assertNull(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.CUSTOM));
    }

    @Test
    public void aiModulePresetIsAppendedWithoutShiftingSavedIndexes() {
        assertEquals(7, ProviderPresets.PRESET_OPENROUTER);
        assertEquals(8, ProviderPresets.PRESET_AIMLAPI);
        assertEquals(ProviderPresets.PRESET_NAMES.length, ProviderPresets.PRESET_URLS.length);
        assertEquals(ProviderPresets.PRESET_NAMES.length, ProviderPresets.PRESET_DEFAULT_MODELS.length);
        assertEquals("AI/ML API", ProviderPresets.PRESET_NAMES[ProviderPresets.PRESET_AIMLAPI]);
        assertEquals(AIMLAPI_BASE_URL, ProviderPresets.PRESET_URLS[ProviderPresets.PRESET_AIMLAPI]);
        assertFalse(ProviderPresets.PRESET_DEFAULT_MODELS[ProviderPresets.PRESET_AIMLAPI].isEmpty());
        assertEquals("https://openrouter.ai/api/v1", ProviderPresets.PRESET_URLS[ProviderPresets.PRESET_OPENROUTER]);
    }

    @Test
    public void chatModelFilterAppliesOnlyToExactAimlapiHost() {
        assertEquals(CHAT_TYPE, LlmModelUtil.getChatModelTypeFilter(AIMLAPI_BASE_URL));
        assertEquals(CHAT_TYPE, LlmModelUtil.getChatModelTypeFilter("https://API.AIMLAPI.COM/v1/"));
        assertEquals(CHAT_TYPE, LlmModelUtil.getChatModelTypeFilter(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.AIMLAPI)));

        assertNull(LlmModelUtil.getChatModelTypeFilter("https://api.aimlapi.com.evil.example/v1"));
        assertNull(LlmModelUtil.getChatModelTypeFilter("https://evil.example/api.aimlapi.com/v1"));
        assertNull(LlmModelUtil.getChatModelTypeFilter("https://api.aimlapi.com@evil.example/v1"));
        assertNull(LlmModelUtil.getChatModelTypeFilter("https://aimlapi.com/v1"));
        assertNull(LlmModelUtil.getChatModelTypeFilter("https://evilapi.aimlapi.com/v1"));
        assertNull(LlmModelUtil.getChatModelTypeFilter("http://api.aimlapi.com/v1"));
        assertNull(LlmModelUtil.getChatModelTypeFilter("https://openrouter.ai/api/v1"));
        assertNull(LlmModelUtil.getChatModelTypeFilter("not a url"));
        assertNull(LlmModelUtil.getChatModelTypeFilter(""));
        assertNull(LlmModelUtil.getChatModelTypeFilter(null));
    }

    @Test
    public void modelTypeFilterKeepsOnlyChatEntries() {
        assertTrue(LlmModelUtil.isModelTypeAccepted(CHAT_TYPE, CHAT_TYPE));
        assertFalse(LlmModelUtil.isModelTypeAccepted(CHAT_TYPE, "openai/image-generations"));
        assertFalse(LlmModelUtil.isModelTypeAccepted(CHAT_TYPE, "internal/video-generations/submit"));
        assertFalse(LlmModelUtil.isModelTypeAccepted(CHAT_TYPE, null));
        // Other providers are not filtered.
        assertTrue(LlmModelUtil.isModelTypeAccepted(null, null));
        assertTrue(LlmModelUtil.isModelTypeAccepted(null, "openai/image-generations"));
    }

    @Test
    public void apiKeyIsNotForwardedWhenRedirectedToAnotherHost() throws Exception {
        try (ServerSocket foreign = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             ServerSocket origin = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            // 127.0.0.1 and localhost are different hosts for the HTTP client.
            String redirectTarget = "http://localhost:" + foreign.getLocalPort() + "/v1/chat/completions";
            List<String> foreignHeaders = new ArrayList<>();
            List<String> originHeaders = new ArrayList<>();
            Thread originThread = serveOnce(origin, originHeaders,
                    "HTTP/1.1 307 Temporary Redirect\r\nLocation: " + redirectTarget + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            Thread foreignThread = serveOnce(foreign, foreignHeaders,
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}");

            String baseUrl = "http://127.0.0.1:" + origin.getLocalPort() + "/v1";
            Call call = OpenAICompatClient.newChatCompletionsCall(HttpClient.INSTANCE.getLlmInstance(), baseUrl, "test-key-123", "{}");
            assertNotNull(call);
            try (Response response = call.execute()) {
                assertEquals(200, response.code());
            }
            originThread.join(5000);
            foreignThread.join(5000);

            assertTrue(containsHeader(originHeaders, "authorization: bearer test-key-123"));
            assertFalse(foreignHeaders.isEmpty());
            for (String header : foreignHeaders) {
                assertFalse(header, header.toLowerCase(Locale.ROOT).startsWith("authorization"));
                assertFalse(header, header.contains("test-key-123"));
            }
        }
    }

    private static boolean containsHeader(List<String> headers, String expectedLowercase) {
        for (String header : headers) {
            if (header.toLowerCase(Locale.ROOT).equals(expectedLowercase)) {
                return true;
            }
        }
        return false;
    }

    private static Thread serveOnce(ServerSocket server, List<String> headers, String response) {
        Thread thread = new Thread(() -> {
            try (Socket socket = server.accept()) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                int contentLength = 0;
                String line;
                while ((line = reader.readLine()) != null && !line.isEmpty()) {
                    synchronized (headers) {
                        headers.add(line);
                    }
                    if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                        contentLength = Integer.parseInt(line.substring("content-length:".length()).trim());
                    }
                }
                for (int i = 0; i < contentLength; i++) {
                    reader.read();
                }
                OutputStream out = socket.getOutputStream();
                out.write(response.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (Exception ignored) {
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }
}
