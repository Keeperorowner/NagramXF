package org.telegram.ui;

import static com.exteragram.messenger.ai.data.Service.PROTOCOL_CLAUDE;
import static com.exteragram.messenger.ai.data.Service.PROTOCOL_GEMINI;
import static com.exteragram.messenger.ai.data.Service.PROTOCOL_OPENAI;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.exteragram.messenger.ai.data.Service;
import com.exteragram.messenger.ai.network.Client;
import com.exteragram.messenger.ai.network.NativeChatClient;

import org.junit.Test;

import java.lang.reflect.Method;

import tw.nekomimi.nekogram.llm.net.OpenAICompatClient;

/** Resolve synthetic services and inspect the request URLs without executing HTTP calls. */
public final class AiEndpointPortTest {
    private static final String BASE = "https://gateway.invalid:8443/proxy%2Ftenant/v1";
    private static final String QUERY = "?tag=a%2Fb+c&tag=2&next=/chat/completions";

    private static String resolve(String url, int protocol) {
        return Client.resolveBaseUrl(new Service("test", url, "demo", null, protocol, false));
    }

    private static String compatUrl(String url, boolean models) throws Exception {
        Method endpoint = OpenAICompatClient.class.getDeclaredMethod("endpointUrl", String.class, boolean.class);
        endpoint.setAccessible(true);
        return endpoint.invoke(null, resolve(url, PROTOCOL_OPENAI), models).toString();
    }

    private static String nativeUrl(String url, int protocol, String model, boolean stream) throws Exception {
        Method endpoint = NativeChatClient.class.getDeclaredMethod("endpointUrl", String.class, int.class, String.class, boolean.class);
        endpoint.setAccessible(true);
        return endpoint.invoke(null, resolve(url, protocol), protocol, model, stream).toString();
    }

    @Test
    public void onlyThePathLosesTheChatSuffixAndTrailingSlashes() throws Exception {
        for (String tail : new String[]{"?next=/", QUERY, "?next=/agent#return=/chat/completions"}) {
            String url = BASE + "/CHAT/completions//" + tail;
            assertEquals(BASE + tail, resolve(url, PROTOCOL_OPENAI));
            assertEquals(BASE + "/chat/completions" + tail, compatUrl(url, false));
            assertEquals(BASE + "/models" + tail, compatUrl(url, true));
        }
        assertEquals("https://gateway.invalid" + QUERY, resolve("gateway.invalid" + QUERY, PROTOCOL_OPENAI));
        assertEquals("https://chat/completions", resolve("chat/completions", PROTOCOL_OPENAI));
        for (String prefix : new String[]{"/agent", "/responses"}) {
            String chat = BASE + prefix + "/chat/completions" + QUERY;
            assertEquals(chat, compatUrl(chat, false));
            assertEquals(BASE + prefix + "/models" + QUERY, compatUrl(chat, true));
        }
    }

    @Test
    public void nativeGenerationAndModelListsKeepTheSameGateway() throws Exception {
        String input = BASE + "/openai//" + QUERY;
        assertEquals(BASE + "/openai/messages" + QUERY, nativeUrl(input, PROTOCOL_CLAUDE, "demo", true));
        assertEquals(BASE + "/openai/models" + QUERY, nativeUrl(input, PROTOCOL_CLAUDE, null, false));
        assertEquals(BASE + "/models" + QUERY, nativeUrl(input, PROTOCOL_GEMINI, null, false));
        assertEquals(BASE + "/models/demo:generateContent" + QUERY, nativeUrl(input, PROTOCOL_GEMINI, "demo", false));
        assertEquals(BASE + "/models/demo:streamGenerateContent" + QUERY + "&alt=sse#client",
                nativeUrl(input + "&alt=json#client", PROTOCOL_GEMINI, "demo", true));
        assertEquals(BASE + "/models/demo:streamGenerateContent?next=/openai&alt=sse",
                nativeUrl(BASE + "?next=/openai", PROTOCOL_GEMINI, "demo", true));
    }

    @Test
    public void googleCompatibilityOnlyRewritesKnownVersionPaths() throws Exception {
        String host = "generativelanguage.googleapis.com:9443/proxy";
        String google = "https://" + host;
        String preset = google + "/v1beta/openai";
        for (String version : new String[]{"/v1", "/v1beta", "/v1beta/openai"}) {
            String input = "http://" + host + version + "/" + QUERY;
            assertEquals(preset + "/chat/completions" + QUERY, compatUrl(input, false));
            assertEquals(preset + "/models" + QUERY, compatUrl(input, true));
        }
        assertEquals(google + "/v1beta/models" + QUERY, nativeUrl(preset + QUERY, PROTOCOL_GEMINI, null, false));
        assertEquals(google + "/custom" + QUERY, resolve(google + "/custom" + QUERY, PROTOCOL_OPENAI));
        for (String path : new String[]{"/responses", "/agent"}) {
            String url = google + path + QUERY;
            assertTrue(OpenAICompatClient.usesResponsesEndpoint(resolve(url, PROTOCOL_OPENAI)));
            assertEquals(url, compatUrl(url, false));
            assertEquals(google + "/models" + QUERY, compatUrl(url, true));
        }
    }
}
