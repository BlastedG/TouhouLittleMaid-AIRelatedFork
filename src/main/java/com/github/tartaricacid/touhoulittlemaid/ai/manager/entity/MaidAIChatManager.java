package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ApproachEntityTool;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.GiveItemTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.summary.HistorySummaryManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.PapiReplacer;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.DefaultLLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSClient;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSConfig;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSSystemServices;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.data.ChatTokensAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleManager;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.SpawnParticlePackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.TTSClientAudioToClientPackage;
import com.github.tartaricacid.touhoulittlemaid.util.CappedQueue;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.core.lookup.StrSubstitutor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.AUTO_GEN_SETTING;

public final class MaidAIChatManager extends MaidAIChatData {
    private static final String DEEPSEEK_PLATFORM_URL = "https://platform.deepseek.com/";
    private static final Pattern NARRATIVE_ACTION_PATTERN = Pattern.compile("\\*(?!\\s)[^*\\r\\n]+?(?<!\\s)\\*");
    private static final Pattern HORIZONTAL_WHITESPACE_PATTERN = Pattern.compile("[ \\t]{2,}");
    private final HistorySummaryManager historySummaryManager;
    private final AtomicBoolean chatInFlight = new AtomicBoolean(false);
    private volatile long activeWaitingBubbleId = -1L;
    private @Nullable PendingItemDelivery pendingItemDelivery;
    private @Nullable PendingApproach pendingApproach;
    private @Nullable PendingWorkstationAction pendingWorkstationAction;
    private @Nullable PendingLeadOwner pendingLeadOwner;

    public MaidAIChatManager(EntityMaid maid) {
        super(maid);
        this.historySummaryManager = new HistorySummaryManager(this);
    }

    public boolean isChatInFlight() {
        return this.chatInFlight.get();
    }

    public boolean tryBeginChat() {
        if (this.maid == null || !this.maid.isAlive()) {
            this.chatInFlight.set(false);
            this.activeWaitingBubbleId = -1L;
        } else if (this.chatInFlight.get() && !this.historySummaryRunning) {
            long bubbleId = this.activeWaitingBubbleId;
            if (bubbleId >= 0L && this.maid.getChatBubbleManager().getChatBubble(bubbleId) == null) {
                this.chatInFlight.set(false);
                this.activeWaitingBubbleId = -1L;
            }
        }
        return this.chatInFlight.compareAndSet(false, true);
    }

    public void endChat() {
        this.activeWaitingBubbleId = -1L;
        this.chatInFlight.set(false);
    }

    public void setActiveWaitingBubbleId(long bubbleId) {
        this.activeWaitingBubbleId = bubbleId;
    }

    public void chat(String message, ChatClientInfo clientInfo, ServerPlayer sender) {
        @Nullable LLMSite site = this.resolveChatSiteOrNotify(sender);
        if (site == null) {
            return;
        }

        if (!this.tryBeginChat()) {
            return;
        }
        this.selfTalkManager.onPlayerChat();
        this.maid.getFavorabilityManager().apply(Type.CHAT_CARE);
        try {
            if (this.historySummaryManager.tryCompressBeforeChat(() -> this.tryToChat(message, clientInfo, site, true))) {
                return;
            }
            this.tryToChat(message, clientInfo, site, true);
        } catch (Throwable t) {
            this.endChat();
            throw t;
        }
    }

    public void regenerateChat(ChatClientInfo clientInfo, ServerPlayer sender) {
        @Nullable LLMSite site = this.resolveChatSiteOrNotify(sender);
        if (site == null) {
            return;
        }
        if (!this.hasUserHistory()) {
            sender.sendSystemMessage(Component.translatable("ai.touhou_little_maid.chat.regenerate.empty")
                    .withStyle(ChatFormatting.RED));
            return;
        }

        if (!this.tryBeginChat()) {
            return;
        }
        this.selfTalkManager.onPlayerChat();
        this.maid.getFavorabilityManager().apply(Type.CHAT_CARE);
        try {
            @Nullable LLMMessage lastUser = this.rewindToLastUserMessage();
            if (lastUser == null) {
                this.endChat();
                return;
            }
            String message = UserPromptContexts.removeContext(StringUtils.defaultString(lastUser.message()));
            if (StringUtils.isBlank(message)) {
                this.endChat();
                return;
            }
            if (this.historySummaryManager.tryCompressBeforeChat(() -> this.tryToRegenerateChat(message, clientInfo, site))) {
                return;
            }
            this.tryToRegenerateChat(message, clientInfo, site);
        } catch (Throwable t) {
            this.endChat();
            throw t;
        }
    }

    @Nullable
    private LLMSite resolveChatSiteOrNotify(ServerPlayer sender) {
        if (!AIConfig.LLM_ENABLED.get()) {
            sender.sendSystemMessage(Component.translatable("ai.touhou_little_maid.chat.disable")
                    .withStyle(ChatFormatting.RED));
            return null;
        }
        ChatTokensAttachment chatTokens = sender.getData(InitDataAttachment.CHAT_TOKENS);
        if (chatTokens.get() >= AIConfig.MAX_TOKENS_PER_PLAYER.get()) {
            sender.sendSystemMessage(Component.translatable("message.touhou_little_maid.ai_chat.max_tokens_limit")
                    .withStyle(ChatFormatting.RED));
            return null;
        }
        @Nullable LLMSite site = this.getLLMSite();
        if (site == null || (!site.enabled() && !site.clientSide())) {
            sender.sendSystemMessage(Component.translatable("ai.touhou_little_maid.chat.llm.empty")
                    .withStyle(ChatFormatting.RED));
            return null;
        }

        // 如果检测到是默认站点，那么大概率是新手玩家，给他提示去 DeepSeek 平台
        if (this.isDeepSeekSecretKeyMissing(site)) {
            this.sendDeepSeekTip(sender);
            return null;
        }
        return site;
    }

    public boolean triggerSelfTalk(@Nullable String reactiveReason, boolean periodic) {
        String prompt = this.buildSelfTalkPrompt(reactiveReason);
        return this.dispatchAutonomousChat(prompt, null, messages ->
                new SelfTalkCallback(this, messages, this.getSelfTalkLLMModel(), periodic)
        );
    }

    public boolean triggerBanterTurn(
            UUID ownerUuid,
            long sessionId,
            EntityMaid partner,
            int turnIndex,
            int totalTurns,
            String prompt,
            @Nullable String historyUserEntry
    ) {
        return this.dispatchAutonomousChat(prompt, partner, messages -> new BanterCallback(
                this, messages, this.getSelfTalkLLMModel(),
                ownerUuid, sessionId, partner, turnIndex, totalTurns, historyUserEntry
        ));
    }

    private boolean dispatchAutonomousChat(
            String prompt,
            @Nullable EntityMaid banterPartner,
            Function<List<LLMMessage>, LLMCallback> callbackFactory
    ) {
        if (!AIConfig.LLM_ENABLED.get() || !AIConfig.SELF_TALK_ENABLED.get()) {
            return false;
        }
        if (!(this.maid.getOwner() instanceof ServerPlayer owner)) {
            return false;
        }
        ChatTokensAttachment chatTokens = owner.getData(InitDataAttachment.CHAT_TOKENS);
        if (chatTokens.get() >= AIConfig.MAX_TOKENS_PER_PLAYER.get()) {
            return false;
        }
        @Nullable LLMSite site = this.getSelfTalkLLMSite();
        if (site == null || (!site.enabled() && !site.clientSide()) || this.isDeepSeekSecretKeyMissing(site)) {
            return false;
        }
        if (this.history.getDeque().isEmpty() || this.historySummaryRunning) {
            return false;
        }
        if (!this.tryBeginChat()) {
            return false;
        }
        try {
            List<LLMMessage> messages = this.getMessages(this, this.getChatLanguage());
            if (messages.isEmpty()) {
                this.endChat();
                return false;
            }
            HistoryMessagesCheck.checkMessages(messages);
            String promptWithContext = banterPartner != null
                    ? UserPromptContexts.addBanterContext(this.maid, banterPartner, prompt)
                    : UserPromptContexts.addContext(this.maid, prompt);
            messages.add(LLMMessage.userChat(this.maid, promptWithContext));

            site.client().chat(callbackFactory.apply(messages));
            return true;
        } catch (Throwable t) {
            this.endChat();
            TouhouLittleMaid.LOGGER.error("Failed to dispatch maid self-talk request", t);
            return false;
        }
    }

    private String buildSelfTalkPrompt(@Nullable String reactiveReason) {
        if (StringUtils.isBlank(reactiveReason)) {
            return StringConstant.SELF_TALK_PERIODIC_PROMPT;
        }
        return StringConstant.SELF_TALK_REACTIVE_PROMPT.replace("${event_reason}", reactiveReason);
    }

    private void sendDeepSeekTip(Player player) {
        MutableComponent tip = Component.translatable("ai.touhou_little_maid.chat.llm.deepseek_secret_key_missing")
                .withStyle(ChatFormatting.RED);
        MutableComponent url = Component.literal(DEEPSEEK_PLATFORM_URL);
        ClickEvent clickEvent = new ClickEvent(ClickEvent.Action.OPEN_URL, DEEPSEEK_PLATFORM_URL);
        HoverEvent hoverEvent = new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable("chat.link.open"));
        url.withStyle(style -> style.withHoverEvent(hoverEvent).withClickEvent(clickEvent)
                .withUnderlined(true).withColor(ChatFormatting.BLUE));
        player.sendSystemMessage(tip);
        player.sendSystemMessage(Component.translatable("ai.touhou_little_maid.chat.download_url").append(url));
    }

    public boolean isDeepSeekSecretKeyMissing(LLMSite site) {
        return site.id().equals(DefaultLLMSite.DEEPSEEK.id())
               && site instanceof LLMOpenAISite openAISite
               && StringUtils.isBlank(openAISite.secretKey());
    }

    private void tryToRegenerateChat(String message, ChatClientInfo clientInfo, @NotNull LLMSite site) {
        if (this.history.isEmpty()) {
            this.endChat();
            return;
        }
        this.tryToChat(message, clientInfo, site, false);
    }

    private void tryToChat(String message, ChatClientInfo clientInfo, @NotNull LLMSite site, boolean appendToHistory) {
        try {
            this.chatLanguage = clientInfo.language();
            LLMClient chatClient = site.client();
            List<LLMMessage> messages = this.getMessages(this, clientInfo.language(), !appendToHistory);
            if (messages.isEmpty()) {
                this.onSettingIsEmpty(clientInfo, chatClient);
            } else {
                HistoryMessagesCheck.checkMessages(messages);
                this.normalChat(message, messages, chatClient, appendToHistory);
            }
        } catch (Throwable t) {
            this.endChat();
            throw t;
        }
    }

    private void normalChat(String message, List<LLMMessage> messages, LLMClient chatClient, boolean appendToHistory) {
        // 先插入临时的 context
        String messageWithContext = UserPromptContexts.addContext(this.maid, message);

        // http 通信添加 context
        messages.add(LLMMessage.userChat(this.maid, messageWithContext));
        // 历史记录不添加
        if (appendToHistory) {
            this.maid.getAiChatManager().addUserHistory(message);
        }

        // 通信
        LLMCallback callback = new LLMCallback(this, messages);
        chatClient.chat(callback);
    }

    private void onSettingIsEmpty(ChatClientInfo clientInfo, LLMClient chatClient) {
        ChatBubbleManager bubbleManager = this.maid.getChatBubbleManager();
        if (AIConfig.AUTO_GEN_SETTING_ENABLED.get()) {
            List<LLMMessage> messages = this.autoGenSetting(maid, clientInfo);
            AutoGenSettingCallback callback = new AutoGenSettingCallback(this, messages);
            this.setActiveWaitingBubbleId(callback.getWaitingChatBubbleId());
            chatClient.chat(callback);
        } else {
            this.endChat();
            bubbleManager.addTextChatBubble("ai.touhou_little_maid.chat.llm.role_no_setting");
        }
    }

    public static String stripNarrativeActionsForTts(@Nullable String text) {
        if (StringUtils.isBlank(text)) {
            return StringUtils.EMPTY;
        }
        String stripped = NARRATIVE_ACTION_PATTERN.matcher(text).replaceAll("");
        return HORIZONTAL_WHITESPACE_PATTERN.matcher(stripped).replaceAll(" ").trim();
    }

    @SuppressWarnings("all")
    public void tts(TTSSite site, String chatText, String ttsText, long waitingChatBubbleId) {
        String spokenTts = stripNarrativeActionsForTts(ttsText);
        if (StringUtils.isBlank(spokenTts)) {
            if (StringUtils.isNotBlank(chatText) && maid.level instanceof ServerLevel serverLevel) {
                MinecraftServer server = serverLevel.getServer();
                server.submit(() -> maid.getChatBubbleManager().addLLMChatText(chatText, waitingChatBubbleId));
            }
            return;
        }

        // 语音只播给女仆主人，因此客户端侧合成无需把音频回传服务端
        TTSClient ttsClient = site.client();
        String ttsModel = getTTSModel();

        String ttsLang = "en";
        String[] split = this.getTTSLanguage().split("_");
        if (split.length >= 2) {
            ttsLang = split[0];
        }
        TTSConfig config = new TTSConfig(ttsModel, ttsLang);

        if (site.clientSide() || ttsClient instanceof TTSSystemServices) {
            // 合成必须发生在玩家本机：系统语音（OS 级 TTS）如此，
            // 标记为 client_side 的站点（例如 Player2）同样如此，其 127.0.0.1 在服务器上指向服务器自身
            onPlaySoundLocal(site.id(), chatText, spokenTts, config, waitingChatBubbleId);
        } else {
            TTSCallback callback = new TTSCallback(maid, chatText, waitingChatBubbleId);
            ttsClient.play(spokenTts, config, callback);
        }
    }

    private List<LLMMessage> getMessages(MaidAIChatManager chatManager, String language) {
        return this.getMessages(chatManager, language, false);
    }

    private List<LLMMessage> getMessages(MaidAIChatManager chatManager, String language, boolean skipNewestHistory) {
        // 如果含有自定义设定，则直接使用自定义设定
        if (StringUtils.isNotBlank(chatManager.customSetting)) {
            EntityMaid maid = chatManager.getMaid();
            String setting = PapiReplacer.replaceSetting(chatManager.customSetting, maid, language);
            return this.buildMessage(setting, maid, chatManager.getHistory(), skipNewestHistory);
        }

        // 其他情况下，获取默认设定文件
        return chatManager.getSetting().map(s -> {
            EntityMaid maid = chatManager.getMaid();
            String setting = s.getSetting(maid, language);
            return this.buildMessage(setting, maid, chatManager.getHistory(), skipNewestHistory);
        }).orElse(Lists.newArrayList());
    }

    /**
     * 根据女仆的设定和历史记录，构建发送给 LLM 的完整消息列表。
     * <p>
     * 最终结构为：{@code [SYSTEM 设定, SYSTEM 摘要(可选), ...历史记录(从旧到新)]}
     */
    private List<LLMMessage> buildMessage(String setting, EntityMaid maid, CappedQueue<LLMMessage> history, boolean skipNewestHistory) {
        List<LLMMessage> chatList = Lists.newArrayList();
        String pinnedBlock = this.formatPinnedMemoriesForPrompt();
        String fullSystemSetting = StringUtils.isNotBlank(pinnedBlock) ? setting + "\n\n" + pinnedBlock : setting;
        chatList.add(LLMMessage.systemChat(maid, fullSystemSetting));
        this.historySummaryManager.appendSummaryMessage(chatList);
        appendHistoryMessages(chatList, history, skipNewestHistory);
        return chatList;
    }

    static void appendHistoryMessages(List<LLMMessage> chatList, CappedQueue<LLMMessage> history, boolean skipNewestHistory) {
        Iterator<LLMMessage> iterator = history.getDeque().descendingIterator();
        while (iterator.hasNext()) {
            LLMMessage entry = iterator.next();
            if (skipNewestHistory && !iterator.hasNext()) {
                break;
            }
            chatList.add(entry);
        }
    }

    private List<LLMMessage> autoGenSetting(EntityMaid maid, ChatClientInfo clientInfo) {
        Map<String, String> valueMap = Util.make(Maps.newHashMap(), map -> {
            map.put("model_name", clientInfo.name());
            map.put("chat_language", clientInfo.language());
        });
        String setting = new StrSubstitutor(valueMap).replace(AUTO_GEN_SETTING);

        // 如果有描述文本，那么就将描述文本也加入到设定中
        if (!clientInfo.description().isEmpty()) {
            String join = StringUtils.join(clientInfo.description(), "\n");
            valueMap.put("model_desc", join);
            String desc = new StrSubstitutor(valueMap).replace(StringConstant.AUTO_GEN_SETTING_DESC);
            setting = setting + desc;
        }

        return Lists.newArrayList(LLMMessage.userChat(maid, setting));
    }

    private void onPlaySoundLocal(String name, String chatText, String ttsText, TTSConfig config, long waitingChatBubbleId) {
        if (!(maid.level instanceof ServerLevel serverLevel)) {
            return;
        }
        MinecraftServer server = serverLevel.getServer();
        server.submit(() -> {
            if (maid.getOwner() instanceof ServerPlayer player) {
                TTSClientAudioToClientPackage message = new TTSClientAudioToClientPackage(name, ttsText, config);
                PacketDistributor.sendToPlayer(player, message);
            }
            maid.getChatBubbleManager().addLLMChatText(chatText, waitingChatBubbleId);
        });
    }

    public HistorySummaryManager getHistorySummaryManager() {
        return historySummaryManager;
    }

    public boolean hasPendingItemDelivery() {
        return this.pendingItemDelivery != null;
    }

    public boolean hasPendingMovement() {
        return this.pendingItemDelivery != null
               || this.pendingApproach != null
               || this.pendingWorkstationAction != null
               || this.pendingLeadOwner != null;
    }

    public void cancelPendingMovement() {
        this.clearPendingMovement();
    }

    public void schedulePendingItemDelivery(
            UUID recipientUuid,
            boolean recipientIsMaid,
            String itemName,
            int count,
            boolean includeEquipped,
            boolean banterMode
    ) {
        this.schedulePendingItemDelivery(
                recipientUuid, recipientIsMaid, List.of(new DeliveryItem(itemName, count)), includeEquipped, banterMode
        );
    }

    public void schedulePendingItemDelivery(
            UUID recipientUuid,
            boolean recipientIsMaid,
            List<DeliveryItem> items,
            boolean includeEquipped,
            boolean banterMode
    ) {
        List<DeliveryItem> validItems = new ArrayList<>();
        if (items != null) {
            for (DeliveryItem item : items) {
                if (item != null && StringUtils.isNotBlank(item.itemName()) && item.count() != 0) {
                    validItems.add(item);
                }
            }
        }
        if (validItems.isEmpty()) {
            return;
        }
        if (this.pendingItemDelivery != null
            && this.pendingItemDelivery.recipientUuid.equals(recipientUuid)
            && this.pendingItemDelivery.recipientIsMaid == recipientIsMaid
            && this.pendingItemDelivery.includeEquipped == includeEquipped
            && this.pendingItemDelivery.banterMode == banterMode) {
            this.pendingItemDelivery.items.addAll(validItems);
            this.pendingItemDelivery.remainingTicks = GiveItemTool.DELIVERY_TIMEOUT_TICKS;
            return;
        }
        this.pendingApproach = null;
        this.pendingWorkstationAction = null;
        this.pendingLeadOwner = null;
        this.pendingItemDelivery = new PendingItemDelivery(
                recipientUuid, recipientIsMaid, validItems, includeEquipped, banterMode, GiveItemTool.DELIVERY_TIMEOUT_TICKS
        );
        LivingEntity recipient = this.resolveEntityTarget(recipientUuid, recipientIsMaid);
        if (recipient != null) {
            this.approachTargetEntity(recipient);
        }
    }

    public void schedulePendingApproach(UUID targetUuid, boolean targetIsMaid) {
        this.pendingItemDelivery = null;
        this.pendingWorkstationAction = null;
        this.pendingLeadOwner = null;
        this.pendingApproach = new PendingApproach(targetUuid, targetIsMaid, ApproachEntityTool.APPROACH_TIMEOUT_TICKS);
        LivingEntity target = this.resolveEntityTarget(targetUuid, targetIsMaid);
        if (target != null) {
            this.approachTargetEntity(target);
        }
    }

    public void schedulePendingWorkstationAction(BlockPos blockPos, Runnable onArrive) {
        BlockPos immutablePos = blockPos.immutable();
        if (this.pendingWorkstationAction != null && this.pendingWorkstationAction.blockPos.equals(immutablePos)) {
            Runnable prev = this.pendingWorkstationAction.onArrive;
            Runnable combined = () -> {
                prev.run();
                onArrive.run();
            };
            this.pendingWorkstationAction = new PendingWorkstationAction(immutablePos, combined, 260);
            return;
        }
        this.pendingItemDelivery = null;
        this.pendingApproach = null;
        this.pendingLeadOwner = null;
        this.pendingWorkstationAction = new PendingWorkstationAction(immutablePos, onArrive, 260);
        this.approachTargetBlock(immutablePos);
    }

    public void schedulePendingLeadOwner(UUID ownerUuid, BlockPos destination) {
        this.pendingItemDelivery = null;
        this.pendingApproach = null;
        this.pendingWorkstationAction = null;
        this.pendingLeadOwner = new PendingLeadOwner(ownerUuid, destination.immutable(), 6_000);
        this.advanceLeadStep(destination);
    }

    public void tickPendingDelivery() {
        if (this.maid == null || this.maid.level == null || this.maid.level.isClientSide) {
            return;
        }
        PendingItemDelivery delivery = this.pendingItemDelivery;
        if (delivery != null) {
            LivingEntity recipient = this.resolveEntityTarget(delivery.recipientUuid, delivery.recipientIsMaid);
            if (delivery.remainingTicks <= 0
                || !this.maid.isAlive()
                || this.maid.isMaidInSittingPose()
                || this.maid.isSleeping()
                || this.maid.isPassenger()
                || recipient == null
                || !recipient.isAlive()
                || recipient.level != this.maid.level
                || this.maid.distanceToSqr(recipient) > 20.0 * 20.0) {
                this.clearPendingMovement();
                return;
            }

            if (this.maid.distanceToSqr(recipient) <= GiveItemTool.DELIVERY_DISTANCE * GiveItemTool.DELIVERY_DISTANCE) {
                for (DeliveryItem item : delivery.items) {
                    GiveItemTool.deliverMatchingItems(
                            this.maid, recipient, item.itemName(), item.count(), delivery.includeEquipped, delivery.banterMode
                    );
                }
                this.clearPendingMovement();
                return;
            }

            if (delivery.remainingTicks % 10 == 0) {
                this.approachTargetEntity(recipient);
            }
            delivery.remainingTicks--;
            return;
        }

        PendingApproach approach = this.pendingApproach;
        if (approach != null) {
            LivingEntity target = this.resolveEntityTarget(approach.targetUuid, approach.targetIsMaid);
            if (approach.remainingTicks <= 0
                || !this.maid.isAlive()
                || this.maid.isMaidInSittingPose()
                || this.maid.isSleeping()
                || this.maid.isPassenger()
                || target == null
                || !target.isAlive()
                || target.level != this.maid.level
                || this.maid.distanceToSqr(target) > 28.0 * 28.0) {
                this.clearPendingMovement();
                return;
            }

            if (this.maid.distanceToSqr(target) <= ApproachEntityTool.ARRIVAL_DISTANCE * ApproachEntityTool.ARRIVAL_DISTANCE) {
                this.maid.getLookControl().setLookAt(target, 30.0F, 30.0F);
                this.clearPendingMovement();
                return;
            }

            if (approach.remainingTicks % 10 == 0) {
                this.approachTargetEntity(target);
            }
            approach.remainingTicks--;
            return;
        }

        PendingWorkstationAction workstation = this.pendingWorkstationAction;
        if (workstation != null) {
            double distSqr = this.maid.distanceToSqr(
                    workstation.blockPos.getX() + 0.5,
                    workstation.blockPos.getY() + 0.5,
                    workstation.blockPos.getZ() + 0.5
            );
            if (workstation.remainingTicks <= 0
                || !this.maid.isAlive()
                || this.maid.isMaidInSittingPose()
                || this.maid.isSleeping()
                || this.maid.isPassenger()
                || !this.maid.level.isLoaded(workstation.blockPos)
                || distSqr > 28.0 * 28.0) {
                this.clearPendingMovement();
                return;
            }

            if (distSqr <= 4.0 * 4.0) {
                Runnable action = workstation.onArrive;
                this.clearPendingMovement();
                action.run();
                return;
            }

            if (workstation.remainingTicks % 10 == 0) {
                this.approachTargetBlock(workstation.blockPos);
            }
            workstation.remainingTicks--;
            return;
        }

        PendingLeadOwner lead = this.pendingLeadOwner;
        if (lead != null) {
            this.tickPendingLeadOwner(lead);
        }
    }

    private void tickPendingLeadOwner(PendingLeadOwner lead) {
        if (lead.remainingTicks <= 0
            || !this.maid.isAlive()
            || this.maid.isMaidInSittingPose()
            || this.maid.isSleeping()
            || this.maid.isPassenger()
            || !(this.maid.getOwner() instanceof ServerPlayer owner)
            || !owner.getUUID().equals(lead.ownerUuid)
            || !owner.isAlive()
            || owner.level != this.maid.level
            || (this.maid.isHomeModeEnable() && !this.maid.isWithinRestriction(lead.destination))) {
            this.clearPendingMovement();
            return;
        }

        double distToDestSqr = this.maid.distanceToSqr(
                lead.destination.getX() + 0.5,
                lead.destination.getY() + 0.5,
                lead.destination.getZ() + 0.5
        );
        if (distToDestSqr <= 4.0 * 4.0) {
            this.clearPendingMovement();
            this.maid.getLookControl().setLookAt(owner, 30.0F, 30.0F);
            NetworkHandler.sendToNearby(this.maid, new SpawnParticlePackage(this.maid.getId(), SpawnParticlePackage.Type.HEART));
            return;
        }

        double distToOwnerSqr = this.maid.distanceToSqr(owner);
        if (distToOwnerSqr > 8.5 * 8.5) {
            // Pause and look back for the owner to catch up; abort cleanly if owner abandons guidance
            this.maid.getNavigation().stop();
            this.maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            this.maid.getLookControl().setLookAt(owner, 30.0F, 30.0F);
            lead.waitingForOwnerTicks++;
            int abandonLimit = distToOwnerSqr > 18.0 * 18.0 ? 240 : 400;
            if (lead.waitingForOwnerTicks >= abandonLimit) {
                this.clearPendingMovement();
                return;
            }
        } else {
            lead.waitingForOwnerTicks = 0;
            if (lead.remainingTicks % 15 == 0 || (this.maid.getNavigation().isDone() && lead.remainingTicks % 5 == 0)) {
                this.advanceLeadStep(lead.destination);
            }
        }
        lead.remainingTicks--;
    }

    private void advanceLeadStep(BlockPos destination) {
        double dx = (destination.getX() + 0.5) - this.maid.getX();
        double dy = destination.getY() - this.maid.getY();
        double dz = (destination.getZ() + 0.5) - this.maid.getZ();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        BlockPos stepTarget;
        if (dist <= 11.0) {
            stepTarget = destination;
        } else {
            double scale = 10.0 / dist;
            int sx = (int) Math.floor(this.maid.getX() + dx * scale);
            int sy = (int) Math.floor(this.maid.getY() + dy * scale);
            int sz = (int) Math.floor(this.maid.getZ() + dz * scale);
            stepTarget = adjustStepToWalkableY(new BlockPos(sx, sy, sz));
        }
        if (this.maid.isHomeModeEnable() && !this.maid.isWithinRestriction(stepTarget)) {
            this.clearPendingMovement();
            return;
        }
        BehaviorUtils.setWalkAndLookTargetMemories(this.maid, stepTarget, 0.72F, 1);
        this.maid.getNavigation().moveTo(stepTarget.getX() + 0.5, stepTarget.getY(), stepTarget.getZ() + 0.5, 0.72D);
    }

    private BlockPos adjustStepToWalkableY(BlockPos raw) {
        if (!this.maid.level.isLoaded(raw)) {
            return raw;
        }
        for (int dy = 0; dy <= 4; dy++) {
            BlockPos up = raw.above(dy);
            if (isStandable(up)) {
                return up;
            }
            if (dy > 0) {
                BlockPos down = raw.below(dy);
                if (isStandable(down)) {
                    return down;
                }
            }
        }
        return raw;
    }

    private boolean isStandable(BlockPos pos) {
        return !this.maid.level.getBlockState(pos).blocksMotion()
               && !this.maid.level.getBlockState(pos.above()).blocksMotion()
               && this.maid.level.getBlockState(pos.below()).blocksMotion();
    }

    @Nullable
    private LivingEntity resolveEntityTarget(UUID targetUuid, boolean targetIsMaid) {
        if (this.maid == null || !(this.maid.level instanceof ServerLevel serverLevel)) {
            return null;
        }
        if (targetIsMaid) {
            Entity entity = serverLevel.getEntity(targetUuid);
            if (entity instanceof EntityMaid targetMaid
                && targetMaid.isAlive()
                && this.maid.getOwnerUUID() != null
                && Objects.equals(this.maid.getOwnerUUID(), targetMaid.getOwnerUUID())) {
                return targetMaid;
            }
            return null;
        }
        if (this.maid.getOwner() instanceof ServerPlayer owner && owner.getUUID().equals(targetUuid)) {
            return owner;
        }
        return null;
    }

    private void approachTargetEntity(LivingEntity target) {
        if (this.maid.isHomeModeEnable() && !this.maid.isWithinRestriction(target.blockPosition())) {
            this.clearPendingMovement();
            return;
        }
        BehaviorUtils.setWalkAndLookTargetMemories(this.maid, target, 0.65F, 0);
        this.maid.getNavigation().moveTo(target, 0.65D);
        this.maid.getLookControl().setLookAt(target, 30.0F, 30.0F);
    }

    private void approachTargetBlock(BlockPos pos) {
        if (this.maid.isHomeModeEnable() && !this.maid.isWithinRestriction(pos)) {
            this.clearPendingMovement();
            return;
        }
        BehaviorUtils.setWalkAndLookTargetMemories(this.maid, pos, 0.65F, 2);
        this.maid.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.65D);
        this.maid.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 30.0F, 30.0F);
    }

    private void clearPendingMovement() {
        this.pendingItemDelivery = null;
        this.pendingApproach = null;
        this.pendingWorkstationAction = null;
        this.pendingLeadOwner = null;
        if (this.maid != null) {
            this.maid.getNavigation().stop();
            this.maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            this.maid.getBrain().eraseMemory(MemoryModuleType.PATH);
        }
    }

    private static final class PendingLeadOwner {
        private final UUID ownerUuid;
        private final BlockPos destination;
        private int remainingTicks;
        private int waitingForOwnerTicks = 0;

        private PendingLeadOwner(UUID ownerUuid, BlockPos destination, int remainingTicks) {
            this.ownerUuid = ownerUuid;
            this.destination = destination;
            this.remainingTicks = remainingTicks;
        }
    }

    private static final class PendingWorkstationAction {
        private final BlockPos blockPos;
        private final Runnable onArrive;
        private int remainingTicks;

        private PendingWorkstationAction(BlockPos blockPos, Runnable onArrive, int remainingTicks) {
            this.blockPos = blockPos;
            this.onArrive = onArrive;
            this.remainingTicks = remainingTicks;
        }
    }

    private static final class PendingApproach {
        private final UUID targetUuid;
        private final boolean targetIsMaid;
        private int remainingTicks;

        private PendingApproach(UUID targetUuid, boolean targetIsMaid, int remainingTicks) {
            this.targetUuid = targetUuid;
            this.targetIsMaid = targetIsMaid;
            this.remainingTicks = remainingTicks;
        }
    }

    public record DeliveryItem(String itemName, int count) {
    }

    private static final class PendingItemDelivery {
        private final UUID recipientUuid;
        private final boolean recipientIsMaid;
        private final List<DeliveryItem> items;
        private final boolean includeEquipped;
        private final boolean banterMode;
        private int remainingTicks;

        private PendingItemDelivery(
                UUID recipientUuid,
                boolean recipientIsMaid,
                List<DeliveryItem> items,
                boolean includeEquipped,
                boolean banterMode,
                int remainingTicks
        ) {
            this.recipientUuid = recipientUuid;
            this.recipientIsMaid = recipientIsMaid;
            this.items = new ArrayList<>(items);
            this.includeEquipped = includeEquipped;
            this.banterMode = banterMode;
            this.remainingTicks = remainingTicks;
        }
    }
}
