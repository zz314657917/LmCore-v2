package cc.mcstory.lmcore.api;

public final class AiResponse {
    private final String content;
    private final String model;
    private final String rawJson;
    private final int promptTokens;
    private final int completionTokens;
    private final int totalTokens;

    public AiResponse(String content, String model, String rawJson, int promptTokens, int completionTokens, int totalTokens) {
        this.content = content;
        this.model = model;
        this.rawJson = rawJson;
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.totalTokens = totalTokens;
    }

    public String getContent() {
        return content;
    }

    public String getModel() {
        return model;
    }

    public String getRawJson() {
        return rawJson;
    }

    public int getPromptTokens() {
        return promptTokens;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    public int getTotalTokens() {
        return totalTokens;
    }
}
