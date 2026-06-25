package cc.mcstory.lmcore.internal.ai;

import cc.mcstory.lmcore.api.AiRequest;
import cc.mcstory.lmcore.api.AiResponse;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.internal.json.DefaultJsonService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class DefaultAiServiceTest {
    private HttpServer server;
    private volatile String requestPath;
    private volatile String userAgent;
    private volatile String authorization;
    private volatile String accept;
    private volatile String contentType;
    private volatile String requestBody;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                requestPath = exchange.getRequestURI().getPath();
                userAgent = exchange.getRequestHeaders().getFirst("User-Agent");
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                accept = exchange.getRequestHeaders().getFirst("Accept");
                contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                requestBody = read(exchange.getRequestBody());
                byte[] body = ("{\"id\":\"chatcmpl-test\",\"object\":\"chat.completion\",\"model\":\"gpt-5.4\","
                        + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"pong\"}}],"
                        + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            }
        });
        server.createContext("/v1/responses", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                requestPath = exchange.getRequestURI().getPath();
                userAgent = exchange.getRequestHeaders().getFirst("User-Agent");
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                accept = exchange.getRequestHeaders().getFirst("Accept");
                contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                requestBody = read(exchange.getRequestBody());
                byte[] body = ("{\"id\":\"resp-test\",\"object\":\"response\",\"model\":\"gpt-5.4\","
                        + "\"error\":null,"
                        + "\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"pong responses\"}]}],"
                        + "\"usage\":{\"input_tokens\":4,\"output_tokens\":2,\"total_tokens\":6}}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            }
        });
        server.createContext("/v1/fail/chat/completions", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                StringBuilder builder = new StringBuilder();
                builder.append("{\"error\":{\"message\":\"upstream rejected request\",");
                builder.append("\"request\":\"");
                for (int index = 0; index < 900; index++) {
                    builder.append('x');
                }
                builder.append("SECRET_CONTEXT_SHOULD_NOT_LEAK\"}}");
                byte[] body = builder.toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(500, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            }
        });
        server.createContext("/v1/large/chat/completions", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                requestPath = exchange.getRequestURI().getPath();
                requestBody = read(exchange.getRequestBody());
                StringBuilder builder = new StringBuilder();
                builder.append("{\"id\":\"chatcmpl-large\",\"object\":\"chat.completion\",\"model\":\"gpt-5.4\",");
                builder.append("\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"");
                for (int index = 0; index < 4096; index++) {
                    builder.append('x');
                }
                builder.append("\"}}]}");
                byte[] body = builder.toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            }
        });
        server.start();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    public void chatShouldUseExplicitNonJavaUserAgent() throws IOException {
        DefaultAiService service = service("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

        AiResponse response = service.chat("你好");

        assertEquals("pong", response.getContent());
        assertEquals("Bearer fac-test-key", authorization);
        assertEquals("application/json", accept);
        assertTrue(contentType.startsWith("application/json"));
        assertTrue(requestBody.contains("\"model\":\"gpt-5.4\""));
        assertEquals("okhttp/4.12.0", userAgent);
    }

    @Test
    public void responsesModeShouldCallResponsesEndpointAndParseOutputText() throws IOException {
        DefaultAiService service = new DefaultAiService(null, new DefaultJsonService(), noOpScheduler(), falsePrimaryThread());
        YamlConfiguration config = new YamlConfiguration();
        config.set("ai.enabled", true);
        config.set("ai.base-url", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        config.set("ai.api-key", "fac-test-key");
        config.set("ai.model", "gpt-5.4");
        config.set("ai.wire-api", "responses");
        config.set("ai.reasoning-effort", "xhigh");
        service.reload(config);

        AiResponse response = service.chat("你好");

        assertEquals("/v1/responses", requestPath);
        assertTrue(requestBody.contains("\"model\":\"gpt-5.4\""));
        assertTrue(requestBody.contains("\"input\":\"你好\""));
        assertTrue(requestBody.contains("\"effort\":\"xhigh\""));
        assertEquals("pong responses", response.getContent());
        assertEquals("gpt-5.4", response.getModel());
        assertEquals(4, response.getPromptTokens());
        assertEquals(2, response.getCompletionTokens());
        assertEquals(6, response.getTotalTokens());
    }

    @Test
    public void httpErrorShouldNotExposeFullResponseBody() {
        DefaultAiService service = service("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/fail");

        try {
            service.chat("hello");
        } catch (IOException exception) {
            String message = exception.getMessage();
            assertTrue(message.contains("AI request failed, http=500"));
            assertTrue(message.contains("body="));
            assertTrue(message.length() < 650);
            assertTrue(!message.contains("SECRET_CONTEXT_SHOULD_NOT_LEAK"));
            return;
        }
        throw new AssertionError("AI request should fail");
    }

    @Test
    public void syncChatShouldRejectPrimaryThreadBeforeHttpRequest() {
        DefaultAiService service = new DefaultAiService(null, new DefaultJsonService(), noOpScheduler(), truePrimaryThread());
        YamlConfiguration config = baseConfig("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        service.reload(config);

        try {
            service.chat("hello");
        } catch (IOException exception) {
            assertTrue(exception.getMessage().contains("must not run on Bukkit primary thread"));
            assertNull(requestPath);
            return;
        }
        throw new AssertionError("AI sync chat should be rejected on primary thread");
    }

    @Test
    public void responseBodyShouldHaveByteLimit() {
        DefaultAiService service = new DefaultAiService(null, new DefaultJsonService(), noOpScheduler(), falsePrimaryThread());
        YamlConfiguration config = baseConfig("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/large");
        config.set("ai.max-response-bytes", 1024);
        service.reload(config);

        try {
            service.chat("hello");
        } catch (IOException exception) {
            assertTrue(exception.getMessage().contains("AI response body is too large"));
            return;
        }
        throw new AssertionError("AI oversized response should fail");
    }

    @Test
    public void requestValidationShouldRejectOversizedMessageBeforeHttpRequest() {
        DefaultAiService service = service("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

        try {
            service.chat(AiRequest.builder().user(repeat('x', 4097)).build());
        } catch (IOException exception) {
            assertTrue(exception.getMessage().contains("AI message is too long"));
            assertNull(requestPath);
            return;
        }
        throw new AssertionError("AI oversized request should fail");
    }

    @Test
    public void requestMaxTokensShouldBeClampedByConfiguredLimit() throws IOException {
        DefaultAiService service = service("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

        service.chat(AiRequest.builder().user("hello").maxTokens(5000).build());

        assertTrue(requestBody.contains("\"max_tokens\":800"));
    }

    @Test
    public void requestValidationShouldRejectInvalidTemperatureBeforeHttpRequest() {
        DefaultAiService service = service("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

        try {
            service.chat(AiRequest.builder().user("hello").temperature(Double.NaN).build());
        } catch (IOException exception) {
            assertTrue(exception.getMessage().contains("AI temperature must be finite"));
            assertNull(requestPath);
            return;
        }
        throw new AssertionError("AI invalid temperature should fail");
    }

    @Test
    public void asyncChatShouldUseDedicatedWorkerPool() throws Exception {
        DefaultAiService service = service("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");

        AiResponse response = service.chatAsync("你好").get(5L, TimeUnit.SECONDS);

        assertEquals("pong", response.getContent());
    }

    private DefaultAiService service(String baseUrl) {
        DefaultAiService service = new DefaultAiService(null, new DefaultJsonService(), noOpScheduler(), falsePrimaryThread());
        service.reload(baseConfig(baseUrl));
        return service;
    }

    private YamlConfiguration baseConfig(String baseUrl) {
        YamlConfiguration config = new YamlConfiguration();
        config.set("ai.enabled", true);
        config.set("ai.base-url", baseUrl);
        config.set("ai.api-key", "fac-test-key");
        config.set("ai.model", "gpt-5.4");
        return config;
    }

    private java.util.function.BooleanSupplier falsePrimaryThread() {
        return new java.util.function.BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return false;
            }
        };
    }

    private java.util.function.BooleanSupplier truePrimaryThread() {
        return new java.util.function.BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return true;
            }
        };
    }

    private SchedulerService noOpScheduler() {
        return new SchedulerService() {
            @Override
            public BukkitTask runSync(Plugin owner, Runnable task) {
                return null;
            }

            @Override
            public BukkitTask runAsync(Plugin owner, Runnable task) {
                return null;
            }

            @Override
            public BukkitTask runLater(Plugin owner, Runnable task, long delayTicks) {
                return null;
            }

            @Override
            public BukkitTask runTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks) {
                return null;
            }

            @Override
            public void cancelTasks(Plugin owner) {
            }
        };
    }

    private String read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int length;
        while ((length = input.read(buffer)) != -1) {
            output.write(buffer, 0, length);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private String repeat(char value, int count) {
        StringBuilder builder = new StringBuilder(count);
        for (int index = 0; index < count; index++) {
            builder.append(value);
        }
        return builder.toString();
    }
}
