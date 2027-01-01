package com.exteragram.messenger.ai.network;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import com.exteragram.messenger.ai.data.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import tw.nekomimi.nekogram.llm.net.OpenAICompatClient;
import tw.nekomimi.nekogram.llm.utils.ReasoningContentFilter;
import tw.nekomimi.nekogram.utils.HttpClient;

/**
 * Speaks the native Anthropic and Google protocols, which do not share the OpenAI chat
 * completions shape: different endpoints, different auth headers and different JSON bodies.
 */
public final class NativeChatClient {

    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private NativeChatClient() {
    }

    /** A null model selects the model list for either protocol. */
    private static HttpUrl endpointUrl(String baseUrl, int protocol, String model, boolean stream) {
        HttpUrl base = HttpUrl.parse(baseUrl);
        if (base == null) throw new IllegalArgumentException("Invalid base URL");
        HttpUrl.Builder url = base.newBuilder();
        if (model == null) return url.addPathSegment("models").build();
        if (protocol == Service.PROTOCOL_CLAUDE) return url.addPathSegment("messages").build();

        String action = stream ? ":streamGenerateContent" : ":generateContent";
        url.addPathSegment("models").addPathSegment(model + action);
        if (stream) url.setQueryParameter("alt", "sse");
        return url.build();
    }

    /** Native messages endpoint for Anthropic; generateContent endpoint for Google. */
    public static Call newCall(OkHttpClient client, int protocol, String baseUrl, String apiKey,
                               String model, String requestJson, boolean stream) {
        if (TextUtils.isEmpty(baseUrl) || TextUtils.isEmpty(apiKey) || TextUtils.isEmpty(model)) {
            return null;
        }
        Request.Builder builder = new Request.Builder();
        if (protocol == Service.PROTOCOL_CLAUDE) {
            builder.header("x-api-key", apiKey).header("anthropic-version", ANTHROPIC_VERSION);
        } else if (protocol == Service.PROTOCOL_GEMINI) {
            builder.header("x-goog-api-key", apiKey);
        } else {
            return null;
        }
        builder.url(endpointUrl(baseUrl, protocol, model, stream));
        RequestBody body = RequestBody.create(requestJson, HttpClient.MEDIA_TYPE_JSON);
        return client.newCall(builder.post(body).build());
    }

    /** Blocking request; returns the concatenated text of the first candidate. */
    public static OpenAICompatClient.LlmResponse<String> execute(Call call, int protocol) {
        long start = System.currentTimeMillis();
        try (Response response = call.execute()) {
            ResponseBody responseBody = response.body();
            String body = responseBody != null ? responseBody.string() : "";
            long duration = System.currentTimeMillis() - start;
            int code = response.code();
            if (!response.isSuccessful()) {
                return new OpenAICompatClient.LlmResponse<>(null, formatError(code, body), duration, code);
            }
            String content = parseContent(body, protocol);
            if (TextUtils.isEmpty(content)) {
                return new OpenAICompatClient.LlmResponse<>(null, "Empty content: " + truncate(body), duration, code);
            }
            return new OpenAICompatClient.LlmResponse<>(
                    ReasoningContentFilter.stripReasoningMarkup(content), null, duration, code);
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            return new OpenAICompatClient.LlmResponse<>(null, e.toString(), duration, 0);
        }
    }

    /**
     * Streams both protocols through their server-sent events. Anthropic emits typed events with
     * incremental text deltas; Google emits one full candidate per event.
     */
    public static void stream(Call call, int protocol, int minChunkSize, OpenAICompatClient.StreamCallback callback) {
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (!call.isCanceled()) {
                    callback.onError(0, e.toString());
                }
            }

            @Override
            public void onResponse(Call call, Response response) {
                String answer;
                try (ResponseBody body = response.body()) {
                    if (call.isCanceled()) return;
                    if (!response.isSuccessful()) {
                        throw new IOException(formatError(response.code(), body != null ? body.string() : ""));
                    }
                    if (body == null) throw new IOException("Empty response body");
                    BufferedReader reader = new BufferedReader(new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8));
                    answer = readStream(reader, protocol, minChunkSize, call::isCanceled, callback);
                } catch (Exception e) {
                    if (!call.isCanceled()) callback.onError(response.isSuccessful() ? 0 : response.code(), e.toString());
                    return;
                }
                if (answer != null && !call.isCanceled()) callback.onComplete(answer);
            }
        });
    }

    /** Return only a complete, non-empty answer. A cancelled call has no terminal callback. */
    private static String readStream(BufferedReader reader, int protocol, int minChunkSize,
                                     BooleanSupplier cancelled, OpenAICompatClient.StreamCallback callback) throws IOException {
        StringBuilder result = new StringBuilder();
        ReasoningContentFilter filter = new ReasoningContentFilter();
        boolean sawThinking = false;
        int reported = 0;
        String line;
        while (!cancelled.getAsBoolean() && (line = reader.readLine()) != null) {
            if (cancelled.getAsBoolean()) return null;
            if (line.startsWith("event:") && "error".equals(line.substring(6).trim())) {
                throw new IOException("Generation failed during streaming");
            }
            if (!line.startsWith("data:")) continue;
            String payload = line.substring(5).trim();
            if (payload.isEmpty()) continue;
            if ("[DONE]".equals(payload)) break;
            JSONObject event;
            try {
                event = new JSONObject(payload);
            } catch (org.json.JSONException e) {
                throw new IOException("Invalid stream event");
            }
            if (isIncomplete(event, protocol)) {
                throw new IOException("Generation failed during streaming");
            }
            String filtered = filter.filter(parseStreamDelta(event, protocol));
            if (!sawThinking && (isThinkingEvent(event, protocol) || filter.consumeReasoningSignal())) {
                sawThinking = true;
                callback.onThinking();
                if (cancelled.getAsBoolean()) return null;
            }
            if (TextUtils.isEmpty(filtered)) continue;
            result.append(filtered);
            if (result.length() - reported >= minChunkSize) {
                callback.onChunk(result.toString());
                reported = result.length();
            }
        }
        if (cancelled.getAsBoolean()) return null;
        result.append(filter.flush());
        String answer = result.toString().trim();
        if (answer.isEmpty()) throw new IOException("Empty response body");
        if (result.length() > reported) callback.onChunk(result.toString());
        return answer;
    }

    /**
     * Lists the models each native protocol exposes: Anthropic returns data[].id, Google returns
     * models[].name with a "models/" prefix that the request path adds itself.
     */
    public static OpenAICompatClient.LlmResponse<List<String>> fetchModels(int protocol, String baseUrl, String apiKey) {
        if (TextUtils.isEmpty(baseUrl) || TextUtils.isEmpty(apiKey)) {
            return new OpenAICompatClient.LlmResponse<>(null, "Empty base URL or API key", 0, 0);
        }
        long start = System.currentTimeMillis();
        Request.Builder builder = new Request.Builder().url(endpointUrl(baseUrl, protocol, null, false)).get();
        if (protocol == Service.PROTOCOL_CLAUDE) {
            builder.header("x-api-key", apiKey).header("anthropic-version", ANTHROPIC_VERSION);
        } else if (protocol == Service.PROTOCOL_GEMINI) {
            builder.header("x-goog-api-key", apiKey);
        } else {
            return new OpenAICompatClient.LlmResponse<>(null, "Not a native protocol", 0, 0);
        }
        try (Response response = plainClient().newCall(builder.build()).execute()) {
            ResponseBody responseBody = response.body();
            String body = responseBody != null ? responseBody.string() : "";
            long duration = System.currentTimeMillis() - start;
            int code = response.code();
            if (!response.isSuccessful()) {
                return new OpenAICompatClient.LlmResponse<>(null, formatError(code, body), duration, code);
            }
            List<String> models = parseModelIds(body, protocol);
            if (models.isEmpty()) {
                return new OpenAICompatClient.LlmResponse<>(null, "No models found: " + truncate(body), duration, code);
            }
            return new OpenAICompatClient.LlmResponse<>(models, null, duration, code);
        } catch (Exception e) {
            return new OpenAICompatClient.LlmResponse<>(null, e.toString(), System.currentTimeMillis() - start, 0);
        }
    }

    private static List<String> parseModelIds(String body, int protocol) {
        List<String> models = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(body);
            JSONArray array = protocol == Service.PROTOCOL_CLAUDE
                    ? root.optJSONArray("data") : root.optJSONArray("models");
            if (array == null) return models;
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String id = protocol == Service.PROTOCOL_CLAUDE
                        ? item.optString("id") : item.optString("name");
                if (id.startsWith("models/")) {
                    id = id.substring("models/".length());
                }
                if (!TextUtils.isEmpty(id)) {
                    models.add(id);
                }
            }
        } catch (Exception ignored) {
        }
        return models;
    }

    /** Text of the first message for Anthropic, first candidate for Google. */
    public static String parseContent(String body, int protocol) {
        try {
            JSONObject response = new JSONObject(body);
            if (isIncomplete(response, protocol)) return null;
            if (protocol == Service.PROTOCOL_CLAUDE) {
                JSONArray blocks = response.optJSONArray("content");
                if (blocks == null) return null;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < blocks.length(); i++) {
                    JSONObject block = blocks.optJSONObject(i);
                    if (block == null || !"text".equals(block.optString("type")) || block.isNull("text")) continue;
                    String text = block.optString("text", "");
                    if (!text.isEmpty()) sb.append(text);
                }
                return sb.length() > 0 ? sb.toString() : null;
            }
            return parseGeminiCandidate(response);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isIncomplete(JSONObject event, int protocol) {
        if (!event.isNull("error") || "error".equals(event.optString("type"))) return true;
        if (protocol == Service.PROTOCOL_CLAUDE) {
            JSONObject delta = event.optJSONObject("delta");
            return "max_tokens".equals(event.optString("stop_reason"))
                    || delta != null && "max_tokens".equals(delta.optString("stop_reason"));
        }
        JSONObject candidate = firstCandidate(event);
        return candidate != null && !candidate.isNull("finishReason")
                && !"STOP".equals(candidate.optString("finishReason"))
                && !"FINISH_REASON_UNSPECIFIED".equals(candidate.optString("finishReason"));
    }

    private static JSONObject firstCandidate(JSONObject root) {
        JSONArray candidates = root.optJSONArray("candidates");
        return candidates == null ? null : candidates.optJSONObject(0);
    }

    private static JSONArray geminiParts(JSONObject root) {
        JSONObject candidate = firstCandidate(root);
        JSONObject content = candidate == null ? null : candidate.optJSONObject("content");
        return content == null ? null : content.optJSONArray("parts");
    }

    private static String parseGeminiCandidate(JSONObject root) {
        JSONArray parts = geminiParts(root);
        if (parts == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null || part.optBoolean("thought") || part.isNull("text")) continue;
            String text = part.optString("text", "");
            if (!text.isEmpty()) sb.append(text);
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private static String parseStreamDelta(JSONObject event, int protocol) {
        if (protocol == Service.PROTOCOL_CLAUDE) {
            String type = event.optString("type");
            if ("content_block_delta".equals(type)) {
                JSONObject delta = event.optJSONObject("delta");
                if (delta == null || delta.isNull("text")) return null;
                String text = delta.optString("text", "");
                return text.isEmpty() ? null : text;
            }
            if ("content_block_start".equals(type)) {
                JSONObject block = event.optJSONObject("content_block");
                if (block == null || block.isNull("text")) return null;
                String text = block.optString("text", "");
                return text.isEmpty() ? null : text;
            }
            return null;
        }
        return parseGeminiCandidate(event);
    }

    /** Reasoning blocks should indicate activity without becoming part of the reply. */
    private static boolean isThinkingEvent(JSONObject event, int protocol) {
        if (protocol == Service.PROTOCOL_GEMINI) {
            JSONArray parts = geminiParts(event);
            for (int i = 0; parts != null && i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part != null && part.optBoolean("thought")) return true;
            }
            return false;
        }
        if (!"content_block_start".equals(event.optString("type"))) {
            return false;
        }
        JSONObject block = event.optJSONObject("content_block");
        return block != null && "thinking".equals(block.optString("type"));
    }

    private static String formatError(int code, String body) {
        String detail = body;
        try {
            JSONObject json = new JSONObject(body);
            JSONObject error = json.optJSONObject("error");
            if (error != null) {
                String message = error.optString("message");
                if (!message.isEmpty()) detail = message;
            }
        } catch (Exception ignored) {
        }
        return "HTTP " + code + " : " + truncate(detail);
    }

    private static String truncate(String value) {
        if (value == null) return "";
        return value.length() > 4096 ? value.substring(0, 4096) : value;
    }

    static OkHttpClient streamClient() {
        return HttpClient.INSTANCE.getLlmStreamInstance();
    }

    static OkHttpClient plainClient() {
        return HttpClient.INSTANCE.getLlmInstance();
    }

    static OkHttpClient testClient() {
        return plainClient().newBuilder()
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build();
    }
}
