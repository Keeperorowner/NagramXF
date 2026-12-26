package tw.nekomimi.nekogram.llm.net;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

import tw.nekomimi.nekogram.llm.net.OpenAICompatClient.StreamResponsePart;

/** Text and image messages on explicitly configured Responses-compatible endpoints. */
final class ResponsesApi {
    static String request(String chatJson, boolean agent) throws JSONException {
        JSONObject chat = new JSONObject(chatJson);
        JSONArray messages = chat.getJSONArray("messages");
        JSONArray input = new JSONArray();
        StringBuilder instructions = new StringBuilder();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.getJSONObject(i);
            String role = message.getString("role");
            Object content = message.get("content");
            if (role.equals("system") || role.equals("developer")) {
                String text = OpenAICompatClient.extractContentText(content);
                if (text != null && !text.isEmpty()) {
                    if (instructions.length() > 0) instructions.append("\n\n");
                    instructions.append(text);
                }
                continue;
            }
            if (!role.equals("user") && !role.equals("assistant")) throw new JSONException("Unsupported role");
            if (content instanceof JSONArray parts) {
                content = inputParts(parts);
            } else if (!(content instanceof String)) {
                throw new JSONException("Invalid message content");
            }
            input.put(new JSONObject().put("role", role).put("content", content));
        }
        if (input.length() == 0) throw new JSONException("Empty input");

        JSONObject request = new JSONObject()
                .put("model", chat.getString("model"))
                .put("input", input)
                .put("stream", chat.optBoolean("stream"));
        if (instructions.length() > 0) request.put("instructions", instructions.toString());
        Object limit = chat.opt("max_completion_tokens");
        if (limit == null) limit = chat.opt("max_tokens");
        if (limit instanceof Number) request.put("max_output_tokens", limit);
        if (!agent) {
            request.put("store", false);
            if (chat.opt("temperature") instanceof Number value) request.put("temperature", value);
            if (chat.opt("reasoning_effort") instanceof String effort) {
                request.put("reasoning", new JSONObject().put("effort", effort));
            }
        }
        return request.toString();
    }

    private static JSONArray inputParts(JSONArray parts) throws JSONException {
        JSONArray converted = new JSONArray();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            switch (part.getString("type")) {
                case "text" -> converted.put(new JSONObject().put("type", "input_text").put("text", part.getString("text")));
                case "image_url" -> {
                    JSONObject image = part.getJSONObject("image_url");
                    JSONObject value = new JSONObject().put("type", "input_image").put("image_url", image.getString("url"));
                    if (image.opt("detail") instanceof String detail) value.put("detail", detail);
                    converted.put(value);
                }
                default -> throw new JSONException("Unsupported message part");
            }
        }
        return converted;
    }

    /** A completion may omit its snapshot; only in that case use the streamed text. */
    static String responseText(JSONObject event) throws IOException {
        JSONObject response = event.optJSONObject("response");
        if (response == null) response = event;
        checkCompleted(response);
        String snapshot = response.opt("output_text") instanceof String text ? text : null;
        JSONArray output = response.optJSONArray("output");
        if (output == null) return snapshot;
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < output.length(); i++) {
            String text = itemText(output.optJSONObject(i));
            if (text != null) result.append(text);
        }
        return snapshot != null && !snapshot.isEmpty() ? snapshot : result.toString();
    }

    private static void checkCompleted(JSONObject object) throws IOException {
        OpenAICompatClient.checkError(object);
        if (!object.isNull("status") && !"completed".equals(object.optString("status"))) {
            throw new IOException("Incomplete response");
        }
    }

    private static String itemText(JSONObject item) throws IOException {
        if (item == null || !"assistant".equals(item.optString("role", "assistant"))) return null;
        String type = item.optString("type", "message");
        if (type.equals("output_text")) return item.opt("text") instanceof String text ? text : null;
        if (!type.equals("message")) return null;
        checkCompleted(item);
        return OpenAICompatClient.extractContentText(item.opt("content"));
    }

    boolean completed;
    String finalText;
    private boolean partHasText;
    private boolean itemHasText;

    StreamResponsePart accept(JSONObject json, String event) throws IOException {
        String type = json.optString("type", event);
        JSONObject item = json.optJSONObject("item");
        boolean thinking = type.startsWith("response.reasoning") || item != null && "reasoning".equals(item.optString("type"));
        String delta = null;
        switch (type) {
            case "response.output_item.added" -> itemHasText = partHasText = false;
            case "response.content_part.added" -> partHasText = false;
            case "response.output_text.delta" -> {
                if (json.opt("delta") instanceof String text) delta = text;
            }
            case "response.output_text.done" -> {
                if (!partHasText && json.opt("text") instanceof String text) delta = text;
            }
            case "response.content_part.done" -> {
                if (!partHasText) delta = itemText(json.optJSONObject("part"));
            }
            case "response.output_item.done" -> {
                String text = itemText(item);
                if (!itemHasText) delta = text;
            }
            case "response.completed" -> {
                finalText = responseText(json);
                completed = true;
            }
        }
        if (delta != null && !delta.isEmpty()) partHasText = itemHasText = true;
        return new StreamResponsePart(delta, thinking);
    }
}
