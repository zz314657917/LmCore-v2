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
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class DefaultAiService implements AiService {
    private static final String DEFAULT_USER_AGENT = "okhttp/4.12.0";
    private static final String WIRE_API_CHAT_COMPLETIONS = "chat_completions";
    private static final String WIRE_API_RESPONSES = "responses";
    private static final int MAX_ERROR_BODY_LENGTH = 500;
    private static final int DEFAULT_MAX_RESPONSE_BYTES = 1048576;
    private static final int MAX_RESPONSE_BYTES_LIMIT = 4194304;
    private static final int MAX_MESSAGE_COUNT = 32;
    private static final int MAX_SINGLE_MESSAGE_CHARS = 4096;
    private static final int MAX_TOTAL_MESSAGE_CHARS = 16384;
    private static final int MAX_REQUEST_TOKENS = 8192;
    private static final int AI_WORKER_THREADS = 2;
    private static final int AI_QUEUE_CAPACITY = 32;
    private static final double DEFAULT_TEMPERATURE = 0.2D;

    private final JavaPlugin plugin;
    private final JsonService json;
    private final BooleanSupplier primaryThreadChecker;
    private final AtomicInteger workerCounter = new AtomicInteger();
    private final ThreadPoolExecutor executor;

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
    private volatile int maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;

    public DefaultAiService(JavaPlugin plugin, JsonService json, SchedulerService scheduler) {
        this(plugin, json, scheduler, new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return isPrimaryThreadSafe();
            }
        });
    }

    DefaultAiService(JavaPlugin plugin, JsonService json, SchedulerService scheduler, BooleanSupplier primaryThreadChecker) {
        this.plugin = plugin;
        this.json = json;
        this.primaryThreadChecker = primaryThreadChecker == null ? new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return false;
            }
        } : primaryThreadChecker;
        this.executor = new ThreadPoolExecutor(
                AI_WORKER_THREADS,
                AI_WORKER_THREADS,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<Runnable>(AI_QUEUE_CAPACITY),
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable, "LmCore-Ai-" + workerCounter.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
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
        temperature = safeTemperature(config.getDouble("ai.temperature", DEFAULT_TEMPERATURE));
        maxTokens = bounded(config.getInt("ai.max-tokens", 800), 1, MAX_REQUEST_TOKENS, 800);
        maxResponseBytes = bounded(
                config.getInt("ai.max-response-bytes", DEFAULT_MAX_RESPONSE_BYTES),
                1024,
                MAX_RESPONSE_BYTES_LIMIT,
                DEFAULT_MAX_RESPONSE_BYTES
        );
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
        if (primaryThreadChecker.getAsBoolean()) {
            throw new IOException("AI sync chat must not run on Bukkit primary thread.");
        }
        validateRequest(request);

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
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        future.complete(chat(request));
                    } catch (Throwable t) {
                        future.completeExceptionally(t);
                    }
                }
            });
        } catch (RejectedExecutionException exception) {
            future.completeExceptionally(new IOException("AI request queue is full.", exception));
        }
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
        message += ", max-response-bytes=" + maxResponseBytes;
        return message;
    }

    public void shutdown() {
        executor.shutdownNow();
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
        body.addProperty("temperature", effectiveTemperature(request));
        body.addProperty("max_tokens", effectiveMaxTokens(request));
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
        body.addProperty("temperature", effectiveTemperature(request));
        body.addProperty("max_output_tokens", effectiveMaxTokens(request));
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
            String response = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream(), maxResponseBytes);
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

    private String read(InputStream input, int maxBytes) throws IOException {
        if (input == null) {
            return "";
        }
        byte[] buffer = new byte[4096];
        int total = 0;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            int length;
            while ((length = input.read(buffer)) != -1) {
                total += length;
                if (total > maxBytes) {
                    throw new IOException("AI response body is too large.");
                }
                output.write(buffer, 0, length);
            }
        } finally {
            input.close();
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private void validateRequest(AiRequest request) throws IOException {
        if (request == null || request.getMessages().isEmpty()) {
            throw new IOException("AI request requires at least one message.");
        }
        if (request.getMessages().size() > MAX_MESSAGE_COUNT) {
            throw new IOException("AI request has too many messages.");
        }
        int totalChars = 0;
        for (AiMessage message : request.getMessages()) {
            if (message == null) {
                throw new IOException("AI request contains null message.");
            }
            String content = trimToEmpty(message.getContent());
            if (content.length() > MAX_SINGLE_MESSAGE_CHARS) {
                throw new IOException("AI message is too long.");
            }
            totalChars += content.length();
            if (totalChars > MAX_TOTAL_MESSAGE_CHARS) {
                throw new IOException("AI request content is too long.");
            }
        }
        Integer requestedTokens = request.getMaxTokens();
        if (requestedTokens != null && requestedTokens.intValue() <= 0) {
            throw new IOException("AI maxTokens must be positive.");
        }
        Double requestedTemperature = request.getTemperature();
        if (requestedTemperature != null
                && (!Double.isFinite(requestedTemperature.doubleValue())
                || requestedTemperature.doubleValue() < 0.0D
                || requestedTemperature.doubleValue() > 2.0D)) {
            throw new IOException("AI temperature must be finite and between 0 and 2.");
        }
    }

    private int effectiveMaxTokens(AiRequest request) {
        Integer requestedTokens = request.getMaxTokens();
        if (requestedTokens == null) {
            return maxTokens;
        }
        return Math.max(1, Math.min(Math.min(requestedTokens.intValue(), maxTokens), MAX_REQUEST_TOKENS));
    }

    private double effectiveTemperature(AiRequest request) {
        Double requestedTemperature = request.getTemperature();
        return requestedTemperature == null ? temperature : requestedTemperature.doubleValue();
    }

    private int bounded(int value, int min, int max, int fallback) {
        if (value < min) {
            return fallback;
        }
        return Math.min(value, max);
    }

    private double safeTemperature(double value) {
        if (!Double.isFinite(value) || value < 0.0D || value > 2.0D) {
            return DEFAULT_TEMPERATURE;
        }
        return value;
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

    private static boolean isPrimaryThreadSafe() {
        try {
            return Bukkit.isPrimaryThread();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private CompletableFuture<AiResponse> failedFuture(Throwable throwable) {
        CompletableFuture<AiResponse> future = new CompletableFuture<AiResponse>();
        future.completeExceptionally(throwable);
        return future;
    }
}
