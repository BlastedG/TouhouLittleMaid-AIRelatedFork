package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Reassembles OpenAI-compatible Server-Sent Events (SSE) chat completion chunks
 * into a standard non-streaming ChatCompletion JSON payload.
 */
public class OpenAIStreamAccumulator {
    private static final String THINK_OPEN = "<think>";
    private static final String THINK_CLOSE = "</think>";

    @Nullable
    private final Consumer<String> reasoningDeltaConsumer;

    private boolean sawAnySseEvent = false;
    private boolean sawAnyDataChunk = false;
    private boolean done = false;

    @Nullable
    private String id;
    @Nullable
    private Long created;
    @Nullable
    private String model;
    @Nullable
    private String systemFingerprint;
    @Nullable
    private String serviceTier;
    @Nullable
    private JsonElement usage;
    @Nullable
    private JsonElement lastError;

    private boolean hasChoiceData = false;
    @Nullable
    private String role;
    @Nullable
    private String finishReason;
    private final StringBuilder contentBuilder = new StringBuilder();
    private final StringBuilder reasoningContentBuilder = new StringBuilder();
    private final StringBuilder reasoningBuilder = new StringBuilder();
    @Nullable
    private JsonElement reasoningJson;
    private final List<ReasoningDetailBuilder> reasoningDetails = new ArrayList<>();
    @Nullable
    private JsonElement extraContent;
    private final TreeMap<Integer, ToolCallBuilder> toolCalls = new TreeMap<>();

    private boolean inThinkBlock = false;
    private final StringBuilder thinkTagCarry = new StringBuilder();

    public OpenAIStreamAccumulator(@Nullable Consumer<String> reasoningDeltaConsumer) {
        this.reasoningDeltaConsumer = reasoningDeltaConsumer;
    }

    /**
     * Processes one line from an SSE stream.
     *
     * @return {@code true} if the terminal {@code [DONE]} marker was reached
     */
    public boolean acceptLine(@Nullable String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return false;
        }
        if (rawLine.startsWith(":")) {
            this.sawAnySseEvent = true;
            return false;
        }
        if (!rawLine.startsWith("data:")) {
            return false;
        }

        this.sawAnySseEvent = true;
        String payload = rawLine.substring(5).trim();
        if ("[DONE]".equals(payload)) {
            this.done = true;
            return true;
        }
        if (payload.isEmpty()) {
            return false;
        }

        JsonObject chunk;
        try {
            JsonElement parsed = JsonParser.parseString(payload);
            if (!parsed.isJsonObject()) {
                return false;
            }
            chunk = parsed.getAsJsonObject();
        } catch (Exception ignored) {
            return false;
        }

        this.sawAnyDataChunk = true;
        this.captureTopLevelFields(chunk);

        JsonObject choice = this.selectFirstChoice(chunk);
        String emittedReasoning = null;
        if (choice != null) {
            this.hasChoiceData = true;
            String chunkFinishReason = getOptionalString(choice, "finish_reason");
            if (chunkFinishReason != null) {
                this.finishReason = chunkFinishReason;
            }
            JsonObject delta = getOptionalObject(choice, "delta");
            if (delta == null) {
                delta = getOptionalObject(choice, "message");
            }
            if (delta != null) {
                emittedReasoning = this.mergeDelta(delta);
            }
        }

        if (this.reasoningDeltaConsumer != null && StringUtils.isNotEmpty(emittedReasoning)) {
            this.reasoningDeltaConsumer.accept(emittedReasoning);
        }
        return false;
    }

    public boolean sawAnySseEvent() {
        return this.sawAnySseEvent;
    }

    public boolean sawAnyDataChunk() {
        return this.sawAnyDataChunk;
    }

    public boolean isDone() {
        return this.done;
    }

    public String toResponseJson() {
        JsonObject root = new JsonObject();
        if (this.id != null) {
            root.addProperty("id", this.id);
        }
        root.addProperty("object", "chat.completion");
        if (this.created != null) {
            root.addProperty("created", this.created);
        }
        if (this.model != null) {
            root.addProperty("model", this.model);
        }
        if (this.systemFingerprint != null) {
            root.addProperty("system_fingerprint", this.systemFingerprint);
        }
        if (this.serviceTier != null) {
            root.addProperty("service_tier", this.serviceTier);
        }
        if (this.usage != null) {
            root.add("usage", this.usage.deepCopy());
        }
        if (this.lastError != null) {
            root.add("error", this.lastError.deepCopy());
        }

        if (this.hasChoiceData) {
            JsonArray choices = new JsonArray();
            JsonObject choiceObj = new JsonObject();
            choiceObj.addProperty("index", 0);
            if (this.finishReason != null) {
                choiceObj.addProperty("finish_reason", this.finishReason);
            }

            JsonObject messageObj = new JsonObject();
            messageObj.addProperty("role", StringUtils.isNotBlank(this.role) ? this.role : "assistant");
            if (this.contentBuilder.length() > 0 || this.toolCalls.isEmpty()) {
                messageObj.addProperty("content", this.contentBuilder.toString());
            }
            if (this.reasoningContentBuilder.length() > 0) {
                messageObj.addProperty("reasoning_content", this.reasoningContentBuilder.toString());
            }
            if (this.reasoningBuilder.length() > 0) {
                messageObj.addProperty("reasoning", this.reasoningBuilder.toString());
            } else if (this.reasoningJson != null) {
                messageObj.add("reasoning", this.reasoningJson.deepCopy());
            }
            if (!this.reasoningDetails.isEmpty()) {
                JsonArray detailsArray = new JsonArray();
                for (ReasoningDetailBuilder detail : this.reasoningDetails) {
                    detailsArray.add(detail.toJson());
                }
                messageObj.add("reasoning_details", detailsArray);
            }
            if (this.extraContent != null) {
                messageObj.add("extra_content", this.extraContent.deepCopy());
            }
            if (!this.toolCalls.isEmpty()) {
                JsonArray toolCallsArray = new JsonArray();
                for (ToolCallBuilder builder : this.toolCalls.values()) {
                    toolCallsArray.add(builder.toJson());
                }
                messageObj.add("tool_calls", toolCallsArray);
            }

            choiceObj.add("message", messageObj);
            choices.add(choiceObj);
            root.add("choices", choices);
        }

        return root.toString();
    }

    private void captureTopLevelFields(JsonObject chunk) {
        String chunkId = getOptionalString(chunk, "id");
        if (chunkId != null) {
            this.id = chunkId;
        }
        if (chunk.has("created") && chunk.get("created").isJsonPrimitive()) {
            JsonPrimitive createdPrim = chunk.getAsJsonPrimitive("created");
            if (createdPrim.isNumber()) {
                this.created = createdPrim.getAsLong();
            }
        }
        String chunkModel = getOptionalString(chunk, "model");
        if (chunkModel != null) {
            this.model = chunkModel;
        }
        String chunkFingerprint = getOptionalString(chunk, "system_fingerprint");
        if (chunkFingerprint != null) {
            this.systemFingerprint = chunkFingerprint;
        }
        String chunkServiceTier = getOptionalString(chunk, "service_tier");
        if (chunkServiceTier != null) {
            this.serviceTier = chunkServiceTier;
        }
        if (chunk.has("usage") && !chunk.get("usage").isJsonNull()) {
            this.usage = chunk.get("usage").deepCopy();
        }
        if (chunk.has("error") && !chunk.get("error").isJsonNull()) {
            this.lastError = chunk.get("error").deepCopy();
        }
    }

    @Nullable
    private JsonObject selectFirstChoice(JsonObject chunk) {
        if (!chunk.has("choices") || !chunk.get("choices").isJsonArray()) {
            return null;
        }
        JsonArray choices = chunk.getAsJsonArray("choices");
        if (choices.isEmpty()) {
            return null;
        }
        JsonObject fallback = null;
        for (JsonElement element : choices) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject obj = element.getAsJsonObject();
            if (fallback == null) {
                fallback = obj;
            }
            if (obj.has("index") && obj.get("index").isJsonPrimitive()
                && obj.get("index").getAsJsonPrimitive().isNumber()
                && obj.get("index").getAsInt() == 0) {
                return obj;
            }
        }
        return fallback;
    }

    @Nullable
    private String mergeDelta(JsonObject delta) {
        String deltaRole = getOptionalString(delta, "role");
        if (StringUtils.isNotBlank(deltaRole)) {
            this.role = deltaRole;
        }

        String inlineThinkDelta = null;
        String deltaContent = getOptionalString(delta, "content");
        if (deltaContent != null) {
            this.contentBuilder.append(deltaContent);
            inlineThinkDelta = this.extractInlineThinkDelta(deltaContent);
        }

        String reasoningContentDelta = getOptionalString(delta, "reasoning_content");
        if (reasoningContentDelta != null) {
            this.reasoningContentBuilder.append(reasoningContentDelta);
        }

        String reasoningStringDelta = null;
        if (delta.has("reasoning") && !delta.get("reasoning").isJsonNull()) {
            JsonElement reasoningEl = delta.get("reasoning");
            if (reasoningEl.isJsonPrimitive() && reasoningEl.getAsJsonPrimitive().isString()) {
                reasoningStringDelta = reasoningEl.getAsString();
                this.reasoningBuilder.append(reasoningStringDelta);
            } else {
                this.reasoningJson = mergeJsonElement(this.reasoningJson, reasoningEl);
            }
        }

        String detailsDelta = null;
        if (delta.has("reasoning_details") && delta.get("reasoning_details").isJsonArray()) {
            detailsDelta = this.mergeReasoningDetails(delta.getAsJsonArray("reasoning_details"));
        }

        if (delta.has("extra_content") && !delta.get("extra_content").isJsonNull()) {
            this.extraContent = mergeJsonElement(this.extraContent, delta.get("extra_content"));
        }

        if (delta.has("tool_calls") && delta.get("tool_calls").isJsonArray()) {
            this.mergeToolCalls(delta.getAsJsonArray("tool_calls"));
        }

        if (StringUtils.isNotEmpty(reasoningContentDelta)) {
            return reasoningContentDelta;
        }
        if (StringUtils.isNotEmpty(reasoningStringDelta)) {
            return reasoningStringDelta;
        }
        if (StringUtils.isNotEmpty(detailsDelta)) {
            return detailsDelta;
        }
        return inlineThinkDelta;
    }

    @Nullable
    private String extractInlineThinkDelta(String contentPiece) {
        if (contentPiece.isEmpty()) {
            return null;
        }
        String data = this.thinkTagCarry + contentPiece;
        this.thinkTagCarry.setLength(0);

        StringBuilder delta = new StringBuilder();
        int pos = 0;
        while (pos < data.length()) {
            if (!this.inThinkBlock) {
                int openIdx = data.indexOf(THINK_OPEN, pos);
                if (openIdx >= 0) {
                    this.inThinkBlock = true;
                    pos = openIdx + THINK_OPEN.length();
                } else {
                    int carryStart = findPartialTagSuffix(data, pos, THINK_OPEN);
                    if (carryStart >= 0) {
                        this.thinkTagCarry.append(data, carryStart, data.length());
                    }
                    break;
                }
            } else {
                int closeIdx = data.indexOf(THINK_CLOSE, pos);
                if (closeIdx >= 0) {
                    delta.append(data, pos, closeIdx);
                    this.inThinkBlock = false;
                    pos = closeIdx + THINK_CLOSE.length();
                } else {
                    int carryStart = findPartialTagSuffix(data, pos, THINK_CLOSE);
                    if (carryStart >= 0) {
                        delta.append(data, pos, carryStart);
                        this.thinkTagCarry.append(data, carryStart, data.length());
                    } else {
                        delta.append(data, pos, data.length());
                    }
                    break;
                }
            }
        }
        return delta.length() > 0 ? delta.toString() : null;
    }

    private static int findPartialTagSuffix(String data, int fromPos, String tag) {
        int maxLen = Math.min(tag.length() - 1, data.length() - fromPos);
        for (int len = maxLen; len >= 1; len--) {
            int start = data.length() - len;
            if (data.regionMatches(start, tag, 0, len)) {
                return start;
            }
        }
        return -1;
    }

    @Nullable
    private String mergeReasoningDetails(JsonArray incomingDetails) {
        StringBuilder delta = new StringBuilder();
        for (JsonElement element : incomingDetails) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject incoming = element.getAsJsonObject();
            ReasoningDetailBuilder target = this.findMatchingReasoningDetail(incoming);
            if (target == null) {
                ReasoningDetailBuilder created = new ReasoningDetailBuilder();
                String added = created.merge(incoming, true);
                this.reasoningDetails.add(created);
                appendOptionalText(delta, added);
            } else {
                appendOptionalText(delta, target.merge(incoming, false));
            }
        }
        return delta.length() > 0 ? delta.toString() : null;
    }

    @Nullable
    private ReasoningDetailBuilder findMatchingReasoningDetail(JsonObject incoming) {
        String incomingType = StringUtils.defaultString(getOptionalString(incoming, "type"));
        Integer incomingIndex = getOptionalInt(incoming, "index");
        String incomingId = getOptionalString(incoming, "id");

        for (ReasoningDetailBuilder existing : this.reasoningDetails) {
            if (!Objects.equals(existing.type, incomingType)) {
                continue;
            }
            if (incomingIndex != null && existing.index != null && Objects.equals(existing.index, incomingIndex)) {
                return existing;
            }
            if (StringUtils.isNotBlank(incomingId) && StringUtils.isNotBlank(existing.id) && incomingId.equals(existing.id)) {
                return existing;
            }
        }
        return null;
    }

    private static void appendOptionalText(StringBuilder sb, @Nullable String value) {
        if (StringUtils.isNotEmpty(value)) {
            sb.append(value);
        }
    }

    private void mergeToolCalls(JsonArray incomingCalls) {
        for (JsonElement element : incomingCalls) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject tcObj = element.getAsJsonObject();
            Integer rawIndex = getOptionalInt(tcObj, "index");
            int index = rawIndex != null ? rawIndex : (this.toolCalls.isEmpty() ? 0 : this.toolCalls.lastKey() + 1);

            String incomingId = getOptionalString(tcObj, "id");
            ToolCallBuilder existing = this.toolCalls.get(index);
            if (existing != null && StringUtils.isNotBlank(existing.id)
                && StringUtils.isNotBlank(incomingId) && !existing.id.equals(incomingId)) {
                index = this.toolCalls.lastKey() + 1;
                existing = null;
            }

            if (existing == null) {
                existing = new ToolCallBuilder();
                this.toolCalls.put(index, existing);
            }
            existing.merge(tcObj);
        }
    }

    @Nullable
    private static String getOptionalString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        JsonElement el = obj.get(key);
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            return el.getAsString();
        }
        return null;
    }

    @Nullable
    private static Integer getOptionalInt(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        JsonElement el = obj.get(key);
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            return el.getAsInt();
        }
        return null;
    }

    @Nullable
    private static JsonObject getOptionalObject(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        JsonElement el = obj.get(key);
        return el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static JsonElement mergeJsonElement(@Nullable JsonElement existing, JsonElement incoming) {
        if (existing != null && existing.isJsonObject() && incoming.isJsonObject()) {
            JsonObject merged = existing.getAsJsonObject().deepCopy();
            for (Map.Entry<String, JsonElement> entry : incoming.getAsJsonObject().entrySet()) {
                JsonElement val = entry.getValue();
                if (val.isJsonNull()) {
                    continue;
                }
                String key = entry.getKey();
                merged.add(key, mergeJsonElement(merged.get(key), val));
            }
            return merged;
        }
        return incoming.deepCopy();
    }

    private static final class ReasoningDetailBuilder {
        private String type = StringUtils.EMPTY;
        @Nullable
        private Integer index;
        @Nullable
        private String id;
        private boolean hasText = false;
        private final StringBuilder text = new StringBuilder();
        private boolean hasSummary = false;
        private final StringBuilder summary = new StringBuilder();
        private boolean hasSignature = false;
        private final StringBuilder signature = new StringBuilder();
        private boolean hasData = false;
        private final StringBuilder data = new StringBuilder();
        private final JsonObject extras = new JsonObject();

        @Nullable
        private String merge(JsonObject incoming, boolean isNew) {
            if (isNew) {
                this.type = StringUtils.defaultString(getOptionalString(incoming, "type"));
                this.index = getOptionalInt(incoming, "index");
                this.id = getOptionalString(incoming, "id");
            }
            String addedText = this.appendTextField(incoming, "text", true);
            String addedSummary = this.appendTextField(incoming, "summary", false);
            this.appendOpaqueField(incoming, "signature", true);
            this.appendOpaqueField(incoming, "data", false);

            for (Map.Entry<String, JsonElement> entry : incoming.entrySet()) {
                String key = entry.getKey();
                JsonElement val = entry.getValue();
                if (isManagedStringField(key, val)) {
                    continue;
                }
                if (!val.isJsonNull() && !this.extras.has(key)) {
                    this.extras.add(key, val.deepCopy());
                } else if (isNew && val.isJsonNull() && !this.extras.has(key)) {
                    this.extras.add(key, val.deepCopy());
                }
            }

            if (StringUtils.isNotEmpty(addedText)) {
                return addedText;
            }
            if (isNew && incoming.has("text") && !incoming.get("text").isJsonNull()) {
                return null;
            }
            return StringUtils.isNotEmpty(addedSummary) ? addedSummary : null;
        }

        private static boolean isManagedStringField(String key, JsonElement val) {
            boolean isManaged = "text".equals(key) || "summary".equals(key)
                    || "signature".equals(key) || "data".equals(key);
            return isManaged && val.isJsonPrimitive() && val.getAsJsonPrimitive().isString();
        }

        @Nullable
        private String appendTextField(JsonObject incoming, String field, boolean isText) {
            String piece = getOptionalString(incoming, field);
            if (piece == null) {
                return null;
            }
            if (isText) {
                this.hasText = true;
                this.text.append(piece);
            } else {
                this.hasSummary = true;
                this.summary.append(piece);
            }
            return piece;
        }

        private void appendOpaqueField(JsonObject incoming, String field, boolean isSignature) {
            String piece = getOptionalString(incoming, field);
            if (StringUtils.isEmpty(piece)) {
                return;
            }
            StringBuilder target = isSignature ? this.signature : this.data;
            if (target.length() == 0) {
                target.append(piece);
            } else if (target.length() != piece.length() || !piece.contentEquals(target)) {
                target.append(piece);
            }
            if (isSignature) {
                this.hasSignature = true;
            } else {
                this.hasData = true;
            }
        }

        private JsonObject toJson() {
            JsonObject obj = this.extras.deepCopy();
            if (this.hasText) {
                obj.addProperty("text", this.text.toString());
            }
            if (this.hasSummary) {
                obj.addProperty("summary", this.summary.toString());
            }
            if (this.hasSignature) {
                obj.addProperty("signature", this.signature.toString());
            }
            if (this.hasData) {
                obj.addProperty("data", this.data.toString());
            }
            return obj;
        }
    }

    private static final class ToolCallBuilder {
        @Nullable
        private String id;
        private String type = "function";
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();
        @Nullable
        private JsonElement extraContent;

        private void merge(JsonObject tcObj) {
            String incomingId = getOptionalString(tcObj, "id");
            if (StringUtils.isNotBlank(incomingId)) {
                this.id = incomingId;
            }
            String incomingType = getOptionalString(tcObj, "type");
            if (StringUtils.isNotBlank(incomingType)) {
                this.type = incomingType;
            }
            if (tcObj.has("extra_content") && !tcObj.get("extra_content").isJsonNull()) {
                this.extraContent = mergeJsonElement(this.extraContent, tcObj.get("extra_content"));
            }
            JsonObject fn = getOptionalObject(tcObj, "function");
            if (fn != null) {
                String fnName = getOptionalString(fn, "name");
                if (StringUtils.isNotEmpty(fnName)) {
                    this.name.append(fnName);
                }
                String fnArgs = getOptionalString(fn, "arguments");
                if (fnArgs != null) {
                    this.arguments.append(fnArgs);
                }
            }
        }

        private JsonObject toJson() {
            JsonObject obj = new JsonObject();
            if (this.id != null) {
                obj.addProperty("id", this.id);
            }
            obj.addProperty("type", this.type);
            JsonObject fn = new JsonObject();
            if (this.name.length() > 0) {
                fn.addProperty("name", this.name.toString());
            }
            fn.addProperty("arguments", this.arguments.toString());
            obj.add("function", fn);
            if (this.extraContent != null) {
                obj.add("extra_content", this.extraContent.deepCopy());
            }
            return obj;
        }
    }
}
