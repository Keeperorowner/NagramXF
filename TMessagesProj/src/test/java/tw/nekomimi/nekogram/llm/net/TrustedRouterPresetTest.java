package tw.nekomimi.nekogram.llm.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import tw.nekomimi.nekogram.llm.preset.LlmPresetRegistry;

public class TrustedRouterPresetTest {

    private static final String BASE_URL = "https://api.trustedrouter.com/v1";
    private static final String KEY = "test-key";

    @Test
    public void presetHasItsOwnBaseUrl() {
        assertEquals(BASE_URL, LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.TRUSTEDROUTER));
        assertTrue(LlmPresetRegistry.isTrustedRouter(BASE_URL + "/"));
        assertTrue(LlmPresetRegistry.isTrustedRouter("https://API.TrustedRouter.com/v1"));
        assertFalse(LlmPresetRegistry.isTrustedRouter("https://api.trustedrouter.com.example.com/v1"));
        assertFalse(LlmPresetRegistry.isTrustedRouter(""));
        assertFalse(LlmPresetRegistry.isTrustedRouter(null));
        assertFalse(LlmPresetRegistry.isTrustedRouter(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENROUTER)));
    }

    @Test
    public void modelListIsReadWithoutTheKey() {
        Request request = OpenAICompatClient.newModelsRequest(BASE_URL, KEY);

        assertEquals(BASE_URL + "/models?output_modalities=text&view=compact", request.url().toString());
        assertEquals("Nagram XF", request.header("X-Title"));
        assertNull(request.header("Authorization"));
    }

    @Test
    public void chatRequestCarriesKeyAndAppTitle() {
        Request request = OpenAICompatClient.newChatCompletionsCall(new OkHttpClient(), BASE_URL, KEY, "{}").request();

        assertEquals(BASE_URL + "/chat/completions", request.url().toString());
        assertEquals("Bearer " + KEY, request.header("Authorization"));
        assertEquals("Nagram XF", request.header("X-Title"));
    }

    @Test
    public void otherProvidersKeepTheirRequests() {
        String openRouter = LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENROUTER);
        Request models = OpenAICompatClient.newModelsRequest(openRouter, KEY);
        Request chat = OpenAICompatClient.newChatCompletionsCall(new OkHttpClient(), openRouter, KEY, "{}").request();

        assertEquals(openRouter + "/models", models.url().toString());
        assertEquals("Bearer " + KEY, models.header("Authorization"));
        assertNull(models.header("X-Title"));
        assertNull(chat.header("X-Title"));
    }
}
