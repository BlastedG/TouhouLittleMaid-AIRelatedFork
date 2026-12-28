package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ContainerTransferTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.CraftItemTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.GiveItemTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.NavigateToTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.QueryMinecraftWikiTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.SmeltItemTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.UseSkillTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.WebSearchTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * Callback for autonomous periodic and reactive maid self-talk turns.
 */
public class SelfTalkCallback extends LLMCallback {
    private final String targetModel;
    private final boolean periodic;

    public SelfTalkCallback(MaidAIChatManager chatManager, List<LLMMessage> messages, String targetModel, boolean periodic) {
        super(chatManager, messages, false);
        this.targetModel = targetModel;
        this.periodic = periodic;
    }

    @Override
    public String resolveModel(LLMSite site, String defaultModel) {
        return StringUtils.isNotBlank(this.targetModel) ? this.targetModel : defaultModel;
    }

    @Override
    public boolean allowTool(String toolId) {
        return !UseSkillTool.TOOL_ID.equals(toolId)
               && !WebSearchTool.TOOL_ID.equals(toolId)
               && !QueryMinecraftWikiTool.TOOL_ID.equals(toolId)
               && !GiveItemTool.TOOL_ID.equals(toolId)
               && !CraftItemTool.TOOL_ID.equals(toolId)
               && !SmeltItemTool.TOOL_ID.equals(toolId)
               && !ContainerTransferTool.TOOL_ID.equals(toolId)
               && !NavigateToTool.TOOL_ID.equals(toolId);
    }

    @Override
    public void onSuccess(ResponseChat responseChat) {
        String chatText = responseChat.getChatText();
        String ttsText = responseChat.getTtsText();
        if (this.periodic && !chatText.isBlank() && !ttsText.isBlank()) {
            this.chatManager.getSelfTalkManager().onPeriodicSelfTalkSuccess();
        }
        super.onSuccess(responseChat);
    }
}

