package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.dromara.ai.domain.AiModel;
import org.dromara.ai.domain.AiModelProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Best-effort vLLM prefill. Never queue a ChatRequest: it contains caller data. */
@Component
@Slf4j
public class GuidedPrefixWarmer {
    private final ObjectMapper mapper;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(8), task -> {
            Thread thread = new Thread(task, "ai-prefix-warmup");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    private final Map<String, Long> nextAttempt = new LinkedHashMap<>();

    public GuidedPrefixWarmer(ObjectMapper mapper) {
        this.mapper = mapper;
        worker.allowCoreThreadTimeOut(true);
    }

    @PreDestroy
    public void close() {
        worker.shutdownNow();
    }

    public void offer(AiModelProvider provider, AiModel model, ChatMessage role, ChatMessage rules) {
        try {
            String raw = model.getRequestOptionsJson();
            if (raw == null || !raw.contains("cnxPrefixWarmup")
                || !"OPENAI_COMPATIBLE".equals(provider.getProviderType())
                || !"system".equals(role.role()) || !"system".equals(rules.role())) return;
            JsonNode options = mapper.readTree(raw);
            JsonNode config = options.path("cnxPrefixWarmup");
            if (!config.path("enabled").isBoolean() || !config.path("enabled").asBoolean()) return;
            int block = config.path("blockSize").asInt(0);
            if (block < 16 || block > 65536) return;
            String base = provider.getBaseUrl().replaceAll("/+$", "");
            if (!base.endsWith("/v1")) {
                log.warn("AI_PREFIX_WARMUP modelId={} status=INVALID_BASE", model.getId());
                return;
            }
            // Hash only configuration, never the caller's turn or the provider credentials.
            var fixed = List.of(role, rules);
            String key = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                mapper.writeValueAsBytes(Arrays.asList(model.getTenantId(), model.getId(), model.getModelName(),
                    model.getVersion(), provider.getId(), base, block, fixed))));
            synchronized (nextAttempt) {
                if (nextAttempt.getOrDefault(key, 0L) > System.currentTimeMillis()) return;
                worker.execute(() -> warm(key, provider, model, base, fixed, options, block));
                nextAttempt.put(key, Long.MAX_VALUE);
                if (nextAttempt.size() > 256) nextAttempt.remove(nextAttempt.keySet().iterator().next());
            }
        } catch (Exception ex) {
            log.warn("AI_PREFIX_WARMUP status=SKIPPED errorType={}", ex.getClass().getSimpleName());
        }
    }

    private void warm(String key, AiModelProvider provider, AiModel model, String base,
                      List<ChatMessage> fixed, JsonNode options, int block) {
        long started = System.nanoTime();
        int cooldown = 60;
        String stage = "tokenize";
        try {
            var input = mapper.createObjectNode().put("model", model.getModelName()).put("add_generation_prompt", true);
            // Some templates require a user turn. Compare different suffixes so no synthetic answer is cached.
            var messages = input.putArray("messages");
            fixed.forEach(message -> messages.addObject().put("role", message.role()).put("content", message.content()));
            messages.addObject().put("role", "user").put("content", "A");
            for (String name : List.of("chat_template_kwargs", "add_special_tokens", "chat_template")) {
                if (options.has(name)) input.set(name, options.get(name));
            }
            String url = base.substring(0, base.length() - 3) + "/tokenize";
            var result = post(provider, url, input);
            JsonNode tokens = result.path("tokens");
            messages.remove(fixed.size());
            messages.addObject().put("role", "system").put("content", "B");
            messages.addObject().put("role", "user").put("content", "C");
            JsonNode other = post(provider, url, input).path("tokens");
            if (!tokens.isArray() || !other.isArray() || tokens.equals(other)) throw new IOException("Invalid tokens");
            int common = 0;
            while (common < Math.min(tokens.size(), other.size()) && tokens.get(common).equals(other.get(common))) common++;
            int limit = Math.min(common, result.path("max_model_len").asInt(Integer.MAX_VALUE) - 1);
            if (model.getMaxInputTokens() != null && model.getMaxInputTokens() > 0) {
                limit = Math.min(limit, model.getMaxInputTokens());
            }
            // Leave one real trailing token for generation after the last complete block.
            int boundary = (limit - 1) / block * block;
            if (boundary < block) {
                cooldown = 600;
                log.info("AI_PREFIX_WARMUP modelId={} status=SHORT fixedTokens={} block={}", model.getId(), common, block);
                return;
            }
            stage = "prefill";
            var request = mapper.createObjectNode().put("model", model.getModelName())
                .put("max_tokens", 1).put("temperature", 0).put("stream", false).put("add_special_tokens", false);
            if (options.has("cache_salt")) request.set("cache_salt", options.get("cache_salt"));
            var prompt = request.putArray("prompt");
            for (int i = 0; i <= boundary; i++) {
                JsonNode token = tokens.get(i);
                if (!token.isInt() || token.intValue() < 0) throw new IOException("Invalid token");
                prompt.add(token.intValue());
            }
            var response = post(provider, base + "/completions", request);
            if (response.path("usage").path("prompt_tokens").asInt(-1) != boundary + 1) {
                throw new IOException("Unexpected input length");
            }
            cooldown = 600;
            log.info("AI_PREFIX_WARMUP modelId={} status=SUBMITTED fixedTokens={} block={} promptTokens={} costMs={}",
                model.getId(), common, block, boundary + 1, (System.nanoTime() - started) / 1_000_000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            log.warn("AI_PREFIX_WARMUP modelId={} stage={} status=FAILED errorType={}",
                model.getId(), stage, ex.getClass().getSimpleName());
        } finally {
            synchronized (nextAttempt) {
                nextAttempt.replace(key, System.currentTimeMillis() + cooldown * 1000L);
            }
        }
    }

    private JsonNode post(AiModelProvider provider, String url, JsonNode data) throws IOException, InterruptedException {
        var request = OpenAiCompatibleSupport.post(provider, url, mapper.writeValueAsString(data))
            .timeout(Duration.ofSeconds(8)).build();
        var response = OpenAiCompatibleSupport.client(provider).send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            log.warn("AI_PREFIX_WARMUP providerId={} httpStatus={}", provider.getId(), response.statusCode());
            throw new IOException("Warmup HTTP failure");
        }
        return mapper.readTree(response.body());
    }
}
