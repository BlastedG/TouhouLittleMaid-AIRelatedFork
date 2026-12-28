package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.google.common.collect.Sets;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.Set;

public class HistoryMessagesCheck {
    public static final String SELF_TALK_USER_BRIDGE = "[Narrator: Some time passed without dialogue, and you spoke on your own.]";

    /**
     * 在发送给 LLM 之前，清理消息列表中不合法的 tool 相关消息。
     * <p>
     * 处理两种情况：
     * <ol>
     *   <li>对话区开头出现孤儿 TOOL 消息（缺少前置的 ASSISTANT tool_call）</li>
     *   <li>ASSISTANT 消息携带了 tool_calls，但后续缺少全部对应的 TOOL 结果消息</li>
     * </ol>
     * 历史压缩、网络异常等都可能产生上述不配对的情况，大多数 LLM API 遇到后会报错。
     */
    public static void checkMessages(List<LLMMessage> messages) {
        if (messages.size() <= 1) {
            return;
        }

        // 先跳过开头连续的 SYSTEM 消息，定位到"对话区"的起始位置
        int systemCount = 0;
        while (systemCount < messages.size() && messages.get(systemCount).role() == Role.SYSTEM) {
            systemCount++;
        }
        // 全都是 SYSTEM 消息，没有需要过滤的对话内容
        if (systemCount >= messages.size()) {
            return;
        }

        // 直接在对话区视图上原地清理，避免正常路径下的额外列表与流分配
        List<LLMMessage> conversation = messages.subList(systemCount, messages.size());

        // 清理孤儿 TOOL 消息及不完整的 tool call 配对
        removeUnpairedToolCalls(conversation);
        // 补齐连续自主发言轮次间的 USER 桥接消息，保持角色交替合法
        insertSelfTalkBridges(conversation);
        // 合并连续的 USER 消息，确保角色严格交替
        mergeConsecutiveUserMessages(conversation);
    }

    /**
     * 在发送给严格要求 USER/ASSISTANT 交替的接口前，为自主发言产生的连续 ASSISTANT 消息或开头的 ASSISTANT 消息插入合成 USER 桥接。
     */
    private static void insertSelfTalkBridges(List<LLMMessage> conversation) {
        int i = 0;
        while (i < conversation.size()) {
            LLMMessage msg = conversation.get(i);
            if (msg.role() == Role.ASSISTANT) {
                boolean needBridge = i == 0;
                if (!needBridge) {
                    LLMMessage prev = conversation.get(i - 1);
                    needBridge = prev.role() == Role.ASSISTANT
                                 && (prev.toolCalls() == null || prev.toolCalls().isEmpty());
                }
                if (needBridge) {
                    conversation.add(i, new LLMMessage(Role.USER, SELF_TALK_USER_BRIDGE, msg.gameTime()));
                    i += 2;
                    continue;
                }
            }
            i++;
        }
    }

    private static void mergeConsecutiveUserMessages(List<LLMMessage> conversation) {
        int i = 0;
        while (i + 1 < conversation.size()) {
            LLMMessage current = conversation.get(i);
            LLMMessage next = conversation.get(i + 1);
            if (current.role() == Role.USER && next.role() == Role.USER) {
                String mergedText;
                if (StringUtils.isBlank(current.message())) {
                    mergedText = StringUtils.defaultString(next.message());
                } else if (StringUtils.isBlank(next.message())) {
                    mergedText = current.message();
                } else {
                    mergedText = current.message() + "\n\n" + next.message();
                }
                conversation.set(i, new LLMMessage(Role.USER, mergedText, next.gameTime()));
                conversation.remove(i + 1);
                continue;
            }
            i++;
        }
    }

    /**
     * 扫描对话列表，移除不完整的 tool call 配对。
     * <p>
     * 如果某条 ASSISTANT 消息携带了 tool_calls，但紧随其后的 TOOL 消息
     * 未能覆盖所有 tool_call id，则将该 ASSISTANT 的 tool_calls 剥离
     * （保留其文本内容），并删除其后所有孤儿 TOOL 消息。
     */
    private static void removeUnpairedToolCalls(List<LLMMessage> conversation) {
        int i = 0;
        while (i < conversation.size()) {
            LLMMessage msg = conversation.get(i);
            // 任意位置的孤儿 TOOL 消息（未紧跟有效 ASSISTANT+tool_calls）都必须移除
            if (msg.role() == Role.TOOL) {
                conversation.remove(i);
                continue;
            }
            if (msg.role() != Role.ASSISTANT || msg.toolCalls() == null || msg.toolCalls().isEmpty()) {
                i++;
                continue;
            }

            List<ToolCall> toolCalls = msg.toolCalls();
            boolean hasInvalidToolCall = false;
            Set<String> expectedIds = Sets.newHashSetWithExpectedSize(toolCalls.size());
            for (ToolCall tc : toolCalls) {
                if (tc == null || StringUtils.isBlank(tc.getId())) {
                    hasInvalidToolCall = true;
                    continue;
                }
                expectedIds.add(tc.getId());
            }

            // 扫描紧随其后的连续 TOOL 消息，原地剔除未知或重复的 toolCallId
            int toolStart = i + 1;
            int k = toolStart;
            Set<String> matchedIds = Sets.newHashSetWithExpectedSize(expectedIds.size());
            while (k < conversation.size() && conversation.get(k).role() == Role.TOOL) {
                String toolCallId = conversation.get(k).toolCallId();
                if (!hasInvalidToolCall
                    && StringUtils.isNotBlank(toolCallId)
                    && expectedIds.contains(toolCallId)
                    && matchedIds.add(toolCallId)) {
                    k++;
                } else {
                    conversation.remove(k);
                }
            }

            // 如果 TOOL 结果不能完整覆盖所有期望 id，则剥离 toolCalls 并丢弃对应 TOOL 块；若文本也为空则整条删除
            if (hasInvalidToolCall || expectedIds.isEmpty() || matchedIds.size() < expectedIds.size()) {
                if (k > toolStart) {
                    conversation.subList(toolStart, k).clear();
                }
                if (StringUtils.isBlank(msg.message())) {
                    conversation.remove(i);
                } else {
                    conversation.set(i, new LLMMessage(msg.role(), msg.message(), msg.gameTime()));
                    i++;
                }
                continue;
            }

            i = k;
        }
    }
}
