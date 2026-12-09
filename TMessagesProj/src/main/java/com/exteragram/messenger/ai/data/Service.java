package com.exteragram.messenger.ai.data;

import android.text.TextUtils;

import com.exteragram.messenger.ai.AiConfig;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

public class Service implements Serializable {

    public static final int PROTOCOL_OPENAI = 0;
    public static final int PROTOCOL_CLAUDE = 1;
    public static final int PROTOCOL_GEMINI = 2;

    private String id;
    private String url;
    private String model;
    private String key;
    private int protocol;
    private boolean reasoningEnabled;

    public Service(String url, String model, String key) {
        this(UUID.randomUUID().toString(), url, model, key, PROTOCOL_OPENAI, false);
    }

    public Service(String url, String model, String key, int protocol) {
        this(UUID.randomUUID().toString(), url, model, key, protocol, false);
    }

    public Service(String url, String model, String key, int protocol, boolean reasoningEnabled) {
        this(UUID.randomUUID().toString(), url, model, key, protocol, reasoningEnabled);
    }

    public Service(String id, String url, String model, String key, int protocol, boolean reasoningEnabled) {
        this.id = id;
        this.url = url;
        this.model = model;
        this.key = key;
        this.protocol = protocol;
        this.reasoningEnabled = reasoningEnabled;
    }

    public String getId() {
        ensureId();
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public boolean ensureId() {
        if (!TextUtils.isEmpty(id)) {
            return false;
        }
        id = UUID.randomUUID().toString();
        return true;
    }

    public String getUrl() {
        return url;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getShortModel() {
        if (model == null) {
            return "";
        }
        String[] parts = model.split("/");
        String last = parts[parts.length - 1];
        int colonIdx = last.indexOf(':');
        return colonIdx != -1 ? last.substring(0, colonIdx) : last;
    }

    public String getKey() {
        return key;
    }

    public int getProtocol() {
        return protocol;
    }

    public void setProtocol(int protocol) {
        this.protocol = protocol;
    }

    public boolean isReasoningEnabled() {
        return reasoningEnabled;
    }

    public void setReasoningEnabled(boolean reasoningEnabled) {
        this.reasoningEnabled = reasoningEnabled;
    }

    public int getLegacyHash() {
        return (url + model + key).hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        Service other = (Service) obj;
        return protocol == other.protocol
                && Objects.equals(url, other.url)
                && Objects.equals(model, other.model)
                && Objects.equals(key, other.key);
    }

    @Override
    public int hashCode() {
        return Objects.hash(url, model, key, protocol);
    }

    public boolean isSelected() {
        String selectedId = AiConfig.getSelectedServiceId();
        if (!TextUtils.isEmpty(selectedId)) {
            return Objects.equals(selectedId, getId());
        }
        return AiConfig.getSelectedService() == getLegacyHash();
    }
}
