package cc.mcstory.lmcore.internal.ai;

import cc.mcstory.lmcore.api.AiMessage;
import cc.mcstory.lmcore.api.AiRequest;
import cc.mcstory.lmcore.api.AiResponse;
import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.JsonService;
import cc.mcstory.lmcore.api.SchedulerService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

public final class DefaultAiService implements AiService {
    private static final String DEFAULT_USER_AGENT = "okhttp/4.12.0";
    private static final String WIRE_API_CHAT_COMPLETIONS = "chat_completions";
    private static final String WIRE_API_RESPONSES = "responses";
    private static final int MAX_ERROR_BODY_LENGTH = 500;

    private final JavaPlugin plugin;
    private final JsonService json;
    private final SchedulerService scheduler;

    private volatile boolean enabled;
    private volatile String baseUrl = "https://api.openai.com/v1";
    private volatile String apiKey = "";
    private volatile String model = "gpt-4o-mini";
    private volatile String wireApi = WIRE_API_CHAT_COMPLETIONS;
    private volatile String reasoningEffort = "";
    private volatile String userAgent = DEFAULT_USER_AGENT;
    private volatile int timeoutMs = 30000;
    private volatile double temperature = 0.2D;
    private volatile int maxTokens = 800;

    public DefaultAiService(JavaPlugin plugin, JsonService json, SchedulerService scheduler) {
        this.plugin = plugin;
        this.json = json;
        this.scheduler = scheduler;
    }

    public void reload(FileConfiguration config) {
        enabled = config.getBoolean("ai.enabled", false);
        baseUrl = config.getString("ai.base-url", "https://api.openai.com/v1");
        apiKey = config.getString("ai.api-key", "");
        model = config.getString("ai.model", "gpt-4o-mini");
        wireApi = normalizeWireApi(config.getString("ai.wire-api", WIRE_API_CHAT_COMPLETIONS));
        reasoningEffort = trimToEmpty(config.getString("ai.reasoning-effort"));
        userAgent = choose(config.getString("ai.user-agent"), DEFAULT_USER_AGENT);
        timeoutMs = Math.max(1000, config.getInt("ai.timeout-ms", 30000));
        temperature = config.getDouble("ai.temperature", 0.2D);
        maxTokens = Math.max(1, config.getInt("ai.max-tokens", 800));
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public AiResponse chat(String prompt) throws IOException {
        return chat(AiRequest.builder().user(prompt).build());
    }

    @Override
    public AiResponse chat(AiRequest request) throws IOException {
        if (!enabled) {
            throw new IOException("AI service is disabled.");
        }
        if (apiKey == null || apiKey.trim().length() == 0) {
            throw new IOException("AI api-key is empty.");
        }
        if (request == null || request.getMessages().isEmpty()) {
            throw new IOException("AI request requires at least one message.");
        }

        JsonObject body = buildRequestBody(request);

        int timeout = request.getTimeoutMs() == null ? timeoutMs : Math.max(1000, request.getTimeoutMs());
        String raw = postJson(endpoint(), json.toJson(body), timeout);
        return parseResponse(raw);
    }

    @Override
    public CompletableFuture<AiResponse> chatAsync(String prompt) {
        try {
            return chatAsync(AiRequest.builder().user(prompt).build());
        } catch (RuntimeException e) {
            return failedFuture(e);
        }
    }

    @Override
    public CompletableFuture<AiResponse> chatAsync(final AiRequest request) {
        final CompletableFuture<AiResponse> future = new CompletableFuture<AiResponse>();
        scheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                try {
                    future.complete(chat(request));
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            }
        });
        return future;
    }

    @Override
    public String statusMessage() {
        if (!enabled) {
            return "disabled";
        }
        if (apiKey == null || apiKey.trim().length() == 0) {
            return "enabled, api-key empty";
        }
        String message = "enabled, model=" + model + ", base-url=" + baseUrl
                + ", wire-api=" + wireApi + ", user-agent=" + userAgent;
        if (!reasoningEffort.isEmpty()) {
            message += ", reasoning-effort=" + reasoningEffort;
        }
        return message;
    }

    private String endpoint() {
        String value = baseUrl == null ? "" : baseUrl.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (WIRE_API_RESPONSES.equals(wireApi)) {
            if (value.endsWith("/responses")) {
                return value;
            }
            return value + "/responses";
        }
        if (value.endsWith("/chat/completions")) {
            return value;
        }
        return value + "/chat/completions";
    }

    private JsonObject buildRequestBody(AiRequest request) {
        if (WIRE_API_RESPONSES.equals(wireApi)) {
            return buildResponsesRequestBody(request);
        }
        return buildChatCompletionsRequestBody(request);
    }

    private JsonObject buildChatCompletionsRequestBody(AiRequest request) {
        JsonObject body = new JsonObject();
        body.addProperty("model", choose(request.getModel(), model));
        body.addProperty("temperature", request.getTemperature() == null ? temperature : request.getTemperature());
        body.addProperty("max_tokens", request.getMaxTokens() == null ? maxTokens : request.getMaxTokens());
        JsonArray messages = new JsonArray();
        for (AiMessage message : request.getMessages()) {
            JsonObject item = new JsonObject();
            item.addProperty("role", message.getRole());
            item.addProperty("content", message.getContent());
            messages.add(item);
        }
        body.add("messages", messages);
        return body;
    }

    private JsonObject buildResponsesRequestBody(AiRequest request) {
        JsonObject body = new JsonObject();
        body.addProperty("model", choose(request.getModel(), model));
        body.addProperty("temperature", request.getTemperature() == null ? temperature : request.getTemperature());
        body.addProperty("max_output_tokens", request.getMaxTokens() == null ? maxTokens : request.getMaxTokens());
        if (request.getMessages().size() == 1) {
            AiMessage first = request.getMessages().get(0);
            if ("user".equalsIgnoreCase(trimToEmpty(first.getRole()))) {
                body.addProperty("input", trimToEmpty(first.getContent()));
            } else {
                body.add("input", responsesInputMessages(request));
            }
        } else {
            body.add("input", responsesInputMessages(request));
        }
        if (!reasoningEffort.isEmpty()) {
            JsonObject reasoning = new JsonObject();
            reasoning.addProperty("effort", reasoningEffort);
            body.add("reasoning", reasoning);
        }
        return body;
    }

    private JsonArray responsesInputMessages(AiRequest request) {
        JsonArray input = new JsonArray();
        for (AiMessage message : request.getMessages()) {
            JsonObject item = new JsonObject();
            item.addProperty("role", normalizeInputRole(message.getRole()));
            item.addProperty("content", trimToEmpty(message.getContent()));
            input.add(item);
        }
        return input;
    }

    private String normalizeInputRole(String role) {
        String normalized = trimToEmpty(role).toLowerCase();
        if ("system".equals(normalized) || "developer".equals(normalized) || "assistant".equals(normalized)) {
            return normalized;
        }
        return "user";
    }

    private String postJson(String endpoint, String payload, int timeout) throws IOException {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(endpoint);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setRequestProperty("User-Agent", userAgent);

            OutputStream output = connection.getOutputStream();
            try {
                output.write(payload.getBytes(StandardCharsets.UTF_8));
            } finally {
                output.close();
            }

            int status = connection.getResponseCode();
            String response = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (status >= 400) {
                throw new IOException("AI request failed, http=" + status + ", body=" + summarizeErrorBody(response));
            }
            return response;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private String summarizeErrorBody(String response) {
        if (response == null || response.trim().isEmpty()) {
            return "";
        }
        String normalized = response.replace('\r', ' ').replace('\n', ' ').trim();
        if (normalized.length() <= MAX_ERROR_BODY_LENGTH) {
            return normalized;
        }
        return normalized.substring(0, MAX_ERROR_BODY_LENGTH) + "...(truncated " + (normalized.length() - MAX_ERROR_BODY_LENGTH) + " chars)";
    }

    private AiResponse parseResponse(String raw) throws IOException {
        JsonObject root = json.parseObject(raw);
        if (root.has("error") && !root.get("error").isJsonNull()) {
            throw new IOException("AI response error: " + root.get("error").toString());
        }
        if (root.has("choices") && root.get("choices").isJsonArray()) {
            return parseChatCompletionsResponse(root, raw);
        }
        return parseResponsesApiResponse(root, raw);
    }

    private AiResponse parseChatCompletionsResponse(JsonObject root, String raw) throws IOException {
        JsonArray choices = root.has("choices") && root.get("choices").isJsonArray()
                ? root.getAsJsonArray("choices")
                : new JsonArray();
        if (choices.size() == 0) {
            throw new IOException("AI response has no choices.");
        }
        JsonObject first = choices.get(0).getAsJsonObject();
        JsonObject message = first.has("message") && first.get("message").isJsonObject()
                ? first.getAsJsonObject("message")
                : null;
        String content = "";
        if (message != null && message.has("content") && !message.get("content").isJsonNull()) {
            content = message.get("content").getAsString();
        }
        String responseModel = root.has("model") && !root.get("model").isJsonNull()
                ? root.get("model").getAsString()
                : "";
        JsonObject usage = root.has("usage") && root.get("usage").isJsonObject()
                ? root.getAsJsonObject("usage")
                : new JsonObject();
        return new AiResponse(content, responseModel, raw,
                intValue(usage.get("prompt_tokens")),
                intValue(usage.get("completion_tokens")),
                intValue(usage.get("total_tokens")));
    }

    private AiResponse parseResponsesApiResponse(JsonObject root, String raw) {
        String content = extractResponsesText(root);
        String responseModel = root.has("model") && !root.get("model").isJsonNull()
                ? root.get("model").getAsString()
                : "";
        JsonObject usage = root.has("usage") && root.get("usage").isJsonObject()
                ? root.getAsJsonObject("usage")
                : new JsonObject();
        return new AiResponse(content, responseModel, raw,
                intValue(usage.get("input_tokens"), usage.get("prompt_tokens")),
                intValue(usage.get("output_tokens"), usage.get("completion_tokens")),
                intValue(usage.get("total_tokens")));
    }

    private String extractResponsesText(JsonObject root) {
        if (root.has("output_text") && !root.get("output_text").isJsonNull()) {
            return root.get("output_text").getAsString();
        }
        JsonArray output = root.has("output") && root.get("output").isJsonArray()
                ? root.getAsJsonArray("output")
                : new JsonArray();
        StringBuilder builder = new StringBuilder();
        for (JsonElement outputItem : output) {
            if (outputItem == null || !outputItem.isJsonObject()) {
                continue;
            }
            JsonObject message = outputItem.getAsJsonObject();
            JsonArray content = message.has("content") && message.get("content").isJsonArray()
                    ? message.getAsJsonArray("content")
                    : new JsonArray();
            for (JsonElement contentItem : content) {
                if (contentItem == null || !contentItem.isJsonObject()) {
                    continue;
                }
                JsonObject part = contentItem.getAsJsonObject();
                String type = part.has("type") && !part.get("type").isJsonNull()
                        ? part.get("type").getAsString()
                        : "";
                if ("output_text".equals(type) && part.has("text") && !part.get("text").isJsonNull()) {
                    if (builder.length() > 0) {
                        builder.append('\n');
                    }
                    builder.append(part.get("text").getAsString());
                }
            }
        }
        return builder.toString();
    }

    private int intValue(JsonElement element) {
        return element == null || element.isJsonNull() ? 0 : element.getAsInt();
    }

    private int intValue(JsonElement preferred, JsonElement fallback) {
        int value = intValue(preferred);
        return value != 0 ? value : intValue(fallback);
    }

    private String read(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line);
            }
        } finally {
            reader.close();
        }
        return builder.toString();
    }

    private String choose(String override, String fallback) {
        return override == null || override.trim().length() == 0 ? fallback : override;
    }

    private String normalizeWireApi(String value) {
        String normalized = trimToEmpty(value).toLowerCase().replace('-', '_');
        return WIRE_API_RESPONSES.equals(normalized) ? WIRE_API_RESPONSES : WIRE_API_CHAT_COMPLETIONS;
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private CompletableFuture<AiResponse> failedFuture(Throwable throwable) {
        CompletableFuture<AiResponse> future = new CompletableFuture<AiResponse>();
        future.completeExceptionally(throwable);
        return future;
    }
}
