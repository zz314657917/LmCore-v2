package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class AiRequest {
    private final List<AiMessage> messages;
    private final String model;
    private final Double temperature;
    private final Integer maxTokens;
    private final Integer timeoutMs;

    private AiRequest(Builder builder) {
        this.messages = Collections.unmodifiableList(new ArrayList<AiMessage>(builder.messages));
        this.model = builder.model;
        this.temperature = builder.temperature;
        this.maxTokens = builder.maxTokens;
        this.timeoutMs = builder.timeoutMs;
    }

    public static Builder builder() {
        return new Builder();
    }

    public List<AiMessage> getMessages() {
        return messages;
    }

    public String getModel() {
        return model;
    }

    public Double getTemperature() {
        return temperature;
    }

    public Integer getMaxTokens() {
        return maxTokens;
    }

    public Integer getTimeoutMs() {
        return timeoutMs;
    }

    public static final class Builder {
        private final List<AiMessage> messages = new ArrayList<AiMessage>();
        private String model;
        private Double temperature;
        private Integer maxTokens;
        private Integer timeoutMs;

        private Builder() {
        }

        public Builder message(AiMessage message) {
            if (message != null) {
                messages.add(message);
            }
            return this;
        }

        public Builder system(String content) {
            return message(AiMessage.system(content));
        }

        public Builder user(String content) {
            return message(AiMessage.user(content));
        }

        public Builder assistant(String content) {
            return message(AiMessage.assistant(content));
        }

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder temperature(Double temperature) {
            this.temperature = temperature;
            return this;
        }

        public Builder maxTokens(Integer maxTokens) {
            this.maxTokens = maxTokens;
            return this;
        }

        public Builder timeoutMs(Integer timeoutMs) {
            this.timeoutMs = timeoutMs;
            return this;
        }

        public AiRequest build() {
            if (messages.isEmpty()) {
                throw new IllegalArgumentException("AiRequest requires at least one message.");
            }
            return new AiRequest(this);
        }
    }
}
