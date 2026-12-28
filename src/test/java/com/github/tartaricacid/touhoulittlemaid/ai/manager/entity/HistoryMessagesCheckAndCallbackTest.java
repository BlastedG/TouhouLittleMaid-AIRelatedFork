package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.FunctionToolCall;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HistoryMessagesCheckAndCallbackTest {
    private static ToolCall toolCall(String id, String name, String args) {
        return new ToolCall(id, new FunctionToolCall(name, args), null);
    }

    @Test
    public void removesLeadingAndMidConversationOrphanToolMessages() {
        List<LLMMessage> messages = new ArrayList<>(List.of(
                new LLMMessage(Role.SYSTEM, "sys", 0L),
                new LLMMessage(Role.TOOL, "leading orphan", 1L, null, "call_0"),
                new LLMMessage(Role.USER, "hi", 2L),
                new LLMMessage(Role.ASSISTANT, "hello", 3L),
                new LLMMessage(Role.TOOL, "mid orphan", 4L, null, "call_x"),
                new LLMMessage(Role.USER, "next", 5L)
        ));

        HistoryMessagesCheck.checkMessages(messages);

        assertEquals(4, messages.size());
        assertEquals(Role.SYSTEM, messages.get(0).role());
        assertEquals(Role.USER, messages.get(1).role());
        assertEquals(Role.ASSISTANT, messages.get(2).role());
        assertEquals(Role.USER, messages.get(3).role());
    }

    @Test
    public void filtersExtraAndDuplicateToolResponsesForValidBatch() {
        List<ToolCall> calls = List.of(
                toolCall("call_1", "get_time", "{}"),
                toolCall("call_2", "get_weather", "{}")
        );
        List<LLMMessage> messages = new ArrayList<>(List.of(
                new LLMMessage(Role.SYSTEM, "sys", 0L),
                new LLMMessage(Role.USER, "status?", 1L),
                new LLMMessage(Role.ASSISTANT, "", 2L, calls, null),
                new LLMMessage(Role.TOOL, "noon", 3L, null, "call_1"),
                new LLMMessage(Role.TOOL, "stray", 4L, null, "call_unknown"),
                new LLMMessage(Role.TOOL, "dup noon", 5L, null, "call_1"),
                new LLMMessage(Role.TOOL, "sunny", 6L, null, "call_2"),
                new LLMMessage(Role.ASSISTANT, "It is sunny noon.", 7L)
        ));

        HistoryMessagesCheck.checkMessages(messages);

        assertEquals(6, messages.size());
        assertEquals(Role.ASSISTANT, messages.get(2).role());
        assertEquals(2, messages.get(2).toolCalls().size());
        assertEquals("call_1", messages.get(3).toolCallId());
        assertEquals("noon", messages.get(3).message());
        assertEquals("call_2", messages.get(4).toolCallId());
        assertEquals("sunny", messages.get(4).message());
        assertEquals("It is sunny noon.", messages.get(5).message());
    }

    @Test
    public void dropsBlankUnpairedAssistantAndKeepsNonBlankTextWithoutToolCalls() {
        List<LLMMessage> messages = new ArrayList<>(List.of(
                new LLMMessage(Role.SYSTEM, "sys", 0L),
                new LLMMessage(Role.USER, "first", 1L),
                new LLMMessage(Role.ASSISTANT, "", 2L, List.of(toolCall("c1", "a", "{}"), toolCall("c2", "b", "{}")), null),
                new LLMMessage(Role.TOOL, "only c1", 3L, null, "c1"),
                new LLMMessage(Role.USER, "second", 4L),
                new LLMMessage(Role.ASSISTANT, "Checking now.", 5L, List.of(toolCall("c3", "c", "{}")), null),
                new LLMMessage(Role.USER, "third", 6L)
        ));

        HistoryMessagesCheck.checkMessages(messages);

        assertEquals(4, messages.size());
        assertEquals(Role.SYSTEM, messages.get(0).role());
        assertEquals(Role.USER, messages.get(1).role());
        assertEquals("first\n\nsecond", messages.get(1).message());
        assertEquals(Role.ASSISTANT, messages.get(2).role());
        assertEquals("Checking now.", messages.get(2).message());
        assertNull(messages.get(2).toolCalls());
        assertEquals(Role.USER, messages.get(3).role());
        assertEquals("third", messages.get(3).message());
    }

    @Test
    public void insertsSelfTalkBridgesAndMergesConsecutiveUsers() {
        List<LLMMessage> messages = new ArrayList<>(List.of(
                new LLMMessage(Role.SYSTEM, "sys", 0L),
                new LLMMessage(Role.ASSISTANT, "Quiet morning.", 1L),
                new LLMMessage(Role.ASSISTANT, "Maybe I should tidy up.", 2L),
                new LLMMessage(Role.USER, "Hi", 3L),
                new LLMMessage(Role.USER, "How are you?", 4L)
        ));

        HistoryMessagesCheck.checkMessages(messages);

        assertEquals(6, messages.size());
        assertEquals(Role.USER, messages.get(1).role());
        assertEquals(HistoryMessagesCheck.SELF_TALK_USER_BRIDGE, messages.get(1).message());
        assertEquals(Role.ASSISTANT, messages.get(2).role());
        assertEquals(Role.USER, messages.get(3).role());
        assertEquals(HistoryMessagesCheck.SELF_TALK_USER_BRIDGE, messages.get(3).message());
        assertEquals(Role.ASSISTANT, messages.get(4).role());
        assertEquals(Role.USER, messages.get(5).role());
        assertEquals("Hi\n\nHow are you?", messages.get(5).message());
    }

    @Test
    public void stripsNarrativeActionsForTtsWithoutTouchingLiteralAsterisks() {
        assertEquals("Hello", MaidAIChatManager.stripNarrativeActionsForTts("*smiles* Hello *waves*"));
        assertEquals("", MaidAIChatManager.stripNarrativeActionsForTts("*nods silently*"));
        assertEquals("2 * 3 * 4", MaidAIChatManager.stripNarrativeActionsForTts("2 * 3 * 4"));
        assertEquals("", MaidAIChatManager.stripNarrativeActionsForTts(null));
        assertEquals("", MaidAIChatManager.stripNarrativeActionsForTts("   "));
    }

    @Test
    public void dedupToolCallsFiltersInvalidAndDuplicateEntries() {
        List<ToolCall> raw = Arrays.asList(
                null,
                new ToolCall("blank_fn", null, null),
                new ToolCall("", new FunctionToolCall("valid_name", "{}"), null),
                new ToolCall("blank_name", new FunctionToolCall("   ", "{}"), null),
                toolCall("id_1", "search", "{\"q\": \"iron\"}"),
                toolCall("id_2", "search", "{\"q\":\"iron\"}"),
                toolCall("id_3", "move", "{}")
        );

        List<ToolCall> deduped = LLMCallback.dedupToolCalls(raw);

        assertEquals(2, deduped.size());
        assertEquals("id_1", deduped.get(0).getId());
        assertEquals("id_3", deduped.get(1).getId());
        assertTrue(LLMCallback.dedupToolCalls(null).isEmpty());
    }
}
