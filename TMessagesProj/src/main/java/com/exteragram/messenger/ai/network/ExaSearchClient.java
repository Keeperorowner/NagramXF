package com.exteragram.messenger.ai.network;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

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
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import okio.BufferedSource;
import tw.nekomimi.nekogram.utils.HttpClient;

public final class ExaSearchClient {
    private static final String ENDPOINT = "https://api.exa.ai/search";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final int MAX_QUERY_CHARS = 300;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final int MAX_RESULTS = 4;
    private static final int MAX_TITLE_CHARS = 160;
    private static final int MAX_SNIPPET_CHARS = 600;
    private static final int MAX_URL_CHARS = 2048;

    private static final Pattern DNS_HOST = Pattern.compile(
            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])");

    private static volatile OkHttpClient client;

    private static OkHttpClient getClient() {
        OkHttpClient c = client;
        if (c == null) {
            synchronized (ExaSearchClient.class) {
                c = client;
                if (c == null) {
                    c = HttpClient.INSTANCE.getLlmStreamInstance().newBuilder()
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .retryOnConnectionFailure(false)
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(20, TimeUnit.SECONDS)
                            .writeTimeout(15, TimeUnit.SECONDS)
                            .callTimeout(25, TimeUnit.SECONDS)
                            .build();
                    client = c;
                }
            }
        }
        return c;
    }

    public record Source(String title, String url) {}

    public record Result(String toolJson, List<Source> sources) {}

    private ExaSearchClient() {}

    public static Result search(String apiKey, String query, Predicate<Call> register) throws Exception {
        if (query == null || query.length() > MAX_QUERY_CHARS || query.trim().isEmpty()) {
            throw new IllegalArgumentException("Invalid Exa search query");
        }
        if (!isValidApiKey(apiKey)) {
            throw new IllegalArgumentException("Invalid Exa API key");
        }

        JsonObject highlights = new JsonObject();
        highlights.addProperty("maxCharacters", MAX_SNIPPET_CHARS);
        JsonObject contents = new JsonObject();
        contents.add("highlights", highlights);
        JsonObject payload = new JsonObject();
        payload.addProperty("query", query.trim());
        // Lite serves highlights from Exa's index without fetching pages at query time.
        payload.addProperty("type", "lite");
        payload.addProperty("numResults", MAX_RESULTS);
        payload.add("contents", contents);

        RequestBody body = RequestBody.create(payload.toString(), JSON);
        Request request = new Request.Builder()
                .url(ENDPOINT)
                .header("x-api-key", apiKey)
                .post(new RequestBody() {
                    @Override
                    public MediaType contentType() {
                        return JSON;
                    }

                    @Override
                    public long contentLength() throws IOException {
                        return body.contentLength();
                    }

                    @Override
                    public void writeTo(BufferedSink sink) throws IOException {
                        body.writeTo(sink);
                    }

                    @Override
                    public boolean isOneShot() {
                        return true;
                    }
                })
                .build();
        Call call = getClient().newCall(request);
        if (!register.test(call)) {
            call.cancel();
            throw new InterruptedIOException("Exa search cancelled");
        }

        try (Response response = execute(call)) {
            if (!response.isSuccessful()) {
                throw new IOException("Exa search failed (HTTP " + response.code() + ")");
            }
            return parseResults(readBody(response.body(), call));
        }
    }

    static boolean isValidApiKey(String key) {
        if (key == null || key.isEmpty() || key.length() > 256) {
            return false;
        }
        // Validate before giving the key to header validators, which may echo invalid values.
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < '!' || c > '~') {
                return false;
            }
        }
        return true;
    }

    private static Response execute(Call call) throws IOException {
        try {
            return call.execute();
        } catch (IOException e) {
            throw networkFailure(call, e);
        }
    }

    private static String readBody(ResponseBody body, Call call) throws IOException {
        if (body == null) {
            throw new IOException("Empty Exa search response");
        }
        if (body.contentLength() > MAX_RESPONSE_BYTES) {
            throw new IOException("Exa search response is too large");
        }
        BufferedSource source = body.source();
        // Bound decompressed bytes, including when the server does not send a content length.
        try {
            if (!source.request(MAX_RESPONSE_BYTES + 1L)) {
                return source.readUtf8();
            }
        } catch (IOException e) {
            throw networkFailure(call, e);
        }
        throw new IOException("Exa search response is too large");
    }

    private static IOException networkFailure(Call call, IOException failure) {
        if (call.isCanceled() || failure instanceof InterruptedIOException) {
            return new InterruptedIOException("Exa search was cancelled or timed out");
        }
        return new IOException("Exa search network request failed");
    }

    private static Result parseResults(String body) throws IOException {
        JsonElement root;
        try (JsonReader reader = new JsonReader(new StringReader(body))) {
            reader.setStrictness(Strictness.STRICT);
            reader.setNestingLimit(32);
            root = JsonParser.parseReader(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("Unexpected data after Exa search response");
            }
        } catch (IOException | JsonParseException e) {
            throw new IOException("Invalid Exa search response");
        }
        JsonElement items = root.isJsonObject() ? root.getAsJsonObject().get("results") : null;
        if (items == null || !items.isJsonArray()) {
            throw new IOException("Invalid Exa search response");
        }

        List<Source> sources = new ArrayList<>(MAX_RESULTS);
        Set<String> seenUrls = new HashSet<>();
        JsonArray results = new JsonArray();
        for (JsonElement item : items.getAsJsonArray()) {
            if (sources.size() == MAX_RESULTS) {
                break;
            }
            if (!item.isJsonObject()) {
                continue;
            }
            JsonObject hit = item.getAsJsonObject();
            HttpUrl parsedUrl = publicHttpsUrl(stringValue(hit.get("url")));
            if (parsedUrl == null || !seenUrls.add(parsedUrl.toString())) {
                continue;
            }
            String title = boundedText(stringValue(hit.get("title")), MAX_TITLE_CHARS);
            if (title.isEmpty()) {
                title = boundedText(parsedUrl.host(), MAX_TITLE_CHARS);
            }
            String url = parsedUrl.toString();
            JsonObject result = new JsonObject();
            result.addProperty("title", title);
            result.addProperty("url", url);
            result.addProperty("snippet", snippet(hit.get("highlights")));
            results.add(result);
            sources.add(new Source(title, url));
        }
        JsonObject toolResult = new JsonObject();
        toolResult.add("results", results);
        return new Result(toolResult.toString(), Collections.unmodifiableList(sources));
    }

    static HttpUrl publicHttpsUrl(String url) {
        if (url.length() > MAX_URL_CHARS || !url.regionMatches(true, 0, "https://", 0, 8)) {
            return null;
        }
        int authorityEnd = url.length();
        for (int i = 8; i < url.length(); i++) {
            char c = url.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c) || c == '\\') {
                return null;
            }
            if (authorityEnd == url.length() && (c == '/' || c == '?' || c == '#')) {
                authorityEnd = i;
            }
        }
        // Reject even empty userinfo and ambiguous forms such as https:///example.com.
        int at = url.indexOf('@', 8);
        if (authorityEnd == 8 || (at >= 0 && at < authorityEnd)) {
            return null;
        }
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null || !parsed.isHttps() || parsed.port() != 443 || parsed.toString().length() > MAX_URL_CHARS) {
            return null;
        }
        String host = parsed.host();
        if (host.length() > 253 || !DNS_HOST.matcher(host).matches()
                || isNonPublicSuffix(host.substring(host.lastIndexOf('.') + 1))) {
            return null;
        }
        return parsed;
    }

    private static boolean isNonPublicSuffix(String suffix) {
        return switch (suffix) {
            case "arpa", "corp", "example", "home", "internal", "intranet", "invalid", "lan", "local",
                    "localdomain", "localhost", "onion", "private", "test" -> true;
            default -> false;
        };
    }

    private static String snippet(JsonElement highlights) {
        if (highlights == null || !highlights.isJsonArray()) {
            return "";
        }
        StringBuilder snippet = new StringBuilder();
        for (JsonElement highlight : highlights.getAsJsonArray()) {
            int remaining = MAX_SNIPPET_CHARS - snippet.length() - (snippet.length() == 0 ? 0 : 1);
            if (remaining <= 0) {
                break;
            }
            String text = boundedText(stringValue(highlight), remaining);
            if (!text.isEmpty()) {
                if (snippet.length() != 0) {
                    snippet.append(' ');
                }
                snippet.append(text);
            }
        }
        return snippet.toString();
    }

    static String stringValue(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                ? element.getAsString() : "";
    }

    static String boundedText(String text, int maxChars) {
        StringBuilder result = new StringBuilder(Math.min(text.length(), maxChars));
        boolean space = false;
        for (int offset = 0; offset < text.length();) {
            int c = text.codePointAt(offset);
            int width = Character.charCount(c);
            offset += width;
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c)) {
                space = result.length() != 0;
                continue;
            }
            if (result.length() + width + (space ? 1 : 0) > maxChars) {
                break;
            }
            if (space) {
                result.append(' ');
                space = false;
            }
            result.appendCodePoint(c);
        }
        return result.toString();
    }
}
