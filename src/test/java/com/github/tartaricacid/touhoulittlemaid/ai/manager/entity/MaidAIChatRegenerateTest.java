package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.FunctionToolCall;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.github.tartaricacid.touhoulittlemaid.util.CappedQueue;
import com.google.common.collect.Lists;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MaidAIChatRegenerateTest {
    private static LLMMessage user(String text) {
        return new LLMMessage(Role.USER, text, 1L);
    }

    private static LLMMessage assistant(String text) {
        return new LLMMessage(Role.ASSISTANT, text, 2L);
    }

    private static LLMMessage assistantToolCall(String id, String name) {
        ToolCall call = new ToolCall(id, new FunctionToolCall(name, "{}"));
        return new LLMMessage(Role.ASSISTANT, "", 2L, List.of(call), null);
    }

    private static LLMMessage tool(String id, String result) {
        return new LLMMessage(Role.TOOL, result, 3L, null, id);
    }

    private static List<String> toChronologicalTexts(CappedQueue<LLMMessage> queue) {
        List<LLMMessage> messages = Lists.newArrayList();
        MaidAIChatManager.appendHistoryMessages(messages, queue, false);
        return messages.stream().map(m -> m.role().getId() + ":" + m.message()).toList();
    }

    @Test
    public void emptyHistoryReturnsNullAndHasNoUserHistory() {
        CappedQueue<LLMMessage> history = new CappedQueue<>(16);

        assertFalse(MaidAIChatData.hasUserHistory(history));
        assertNull(MaidAIChatData.rewindHistoryToLastUser(history));
        assertTrue(history.isEmpty());
    }

    @Test
    public void nonUserOnlyHistoryIsPreservedWithoutDeletion() {
        CappedQueue<LLMMessage> history = new CappedQueue<>(16);
        history.add(assistant("self talk"));
        history.add(assistantToolCall("call_1", "look"));
        history.add(tool("call_1", "ok"));

        assertFalse(MaidAIChatData.hasUserHistory(history));
        assertNull(MaidAIChatData.rewindHistoryToLastUser(history));
        assertEquals(
                List.of("assistant:self talk", "assistant:", "tool:ok"),
                toChronologicalTexts(history)
        );
    }

    @Test
    public void lastMessageIsUserDeletesNothing() {
        CappedQueue<LLMMessage> history = new CappedQueue<>(16);
        history.add(user("hello"));
        history.add(assistant("hi there"));
        history.add(user("retry me"));

        assertTrue(MaidAIChatData.hasUserHistory(history));
        LLMMessage lastUser = MaidAIChatData.rewindHistoryToLastUser(history);
        assertNotNull(lastUser);
        assertEquals("retry me", lastUser.message());
        assertEquals(
                List.of("user:hello", "assistant:hi there", "user:retry me"),
                toChronologicalTexts(history)
        );
    }

    @Test
    public void lastMessageIsAssistantDeletesTrailingAssistant() {
        CappedQueue<LLMMessage> history = new CappedQueue<>(16);
        history.add(user("hello"));
        history.add(assistant("hi there"));
        history.add(user("how are you"));
        history.add(assistant("old reply"));

        LLMMessage lastUser = MaidAIChatData.rewindHistoryToLastUser(history);
        assertNotNull(lastUser);
        assertEquals("how are you", lastUser.message());
        assertEquals(
                List.of("user:hello", "assistant:hi there", "user:how are you"),
                toChronologicalTexts(history)
        );
    }

    @Test
    public void trailingToolCallsAndFinalAssistantAreDeletedUntilLastUser() {
        CappedQueue<LLMMessage> history = new CappedQueue<>(16);
        history.add(user("hello"));
        history.add(assistant("hi"));
        history.add(user("check surroundings"));
        history.add(assistantToolCall("c1", "scan"));
        history.add(tool("c1", "zombie"));
        history.add(assistantToolCall("c2", "memory"));
        history.add(tool("c2", "saved"));
        history.add(assistant("done"));

        LLMMessage lastUser = MaidAIChatData.rewindHistoryToLastUser(history);
        assertNotNull(lastUser);
        assertEquals("check surroundings", lastUser.message());
        assertEquals(
                List.of("user:hello", "assistant:hi", "user:check surroundings"),
                toChronologicalTexts(history)
        );
    }

    @Test
    public void interruptedToolTurnDeletesTrailingToolEntriesUntilLastUser() {
        CappedQueue<LLMMessage> history = new CappedQueue<>(16);
        history.add(user("hello"));
        history.add(assistant("hi"));
        history.add(user("search"));
        history.add(assistantToolCall("c1", "web_search"));
        history.add(tool("c1", "result"));

        LLMMessage lastUser = MaidAIChatData.rewindHistoryToLastUser(history);
        assertNotNull(lastUser);
        assertEquals("search", lastUser.message());
        assertEquals(
                List.of("user:hello", "assistant:hi", "user:search"),
                toChronologicalTexts(history)
        );
    }

    @Test
    public void consecutiveUserMessagesPreserveEarlierUserMessages() {
        CappedQueue<LLMMessage> history = new CappedQueue<>(16);
        history.add(user("first"));
        history.add(user("second"));
        history.add(assistant("reply"));

        LLMMessage lastUser = MaidAIChatData.rewindHistoryToLastUser(history);
        assertNotNull(lastUser);
        assertEquals("second", lastUser.message());
        assertEquals(
                List.of("user:first", "user:second"),
                toChronologicalTexts(history)
        );
    }

    @Test
    public void appendHistoryMessagesRespectsSkipNewestHistoryFlag() {
        CappedQueue<LLMMessage> empty = new CappedQueue<>(16);
        List<LLMMessage> emptyOut = Lists.newArrayList();
        MaidAIChatManager.appendHistoryMessages(emptyOut, empty, true);
        assertTrue(emptyOut.isEmpty());

        CappedQueue<LLMMessage> single = new CappedQueue<>(16);
        single.add(user("only"));
        List<LLMMessage> singleSkipped = Lists.newArrayList();
        MaidAIChatManager.appendHistoryMessages(singleSkipped, single, true);
        assertTrue(singleSkipped.isEmpty());

        CappedQueue<LLMMessage> multi = new CappedQueue<>(16);
        multi.add(user("u1"));
        multi.add(assistant("a1"));
        multi.add(user("u2"));
        List<LLMMessage> multiSkipped = Lists.newArrayList();
        MaidAIChatManager.appendHistoryMessages(multiSkipped, multi, true);
        assertEquals(
                List.of("u1", "a1"),
                multiSkipped.stream().map(LLMMessage::message).toList()
        );

        List<LLMMessage> multiFull = Lists.newArrayList();
        MaidAIChatManager.appendHistoryMessages(multiFull, multi, false);
        assertEquals(
                List.of("u1", "a1", "u2"),
                multiFull.stream().map(LLMMessage::message).toList()
        );
    }

    @Test
    public void removeContextStripsLegacyContextBlockBeforeResend() {
        String storedWithContext = "<context>\nnearby_entities: Cow\n</context>\nWhat is nearby?";
        assertEquals("What is nearby?", UserPromptContexts.removeContext(storedWithContext));
        assertEquals("Plain message", UserPromptContexts.removeContext("Plain message"));
    }
}
