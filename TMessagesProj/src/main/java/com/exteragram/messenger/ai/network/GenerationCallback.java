package com.exteragram.messenger.ai.network;

import java.util.List;

public interface GenerationCallback {
    void onResponse(String response);
    void onChunk(String chunk);
    void onError(int code, String message);
    default void onThinking() {}
    default void onSearching() {}
    default void onSearchSources(List<ExaSearchClient.Source> sources) {}
}
