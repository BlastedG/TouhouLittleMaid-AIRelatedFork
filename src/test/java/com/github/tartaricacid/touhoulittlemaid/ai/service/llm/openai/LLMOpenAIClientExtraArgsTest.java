package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ResponseCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Message;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.Test;

import javax.annotation.Nullable;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LLMOpenAIClientExtraArgsTest {
    private static final ResourceLocation ICON = ResourceLocation.fromNamespaceAndPath("touhou_little_maid", "textures/test.png");

    private static LLMOpenAISite site(boolean hasThinkingField, boolean usesReasoningObject) {
        return new LLMOpenAISite(
                "test-site",
                ICON,
                "https://example.invalid/v1/chat/completions",
                true,
                "secret",
                hasThinkingField,
                usesReasoningObject,
                false,
                Map.of(),
                List.of(
                        new LLMOpenAISite.ModelEntry("reasoning-model", true),
                        new LLMOpenAISite.ModelEntry("plain-model", false)
                )
        );
    }

    private static TestClient client(LLMOpenAISite site, @Nullable String effort) {
        return new TestClient(HttpClient.newHttpClient(), site, effort);
    }

    private static JsonObject serialize(ChatCompletion completion) {
        return JsonParser.parseString(LLMClient.GSON.toJson(completion)).getAsJsonObject();
    }

    private static Message messageWithContent(String content) {
        JsonObject obj = new JsonObject();
        obj.addProperty("role", "assistant");
        obj.addProperty("content", content);
        return LLMClient.GSON.fromJson(obj, Message.class);
    }

    @Test
    public void thinkingFieldFollowsGlobalEffortForSubagentsAndOmitsWhenOmitOrNonReasoning() {
        LLMOpenAISite site = site(true, false);

        JsonObject enabled = serialize(client(site, "high").extraArgs(ChatCompletion.create(), "reasoning-model", true, true));
        assertTrue(enabled.has("thinking"));
        assertEquals("enabled", enabled.getAsJsonObject("thinking").get("type").getAsString());

        JsonObject disabled = serialize(client(site, "none").extraArgs(ChatCompletion.create(), "reasoning-model", true, true));
        assertTrue(disabled.has("thinking"));
        assertEquals("disabled", disabled.getAsJsonObject("thinking").get("type").getAsString());

        JsonObject omitted = serialize(client(site, null).extraArgs(ChatCompletion.create(), "reasoning-model", true, true));
        assertFalse(omitted.has("thinking"));
        assertFalse(omitted.has("reasoning"));
        assertFalse(omitted.has("reasoning_effort"));

        JsonObject nonReasoning = serialize(client(site, "high").extraArgs(ChatCompletion.create(), "plain-model", false, true));
        assertFalse(nonReasoning.has("thinking"));
    }

    @Test
    public void reasoningObjectAppliesToSubagentsOnOpenRouterStyleSites() {
        LLMOpenAISite site = site(false, true);

        JsonObject withEffort = serialize(client(site, "high").extraArgs(ChatCompletion.create(), "reasoning-model", true, true));
        assertTrue(withEffort.has("reasoning"));
        assertEquals("high", withEffort.getAsJsonObject("reasoning").get("effort").getAsString());
        assertFalse(withEffort.has("reasoning_effort"));
        assertFalse(withEffort.has("thinking"));

        JsonObject omitted = serialize(client(site, null).extraArgs(ChatCompletion.create(), "reasoning-model", true, true));
        assertFalse(omitted.has("reasoning"));
    }

    @Test
    public void reasoningEffortAppliesToSubagentsOnStandardOpenAISites() {
        LLMOpenAISite site = site(false, false);

        JsonObject withEffort = serialize(client(site, "medium").extraArgs(ChatCompletion.create(), "reasoning-model", true, true));
        assertTrue(withEffort.has("reasoning_effort"));
        assertEquals("medium", withEffort.get("reasoning_effort").getAsString());
        assertFalse(withEffort.has("reasoning"));
        assertFalse(withEffort.has("thinking"));

        JsonObject nonReasoning = serialize(client(site, "medium").extraArgs(ChatCompletion.create(), "plain-model", false, true));
        assertFalse(nonReasoning.has("reasoning_effort"));
    }

    @Test
    public void onTextCallPreservesRawOutputForSubagentsAndSplitsForDialogue() {
        TestClient client = client(site(false, false), null);
        String contentWithDashes = "---\n- Player likes tea\n---\n- Additional notes [emote:happy]";

        AtomicReference<ResponseChat> rawCaptured = new AtomicReference<>();
        AtomicReference<Throwable> rawFailure = new AtomicReference<>();
        LLMCallback rawCallback = new LLMCallback(new MaidAIChatManager(null), List.of(), true) {
            @Override
            public void onSuccess(ResponseChat responseChat) {
                rawCaptured.set(responseChat);
            }

            @Override
            public void onFailure(@Nullable HttpRequest request, Throwable throwable, int errorCode) {
                rawFailure.set(throwable);
            }
        };
        client.onTextCall(rawCallback, messageWithContent(contentWithDashes), "stop", null);
        assertNull(rawFailure.get());
        assertNotNull(rawCaptured.get());
        assertEquals(contentWithDashes, rawCaptured.get().getChatText());

        AtomicReference<ResponseChat> dialogueCaptured = new AtomicReference<>();
        ResponseCallback<ResponseChat> dialogueCallback = new ResponseCallback<>() {
            @Override
            public void onFailure(@Nullable HttpRequest request, Throwable throwable, int errorCode) {
            }

            @Override
            public void onSuccess(ResponseChat response) {
                dialogueCaptured.set(response);
            }
        };
        client.onTextCall(dialogueCallback, messageWithContent("Hello! [emote:happy]\n---\nHello!"), "stop", null);
        assertNotNull(dialogueCaptured.get());
        assertEquals("Hello!", dialogueCaptured.get().getChatText());
        assertEquals("Hello!", dialogueCaptured.get().getTtsText());
        assertEquals("happy", dialogueCaptured.get().getEmotion());
    }

    private static final class TestClient extends LLMOpenAIClient {
        @Nullable
        private final String effort;

        private TestClient(HttpClient httpClient, LLMOpenAISite site, @Nullable String effort) {
            super(httpClient, site);
            this.effort = effort;
        }

        @Override
        @Nullable
        protected String resolveReasoningEffort(@Nullable String model) {
            return this.effort;
        }
    }
}
