package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ChatCompletionResponse;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Message;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class OpenAIStreamAccumulatorTest {
    private static final Gson GSON = new Gson();

    @Test
    public void reassemblesStandardTextAndUsage() {
        OpenAIStreamAccumulator acc = new OpenAIStreamAccumulator(null);

        assertFalse(acc.acceptLine("data: {\"id\":\"chatcmpl-1\",\"created\":123,\"model\":\"gpt-4o\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"Hello \"}}]}"));
        assertFalse(acc.acceptLine(""));
        assertFalse(acc.acceptLine("data: {\"id\":\"chatcmpl-1\",\"model\":\"gpt-4o\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"world!\"},\"finish_reason\":\"stop\"}]}"));
        assertFalse(acc.acceptLine("data: {\"id\":\"chatcmpl-1\",\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}"));
        assertTrue(acc.acceptLine("data: [DONE]"));

        assertTrue(acc.sawAnySseEvent());
        assertTrue(acc.sawAnyDataChunk());
        assertTrue(acc.isDone());

        ChatCompletionResponse parsed = GSON.fromJson(acc.toResponseJson(), ChatCompletionResponse.class);
        assertNotNull(parsed);
        assertEquals("chatcmpl-1", parsed.getId());
        assertEquals("gpt-4o", parsed.getModel());
        assertEquals("stop", parsed.getFirstChoiceRef().getFinishReason());
        assertEquals("Hello world!", parsed.getFirstChoice().getContent());
        assertEquals(15, parsed.getUsage().getTotalTokens());
    }

    @Test
    public void reassemblesReasoningContentAndIgnoresSseComments() {
        StringBuilder streamedReasoning = new StringBuilder();
        OpenAIStreamAccumulator acc = new OpenAIStreamAccumulator(streamedReasoning::append);

        assertFalse(acc.acceptLine(": OPENROUTER PROCESSING"));
        assertTrue(acc.sawAnySseEvent());
        assertFalse(acc.sawAnyDataChunk());

        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"reasoning_content\":\"Step 1: \"}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"reasoning_content\":\"check chest\"}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Done!\"}}]}");
        acc.acceptLine("data: [DONE]");

        assertEquals("Step 1: check chest", streamedReasoning.toString());

        ChatCompletionResponse parsed = GSON.fromJson(acc.toResponseJson(), ChatCompletionResponse.class);
        Message msg = parsed.getFirstChoice();
        assertNotNull(msg);
        assertEquals("Step 1: check chest", msg.getReasoningContent());
        assertEquals("Done!", msg.getContent());
    }

    @Test
    public void mergesOpenRouterReasoningStringAndReasoningDetails() {
        StringBuilder streamedReasoning = new StringBuilder();
        OpenAIStreamAccumulator acc = new OpenAIStreamAccumulator(streamedReasoning::append);

        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"reasoning\":\"Thinking... \",\"reasoning_details\":[{\"type\":\"reasoning.text\",\"index\":0,\"id\":\"r1\",\"text\":\"Thinking... \"}]}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"reasoning\":\"done.\",\"reasoning_details\":[{\"type\":\"reasoning.text\",\"index\":0,\"text\":\"done.\",\"signature\":\"sig-123\"},{\"type\":\"reasoning.encrypted\",\"index\":1,\"data\":\"enc-abc\"}]}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Final reply\"},\"finish_reason\":\"stop\"}]}");
        acc.acceptLine("data: [DONE]");

        assertEquals("Thinking... done.", streamedReasoning.toString());

        ChatCompletionResponse parsed = GSON.fromJson(acc.toResponseJson(), ChatCompletionResponse.class);
        Message msg = parsed.getFirstChoice();
        assertNotNull(msg);
        assertEquals("Final reply", msg.getContent());
        assertNotNull(msg.getReasoningDetails());

        JsonArray details = msg.getReasoningDetails().getAsJsonArray();
        assertEquals(2, details.size());
        JsonObject first = details.get(0).getAsJsonObject();
        assertEquals("Thinking... done.", first.get("text").getAsString());
        assertEquals("sig-123", first.get("signature").getAsString());
        JsonObject second = details.get(1).getAsJsonObject();
        assertEquals("enc-abc", second.get("data").getAsString());
    }

    @Test
    public void extractsSplitInlineThinkTagsWithoutCorruptingContent() {
        StringBuilder streamedReasoning = new StringBuilder();
        OpenAIStreamAccumulator acc = new OpenAIStreamAccumulator(streamedReasoning::append);

        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"<thi\"}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"nk>internal \"}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"thought</th\"}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"ink>\\nVisible answer\"}}]}");
        acc.acceptLine("data: [DONE]");

        assertEquals("internal thought", streamedReasoning.toString());

        ChatCompletionResponse parsed = GSON.fromJson(acc.toResponseJson(), ChatCompletionResponse.class);
        assertEquals("Visible answer", parsed.getFirstChoice().getContent());
    }

    @Test
    public void reassemblesMultiToolCallsAndExtraContent() {
        OpenAIStreamAccumulator acc = new OpenAIStreamAccumulator(null);

        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"extra_content\":{\"google\":{\"thought_signature\":\"sig1\"}},\"function\":{\"name\":\"search_\",\"arguments\":\"{\\\"q\\\":\"}}]}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"name\":\"items\",\"arguments\":\"\\\"iron\\\"}\"}}]}}]}");
        acc.acceptLine("data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":1,\"id\":\"call_2\",\"type\":\"function\",\"function\":{\"name\":\"get_pos\",\"arguments\":\"{}\"}}]},\"finish_reason\":\"tool_calls\"}]}");
        acc.acceptLine("data: [DONE]");

        ChatCompletionResponse parsed = GSON.fromJson(acc.toResponseJson(), ChatCompletionResponse.class);
        Message msg = parsed.getFirstChoice();
        assertNotNull(msg);
        assertTrue(msg.hasToolCall());
        List<ToolCall> calls = msg.getToolCalls();
        assertEquals(2, calls.size());

        assertEquals("call_1", calls.get(0).getId());
        assertEquals("search_items", calls.get(0).getFunction().getName());
        assertEquals("{\"q\":\"iron\"}", calls.get(0).getFunction().getArguments());
        assertEquals("sig1", calls.get(0).getExtraContent().getAsJsonObject()
                .getAsJsonObject("google").get("thought_signature").getAsString());

        assertEquals("call_2", calls.get(1).getId());
        assertEquals("get_pos", calls.get(1).getFunction().getName());
        assertEquals("{}", calls.get(1).getFunction().getArguments());
    }

    @Test
    public void preservesMidStreamErrorAndEmptyStreamFlags() {
        OpenAIStreamAccumulator emptyAcc = new OpenAIStreamAccumulator(null);
        emptyAcc.acceptLine(": keepalive");
        assertTrue(emptyAcc.sawAnySseEvent());
        assertFalse(emptyAcc.sawAnyDataChunk());

        OpenAIStreamAccumulator errorAcc = new OpenAIStreamAccumulator(null);
        errorAcc.acceptLine("data: {\"error\":{\"message\":\"upstream overloaded\",\"code\":503}}");
        JsonObject root = JsonParser.parseString(errorAcc.toResponseJson()).getAsJsonObject();
        assertTrue(root.has("error"));
        assertFalse(root.has("choices"));
        assertEquals("upstream overloaded", root.getAsJsonObject("error").get("message").getAsString());
    }
}
