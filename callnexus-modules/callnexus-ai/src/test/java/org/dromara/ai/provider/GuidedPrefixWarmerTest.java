package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dromara.ai.domain.AiModel;
import org.dromara.ai.domain.AiModelProvider;
import org.junit.jupiter.api.*;
import java.net.InetSocketAddress;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class GuidedPrefixWarmerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final GuidedPrefixWarmer warmer = new GuidedPrefixWarmer(mapper);
    private final AiModelProvider provider = new AiModelProvider();
    private final AiModel model = new AiModel();
    private final BlockingQueue<JsonNode> requests = new LinkedBlockingQueue<>();
    private final ChatMessage role = new ChatMessage("system", "role");
    private final ChatMessage rules = new ChatMessage("system", "fixed");
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                var request = mapper.readTree(exchange.getRequestBody());
                requests.add(request);
                String path = exchange.getRequestURI().getPath();
                var response = mapper.createObjectNode();
                if (path.equals("/tokenize")) {
                    var messages = request.path("messages");
                    if (!"user".equals(messages.path(messages.size() - 1).path("role").asText())) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    var tokens = response.putArray("tokens");
                    for (int i = 0; i < 5798; i++) tokens.add(i);
                    for (int i = 0; i < 600; i++) tokens.add(messages.size());
                } else if (path.equals("/v1/completions")) {
                    response.putObject("usage").put("prompt_tokens", request.path("prompt").size());
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                byte[] bytes = mapper.writeValueAsBytes(response);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        provider.setProviderType("OPENAI_COMPATIBLE");
        provider.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        model.setModelName("test");
        model.setRequestOptionsJson("""
            {"cnxPrefixWarmup":{"enabled":true,"blockSize":1056},"chat_template_kwargs":{"enable_thinking":false}}
            """);
    }

    @AfterEach
    void stop() {
        warmer.close();
        server.stop(0);
    }

    @Test
    void warmOncePerFixedPrefix() throws Exception {
        for (int i = 0; i < 30; i++) warmer.offer(provider, model, role, rules);
        var tokenize = requests.poll(5, TimeUnit.SECONDS);
        assertNotNull(tokenize);
        assertEquals(3, tokenize.path("messages").size());
        assertTrue(tokenize.path("add_generation_prompt").asBoolean());
        assertFalse(tokenize.path("chat_template_kwargs").path("enable_thinking").asBoolean(true));
        assertEquals(4, requests.poll(5, TimeUnit.SECONDS).path("messages").size());
        var completion = requests.poll(5, TimeUnit.SECONDS);
        assertNotNull(completion);
        assertEquals(5281, completion.path("prompt").size());
        assertEquals(5280, completion.path("prompt").get(5280).asInt());
        assertEquals(1, completion.path("max_tokens").asInt());
        warmer.offer(provider, model, role, new ChatMessage("system", "new rules"));
        assertEquals("new rules", requests.poll(5, TimeUnit.SECONDS).at("/messages/1/content").asText());
        assertEquals(4, requests.poll(5, TimeUnit.SECONDS).path("messages").size());
        assertEquals(5281, requests.poll(5, TimeUnit.SECONDS).path("prompt").size());
        assertNull(requests.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void skipsCallerDataAndUnconfiguredModels() throws Exception {
        warmer.offer(provider, model, role, new ChatMessage("user", "private"));
        model.setRequestOptionsJson("{}");
        warmer.offer(provider, model, role, rules);
        assertNull(requests.poll(250, TimeUnit.MILLISECONDS));
    }

    @Test
    void unsupportedEndpointIsNotRetriedOnEachTurn() throws Exception {
        provider.setBaseUrl(provider.getBaseUrl() + "/proxy/v1");
        warmer.offer(provider, model, role, rules);
        assertNotNull(requests.poll(5, TimeUnit.SECONDS));
        warmer.offer(provider, model, role, rules);
        assertNull(requests.poll(300, TimeUnit.MILLISECONDS));
    }
}
