package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.summary;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.FunctionToolCall;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HistorySummaryPromptsTest {
    @Test
    public void buildSummaryRequestDelimitSummaryAndHistoryWithClosingDirective() {
        String request = HistorySummaryPrompts.buildSummaryRequest(
                "- Player lives in a birch house.",
                "[USER] Hi Sakuya!\n[ASSISTANT] Good morning, master."
        );

        assertTrue(request.contains("<existing_summary>\n- Player lives in a birch house.\n</existing_summary>"));
        assertTrue(request.contains("<conversation_history>\n[USER] Hi Sakuya!\n[ASSISTANT] Good morning, master.\n</conversation_history>"));

        int historyCloseIdx = request.indexOf("</conversation_history>");
        String tail = request.substring(historyCloseIdx + "</conversation_history>".length()).trim();
        assertFalse(tail.isEmpty());
        assertTrue(tail.contains("Do not continue the conversation or speak in character"));
    }

    @Test
    public void buildSummaryEntryStripsUserContextAndPreservesTextPlusToolCallsSafely() {
        LLMMessage userMsg = new LLMMessage(Role.USER, "<context>Biome: Plains\n</context>\nLet's mine iron.", 1L);
        assertEquals("[USER] Let's mine iron.", HistorySummaryPrompts.buildSummaryEntry(userMsg));

        ToolCall validCall = new ToolCall("call_1", new FunctionToolCall("equip_item", "{}"));
        ToolCall nullFnCall = new ToolCall("call_2", null);
        LLMMessage assistantMixed = new LLMMessage(
                Role.ASSISTANT,
                "Sure, equipping now. [emote:happy]\n---\nSure, equipping now.",
                2L,
                List.of(validCall, nullFnCall),
                null
        );
        assertEquals(
                "[ASSISTANT] Sure, equipping now.\n[TOOL_CALL] equip_item",
                HistorySummaryPrompts.buildSummaryEntry(assistantMixed)
        );

        LLMMessage nullOnlyToolCall = new LLMMessage(Role.ASSISTANT, "", 3L, List.of(nullFnCall), null);
        assertEquals("", HistorySummaryPrompts.buildSummaryEntry(nullOnlyToolCall));
    }

    @Test
    public void rawResponseChatPreservesSeparatorsIndentationAndEmotes() {
        String leadingSeparator = "---\n- Fact A\n---\n- Fact B [emote:happy]\n  indented line";
        ResponseChat raw = ResponseChat.raw(leadingSeparator);

        assertEquals(leadingSeparator, raw.getChatText());
        assertEquals(leadingSeparator, raw.getTtsText());
        assertFalse(raw.hasEmote());
        assertNull(raw.getEmotion());
        assertEquals("none", raw.getMotion());
    }
}
