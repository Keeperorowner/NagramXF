package tw.nekomimi.nekogram.llm.net;

import static org.telegram.messenger.LocaleController.getString;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.R;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
import tw.nekomimi.nekogram.llm.utils.LlmModelUtil;
import tw.nekomimi.nekogram.llm.utils.ReasoningContentFilter;
import tw.nekomimi.nekogram.utils.HttpClient;

public final class OpenAICompatClient {

    private static final String CHAT_PATH = "/chat/completions";
    private static final OkHttpClient httpClient = HttpClient.INSTANCE.getLlmInstance();
    private static final OkHttpClient testHttpClient = httpClient.newBuilder()
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build();

    private OpenAICompatClient() {
    }

    public static boolean usesResponsesEndpoint(String baseUrl) {
        HttpUrl url = baseUrl == null ? null : HttpUrl.parse(baseUrl.trim());
        return url != null && isResponsesPath(endpointPath(url));
    }

    private static String endpointPath(HttpUrl url) {
        String path = url.encodedPath();
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') end--;
        return path.substring(0, end);
    }

    private static boolean isResponsesPath(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith("/responses") || lower.endsWith("/agent");
    }

    // Change only the path: a gateway's authority, prefix and query belong to the configured service.
    private static HttpUrl endpointUrl(String baseUrl, boolean models) {
        HttpUrl url = HttpUrl.parse(baseUrl.trim());
        if (url == null) throw new IllegalArgumentException("Invalid base URL");
        String path = endpointPath(url);
        boolean responses = isResponsesPath(path);
        boolean chat = path.toLowerCase(Locale.ROOT).endsWith(CHAT_PATH);
        if (models) {
            if (responses) path = path.substring(0, path.lastIndexOf('/'));
            if (chat) path = path.substring(0, path.length() - CHAT_PATH.length());
            path += "/models";
        } else if (!responses && !chat) {
            path += CHAT_PATH;
        }
        return url.newBuilder().encodedPath(path).build();
    }

    public record LlmResponse<T>(T data, String error, long durationMs, int httpCode) {

        public boolean isSuccess() {
            return error == null;
        }
    }

    public interface StreamCallback {
        void onChunk(String accumulatedContent);

        void onThinking();

        void onComplete(String fullContent);

        void onError(int httpCode, String error);
    }

    private static String validateRequest(String baseUrl, String apiKey) {
        String requestBaseUrl = baseUrl != null ? baseUrl.trim() : "";
        if (requestBaseUrl.isEmpty()) {
            return "Empty base URL";
        }
        String key = apiKey != null ? apiKey.trim() : "";
        if (key.isEmpty()) {
            return getString(R.string.ApiKeyNotSet);
        }
        if (key.indexOf('\r') >= 0 || key.indexOf('\n') >= 0) {
            return "Invalid API key";
        }
        return null;
    }

    public static LlmResponse<List<String>> fetchModels(String baseUrl, String apiKey) {
        String validationError = validateRequest(baseUrl, apiKey);
        if (validationError != null) {
            return new LlmResponse<>(null, validationError, 0, 0);
        }
        String requestBaseUrl = baseUrl.trim();
        String key = apiKey.trim();

        long start = System.currentTimeMillis();

        try (Response response = httpClient.newCall(new Request.Builder()
                .url(endpointUrl(requestBaseUrl, true))
                .header("Authorization", "Bearer " + key)
                .get()
                .build()).execute()) {
            String body = response.body().string();
            long duration = System.currentTimeMillis() - start;
            int code = response.code();
            if (!response.isSuccessful()) {
                return new LlmResponse<>(null, formatHttpError(code, body), duration, code);
            }
            List<String> models;
            try {
                models = parseModelIds(body);
            } catch (Exception e) {
                return new LlmResponse<>(null, "Parse error: " + e + " ; raw=" + truncate(body), duration, code);
            }
            if ("generativelanguage.googleapis.com".equals(response.request().url().host())) {
                models = LlmModelUtil.stripModelsPrefix(models);
            }
            if (models.isEmpty()) {
                return new LlmResponse<>(null, "No models found: " + truncate(body), duration, code);
            }
            return new LlmResponse<>(models, null, duration, code);
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            return new LlmResponse<>(null, e.toString(), duration, 0);
        }
    }

    public static LlmResponse<String> testChatCompletions(String baseUrl, String apiKey, String model) {
        String modelName = model != null ? model.trim() : "";
        if (modelName.isEmpty()) {
            return new LlmResponse<>(null, "Model is empty", 0, 0);
        }

        JSONObject requestJson;
        try {
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject()
                    .put("role", "user")
                    .put("content", "This is a test. Reply with a single word: OK"));
            requestJson = new JSONObject()
                    .put("model", modelName)
                    .put("messages", messages);
            LlmModelUtil.applyReasoningParameters(requestJson, baseUrl, modelName);
        } catch (Exception e) {
            return new LlmResponse<>(null, e.toString(), 0, 0);
        }

        LlmResponse<String> response = chatCompletions(baseUrl, apiKey, requestJson.toString(), testHttpClient);
        if (!response.isSuccess()) {
            return response;
        }
        return new LlmResponse<>(
                LlmModelUtil.sanitizeResponse(modelName, response.data()),
                null,
                response.durationMs(),
                response.httpCode()
        );
    }

    public static LlmResponse<String> chatCompletions(String baseUrl, String apiKey, String requestJson) {
        return chatCompletions(baseUrl, apiKey, requestJson, httpClient);
    }

    private static LlmResponse<String> chatCompletions(String baseUrl, String apiKey, String requestJson, OkHttpClient client) {
        String validationError = validateRequest(baseUrl, apiKey);
        if (validationError != null) {
            return new LlmResponse<>(null, validationError, 0, 0);
        }
        Call call = newChatCompletionsCall(client, baseUrl, apiKey, requestJson);
        return call == null ? new LlmResponse<>(null, "Invalid request", 0, 0) : executeChatCompletions(call);
    }

    public static Call newChatCompletionsCall(OkHttpClient client, String baseUrl, String apiKey, String requestJson) {
        if (validateRequest(baseUrl, apiKey) != null) {
            return null;
        }
        try {
            HttpUrl url = endpointUrl(baseUrl, false);
            RequestBody requestBody = RequestBody.create(requestPayload(url, requestJson), HttpClient.MEDIA_TYPE_JSON);
            Request request = new Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer " + apiKey.trim())
                    .post(requestBody)
                    .build();
            return client.newCall(request);
        } catch (IllegalArgumentException | JSONException e) {
            return null;
        }
    }

    private static String requestPayload(HttpUrl url, String requestJson) throws JSONException {
        String path = endpointPath(url);
        if (!isResponsesPath(path)) return requestJson;
        return ResponsesApi.request(requestJson, path.toLowerCase(Locale.ROOT).endsWith("/agent"));
    }

    public static LlmResponse<String> executeChatCompletions(Call call) {
        long start = System.currentTimeMillis();
        try (Response response = call.execute()) {
            ResponseBody responseBody = response.body();
            String body = responseBody != null ? responseBody.string() : "";
            long duration = System.currentTimeMillis() - start;
            int code = response.code();
            if (!response.isSuccessful()) {
                return new LlmResponse<>(null, formatHttpError(code, body), duration, code);
            }
            try {
                String content = parseResponse(body, isResponsesPath(endpointPath(call.request().url())));
                return new LlmResponse<>(content, null, duration, code);
            } catch (JSONException | IOException e) {
                return new LlmResponse<>(null, responseError(e), duration, code);
            }
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            return new LlmResponse<>(null, e.toString(), duration, 0);
        }
    }

    public static void streamChatCompletions(Call call, int minChunkSize, StreamCallback callback) {
        int chunkLimit = Math.max(1, minChunkSize);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (!call.isCanceled()) {
                    callback.onError(0, e.toString());
                }
            }

            @Override
            public void onResponse(Call call, Response response) {
                try (response) {
                    if (call.isCanceled()) return;
                    ResponseBody body = response.body();
                    if (body != null && response.isSuccessful()) {
                        readStream(new BufferedReader(body.charStream()), isResponsesPath(endpointPath(call.request().url())),
                                call::isCanceled, chunkLimit, callback);
                        return;
                    }
                    String error;
                    try {
                        error = body == null ? "Empty response body" : formatHttpError(response.code(), body.string());
                    } catch (IOException e) {
                        error = responseError(e);
                    }
                    if (!call.isCanceled()) callback.onError(response.code(), error);
                }
            }
        });
    }

    private static void readStream(BufferedReader reader, boolean responses, BooleanSupplier canceled,
                                   int chunkLimit, StreamCallback callback) {
        ResponsesApi events = responses ? new ResponsesApi() : null;
        StringBuilder fullResponse = new StringBuilder();
        ReasoningContentFilter reasoningFilter = new ReasoningContentFilter();
        boolean reasoningNotified = false;
        String finalResponse;
        try (reader) {
            int chunkSize = 0;
            String event = "";
            String line;
            while (!canceled.getAsBoolean() && (line = reader.readLine()) != null) {
                if (canceled.getAsBoolean()) return;
                if (line.isEmpty() || line.startsWith("event:")) {
                    if (isFailure(event)) throw new IOException(event);
                    event = line.isEmpty() ? "" : line.substring(6).trim();
                    continue;
                }
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.isEmpty()) continue;
                if (data.equals("[DONE]")) break;

                JSONObject json = new JSONObject(data);
                JSONObject snapshot = json.optJSONObject("response");
                if (snapshot != null) checkError(snapshot);
                checkError(json);
                if (isFailure(event)) throw new IOException(event);
                StreamResponsePart part = events == null ? parseStreamResponsePart(json) : events.accept(json, event);
                event = "";
                if (events != null && events.completed) break;
                String filtered = reasoningFilter.filter(part.content);
                if (!reasoningNotified && (part.hasReasoning || reasoningFilter.consumeReasoningSignal())) {
                    reasoningNotified = true;
                    callback.onThinking();
                    if (canceled.getAsBoolean()) return;
                }
                if (!TextUtils.isEmpty(filtered)) {
                    fullResponse.append(filtered);
                    chunkSize += filtered.length();
                    if (chunkSize >= chunkLimit) {
                        callback.onChunk(fullResponse.toString());
                        chunkSize = 0;
                    }
                }
            }
            if (canceled.getAsBoolean()) return;
            if (isFailure(event)) throw new IOException(event);
            // A plain chat stream may end at EOF; Responses has an explicit request-level terminal event.
            if (events != null && !events.completed) throw new IOException("Incomplete response stream");
            String remaining = reasoningFilter.flush();
            fullResponse.append(remaining);
            String text = events != null && events.finalText != null
                    ? ReasoningContentFilter.stripReasoningMarkup(events.finalText) : fullResponse.toString();
            finalResponse = text.trim();
            if (finalResponse.isEmpty()) throw new IOException("Empty content");
            if (chunkSize > 0 || !remaining.isEmpty() || !text.contentEquals(fullResponse)) {
                callback.onChunk(text);
            }
        } catch (Exception e) {
            if (!canceled.getAsBoolean()) callback.onError(0, responseError(e));
            return;
        }
        if (!canceled.getAsBoolean()) callback.onComplete(finalResponse);
    }

    private static String responseError(Exception e) {
        return e instanceof JSONException ? "Invalid response JSON" : truncate(e.toString());
    }

    private static boolean isFailure(String type) {
        return switch (type) {
            case "error", "failed", "incomplete", "cancelled", "canceled", "response.error", "response.failed",
                    "response.incomplete", "response.cancelled", "response.canceled" -> true;
            default -> false;
        };
    }

    static void checkError(JSONObject json) throws IOException {
        if (!json.isNull("error") || !json.isNull("incomplete_details")
                || isFailure(json.optString("type")) || isFailure(json.optString("status"))) {
            JSONObject error = json.optJSONObject("error");
            String message = error == null ? json.optString("message", "") : error.optString("message", "");
            if (json.opt("error") instanceof String detail) message = detail;
            JSONObject incomplete = json.optJSONObject("incomplete_details");
            if (incomplete != null) message = incomplete.optString("reason", message);
            throw new IOException(message.isEmpty() ? "Failed or incomplete response" : truncate(message));
        }
    }

    private static JSONObject firstChoice(JSONObject json) throws IOException, JSONException {
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return null;
        JSONObject choice = choices.getJSONObject(0);
        checkError(choice);
        String finish = choice.optString("finish_reason");
        if (isFailure(finish) || "length".equals(finish) || "content_filter".equals(finish) || "max_tokens".equals(finish)) {
            throw new IOException("Incomplete response: " + finish);
        }
        return choice;
    }

    private static StreamResponsePart parseStreamResponsePart(JSONObject json) throws JSONException, IOException {
        JSONObject first = firstChoice(json);
        JSONObject delta = first == null ? null : first.optJSONObject("delta");
        return delta == null ? new StreamResponsePart(null, false)
                : new StreamResponsePart(extractContentText(delta.opt("content")), hasReasoning(delta));
    }

    private static boolean hasReasoning(JSONObject delta) {
        return hasValue(delta, "reasoning") || hasValue(delta, "reasoning_content") || hasValue(delta, "reasoning_details");
    }

    private static boolean hasValue(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return false;
        Object val = obj.opt(key);
        if (val instanceof String) return !TextUtils.isEmpty((String) val);
        if (val instanceof JSONArray) return ((JSONArray) val).length() > 0;
        return val != null && val != JSONObject.NULL;
    }

    record StreamResponsePart(String content, boolean hasReasoning) {
    }

    private static String formatHttpError(int code, String body) {
        return String.format(Locale.ROOT, "HTTP %d : %s", code, truncate(body));
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        final int limit = 4096;
        if (s.length() <= limit) {
            return s;
        }
        return s.substring(0, limit) + "\n…(truncated)";
    }

    private static String parseResponse(String body, boolean responses) throws IOException, JSONException {
        JSONObject json = new JSONObject(body);
        checkError(json);
        String content;
        if (responses) {
            content = ResponsesApi.responseText(json);
        } else {
            JSONObject first = firstChoice(json);
            JSONObject message = first == null ? null : first.optJSONObject("message");
            content = message == null ? null : extractContentText(message.opt("content"));
        }
        String visible = ReasoningContentFilter.stripReasoningMarkup(content);
        if (visible == null || visible.trim().isEmpty()) throw new IOException("Empty content");
        return visible.trim();
    }

    static String extractContentText(Object content) {
        if (content == null || content == JSONObject.NULL) {
            return null;
        }
        if (content instanceof String) {
            return (String) content;
        }
        if (content instanceof JSONArray array) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < array.length(); i++) {
                Object part = array.opt(i);
                if (part instanceof JSONObject obj) {
                    String type = obj.optString("type", "");
                    if ((type.isEmpty() || type.equals("text") || type.equals("output_text"))
                            && obj.opt("text") instanceof String text) {
                        sb.append(text);
                    }
                } else if (part instanceof String s) {
                    sb.append(s);
                }
            }
            return sb.toString();
        }
        return null;
    }

    private static List<String> parseModelIds(String body) throws Exception {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String trimmed = body != null ? body.trim() : "";
        if (trimmed.isEmpty()) {
            return new ArrayList<>();
        }

        if (trimmed.startsWith("[")) {
            JSONArray array = new JSONArray(trimmed);
            extractModelIdsFromArray(array, out);
        } else {
            JSONObject json = new JSONObject(trimmed);
            if (json.has("data") && json.get("data") instanceof JSONArray) {
                extractModelIdsFromArray(json.getJSONArray("data"), out);
            } else if (json.has("models") && json.get("models") instanceof JSONArray) {
                extractModelIdsFromArray(json.getJSONArray("models"), out);
            } else if (json.has("data") && json.get("data") instanceof JSONObject) {
                JSONObject data = json.getJSONObject("data");
                if (data.has("id")) {
                    String id = data.optString("id", "").trim();
                    if (!id.isEmpty()) out.add(id);
                }
            }
        }

        return new ArrayList<>(out);
    }

    private static void extractModelIdsFromArray(JSONArray array, LinkedHashSet<String> out) {
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (item instanceof JSONObject obj) {
                String id = obj.optString("id", "").trim();
                if (!id.isEmpty()) {
                    out.add(id);
                }
            } else if (item instanceof String s) {
                String id = s.trim();
                if (!id.isEmpty()) {
                    out.add(id);
                }
            }
        }
    }
}
