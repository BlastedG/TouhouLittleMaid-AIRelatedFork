package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.Before;
import org.junit.Test;

import javax.annotation.Nullable;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LLMTemperatureTest {
    private static final ResourceLocation ICON = ResourceLocation.fromNamespaceAndPath("touhou_little_maid", "textures/test.png");

    @Before
    public void clearCache() {
        LLMOpenAIClient.clearTemperatureUnsupportedCacheForTest();
    }

    private static LLMOpenAISite site(LLMOpenAISite.ModelEntry... models) {
        return new LLMOpenAISite(
                "test-site",
                ICON,
                "https://example.invalid/v1/chat/completions",
                true,
                "secret",
                false,
                false,
                false,
                Map.of(),
                List.of(models)
        );
    }

    private static JsonObject serialize(ChatCompletion completion) {
        return JsonParser.parseString(LLMClient.GSON.toJson(completion)).getAsJsonObject();
    }

    private static String successChatJson(String content) {
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", content);

        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        choice.addProperty("finish_reason", "stop");
        choice.add("message", msg);

        JsonArray choices = new JsonArray();
        choices.add(choice);

        JsonObject root = new JsonObject();
        root.add("choices", choices);
        return root.toString();
    }

    @Test
    public void modelEntryCodecRoundTripsJsonAndNbtBackwardsCompatibly() {
        LLMOpenAISite original = site(
                new LLMOpenAISite.ModelEntry("gpt-4o"),
                new LLMOpenAISite.ModelEntry("legacy-reasoning", true),
                new LLMOpenAISite.ModelEntry("temp-only", false, 0.7),
                new LLMOpenAISite.ModelEntry("reasoning-omit-temp", true, -1.0)
        );

        // JSON round-trip
        JsonElement encodedJson = LLMOpenAISite.Serializer.CODEC.encodeStart(JsonOps.INSTANCE, original)
                .getOrThrow();
        JsonObject jsonObj = encodedJson.getAsJsonObject();
        JsonArray modelsArr = jsonObj.getAsJsonArray("models");

        boolean sawPlainString = false;
        boolean sawLegacyReasoning = false;
        boolean sawTempOnly = false;
        boolean sawReasoningOmit = false;
        for (JsonElement el : modelsArr) {
            if (el.isJsonPrimitive()) {
                assertEquals("gpt-4o", el.getAsString());
                sawPlainString = true;
            } else {
                JsonObject modelObj = el.getAsJsonObject();
                String name = modelObj.get("name").getAsString();
                switch (name) {
                    case "legacy-reasoning" -> {
                        assertTrue(modelObj.get("reasoning").getAsBoolean());
                        assertFalse(modelObj.has("temperature"));
                        sawLegacyReasoning = true;
                    }
                    case "temp-only" -> {
                        assertFalse(modelObj.has("reasoning"));
                        assertEquals(0.7, modelObj.get("temperature").getAsDouble(), 1e-9);
                        sawTempOnly = true;
                    }
                    case "reasoning-omit-temp" -> {
                        assertTrue(modelObj.get("reasoning").getAsBoolean());
                        assertEquals(-1.0, modelObj.get("temperature").getAsDouble(), 1e-9);
                        sawReasoningOmit = true;
                    }
                    default -> throw new AssertionError("Unexpected model: " + name);
                }
            }
        }
        assertTrue(sawPlainString && sawLegacyReasoning && sawTempOnly && sawReasoningOmit);

        LLMOpenAISite decodedFromJson = LLMOpenAISite.Serializer.CODEC.parse(JsonOps.INSTANCE, encodedJson)
                .getOrThrow();
        assertNull(decodedFromJson.getModelTemperature("gpt-4o"));
        assertNull(decodedFromJson.getModelTemperature("legacy-reasoning"));
        assertTrue(decodedFromJson.isReasoningModel("legacy-reasoning"));
        assertEquals(0.7, decodedFromJson.getModelTemperature("temp-only"), 1e-9);
        assertFalse(decodedFromJson.isReasoningModel("temp-only"));
        assertEquals(-1.0, decodedFromJson.getModelTemperature("reasoning-omit-temp"), 1e-9);
        assertTrue(decodedFromJson.isReasoningModel("reasoning-omit-temp"));

        // NBT round-trip (network sync)
        Tag encodedNbt = LLMOpenAISite.Serializer.CODEC.encodeStart(NbtOps.INSTANCE, original)
                .getOrThrow();
        assertTrue(encodedNbt instanceof CompoundTag);
        LLMOpenAISite decodedFromNbt = LLMOpenAISite.Serializer.CODEC.parse(NbtOps.INSTANCE, encodedNbt)
                .getOrThrow();
        assertNull(decodedFromNbt.getModelTemperature("gpt-4o"));
        assertNull(decodedFromNbt.getModelTemperature("legacy-reasoning"));
        assertEquals(0.7, decodedFromNbt.getModelTemperature("temp-only"), 1e-9);
        assertEquals(-1.0, decodedFromNbt.getModelTemperature("reasoning-omit-temp"), 1e-9);

        // Legacy object without "reasoning" or "temperature"
        JsonObject minimal = new JsonObject();
        minimal.addProperty("name", "minimal-model");
        LLMOpenAISite.ModelEntry decodedMinimal = LLMOpenAISite.Serializer.SINGLE_MODEL_CODEC
                .parse(JsonOps.INSTANCE, minimal)
                .getOrThrow();
        assertEquals("minimal-model", decodedMinimal.name());
        assertFalse(decodedMinimal.isReasoning());
        assertNull(decodedMinimal.temperature());
    }

    @Test
    public void serializerNetworkRoundTripPreservesModelTemperature() {
        LLMOpenAISite original = site(
                new LLMOpenAISite.ModelEntry("gpt-4o"),
                new LLMOpenAISite.ModelEntry("legacy-reasoning", true),
                new LLMOpenAISite.ModelEntry("temp-only", false, 0.7),
                new LLMOpenAISite.ModelEntry("zero-temp", false, 0.0),
                new LLMOpenAISite.ModelEntry("reasoning-omit-temp", true, -1.0)
        );
        LLMOpenAISite.Serializer serializer = new LLMOpenAISite.Serializer();
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            serializer.writeToNetwork(original, buf);
            LLMOpenAISite decoded = serializer.fromNetwork(buf);
            assertNotNull(decoded);
            assertNull(decoded.getModelTemperature("gpt-4o"));
            assertNull(decoded.getModelTemperature("legacy-reasoning"));
            assertTrue(decoded.isReasoningModel("legacy-reasoning"));
            assertEquals(0.7, decoded.getModelTemperature("temp-only"), 1e-9);
            assertFalse(decoded.isReasoningModel("temp-only"));
            assertEquals(0.0, decoded.getModelTemperature("zero-temp"), 1e-9);
            assertEquals(-1.0, decoded.getModelTemperature("reasoning-omit-temp"), 1e-9);
            assertTrue(decoded.isReasoningModel("reasoning-omit-temp"));
        } finally {
            buf.release();
        }
    }

    @Test
    public void modelEntrySanitizesTemperatureValues() {
        assertEquals(2.0, new LLMOpenAISite.ModelEntry("high", false, 2.5).temperature(), 1e-9);
        assertEquals(-1.0, new LLMOpenAISite.ModelEntry("neg", false, -0.5).temperature(), 1e-9);
        assertEquals(Double.doubleToLongBits(0.0), Double.doubleToLongBits(new LLMOpenAISite.ModelEntry("negzero", false, -0.0).temperature()));
        assertNull(new LLMOpenAISite.ModelEntry("nan", false, Double.NaN).temperature());
        assertNull(new LLMOpenAISite.ModelEntry("inf", false, Double.POSITIVE_INFINITY).temperature());
    }

    @Test
    public void applyTemperatureFollowsHierarchyAndCallbackScope() {
        LLMOpenAISite testSite = site(
                new LLMOpenAISite.ModelEntry("inherit-model"),
                new LLMOpenAISite.ModelEntry("override-model", false, 1.2),
                new LLMOpenAISite.ModelEntry("omit-model", false, -1.0),
                new LLMOpenAISite.ModelEntry("zero-model", false, 0.0)
        );

        // Sub-agent callbacks default to disallowing temperature
        LLMCallback defaultSubagent = new LLMCallback(new MaidAIChatManager(null), List.of(), true);
        assertFalse(defaultSubagent.allowTemperature());

        // Global omit + no override -> omitted
        TestClient globalOmitClient = new TestClient(testSite, null, "medium");
        RecordingCallback inheritOmitCb = new RecordingCallback("inherit-model", true);
        ChatCompletion inheritOmitReq = ChatCompletion.create();
        globalOmitClient.applyTemperature(inheritOmitReq, "inherit-model", inheritOmitCb);
        assertFalse(serialize(inheritOmitReq).has("temperature"));
        assertFalse(inheritOmitCb.wasLastRequestTemperatureSent());

        // Global omit + per-model override -> sends override
        RecordingCallback overrideOnGlobalOmitCb = new RecordingCallback("override-model", true);
        ChatCompletion overrideOnGlobalOmitReq = ChatCompletion.create();
        globalOmitClient.applyTemperature(overrideOnGlobalOmitReq, "override-model", overrideOnGlobalOmitCb);
        assertEquals(1.2, serialize(overrideOnGlobalOmitReq).get("temperature").getAsDouble(), 1e-9);
        assertTrue(overrideOnGlobalOmitCb.wasLastRequestTemperatureSent());

        // Global 0.7 + dialogue callback -> sends 0.7
        TestClient globalSetClient = new TestClient(testSite, 0.7, "medium");
        RecordingCallback dialogueCb = new RecordingCallback("inherit-model", true);
        ChatCompletion dialogueReq = ChatCompletion.create();
        globalSetClient.applyTemperature(dialogueReq, "inherit-model", dialogueCb);
        assertEquals(0.7, serialize(dialogueReq).get("temperature").getAsDouble(), 1e-9);

        // Global 0.7 + sub-agent callback -> omitted
        RecordingCallback subagentCb = new RecordingCallback("override-model", false);
        ChatCompletion subagentReq = ChatCompletion.create();
        globalSetClient.applyTemperature(subagentReq, "override-model", subagentCb);
        assertFalse(serialize(subagentReq).has("temperature"));
        assertFalse(subagentCb.wasLastRequestTemperatureSent());

        // Global 0.7 + per-model 1.2 -> sends 1.2
        RecordingCallback overrideCb = new RecordingCallback("override-model", true);
        ChatCompletion overrideReq = ChatCompletion.create();
        globalSetClient.applyTemperature(overrideReq, "override-model", overrideCb);
        assertEquals(1.2, serialize(overrideReq).get("temperature").getAsDouble(), 1e-9);

        // Global 0.7 + per-model -1.0 -> omitted
        RecordingCallback omitCb = new RecordingCallback("omit-model", true);
        ChatCompletion omitReq = ChatCompletion.create();
        globalSetClient.applyTemperature(omitReq, "omit-model", omitCb);
        assertFalse(serialize(omitReq).has("temperature"));
        assertFalse(omitCb.wasLastRequestTemperatureSent());

        // Per-model 0.0 -> sends 0.0 (not treated as omit)
        RecordingCallback zeroCb = new RecordingCallback("zero-model", true);
        ChatCompletion zeroReq = ChatCompletion.create();
        globalSetClient.applyTemperature(zeroReq, "zero-model", zeroCb);
        assertTrue(serialize(zeroReq).has("temperature"));
        assertEquals(0.0, serialize(zeroReq).get("temperature").getAsDouble(), 1e-9);
    }

    @Test
    public void isTemperatureRejectionClassifiesProviderErrors() {
        assertTrue(LLMOpenAIClient.isTemperatureRejection(400,
                "{\"error\":{\"message\":\"Unsupported value: 'temperature' does not support 0.7 with this model.\",\"param\":\"temperature\"}}"));
        assertTrue(LLMOpenAIClient.isTemperatureRejection(400,
                "{\"error\":{\"message\":\"`temperature` may only be set to 1 when thinking is enabled.\"}}"));
        assertTrue(LLMOpenAIClient.isTemperatureRejection(422,
                "{\"detail\":[{\"msg\":\"temperature must be between 0 and 1\"}]}"));
        assertTrue(LLMOpenAIClient.isTemperatureRejection(400,
                "{\"error\":{\"message\":\"Unknown field: temperature\"}}"));

        assertFalse(LLMOpenAIClient.isTemperatureRejection(400, "{\"error\":{\"message\":\"Invalid API key\"}}"));
        assertFalse(LLMOpenAIClient.isTemperatureRejection(400, "{\"error\":{\"message\":\"Unsupported parameter: stream_options\"}}"));
        assertFalse(LLMOpenAIClient.isTemperatureRejection(429, "{\"error\":{\"message\":\"temperature not supported\"}}"));
        assertFalse(LLMOpenAIClient.isTemperatureRejection(500, "{\"error\":{\"message\":\"temperature invalid\"}}"));
        assertFalse(LLMOpenAIClient.isTemperatureRejection(404, "{\"error\":{\"message\":\"temperature unsupported\"}}"));
        assertFalse(LLMOpenAIClient.isTemperatureRejection(401, "{\"error\":{\"message\":\"temperature not allowed\"}}"));
    }

    @Test
    public void temperatureRejectionRetriesCachesByTupleAndResetsOnFallback() {
        LLMOpenAISite testSite = site(
                new LLMOpenAISite.ModelEntry("reasoning-model", true),
                new LLMOpenAISite.ModelEntry("fallback-model", false, 0.65)
        );
        TestClient client = new TestClient(testSite, 0.7, "high");

        RecordingCallback firstCb = new RecordingCallback("reasoning-model", true);
        client.chat(firstCb);
        assertEquals(1, client.dispatchedTemperatures.size());
        assertEquals(0.7, client.dispatchedTemperatures.get(0), 1e-9);
        assertTrue(firstCb.wasLastRequestTemperatureSent());

        client.handleResult(firstCb, 400,
                "{\"error\":{\"message\":\"Unsupported parameter: temperature when thinking is enabled\"}}", null, null);
        assertEquals(2, client.dispatchedTemperatures.size());
        assertNull(client.dispatchedTemperatures.get(1));
        assertTrue(firstCb.isTemperatureDisabledForAttempt());
        assertFalse(firstCb.wasLastRequestTemperatureSent());
        assertNull(firstCb.failure.get());

        // Succeeding retry caches (site, model, effort, temp)
        client.handleResult(firstCb, 200, successChatJson("Hello!"), null, null);
        assertNotNull(firstCb.success.get());

        // Subsequent request with identical tuple omits temperature immediately
        RecordingCallback cachedCb = new RecordingCallback("reasoning-model", true);
        client.chat(cachedCb);
        assertEquals(3, client.dispatchedTemperatures.size());
        assertNull(client.dispatchedTemperatures.get(2));

        // Changing temperature bypasses cache
        client.globalTemperature = 0.9;
        RecordingCallback newTempCb = new RecordingCallback("reasoning-model", true);
        client.chat(newTempCb);
        assertEquals(4, client.dispatchedTemperatures.size());
        assertEquals(0.9, client.dispatchedTemperatures.get(3), 1e-9);

        // Changing reasoning effort bypasses cache for the originally rejected temperature
        client.globalTemperature = 0.7;
        client.effort = "none";
        RecordingCallback newEffortCb = new RecordingCallback("reasoning-model", true);
        client.chat(newEffortCb);
        assertEquals(5, client.dispatchedTemperatures.size());
        assertEquals(0.7, client.dispatchedTemperatures.get(4), 1e-9);

        // Activating fallback resets attempt temperature state
        firstCb.activateFallback("fallback-model");
        assertFalse(firstCb.isTemperatureDisabledForAttempt());
        assertFalse(firstCb.wasLastRequestTemperatureSent());
        assertNull(firstCb.getRejectedTemperatureCacheKey());
        client.chat(firstCb);
        assertEquals(6, client.dispatchedTemperatures.size());
        assertEquals(0.65, client.dispatchedTemperatures.get(5), 1e-9);
    }

    @Test
    public void failedTemperatureRetryDoesNotPoisonCache() {
        LLMOpenAISite testSite = site(new LLMOpenAISite.ModelEntry("temp-model", false));
        TestClient client = new TestClient(testSite, 0.7, "medium");

        RecordingCallback cb = new RecordingCallback("temp-model", true);
        client.chat(cb);
        assertEquals(0.7, client.dispatchedTemperatures.get(0), 1e-9);

        client.handleResult(cb, 422, "{\"error\":{\"message\":\"temperature is unsupported\"}}", null, null);
        assertEquals(2, client.dispatchedTemperatures.size());
        assertNull(client.dispatchedTemperatures.get(1));

        // Retry fails with 404 -> should surface failure and NOT poison cache
        client.handleResult(cb, 404, "{\"error\":{\"message\":\"model not found\"}}", null, null);
        assertNotNull(cb.failure.get());
        assertNull(cb.success.get());

        // Next callback still attempts temperature
        RecordingCallback nextCb = new RecordingCallback("temp-model", true);
        client.chat(nextCb);
        assertEquals(3, client.dispatchedTemperatures.size());
        assertEquals(0.7, client.dispatchedTemperatures.get(2), 1e-9);
    }

    private static final class RecordingCallback extends LLMCallback {
        private final String model;
        private final boolean allowTemperature;
        private final AtomicReference<ResponseChat> success = new AtomicReference<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicInteger failureStatusCode = new AtomicInteger();

        private RecordingCallback(String model, boolean allowTemperature) {
            super(new MaidAIChatManager(null), List.of(), true);
            this.model = model;
            this.allowTemperature = allowTemperature;
        }

        @Override
        public boolean allowTemperature() {
            return this.allowTemperature;
        }

        @Override
        public boolean allowGeneralFallback() {
            return false;
        }

        @Override
        public String resolveModel(LLMSite site, String defaultModel) {
            return this.model;
        }

        @Override
        public void onSuccess(ResponseChat responseChat) {
            this.success.set(responseChat);
        }

        @Override
        public void onFailure(@Nullable HttpRequest request, Throwable throwable, int errorCode) {
            this.failure.set(throwable);
            this.failureStatusCode.set(errorCode);
        }
    }

    private static final class TestClient extends LLMOpenAIClient {
        @Nullable
        private Double globalTemperature;
        @Nullable
        private String effort;
        private final List<Double> dispatchedTemperatures = new ArrayList<>();

        private TestClient(LLMOpenAISite site, @Nullable Double globalTemperature, @Nullable String effort) {
            super(HttpClient.newHttpClient(), site);
            this.globalTemperature = globalTemperature;
            this.effort = effort;
        }

        @Override
        @Nullable
        protected Double getGlobalChatTemperature() {
            return this.globalTemperature;
        }

        @Override
        @Nullable
        protected String resolveReasoningEffort(@Nullable String model) {
            return this.effort;
        }

        @Override
        public boolean shouldStopChat(@Nullable EntityMaid maid) {
            return false;
        }

        @Override
        public void chat(LLMCallback callback) {
            String model = callback.resolveEffectiveModel(this.site, "");
            ChatCompletion completion = ChatCompletion.create().model(model);
            this.applyTemperature(completion, model, callback);
            JsonObject serialized = serialize(completion);
            this.dispatchedTemperatures.add(serialized.has("temperature") ? serialized.get("temperature").getAsDouble() : null);
        }
    }
}
