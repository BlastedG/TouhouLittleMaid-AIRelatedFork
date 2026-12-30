package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ApproachEntityTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ContainerTransferTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.EquipItemTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.GiveItemTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ManageMemoryTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.QueryGameContextTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.SwitchSitTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.response.ResponseChat;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.Message;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.world.entity.LivingEntity;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.net.http.HttpRequest;
import java.util.List;
import java.util.UUID;

/**
 * Callback for one turn in a maid-to-maid banter conversation.
 */
public class BanterCallback extends SelfTalkCallback {
    private static final int MAX_BANTER_TOOL_TURNS = 3;

    private final UUID ownerUuid;
    private final long sessionId;
    private final EntityMaid partner;
    private final int turnIndex;
    private final int totalTurns;
    private final @Nullable String historyUserEntry;
    private final List<String> performedActions = Lists.newArrayList();
    private boolean historyUserRecorded = false;

    public BanterCallback(
            MaidAIChatManager chatManager,
            List<LLMMessage> messages,
            String targetModel,
            UUID ownerUuid,
            long sessionId,
            EntityMaid partner,
            int turnIndex,
            int totalTurns,
            @Nullable String historyUserEntry
    ) {
        super(chatManager, messages, targetModel, turnIndex == 1);
        this.ownerUuid = ownerUuid;
        this.sessionId = sessionId;
        this.partner = partner;
        this.turnIndex = turnIndex;
        this.totalTurns = totalTurns;
        this.historyUserEntry = historyUserEntry;
    }

    public EntityMaid getPartner() {
        return this.partner;
    }

    public synchronized void recordPerformedAction(String actionSummary) {
        if (StringUtils.isNotBlank(actionSummary) && !this.performedActions.contains(actionSummary)) {
            this.performedActions.add(actionSummary);
        }
    }

    public synchronized List<String> getPerformedActions() {
        return List.copyOf(this.performedActions);
    }

    @Override
    protected int getMaxToolTurnCount() {
        return MAX_BANTER_TOOL_TURNS;
    }

    @Override
    public boolean allowTool(String toolId) {
        if (ManageMemoryTool.TOOL_ID.equals(toolId)) {
            return true;
        }
        if (!AIConfig.SELF_TALK_BANTER_TOOLS_ENABLED.get()) {
            return false;
        }
        return GiveItemTool.TOOL_ID.equals(toolId)
               || ApproachEntityTool.TOOL_ID.equals(toolId)
               || SwitchSitTool.TOOL_ID.equals(toolId)
               || EquipItemTool.TOOL_ID.equals(toolId)
               || ContainerTransferTool.TOOL_ID.equals(toolId)
               || QueryGameContextTool.TOOL_ID.equals(toolId);
    }

    @Override
    @Nullable
    protected LivingEntity getEmoteLookTarget() {
        return (this.partner != null && this.partner.isAlive()) ? this.partner : super.getEmoteLookTarget();
    }

    @Override
    public void onFunctionCall(Message choice, LLMClient client) {
        if (choice.getToolCalls() != null && !choice.getToolCalls().isEmpty()) {
            this.recordHistoryUserIfNeeded();
        }
        super.onFunctionCall(choice, client);
    }

    @Override
    public void onSuccess(ResponseChat responseChat) {
        String chatText = responseChat.getChatText();
        String ttsText = responseChat.getTtsText();
        if (chatText.isBlank() || ttsText.isBlank()) {
            super.onSuccess(responseChat);
            return;
        }
        this.recordHistoryUserIfNeeded();
        List<String> actions = this.getPerformedActions();
        super.onSuccess(responseChat);
        this.runOnServerThread(() -> MaidSelfTalkManager.onBanterTurnCompleted(
                this.ownerUuid, this.sessionId, this.maid, this.partner, this.turnIndex, this.totalTurns, chatText, actions
        ));
    }

    @Override
    public void onFailure(HttpRequest request, Throwable throwable, int errorCode) {
        super.onFailure(request, throwable, errorCode);
        MaidSelfTalkManager.abortBanterSession(this.ownerUuid, this.sessionId);
    }

    private synchronized void recordHistoryUserIfNeeded() {
        if (!this.historyUserRecorded && StringUtils.isNotBlank(this.historyUserEntry)) {
            this.historyUserRecorded = true;
            this.chatManager.addUserHistory(this.historyUserEntry);
        }
    }
}
