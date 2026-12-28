package org.dromara.ai.service.impl;

import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.function.Consumer;

/** Only a synthesis hint. Never construct a decision or execute actions from a prefix. */
final class GuidedReplyDelta implements Consumer<String> {
    private final ObjectMapper mapper;
    private final Consumer<String> preview;
    private final StringBuilder prefix = new StringBuilder();
    private boolean done;

    GuidedReplyDelta(ObjectMapper mapper, Consumer<String> preview) {
        this.mapper = mapper;
        this.preview = preview;
    }

    @Override
    public void accept(String delta) {
        if (done || delta == null) return;
        prefix.append(delta, 0, Math.min(delta.length(), 512 - prefix.length()));
        done = prefix.length() == 512;
        if (delta.indexOf('"') < 0) return;
        try (var parser = mapper.getFactory().createParser(prefix.toString())) {
            if (parser.nextToken() != JsonToken.START_OBJECT
                || !"action".equals(parser.nextFieldName())
                || parser.nextToken() != JsonToken.VALUE_STRING) return;
            String action = parser.getText();
            if (!"CHAT".equals(action) && !"COLLECT".equals(action)) {
                done = true;
                return;
            }
            if (!"reply".equals(parser.nextFieldName()) || parser.nextToken() != JsonToken.VALUE_STRING) return;
            // getText forces Jackson to consume the closing quote, including escaped characters.
            String reply = parser.getText();
            done = true;
            if (!reply.isBlank() && reply.length() <= 120 && reply.chars().noneMatch(Character::isISOControl)
                && !reply.matches(".*[<>{}].*")) preview.accept(reply);
        } catch (IOException incomplete) {
            // A token may span several SSE frames. Full JSON parsing remains mandatory.
        }
    }
}
