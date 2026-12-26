package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

import tw.nekomimi.nekogram.llm.net.OpenAICompatClient;

/** Exercise production URL, payload and response handling entirely in memory. */
public final class OpenAICompatPortTest {
    private static final String BASE = "https://example.invalid:8443/proxy/v1";
    private static final String CHAT = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\n";
    private static final String DELTA = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"ok\"}\n\n";
    private static final String COMPLETE = "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n";

    private static Method method(String name, Class<?>... types) throws Exception {
        Method method = OpenAICompatClient.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    private static Object endpoint(String url, boolean models) throws Exception {
        return method("endpointUrl", String.class, boolean.class).invoke(null, url, models);
    }

    private static String request(String base, String json) throws Exception {
        Object url = endpoint(base, false);
        return (String) method("requestPayload", url.getClass(), String.class).invoke(null, url, json);
    }

    @Test
    public void explicitPathsKeepAuthorityPrefixAndQuery() throws Exception {
        assertFalse(OpenAICompatClient.usesResponsesEndpoint(null));
        assertFalse(OpenAICompatClient.usesResponsesEndpoint("not a URL"));
        assertFalse(OpenAICompatClient.usesResponsesEndpoint(BASE + "?next=/agent"));
        assertFalse(OpenAICompatClient.usesResponsesEndpoint(BASE + "/responses/other#/responses"));
        assertFalse(OpenAICompatClient.usesResponsesEndpoint(BASE + "/myagent"));
        assertEquals(BASE + "/chat/completions?next=/agent", endpoint(BASE + "/?next=/agent", false).toString());
        assertEquals(BASE + "/chat/completions", endpoint(BASE + "/chat/completions/", false).toString());
        assertEquals(BASE + "/models", endpoint(BASE + "/chat/completions/", true).toString());
        for (String path : new String[]{"/responses", "/agent", "/Responses"}) {
            String url = BASE + path + "//?v=1";
            assertTrue(OpenAICompatClient.usesResponsesEndpoint(url));
            assertEquals(BASE + path + "?v=1", endpoint(url, false).toString());
            assertEquals(BASE + "/models?v=1", endpoint(url, true).toString());
        }
    }

    @Test
    public void onlyExplicitEndpointsConvertChatImagesHistoryAndInstructions() throws Exception {
        String json = """
                {"model":"test","max_tokens":4096,"temperature":0.5,"stream":true,
                 "reasoning_effort":"low","stream_options":{},"thinking":{},"messages":[
                  {"role":"developer","content":"translate"},{"role":"system","content":"briefly"},
                  {"role":"user","content":"first"},{"role":"assistant","content":"answer"},
                  {"role":"user","content":[{"type":"text","text":"caption"},
                   {"type":"image_url","image_url":{"url":"data:image/png;base64,AA=="}}]}]}
                """;
        assertEquals(json, request(BASE, json));
        for (String path : new String[]{"/responses", "/agent"}) {
            JSONObject payload = new JSONObject(request(BASE + path, json));
            assertEquals("test", payload.getString("model"));
            assertEquals("translate\n\nbriefly", payload.getString("instructions"));
            assertEquals(4096, payload.getInt("max_output_tokens"));
            assertTrue(payload.getBoolean("stream"));
            for (String key : new String[]{"messages", "max_tokens", "stream_options", "reasoning_effort", "thinking"}) {
                assertFalse(key, payload.has(key));
            }
            JSONArray input = payload.getJSONArray("input");
            assertEquals(3, input.length());
            assertEquals("first", input.getJSONObject(0).getString("content"));
            assertEquals("assistant", input.getJSONObject(1).getString("role"));
            JSONArray parts = input.getJSONObject(2).getJSONArray("content");
            assertEquals("input_text", parts.getJSONObject(0).getString("type"));
            assertEquals("caption", parts.getJSONObject(0).getString("text"));
            assertEquals("input_image", parts.getJSONObject(1).getString("type"));
            assertEquals("data:image/png;base64,AA==", parts.getJSONObject(1).getString("image_url"));
            if (path.equals("/responses")) {
                assertFalse(payload.getBoolean("store"));
                assertEquals("low", payload.getJSONObject("reasoning").getString("effort"));
                assertEquals(0.5, payload.getDouble("temperature"), 0);
            } else {
                assertFalse(payload.has("reasoning"));
                assertFalse(payload.has("temperature"));
            }
        }
        JSONObject test = new JSONObject(request(BASE + "/responses",
                "{\"model\":\"test\",\"messages\":[{\"role\":\"user\",\"content\":\"OK\"}]}"));
        assertFalse(test.getBoolean("stream"));
        assertFalse(test.has("max_output_tokens"));
    }

    @Test
    public void blockingResponsesOnlyReturnVisibleCompletedMessageText() throws Exception {
        Method parse = method("parseResponse", String.class, boolean.class);
        assertEquals("answer", parse.invoke(null, """
                {"choices":[{"message":{"content":[{"text":"<think>hidden</think>"},"answer"]}}]}
                """, false));
        assertEquals("ok", parse.invoke(null, "{\"output_text\":\"ok\"}", true));
        assertEquals("ab", parse.invoke(null, """
                {"status":"completed","output":[{"type":"reasoning","content":"ignored"},
                 {"type":"message","role":"assistant","content":[{"type":"output_text","text":"a"}]},
                 {"type":"message","role":"assistant","content":[{"type":"output_text","text":"b"}]}]}
                """, true));
        for (String body : new String[]{"{\"status\":\"failed\",\"output_text\":\"partial\"}",
                "{\"status\":\"incomplete\",\"output_text\":\"partial\"}", "{\"output_text\":\"<think>hidden</think>\"}",
                "{\"output\":[{\"type\":\"reasoning\",\"content\":\"hidden\"}]}", "{\"error\":{},\"output_text\":\"partial\"}"}) {
            try {
                parse.invoke(null, body, true);
                fail("Unexpectedly accepted " + body);
            } catch (InvocationTargetException e) {
                assertTrue(e.getCause() instanceof IOException);
            }
        }
    }

    private static final class Events implements OpenAICompatClient.StreamCallback {
        int thinking, chunks, errors, completions;
        String last, answer;
        boolean cancelOnChunk;
        @Override public void onThinking() { thinking++; }
        @Override public void onChunk(String value) { chunks++; last = value; }
        @Override public void onError(int code, String message) { errors++; }
        @Override public void onComplete(String value) { completions++; answer = value; }

        void check(String expected) {
            assertEquals(expected == null ? 1 : 0, errors);
            assertEquals(expected == null ? 0 : 1, completions);
            assertEquals(expected, answer);
        }
    }

    private static Events stream(BufferedReader reader, boolean responses, Events state) throws Exception {
        BooleanSupplier canceled = () -> state.cancelOnChunk && state.last != null;
        method("readStream", BufferedReader.class, boolean.class, BooleanSupplier.class, int.class,
                OpenAICompatClient.StreamCallback.class).invoke(null, reader, responses, canceled, 1, state);
        return state;
    }

    private static Events stream(String input, boolean responses) throws Exception {
        return stream(new BufferedReader(new StringReader(input)), responses, new Events());
    }

    @Test
    public void chatAcceptsEofAndDoneButNeverCompletesFailuresOrCancellation() throws Exception {
        stream(CHAT, false).check("ok");
        stream(CHAT + "data: [DONE]\n\ndata: [DONE]\n", false).check("ok");
        stream("data: [DONE]\n", false).check(null);
        Events thinking = stream("""
                data: {"choices":[{"delta":{"reasoning_content":"private"}}]}
                data: {"choices":[{"delta":{"content":"<thi"}}]}
                data: {"choices":[{"delta":{"content":"nk>hidden</think>"}}]}
                """, false);
        thinking.check(null);
        assertEquals(1, thinking.thinking);
        assertNull(thinking.last);
        for (String failure : new String[]{"data: {\"error\":{\"message\":\"failed\"}}", "event: error\ndata: failure", "event: error\n",
                "data: {\"choices\":[{\"finish_reason\":\"length\"}]}", "data: {\"choices\":"}) {
            stream(CHAT + failure, false).check(null);
        }
        Events failed = stream(new BufferedReader(new StringReader(CHAT)) {
            @Override public String readLine() throws IOException {
                String line = super.readLine();
                if (line == null) throw new IOException("interrupted");
                return line;
            }
        }, false, new Events());
        failed.check(null);
        assertEquals("ok", failed.last);
        Events cancelled = new Events();
        cancelled.cancelOnChunk = true;
        stream(new BufferedReader(new StringReader(CHAT + CHAT)), false, cancelled);
        assertEquals(1, cancelled.chunks);
        assertEquals(0, cancelled.completions + cancelled.errors);
    }

    @Test
    public void responsesRequireCompletionAndNeverAppendDoneSnapshotsTwice() throws Exception {
        Events events = stream("data: {\"type\":\"response.reasoning_text.delta\",\"delta\":\"private\"}\n" + DELTA
                + "data: {\"type\":\"response.output_text.done\",\"text\":\"ok\"}\n" + COMPLETE + COMPLETE, true);
        events.check("ok");
        assertEquals(1, events.thinking);
        assertEquals(1, events.chunks);
        stream("event: response.output_text.done\ndata: {\"text\":\"answer\"}\n\n" + COMPLETE, true).check("answer");
        stream("event: response.completed\ndata: {\"response\":{\"output_text\":\"answer\"}}\n", true).check("answer");
        stream(DELTA + "data: {\"type\":\"response.completed\",\"response\":{\"output_text\":\"okay\"}}\n", true).check("okay");
        stream(COMPLETE, true).check(null);
        for (String failure : new String[]{"", "data: [DONE]", "data: {\"type\":\"response.failed\"}",
                "event: response.incomplete\ndata: {}", "data: {\"type\":\"response.cancelled\"}",
                "data: {\"type\":\"response.completed\",\"response\":{\"error\":{\"message\":\"bad\"}}}",
                "data: {\"type\":\"response.output_item.done\",\"item\":{\"type\":\"message\",\"status\":\"incomplete\"}}\n" + COMPLETE,
                "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"incomplete\"}}"}) {
            stream(DELTA + failure, true).check(null);
        }
    }
}
