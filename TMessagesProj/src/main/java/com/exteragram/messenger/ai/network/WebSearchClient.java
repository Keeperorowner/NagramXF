package com.exteragram.messenger.ai.network;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import org.telegram.messenger.FileLog;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;
import tw.nekomimi.nekogram.utils.HttpClient;

/**
 * Runs a web search against the provider selected by the user and normalizes the
 * response into a bounded list of public HTTPS results.
 */
public final class WebSearchClient {

    public static final int PROVIDER_EXA = 0;
    public static final int PROVIDER_TAVILY = 1;
    public static final int PROVIDER_FIRECRAWL = 2;
    public static final int PROVIDER_KEENABLE = 3;
    public static final int PROVIDER_PARALLEL = 4;
    public static final int PROVIDER_COUNT = 5;

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final int MAX_QUERY_CHARS = 300;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final int MAX_RESULTS = 4;
    private static final int MAX_TITLE_CHARS = 160;
    private static final int MAX_SNIPPET_CHARS = 600;
    private static final int MAX_WALK_DEPTH = 8;
    private static final int MAX_WALK_NODES = 4000;
    private static final int MAX_TEXT_BLOCKS = 8;

    private static volatile OkHttpClient client;

    private static OkHttpClient getClient() {
        OkHttpClient c = client;
        if (c == null) {
            synchronized (WebSearchClient.class) {
                c = client;
                if (c == null) {
                    c = HttpClient.INSTANCE.getLlmStreamInstance().newBuilder()
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .retryOnConnectionFailure(false)
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(25, TimeUnit.SECONDS)
                            .writeTimeout(15, TimeUnit.SECONDS)
                            .callTimeout(30, TimeUnit.SECONDS)
                            .build();
                    client = c;
                }
            }
        }
        return c;
    }

    private WebSearchClient() {}

    public static boolean isKnownProvider(int provider) {
        return provider >= 0 && provider < PROVIDER_COUNT;
    }

    /** Search with the given provider; an empty key uses the provider's keyless endpoint. */
    public static ExaSearchClient.Result search(int provider, String apiKey, String query,
                                                Predicate<Call> register) throws Exception {
        if (query == null || query.length() > MAX_QUERY_CHARS || query.trim().isEmpty()) {
            throw new IllegalArgumentException("Invalid search query");
        }
        String key = apiKey == null ? "" : apiKey;
        if (!key.isEmpty() && !ExaSearchClient.isValidApiKey(key)) {
            throw new IllegalArgumentException("Invalid search API key");        }
        if (!isKnownProvider(provider)) {
            throw new IllegalArgumentException("Unknown search provider");
        }
        if (provider == PROVIDER_EXA && !key.isEmpty()) {
            return ExaSearchClient.search(key, query, register);
        }

        String trimmed = query.trim();
        Request request;
        if (provider == PROVIDER_TAVILY) {
            JsonObject payload = new JsonObject();
            payload.addProperty("query", trimmed);
            payload.addProperty("max_results", MAX_RESULTS);
            payload.addProperty("search_depth", "basic");
            Request.Builder builder = new Request.Builder()
                    .url("https://api.tavily.com/search")
                    .header("Accept", "application/json")
                    .post(jsonBody(payload));
            if (key.isEmpty()) {
                builder.header("x-tavily-access-mode", "keyless");
            } else {
                builder.header("Authorization", "Bearer " + key);
            }
            request = builder.build();
        } else if (provider == PROVIDER_FIRECRAWL) {
            JsonObject payload = new JsonObject();
            payload.addProperty("query", trimmed);
            payload.addProperty("limit", MAX_RESULTS);
            Request.Builder builder = new Request.Builder()
                    .url("https://api.firecrawl.dev/v2/search")
                    .header("Accept", "application/json")
                    .post(jsonBody(payload));
            if (!key.isEmpty()) {
                builder.header("Authorization", "Bearer " + key);
            }
            request = builder.build();
        } else if (provider == PROVIDER_KEENABLE && !key.isEmpty()) {
            JsonObject payload = new JsonObject();
            payload.addProperty("query", trimmed);
            payload.addProperty("mode", "realtime");
            request = new Request.Builder()
                    .url("https://api.keenable.ai/v1/search")
                    .header("Accept", "application/json")
                    .header("x-api-key", key)
                    .post(jsonBody(payload))
                    .build();
        } else if (provider == PROVIDER_PARALLEL && !key.isEmpty()) {
            JsonArray queries = new JsonArray();
            queries.add(trimmed);
            JsonObject advanced = new JsonObject();
            advanced.addProperty("max_results", MAX_RESULTS);
            JsonObject payload = new JsonObject();
            payload.addProperty("objective", trimmed);
            payload.add("search_queries", queries);
            payload.addProperty("mode", "fast");
            payload.add("advanced_settings", advanced);
            request = new Request.Builder()
                    .url("https://api.parallel.ai/v1/search")
                    .header("Accept", "application/json")
                    .header("x-api-key", key)
                    .post(jsonBody(payload))
                    .build();
        } else {
            String endpoint;
            String tool;
            JsonObject arguments = new JsonObject();
            if (provider == PROVIDER_EXA) {
                endpoint = "https://mcp.exa.ai/mcp";
                tool = "web_search_exa";
                arguments.addProperty("query", trimmed);
                arguments.addProperty("numResults", MAX_RESULTS);
            } else if (provider == PROVIDER_KEENABLE) {
                endpoint = "https://api.keenable.ai/mcp";
                tool = "search_web_pages";
                arguments.addProperty("query", trimmed);
            } else {
                endpoint = "https://search.parallel.ai/mcp";
                tool = "web_search";
                JsonArray queries = new JsonArray();
                queries.add(trimmed);
                arguments.addProperty("objective", trimmed);
                arguments.add("search_queries", queries);
            }
            JsonObject params = new JsonObject();
            params.addProperty("name", tool);
            params.add("arguments", arguments);
            JsonObject payload = new JsonObject();
            payload.addProperty("jsonrpc", "2.0");
            payload.addProperty("id", 1);
            payload.addProperty("method", "tools/call");
            payload.add("params", params);
            request = new Request.Builder()
                    .url(endpoint)
                    .header("Accept", "application/json, text/event-stream")
                    .post(jsonBody(payload))
                    .build();
        }

        Call call = getClient().newCall(request);
        if (!register.test(call)) {
            call.cancel();
            throw new InterruptedIOException("Search cancelled");
        }
        try (Response response = execute(call)) {
            if (!response.isSuccessful()) {
                FileLog.e("WebSearchClient provider=" + provider + " HTTP " + response.code());
                throw new IOException("Search failed (HTTP " + response.code() + ")");
            }
            return parseResults(readBody(response.body(), call));
        }
    }

    private static RequestBody jsonBody(JsonObject payload) {
        return RequestBody.create(payload.toString(), JSON);
    }

    private static Response execute(Call call) throws IOException {
        try {
            return call.execute();
        } catch (IOException e) {
            throw networkFailure(call, e);
        }
    }

    private static IOException networkFailure(Call call, IOException failure) {
        if (call.isCanceled() || failure instanceof InterruptedIOException) {
            return new InterruptedIOException("Search was cancelled or timed out");
        }
        return new IOException("Search network request failed");
    }

    private static String readBody(ResponseBody body, Call call) throws IOException {
        if (body == null) {
            throw new IOException("Empty search response");
        }
        if (body.contentLength() > MAX_RESPONSE_BYTES) {
            throw new IOException("Search response is too large");
        }
        BufferedSource source = body.source();
        try {
            if (!source.request(MAX_RESPONSE_BYTES + 1L)) {
                return source.readUtf8();
            }
        } catch (IOException e) {
            throw networkFailure(call, e);
        }
        throw new IOException("Search response is too large");
    }

    private static ExaSearchClient.Result parseResults(String body) throws IOException {
        List<JsonElement> documents = new ArrayList<>();
        for (String frame : splitFrames(body)) {
            JsonElement parsed = parseJson(frame);
            if (parsed != null) {
                documents.add(parsed);
            }
        }
        if (documents.isEmpty()) {
            throw new IOException("Invalid search response");
        }

        List<JsonElement> roots = new ArrayList<>();
        List<String> textBlocks = new ArrayList<>();
        for (JsonElement document : documents) {
            collectTextRoots(document, roots, textBlocks);
        }

        List<JsonObject> hits = new ArrayList<>();
        int[] budget = new int[] {MAX_WALK_NODES};
        for (JsonElement root : roots) {
            walk(root, 0, budget, hits);
        }
        for (String text : textBlocks) {
            collectTextHits(text, hits);
        }

        List<ExaSearchClient.Source> sources = new ArrayList<>(MAX_RESULTS);
        Set<String> seenUrls = new HashSet<>();
        JsonArray results = new JsonArray();
        for (JsonObject hit : hits) {
            if (sources.size() == MAX_RESULTS) {
                break;
            }
            HttpUrl parsedUrl = ExaSearchClient.publicHttpsUrl(firstString(hit, "url", "link"));
            if (parsedUrl == null || !seenUrls.add(parsedUrl.toString())) {
                continue;
            }
            String title = ExaSearchClient.boundedText(firstString(hit, "title", "name"), MAX_TITLE_CHARS);
            if (title.isEmpty()) {
                title = ExaSearchClient.boundedText(parsedUrl.host(), MAX_TITLE_CHARS);
            }
            String url = parsedUrl.toString();
            JsonObject result = new JsonObject();
            result.addProperty("title", title);
            result.addProperty("url", url);
            result.addProperty("snippet", snippet(hit));
            results.add(result);
            sources.add(new ExaSearchClient.Source(title, url));
        }
        JsonObject toolResult = new JsonObject();
        toolResult.add("results", results);
        if (sources.isEmpty()) {
            toolResult.addProperty("note", "No web results found for this query.");
        }
        return new ExaSearchClient.Result(toolResult.toString(), Collections.unmodifiableList(sources));
    }

    /** Splits an SSE body into its data frames; a plain JSON body is returned as one frame. */
    private static List<String> splitFrames(String body) {
        List<String> frames = new ArrayList<>();
        if (!body.contains("data:")) {
            frames.add(body);
            return frames;
        }
        StringBuilder current = new StringBuilder();
        for (String line : body.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                if (current.length() != 0) {
                    frames.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            if (trimmed.startsWith("data:")) {
                if (current.length() != 0) {
                    frames.add(current.toString());
                    current.setLength(0);
                }
                current.append(trimmed.substring(5).trim());
            }
        }
        if (current.length() != 0) {
            frames.add(current.toString());
        }
        return frames;
    }

    private static JsonElement parseJson(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            reader.setNestingLimit(64);
            JsonElement element = JsonParser.parseReader(reader);
            return reader.peek() == JsonToken.END_DOCUMENT ? element : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Collects the JSON payloads carried by a JSON-RPC reply, including embedded text blocks. */
    private static void collectTextRoots(JsonElement document, List<JsonElement> roots, List<String> textBlocks) throws IOException {
        if (document == null || !document.isJsonObject()) {
            return;
        }
        JsonObject object = document.getAsJsonObject();
        JsonElement error = object.get("error");
        if (error != null && !error.isJsonNull()) {
            throw new IOException("Search provider returned an error");
        }
        JsonElement result = object.get("result");
        JsonElement target = result != null && result.isJsonObject() ? result : object;
        if (target.isJsonObject()) {
            JsonElement isError = target.getAsJsonObject().get("isError");
            if (isError != null && isError.isJsonPrimitive() && isError.getAsJsonPrimitive().isBoolean()
                    && isError.getAsBoolean()) {
                throw new IOException("Search tool returned an error");
            }
        }
        roots.add(target);
        JsonElement content = target.isJsonObject() ? target.getAsJsonObject().get("content") : null;
        if (content == null || !content.isJsonArray()) {
            return;
        }
        int blocks = 0;
        for (JsonElement block : content.getAsJsonArray()) {
            if (blocks == MAX_TEXT_BLOCKS) {
                break;
            }
            if (!block.isJsonObject()) {
                continue;
            }
            String text = ExaSearchClient.stringValue(block.getAsJsonObject().get("text"));
            if (text.isEmpty()) {
                continue;
            }
            blocks++;
            JsonElement parsed = parseJson(text);
            if (parsed != null) {
                roots.add(parsed);
            } else {
                textBlocks.add(text);
            }
        }
    }

    /**
     * Parses the "Title: / URL: / body" sections that keyless MCP search tools return as plain
     * text; the last section without its own URL line is treated as trailing prose and ignored.
     */
    private static void collectTextHits(String text, List<JsonObject> hits) {
        JsonObject current = null;
        String pendingTitle = "";
        StringBuilder body = new StringBuilder();
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("URL:")) {
                if (current != null) {
                    current.addProperty("snippet", body.toString());
                    hits.add(current);
                }
                current = new JsonObject();
                current.addProperty("url", trimmed.substring(4).trim());
                if (!pendingTitle.isEmpty()) {
                    current.addProperty("title", pendingTitle);
                }
                pendingTitle = "";
                body.setLength(0);
            } else if (trimmed.startsWith("Title:")) {
                pendingTitle = trimmed.substring(6).trim();
            } else if (current != null && !trimmed.isEmpty() && !trimmed.equals("---")
                    && !trimmed.startsWith("Published:") && !trimmed.startsWith("Author:")
                    && !trimmed.startsWith("Acquired:") && !trimmed.equals("Highlights:")
                    && !trimmed.equals("Snippets:")) {
                if (body.length() < MAX_SNIPPET_CHARS * 2) {
                    if (body.length() != 0) {
                        body.append(' ');
                    }
                    body.append(trimmed);
                }
            }
        }
        if (current != null) {
            current.addProperty("snippet", body.toString());
            hits.add(current);
        }
    }

    private static void walk(JsonElement element, int depth, int[] budget, List<JsonObject> hits) {
        if (element == null || depth > MAX_WALK_DEPTH || budget[0] <= 0 || hits.size() >= MAX_RESULTS * 8) {
            return;
        }
        budget[0]--;
        if (element.isJsonArray()) {
            for (JsonElement item : element.getAsJsonArray()) {
                walk(item, depth + 1, budget, hits);
            }
            return;
        }
        if (!element.isJsonObject()) {
            return;
        }
        JsonObject object = element.getAsJsonObject();
        if (firstString(object, "url", "link").length() != 0) {
            hits.add(object);
        }
        for (String key : object.keySet()) {
            walk(object.get(key), depth + 1, budget, hits);
        }
    }

    private static String firstString(JsonObject object, String... keys) {
        for (String key : keys) {
            String value = ExaSearchClient.stringValue(object.get(key));
            if (!value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    private static String snippet(JsonObject hit) {
        StringBuilder snippet = new StringBuilder();
        for (String key : new String[] {"snippet", "description", "content", "text", "excerpt"}) {
            if (snippet.length() >= MAX_SNIPPET_CHARS) {
                break;
            }
            String value = ExaSearchClient.stringValue(hit.get(key));
            if (value.isEmpty()) {
                continue;
            }
            int remaining = MAX_SNIPPET_CHARS - snippet.length() - (snippet.length() == 0 ? 0 : 1);
            if (remaining <= 0) {
                break;
            }
            String bounded = ExaSearchClient.boundedText(value, remaining);
            if (bounded.isEmpty()) {
                continue;
            }
            if (snippet.length() != 0) {
                snippet.append(' ');
            }
            snippet.append(bounded);
        }
        for (String arrayKey : new String[] {"highlights", "excerpts"}) {
            if (snippet.length() >= MAX_SNIPPET_CHARS) {
                break;
            }
            JsonElement array = hit.get(arrayKey);
            if (array != null && array.isJsonArray()) {
                for (JsonElement entry : array.getAsJsonArray()) {
                    int remaining = MAX_SNIPPET_CHARS - snippet.length() - (snippet.length() == 0 ? 0 : 1);
                    if (remaining <= 0) {
                        break;
                    }
                    String bounded = ExaSearchClient.boundedText(ExaSearchClient.stringValue(entry), remaining);
                    if (bounded.isEmpty()) {
                        continue;
                    }
                    if (snippet.length() != 0) {
                        snippet.append(' ');
                    }
                    snippet.append(bounded);
                }
            }
        }
        return snippet.toString();
    }
}
