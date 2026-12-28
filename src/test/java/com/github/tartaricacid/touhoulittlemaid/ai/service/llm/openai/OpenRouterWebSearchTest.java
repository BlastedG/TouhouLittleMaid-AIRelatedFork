package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ErrorCode;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.OpenRouterWebSearchEngine;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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

public class OpenRouterWebSearchTest {
    private static final ResourceLocation ICON = ResourceLocation.fromNamespaceAndPath("touhou_little_maid", "textures/test.png");

    @Before
    public void clearCache() {
        LLMOpenAIClient.clearOpenRouterNativeSearchCacheForTest();
    }

    private static LLMOpenAISite openRouterSite() {
        return new LLMOpenAISite(
                "openrouter",
                ICON,
                "https://openrouter.ai/api/v1/chat/completions",
                true,
                "secret",
                false,
                true,
                false,
                Map.of(),
                List.of(
                        new LLMOpenAISite.ModelEntry("google/gemini-3-flash-preview", true),
                        new LLMOpenAISite.ModelEntry("deepseek/deepseek-v4.1-flash", false)
                )
        );
    }

    private static JsonObject serialize(ChatCompletion completion) {
        return JsonParser.parseString(LLMClient.GSON.toJson(completion)).getAsJsonObject();
    }

    private static JsonObject firstWebPlugin(JsonObject serialized) {
        assertTrue(serialized.has("plugins"));
        JsonArray plugins = serialized.getAsJsonArray("plugins");
        assertEquals(1, plugins.size());
        return plugins.get(0).getAsJsonObject();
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
    public void prefersOpenRouterNativeEngineDetectsGeminiModelsOnly() {
        assertTrue(WebSearchProvider.prefersOpenRouterNativeEngine("google/gemini-3-flash-preview"));
        assertTrue(WebSearchProvider.prefersOpenRouterNativeEngine("google/gemini-3.1-flash-lite"));
        assertTrue(WebSearchProvider.prefersOpenRouterNativeEngine("google/gemini-2.5-flash:free"));
        assertTrue(WebSearchProvider.prefersOpenRouterNativeEngine("google/gemini-3-flash:online"));
        assertTrue(WebSearchProvider.prefersOpenRouterNativeEngine("gemini-2.5-pro"));
        assertTrue(WebSearchProvider.prefersOpenRouterNativeEngine("  GOOGLE/Gemini-3-Pro  "));

        assertFalse(WebSearchProvider.prefersOpenRouterNativeEngine("google/gemma-3-27b-it"));
        assertFalse(WebSearchProvider.prefersOpenRouterNativeEngine("openai/gpt-5.2"));
        assertFalse(WebSearchProvider.prefersOpenRouterNativeEngine("anthropic/claude-sonnet-4.6"));
        assertFalse(WebSearchProvider.prefersOpenRouterNativeEngine("deepseek/deepseek-v4.1-flash"));
        assertFalse(WebSearchProvider.prefersOpenRouterNativeEngine("xiaomi/mimo-v2-flash"));
        assertFalse(WebSearchProvider.prefersOpenRouterNativeEngine(""));
        assertFalse(WebSearchProvider.prefersOpenRouterNativeEngine(null));
    }

    @Test
    public void applyWebSearchSerializesConfiguredOpenRouterEngine() {
        LLMOpenAISite site = openRouterSite();

        TestClient autoClient = new TestClient(site, OpenRouterWebSearchEngine.AUTO);
        RecordingCallback geminiAutoCb = new RecordingCallback("google/gemini-3-flash-preview");
        ChatCompletion geminiAutoReq = ChatCompletion.create();
        autoClient.applyWebSearch(geminiAutoReq, "google/gemini-3-flash-preview", geminiAutoCb);
        JsonObject geminiAutoPlugin = firstWebPlugin(serialize(geminiAutoReq));
        assertEquals("web", geminiAutoPlugin.get("id").getAsString());
        assertEquals("native", geminiAutoPlugin.get("engine").getAsString());
        assertTrue(geminiAutoCb.wasLastRequestOpenRouterNativeWebSearch());

        RecordingCallback deepseekAutoCb = new RecordingCallback("deepseek/deepseek-v4.1-flash");
        ChatCompletion deepseekAutoReq = ChatCompletion.create();
        autoClient.applyWebSearch(deepseekAutoReq, "deepseek/deepseek-v4.1-flash", deepseekAutoCb);
        JsonObject deepseekAutoPlugin = firstWebPlugin(serialize(deepseekAutoReq));
        assertEquals("web", deepseekAutoPlugin.get("id").getAsString());
        assertFalse(deepseekAutoPlugin.has("engine"));
        assertFalse(deepseekAutoCb.wasLastRequestOpenRouterNativeWebSearch());

        TestClient nativeClient = new TestClient(site, OpenRouterWebSearchEngine.NATIVE);
        RecordingCallback deepseekNativeCb = new RecordingCallback("deepseek/deepseek-v4.1-flash");
        ChatCompletion deepseekNativeReq = ChatCompletion.create();
        nativeClient.applyWebSearch(deepseekNativeReq, "deepseek/deepseek-v4.1-flash", deepseekNativeCb);
        JsonObject deepseekNativePlugin = firstWebPlugin(serialize(deepseekNativeReq));
        assertEquals("native", deepseekNativePlugin.get("engine").getAsString());
        assertTrue(deepseekNativeCb.wasLastRequestOpenRouterNativeWebSearch());

        for (OpenRouterWebSearchEngine pinned : List.of(
                OpenRouterWebSearchEngine.PARALLEL,
                OpenRouterWebSearchEngine.EXA,
                OpenRouterWebSearchEngine.FIRECRAWL
        )) {
            TestClient pinnedClient = new TestClient(site, pinned);
            RecordingCallback cb = new RecordingCallback("google/gemini-3-flash-preview");
            ChatCompletion req = ChatCompletion.create();
            pinnedClient.applyWebSearch(req, "google/gemini-3-flash-preview", cb);
            JsonObject plugin = firstWebPlugin(serialize(req));
            assertEquals(pinned.wire(), plugin.get("engine").getAsString());
            assertFalse(cb.wasLastRequestOpenRouterNativeWebSearch());
        }
    }

    @Test
    public void nativeRejectionFallsBackToDefaultAndCachesAfterSuccess() {
        for (int status : new int[]{400, 404, 422}) {
            LLMOpenAIClient.clearOpenRouterNativeSearchCacheForTest();
            LLMOpenAISite site = openRouterSite();
            TestClient client = new TestClient(site, OpenRouterWebSearchEngine.AUTO);
            String model = "google/gemini-3-flash-preview";

            RecordingCallback firstCb = new RecordingCallback(model);
            client.chat(firstCb);
            assertEquals(1, client.dispatchedEngines.size());
            assertEquals("native", client.dispatchedEngines.get(0));
            assertTrue(firstCb.wasLastRequestOpenRouterNativeWebSearch());

            client.handleResult(firstCb, status, "{\"error\":{\"message\":\"Native search unsupported\"}}", null, null);
            assertEquals(2, client.dispatchedEngines.size());
            assertNull(client.dispatchedEngines.get(1));
            assertTrue(firstCb.isOpenRouterNativeWebSearchDisabledForAttempt());
            assertFalse(firstCb.wasLastRequestOpenRouterNativeWebSearch());
            assertNull(firstCb.failure.get());

            client.handleResult(firstCb, 200, successChatJson("Subject > Fact"), null, null);
            assertNotNull(firstCb.success.get());
            assertEquals("Subject > Fact", firstCb.success.get().getChatText());

            // Subsequent callback for the same (site, model) should skip native due to cache
            RecordingCallback secondCb = new RecordingCallback(model);
            client.chat(secondCb);
            assertEquals(3, client.dispatchedEngines.size());
            assertNull(client.dispatchedEngines.get(2));
            assertFalse(secondCb.wasLastRequestOpenRouterNativeWebSearch());
        }
    }

    @Test
    public void failedFallbackDoesNotPoisonNativeUnsupportedCache() {
        LLMOpenAISite site = openRouterSite();
        TestClient client = new TestClient(site, OpenRouterWebSearchEngine.AUTO);
        String model = "google/gemini-3-flash-preview";

        RecordingCallback cb = new RecordingCallback(model);
        client.chat(cb);
        assertEquals("native", client.dispatchedEngines.get(0));

        // First failure triggers fallback retry
        client.handleResult(cb, 404, "{\"error\":{\"message\":\"Not found\"}}", null, null);
        assertEquals(2, client.dispatchedEngines.size());
        assertNull(client.dispatchedEngines.get(1));

        // Second failure also returns 404 (e.g. bad model slug): surfaces error, does NOT cache
        client.handleResult(cb, 404, "{\"error\":{\"message\":\"Model not found\"}}", null, null);
        assertEquals(2, client.dispatchedEngines.size());
        assertNotNull(cb.failure.get());
        assertNull(cb.success.get());

        // Fresh callback still attempts native
        RecordingCallback nextCb = new RecordingCallback(model);
        client.chat(nextCb);
        assertEquals(3, client.dispatchedEngines.size());
        assertEquals("native", client.dispatchedEngines.get(2));
    }

    @Test
    public void rateLimitAndServerErrorsDoNotFallbackFromNativeToDefaultWebSearch() {
        for (int status : new int[]{429, 500}) {
            LLMOpenAISite site = openRouterSite();
            TestClient client = new TestClient(site, OpenRouterWebSearchEngine.AUTO);
            RecordingCallback cb = new RecordingCallback("google/gemini-3-flash-preview");

            client.chat(cb);
            assertEquals(1, client.dispatchedEngines.size());
            assertEquals("native", client.dispatchedEngines.get(0));

            client.handleResult(cb, status, "{\"error\":{\"message\":\"Rate limit or upstream error\"}}", null, null);
            assertEquals(1, client.dispatchedEngines.size());
            assertFalse(cb.isOpenRouterNativeWebSearchDisabledForAttempt());
            assertNotNull(cb.failure.get());
            assertEquals(ErrorCode.REQUEST_RECEIVED_ERROR, cb.failureStatusCode.get());
            assertTrue(cb.failure.get().getMessage().contains("HTTP Error Code: " + status));
        }
    }

    private static final class RecordingCallback extends LLMCallback {
        private final String model;
        private final AtomicReference<ResponseChat> success = new AtomicReference<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicInteger failureStatusCode = new AtomicInteger();

        private RecordingCallback(String model) {
            super(new MaidAIChatManager(null), List.of(), true);
            this.model = model;
        }

        @Override
        public boolean needWebSearch() {
            return true;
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
        private final OpenRouterWebSearchEngine configuredEngine;
        private final List<String> dispatchedEngines = new ArrayList<>();

        private TestClient(LLMOpenAISite site, OpenRouterWebSearchEngine configuredEngine) {
            super(HttpClient.newHttpClient(), site);
            this.configuredEngine = configuredEngine;
        }

        @Override
        protected OpenRouterWebSearchEngine getOpenRouterWebSearchEngine() {
            return this.configuredEngine;
        }

        @Override
        public boolean shouldStopChat(@Nullable EntityMaid maid) {
            return false;
        }

        @Override
        public void chat(LLMCallback callback) {
            String model = callback.resolveEffectiveModel(this.site, "");
            ChatCompletion completion = ChatCompletion.create().model(model);
            this.applyWebSearch(completion, model, callback);
            JsonObject serialized = serialize(completion);
            JsonObject plugin = firstWebPlugin(serialized);
            this.dispatchedEngines.add(plugin.has("engine") ? plugin.get("engine").getAsString() : null);
        }
    }
}
