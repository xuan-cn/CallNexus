package org.dromara.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import org.dromara.ai.service.PhoneTurnMetrics;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.springframework.stereotype.Component;

import java.net.http.HttpResponse;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Component
public class OpenAiCompatibleChatProvider implements ChatProvider {
    @Override public String providerType() { return "OPENAI_COMPATIBLE"; }

    @Override
    public ChatResult chat(ChatRequest request) {
        try {
            PhoneTurnMetrics.point("modelPrepareStart");
            Map<String, Object> body = body(request, false);
            var response = send(request, body);
            if ((response.http().statusCode() == 400 || response.http().statusCode() == 422)
                && response.http().body().contains("response_format") && request.jsonObject()
                && !OpenAiCompatibleSupport.options(request.model()).containsKey("response_format")
                && body.remove("response_format") != null) {
                // 部分兼容服务不支持 JSON 模式，保留原有提示词约束。
                PhoneTurnMetrics.retry();
                response = send(request, body);
            }
            OpenAiCompatibleSupport.requireSuccess(response.http().statusCode(), response.http().body(), "Chat");
            JsonNode root = JsonUtils.getObjectMapper().readTree(response.http().body());
            if (response.attempt() != null) {
                response.attempt().parsed();
                response.attempt().usage(root);
            }
            if (request.jsonObject() && "length".equals(root.path("choices").path(0).path("finish_reason").asText())) {
                throw new ServiceException("结构化回复达到输出上限，已停止执行");
            }
            JsonNode message = root.path("choices").path(0).path("message");
            String content = message.path("content").asText("");
            if (content.isBlank()) {
                String reasoning = message.path("reasoning").asText("");
                if (reasoning.isBlank()) reasoning = message.path("reasoning_content").asText("");
                if (!reasoning.isBlank()) {
                    throw new ServiceException("Chat 模型只返回了推理内容，尚未生成最终回答；请关闭思考模式或提高最大输出 Token");
                }
                throw new ServiceException("Chat 模型未返回回答内容");
            }
            return new ChatResult(content,
                number(root, "prompt_tokens"), number(root, "completion_tokens"));
        } catch (ServiceException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("Chat 模型调用被中断");
        } catch (Exception e) {
            throw new ServiceException("Chat 模型调用异常：" + e.getMessage());
        }
    }

    @Override
    public ChatResult stream(ChatRequest request, Consumer<String> deltaConsumer) {
        StringBuilder answer = new StringBuilder();
        try {
            PhoneTurnMetrics.point("modelPrepareStart");
            var body = body(request, true);
            if (request.jsonObject()) body.putIfAbsent("stream_options", Map.of("include_usage", true));
            var client = OpenAiCompatibleSupport.client(request.provider());
            var http = OpenAiCompatibleSupport.request(request.provider(), "/chat/completions", body);
            var handler = HttpResponse.BodyHandlers.ofLines();
            var attempt = PhoneTurnMetrics.attempt(body);
            HttpResponse<Stream<String>> response = attempt == null ? client.send(http, handler) : attempt.send(client, http, handler);
            if ((response.statusCode() == 400 || response.statusCode() == 422) && request.jsonObject()
                && !OpenAiCompatibleSupport.options(request.model()).containsKey("response_format")) {
                String error;
                try (Stream<String> lines = response.body()) { error = String.join("\n", lines.toList()); }
                if (error.toLowerCase(Locale.ROOT).contains("stream")) {
                    PhoneTurnMetrics.retry();
                    return chat(request);
                }
                if (error.contains("response_format") && body.remove("response_format") != null) {
                    PhoneTurnMetrics.retry();
                    http = OpenAiCompatibleSupport.request(request.provider(), "/chat/completions", body);
                    attempt = PhoneTurnMetrics.attempt(body);
                    response = attempt == null ? client.send(http, handler) : attempt.send(client, http, handler);
                } else {
                    OpenAiCompatibleSupport.requireSuccess(response.statusCode(), error, "Chat");
                }
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String error;
                try (Stream<String> lines = response.body()) { error = String.join("\n", lines.toList()); }
                if (request.jsonObject() && (response.statusCode() == 400 || response.statusCode() == 422)
                    && error.toLowerCase(Locale.ROOT).contains("stream")) {
                    PhoneTurnMetrics.retry();
                    return chat(request);
                }
                OpenAiCompatibleSupport.requireSuccess(response.statusCode(), error, "Chat");
            }
            // Some compatible endpoints ignore stream=true and return a normal completion.
            if (request.jsonObject() && response.headers().firstValue("Content-Type").orElse("")
                .toLowerCase(Locale.ROOT).startsWith("application/json")) {
                try (Stream<String> lines = response.body()) {
                    if (attempt != null) attempt.track(lines);
                    var root = JsonUtils.getObjectMapper().readTree(String.join("\n", lines.toList()));
                    if (attempt != null) {
                        attempt.usage(root);
                        attempt.parsed();
                    }
                    var choice = root.path("choices").path(0);
                    var content = choice.path("message").path("content").asText("");
                    if (root.hasNonNull("error") || content.isBlank() || !"stop".equals(choice.path("finish_reason").asText("stop"))) {
                        throw new ServiceException("结构化决策返回不完整");
                    }
                    return new ChatResult(content, number(root, "prompt_tokens"), number(root, "completion_tokens"));
                }
            }
            boolean terminal = false;
            try (Stream<String> lines = response.body()) {
                if (attempt != null) attempt.track(lines);
                for (String line : (Iterable<String>) lines::iterator) {
                    if (!line.startsWith("data:")) continue;
                    if (attempt != null) attempt.first("firstSse");
                    String data = line.substring(5).trim();
                    if ("[DONE]".equals(data)) {
                        terminal = true;
                        if (attempt != null) attempt.parsed();
                        break;
                    }
                    JsonNode root = JsonUtils.getObjectMapper().readTree(data);
                    if (request.jsonObject()) {
                        String reason = root.path("choices").path(0).path("finish_reason").asText("");
                        if (root.hasNonNull("error") || (!reason.isEmpty() && !"stop".equals(reason))) {
                            throw new ServiceException("结构化决策流异常结束");
                        }
                        if ("stop".equals(reason)) terminal = true;
                    }
                    if (attempt != null) attempt.usage(root);
                    String delta = root.path("choices").path(0).path("delta").path("content").asText("");
                    if (!delta.isEmpty()) {
                        if (attempt != null && !delta.isBlank()) attempt.first("firstContent");
                        answer.append(delta);
                        deltaConsumer.accept(delta);
                    }
                }
            }
            if (request.jsonObject() && !terminal) throw new ServiceException("结构化决策流中断");
            if (answer.isEmpty()) throw new ServiceException("Chat 模型未返回回答内容");
            return new ChatResult(answer.toString(), null, null);
        } catch (ServiceException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("Chat 模型调用被中断");
        } catch (Exception e) {
            throw new ServiceException("Chat 流式调用异常：" + e.getMessage());
        }
    }

    private record Response(HttpResponse<String> http, PhoneTurnMetrics.Attempt attempt) {}

    private Response send(ChatRequest request, Map<String, Object> body)
        throws java.io.IOException, InterruptedException {
        var client = OpenAiCompatibleSupport.client(request.provider());
        var http = OpenAiCompatibleSupport.request(request.provider(), "/chat/completions", body);
        var handler = HttpResponse.BodyHandlers.ofString();
        var attempt = PhoneTurnMetrics.attempt(body);
        return new Response(attempt == null ? client.send(http, handler) : attempt.send(client, http, handler), attempt);
    }

    Map<String, Object> body(ChatRequest request, boolean stream) {
        Map<String, Object> body = OpenAiCompatibleSupport.options(request.model());
        body.put("model", request.model().getModelName());
        body.put("messages", request.messages());
        body.put("stream", stream);
        if (request.jsonObject() && !body.containsKey("structured_outputs")) {
            body.putIfAbsent("response_format", Map.of("type", "json_object"));
        }
        // CallNexus 全局会把 BigDecimal 序列化为字符串，而 OpenAI 协议要求 temperature 是 JSON 数字。
        if (request.temperature() != null) body.put("temperature", request.temperature().doubleValue());
        if (request.maxTokens() != null) body.put("max_tokens", request.maxTokens());
        return body;
    }

    private Integer number(JsonNode root, String field) {
        JsonNode value = root.path("usage").path(field);
        return value.isNumber() ? value.asInt() : null;
    }
}
