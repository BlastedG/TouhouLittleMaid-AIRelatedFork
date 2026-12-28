package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.CharacterSetting;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.SettingReader;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.SupportModelSelect;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.DefaultLLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.Role;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.FunctionToolCall;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response.ToolCall;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.system.TTSSystemSite;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.CappedQueue;
import com.google.common.collect.Lists;
import com.google.common.collect.Sets;
import com.google.gson.JsonElement;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@SuppressWarnings("all")
public abstract class MaidAIChatData extends MaidAIChatSerializable {
    protected static final String MAID_HISTORY_CHAT_TAG = "MaidHistoryChat";
    protected static final String MAID_HISTORY_SUMMARY_TAG = "MaidHistorySummary";
    protected static final String MAID_LAST_CHAT_TOKEN_USAGE_TAG = "MaidLastChatTokenUsage";
    protected static final String MAID_RETAINED_SKILLS_TAG = "MaidRetainedSkills";
    protected static final String MAID_PINNED_MEMORIES_TAG = "MaidPinnedMemories";

    public static final int MAX_PINNED_MEMORIES = 24;
    public static final int MAX_MEMORY_LENGTH = 200;
    private static final Pattern CONTROL_WHITESPACE_PATTERN = Pattern.compile("[\\r\\n\\t]+");
    private static final Pattern MULTI_SPACE_PATTERN = Pattern.compile(" {2,}");

    /**
     * 单份 skill 内容保留上限。skill 由用户提供，大小不可控。
     */
    private static final int MAX_RETAINED_SKILL_CHARS = 16_000;
    /**
     * 所有保留 skill 的总预算。超出时淘汰最旧的条目，保证最近加载的 skill 一定在。
     */
    private static final int MAX_RETAINED_TOTAL_CHARS = 24_000;

    protected final EntityMaid maid;
    protected final CappedQueue<LLMMessage> history;
    protected final MaidEpisodicEventManager episodicEventManager;
    protected final MaidSelfTalkManager selfTalkManager;
    /**
     * 已加载过、且在上下文压缩后仍需保留的 skill 内容（按加载顺序）。
     * <p>
     * 压缩会把消息永久丢弃，若不单独保存，模型就会"忘记"自己查过哪些 skill。
     * 内容会随压缩摘要一起作为系统提示词注入。
     */
    protected final Set<String> retainedSkills = Sets.newLinkedHashSet();
    protected final List<String> pinnedMemories = Lists.newArrayList();

    protected String compressedSummary = StringUtils.EMPTY;
    protected volatile int lastChatTokenUsage = 0;
    public volatile boolean historySummaryRunning = false;

    public MaidAIChatData(EntityMaid maid) {
        this.maid = maid;
        this.history = new CappedQueue<>(512);
        this.episodicEventManager = new MaidEpisodicEventManager(maid);
        this.selfTalkManager = new MaidSelfTalkManager(maid);
    }

    @Override
    public CompoundTag readFromTag(CompoundTag tag) {
        if (tag.contains(MAID_HISTORY_CHAT_TAG)) {
            try {
                this.history.getDeque().clear();
                LLMMessage.CODEC.listOf().parse(NbtOps.INSTANCE, tag.get(MAID_HISTORY_CHAT_TAG))
                        .resultOrPartial(TouhouLittleMaid.LOGGER::error)
                        .ifPresent(list -> {
                            ListIterator<LLMMessage> iterator = list.listIterator(list.size());
                            while (iterator.hasPrevious()) {
                                history.add(iterator.previous());
                            }
                        });
            } catch (Exception e) {
                TouhouLittleMaid.LOGGER.error("Failed to parse MaidHistoryChat", e);
            }
        }
        this.compressedSummary = tag.getString(MAID_HISTORY_SUMMARY_TAG);
        this.lastChatTokenUsage = tag.getInt(MAID_LAST_CHAT_TOKEN_USAGE_TAG);

        this.retainedSkills.clear();
        ListTag retained = tag.getList(MAID_RETAINED_SKILLS_TAG, Tag.TAG_STRING);
        for (int i = 0; i < retained.size(); i++) {
            this.retainedSkills.add(retained.getString(i));
        }

        this.pinnedMemories.clear();
        ListTag memoriesTag = tag.getList(MAID_PINNED_MEMORIES_TAG, Tag.TAG_STRING);
        for (int i = 0; i < memoriesTag.size() && this.pinnedMemories.size() < MAX_PINNED_MEMORIES; i++) {
            String entry = normalizeMemoryEntry(memoriesTag.getString(i));
            if (StringUtils.isNotBlank(entry)) {
                this.pinnedMemories.add(entry);
            }
        }

        this.episodicEventManager.readFromTag(tag);
        this.selfTalkManager.readFromTag(tag);
        return super.readFromTag(tag);
    }

    @Override
    public CompoundTag writeToTag(CompoundTag tag) {
        if (this.history.size() > 0) {
            try {
                ArrayList<LLMMessage> llmMessages = Lists.newArrayList(this.history.getDeque());
                LLMMessage.CODEC.listOf().encodeStart(NbtOps.INSTANCE, llmMessages)
                        .resultOrPartial(TouhouLittleMaid.LOGGER::error)
                        .ifPresent(t -> tag.put(MAID_HISTORY_CHAT_TAG, t));
            } catch (Exception e) {
                TouhouLittleMaid.LOGGER.error("Failed to parse MaidHistoryChat", e);
            }
        }
        if (StringUtils.isNotBlank(this.compressedSummary)) {
            tag.putString(MAID_HISTORY_SUMMARY_TAG, this.compressedSummary);
        }
        if (this.lastChatTokenUsage > 0) {
            tag.putInt(MAID_LAST_CHAT_TOKEN_USAGE_TAG, this.lastChatTokenUsage);
        }
        if (!this.retainedSkills.isEmpty()) {
            ListTag retained = new ListTag();
            this.retainedSkills.forEach(skill -> retained.add(StringTag.valueOf(skill)));
            tag.put(MAID_RETAINED_SKILLS_TAG, retained);
        }
        if (!this.pinnedMemories.isEmpty()) {
            ListTag memoriesTag = new ListTag();
            this.pinnedMemories.forEach(mem -> memoriesTag.add(StringTag.valueOf(mem)));
            tag.put(MAID_PINNED_MEMORIES_TAG, memoriesTag);
        }
        this.episodicEventManager.writeToTag(tag);
        this.selfTalkManager.writeToTag(tag);
        return super.writeToTag(tag);
    }

    @Override
    public CompoundTag writeToTagForClientSync(CompoundTag tag) {
        if (this.history.size() > 0) {
            try {
                ArrayList<LLMMessage> sanitized = Lists.newArrayList();
                for (LLMMessage msg : this.history.getDeque()) {
                    sanitized.add(sanitizeForClientSync(msg));
                }
                LLMMessage.CODEC.listOf().encodeStart(NbtOps.INSTANCE, sanitized)
                        .resultOrPartial(TouhouLittleMaid.LOGGER::error)
                        .ifPresent(t -> tag.put(MAID_HISTORY_CHAT_TAG, t));
            } catch (Exception e) {
                TouhouLittleMaid.LOGGER.error("Failed to parse MaidHistoryChat", e);
            }
        }
        if (StringUtils.isNotBlank(this.compressedSummary)) {
            tag.putString(MAID_HISTORY_SUMMARY_TAG, this.compressedSummary);
        }
        if (this.lastChatTokenUsage > 0) {
            tag.putInt(MAID_LAST_CHAT_TOKEN_USAGE_TAG, this.lastChatTokenUsage);
        }
        if (!this.pinnedMemories.isEmpty()) {
            ListTag memoriesTag = new ListTag();
            this.pinnedMemories.forEach(mem -> memoriesTag.add(StringTag.valueOf(mem)));
            tag.put(MAID_PINNED_MEMORIES_TAG, memoriesTag);
        }
        return super.writeToTagForClientSync(tag);
    }

    private static LLMMessage sanitizeForClientSync(LLMMessage msg) {
        if (msg.role() == Role.TOOL) {
            return new LLMMessage(Role.TOOL, StringUtils.EMPTY, msg.gameTime(), null, msg.toolCallId());
        }
        if (msg.role() == Role.ASSISTANT && msg.toolCalls() != null && !msg.toolCalls().isEmpty()) {
            List<ToolCall> strippedCalls = Lists.newArrayListWithCapacity(msg.toolCalls().size());
            for (ToolCall tc : msg.toolCalls()) {
                FunctionToolCall fn = tc.getFunction();
                FunctionToolCall strippedFn = fn != null
                        ? new FunctionToolCall(fn.getName(), StringUtils.EMPTY)
                        : null;
                strippedCalls.add(new ToolCall(tc.getId(), strippedFn, null));
            }
            return new LLMMessage(Role.ASSISTANT, msg.message(), msg.gameTime(), strippedCalls, msg.toolCallId());
        }
        if (msg.reasoningDetails() != null) {
            return new LLMMessage(msg.role(), msg.message(), msg.gameTime(), msg.toolCalls(), msg.toolCallId());
        }
        return msg;
    }

    @Nullable
    public LLMSite getLLMSite() {
        LLMSite site;
        if (StringUtils.isBlank(llmSite)) {
            site = getDefaultLLMSite();
        } else {
            site = AvailableSites.getLLMSite(llmSite);
            if (site == null || (!site.enabled() && !site.clientSide())) {
                site = getDefaultLLMSite();
            }
        }
        return site;
    }

    private LLMSite getDefaultLLMSite() {
        LLMSite site = AvailableSites.getLLMSite(DefaultLLMSite.DEEPSEEK.id());
        return site == null ? DefaultLLMSite.DEEPSEEK : site;
    }

    @Nullable
    public TTSSite getTTSSite() {
        if (isNoTTSSite(ttsSite)) {
            return null;
        }

        TTSSite site;
        if (StringUtils.isBlank(ttsSite)) {
            site = AvailableSites.getTTSSite(TTSSystemSite.API_TYPE);
        } else {
            site = AvailableSites.getTTSSite(ttsSite);
            if (site == null || (!site.enabled() && !site.clientSide())) {
                site = AvailableSites.getTTSSite(TTSSystemSite.API_TYPE);
            }
        }
        return site;
    }

    public String getLLMModel() {
        LLMSite site = getLLMSite();
        return resolveLLMModel(site, llmModel);
    }

    @Nullable
    public LLMSite getFallbackLLMSite() {
        if (isNoFallbackSite(fallbackLlmSite)) {
            return null;
        }
        LLMSite site = AvailableSites.getLLMSite(fallbackLlmSite);
        if (site == null || (!site.enabled() && !site.clientSide())) {
            return null;
        }
        return site;
    }

    public String getFallbackLLMModel() {
        if (isNoFallbackSite(fallbackLlmSite)) {
            return StringUtils.EMPTY;
        }
        LLMSite site = getFallbackLLMSite();
        if (site == null) {
            return StringUtils.EMPTY;
        }
        return resolveLLMModel(site, fallbackLlmModel);
    }

    @Nullable
    public LLMSite getWebSearchLLMSite() {
        if (isNoWebSearchSite(webSearchSite)) {
            return null;
        }
        if (isMainWebSearchSite(webSearchSite)) {
            return getLLMSite();
        }
        LLMSite site = AvailableSites.getLLMSite(webSearchSite);
        if (site == null || (!site.enabled() && !site.clientSide())) {
            return null;
        }
        return site;
    }

    public String getWebSearchLLMModel() {
        if (isNoWebSearchSite(webSearchSite)) {
            return StringUtils.EMPTY;
        }
        if (isMainWebSearchSite(webSearchSite)) {
            return getLLMModel();
        }
        LLMSite site = getWebSearchLLMSite();
        if (site == null) {
            return StringUtils.EMPTY;
        }
        return resolveLLMModel(site, webSearchModel);
    }

    @Nullable
    public LLMSite getSelfTalkLLMSite() {
        if (isNoSelfTalkSite(selfTalkSite)) {
            return null;
        }
        if (AIConfig.SELF_TALK_FORCE_MAIN_LLM.get() || isMainSelfTalkSite(selfTalkSite)) {
            return getLLMSite();
        }
        LLMSite site = AvailableSites.getLLMSite(selfTalkSite);
        if (site == null || (!site.enabled() && !site.clientSide())) {
            return getLLMSite();
        }
        return site;
    }

    public String getSelfTalkLLMModel() {
        if (isNoSelfTalkSite(selfTalkSite)) {
            return StringUtils.EMPTY;
        }
        if (AIConfig.SELF_TALK_FORCE_MAIN_LLM.get() || isMainSelfTalkSite(selfTalkSite)) {
            return getLLMModel();
        }
        LLMSite site = AvailableSites.getLLMSite(selfTalkSite);
        if (site == null || (!site.enabled() && !site.clientSide())) {
            return getLLMModel();
        }
        return resolveLLMModel(site, selfTalkModel);
    }

    private String resolveLLMModel(@Nullable LLMSite site, String selectedModel) {
        if (site instanceof LLMOpenAISite openAISite && openAISite.clientSide() && StringUtils.isNotBlank(selectedModel)) {
            return selectedModel;
        }
        String model = StringUtils.EMPTY;
        if (site instanceof SupportModelSelect select) {
            if (StringUtils.isBlank(selectedModel)) {
                model = select.getDefaultModel();
            } else {
                model = select.getModel(selectedModel);
            }
        }
        return model;
    }

    public String getTTSModel() {
        TTSSite site = getTTSSite();
        if (site != null && site.clientSide() && StringUtils.isNotBlank(ttsModel)) {
            return ttsModel;
        }
        String model = StringUtils.EMPTY;
        if (site instanceof SupportModelSelect select) {
            if (StringUtils.isBlank(ttsModel)) {
                model = select.getDefaultModel();
            } else {
                model = select.getModel(ttsModel);
            }
        }
        return model;
    }

    public String getTTSLanguage() {
        if (StringUtils.isNotBlank(ttsLanguage)) {
            return ttsLanguage;
        }
        return AIConfig.TTS_LANGUAGE.get();
    }

    public String getChatLanguage() {
        if (StringUtils.isNotBlank(chatLanguage)) {
            return chatLanguage;
        }
        return "en_us";
    }

    public CappedQueue<LLMMessage> getHistory() {
        return history;
    }

    public static boolean hasUserHistory(CappedQueue<LLMMessage> history) {
        for (LLMMessage message : history.getDeque()) {
            if (message.role() == Role.USER) {
                return true;
            }
        }
        return false;
    }

    public boolean hasUserHistory() {
        return hasUserHistory(this.history);
    }

    @Nullable
    public static LLMMessage rewindHistoryToLastUser(CappedQueue<LLMMessage> history) {
        if (!hasUserHistory(history)) {
            return null;
        }
        while (!history.isEmpty()) {
            LLMMessage head = history.peek();
            if (head != null && head.role() == Role.USER) {
                return head;
            }
            history.remove();
        }
        return null;
    }

    @Nullable
    public LLMMessage rewindToLastUserMessage() {
        int before = this.history.size();
        LLMMessage lastUser = rewindHistoryToLastUser(this.history);
        if (this.history.size() != before) {
            this.onHistoryUpdated();
        }
        return lastUser;
    }

    public String getCompressedSummary() {
        return compressedSummary;
    }

    public void setCompressedSummary(String newSummary) {
        this.compressedSummary = newSummary;
    }

    public boolean hasCompressedSummary() {
        return StringUtils.isNotBlank(compressedSummary);
    }

    /**
     * 已保留的 skill 内容，按加载顺序返回。
     */
    public List<String> getRetainedSkills() {
        return Lists.newArrayList(this.retainedSkills);
    }

    /**
     * 登记一份在上下文压缩后仍需保留的 skill 内容。
     * <p>
     * 惰性提升：只有在压缩真正要丢弃这些消息时才调用，因此短对话完全不会为 skill 付额外的上下文成本。
     * 内容会随压缩摘要一起注入系统提示词。
     * <p>
     * 去重按内容判定：重复调用同一个 skill 得到的内容相同，只保留一份。
     * 超出总预算时淘汰最旧的条目，让最近加载（最可能仍在用）的 skill 一定留在提示词里。
     */
    public void addRetainedSkill(String content) {
        if (StringUtils.isBlank(content)) {
            return;
        }
        String normalized = content.trim();
        if (normalized.length() > MAX_RETAINED_SKILL_CHARS) {
            normalized = normalized.substring(0, MAX_RETAINED_SKILL_CHARS)
                    + "\n\n[Skill content truncated at %d characters]".formatted(MAX_RETAINED_SKILL_CHARS);
        }
        if (!this.retainedSkills.add(normalized)) {
            return;
        }

        Iterator<String> iterator = this.retainedSkills.iterator();
        while (this.retainedSkillChars() > MAX_RETAINED_TOTAL_CHARS && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    private int retainedSkillChars() {
        int total = 0;
        for (String skill : this.retainedSkills) {
            total += skill.length();
        }
        return total;
    }

    public int getLastChatTokenUsage() {
        return lastChatTokenUsage;
    }

    public void setLastChatTokenUsage(int lastChatTokenUsage) {
        this.lastChatTokenUsage = Math.max(0, lastChatTokenUsage);
    }

    public MaidEpisodicEventManager getEpisodicEventManager() {
        return episodicEventManager;
    }

    public MaidSelfTalkManager getSelfTalkManager() {
        return selfTalkManager;
    }

    public List<String> getPinnedMemories() {
        return Lists.newArrayList(this.pinnedMemories);
    }

    public void setPinnedMemories(List<String> memories) {
        this.pinnedMemories.clear();
        if (memories == null) {
            return;
        }
        for (String raw : memories) {
            if (this.pinnedMemories.size() >= MAX_PINNED_MEMORIES) {
                break;
            }
            String normalized = normalizeMemoryEntry(raw);
            if (StringUtils.isNotBlank(normalized) && this.findPinnedMemoryIndex(normalized) < 0) {
                this.pinnedMemories.add(normalized);
            }
        }
    }

    public int findPinnedMemoryIndex(String content) {
        String normalized = normalizeMemoryEntry(content);
        if (StringUtils.isBlank(normalized)) {
            return -1;
        }
        for (int i = 0; i < this.pinnedMemories.size(); i++) {
            if (this.pinnedMemories.get(i).equalsIgnoreCase(normalized)) {
                return i + 1;
            }
        }
        return -1;
    }

    /**
     * @return 1-based index if added, {@code -1} if blank, {@code -2} if full, {@code -3} if duplicate.
     */
    public int addPinnedMemory(String content) {
        String normalized = normalizeMemoryEntry(content);
        if (StringUtils.isBlank(normalized)) {
            return -1;
        }
        if (this.findPinnedMemoryIndex(normalized) > 0) {
            return -3;
        }
        if (this.pinnedMemories.size() >= MAX_PINNED_MEMORIES) {
            return -2;
        }
        this.pinnedMemories.add(normalized);
        return this.pinnedMemories.size();
    }

    public boolean updatePinnedMemory(int oneBasedIndex, String content) {
        if (oneBasedIndex < 1 || oneBasedIndex > this.pinnedMemories.size()) {
            return false;
        }
        String normalized = normalizeMemoryEntry(content);
        if (StringUtils.isBlank(normalized)) {
            return false;
        }
        this.pinnedMemories.set(oneBasedIndex - 1, normalized);
        return true;
    }

    @Nullable
    public String removePinnedMemory(int oneBasedIndex) {
        if (oneBasedIndex < 1 || oneBasedIndex > this.pinnedMemories.size()) {
            return null;
        }
        return this.pinnedMemories.remove(oneBasedIndex - 1);
    }

    public void clearPinnedMemories() {
        this.pinnedMemories.clear();
    }

    public String formatPinnedMemoriesForPrompt() {
        if (this.pinnedMemories.isEmpty()) {
            return StringUtils.EMPTY;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("## Pinned Memories\n");
        sb.append("Key long-term facts (use 1-based index with `manage_memory`):\n");
        for (int i = 0; i < this.pinnedMemories.size(); i++) {
            sb.append('[').append(i + 1).append("] ").append(this.pinnedMemories.get(i));
            if (i < this.pinnedMemories.size() - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    public static String normalizeMemoryEntry(@Nullable String raw) {
        if (raw == null) {
            return StringUtils.EMPTY;
        }
        String collapsed = MULTI_SPACE_PATTERN.matcher(
                CONTROL_WHITESPACE_PATTERN.matcher(raw).replaceAll(" ")
        ).replaceAll(" ").trim();
        if (collapsed.length() > MAX_MEMORY_LENGTH) {
            return collapsed.substring(0, MAX_MEMORY_LENGTH).trim();
        }
        return collapsed;
    }

    public void clearAllChatMemory() {
        this.history.getDeque().clear();
        this.compressedSummary = StringUtils.EMPTY;
        this.retainedSkills.clear();
        this.episodicEventManager.clear();
        this.selfTalkManager.reset();
        this.lastChatTokenUsage = 0;
        this.historySummaryRunning = false;
    }

    public void addUserHistory(String message) {
        this.history.add(LLMMessage.userChat(maid, message));
        this.onHistoryUpdated();
    }

    public void addAssistantHistory(String message) {
        this.history.add(LLMMessage.assistantChat(maid, message));
        this.onHistoryUpdated();
    }

    public void addAssistantHistory(String message, List<ToolCall> toolCalls) {
        this.history.add(LLMMessage.assistantChat(maid, message, toolCalls));
        this.onHistoryUpdated();
    }

    public void addAssistantHistory(String message, List<ToolCall> toolCalls, @Nullable JsonElement reasoningDetails) {
        this.history.add(LLMMessage.assistantChat(maid, message, toolCalls, reasoningDetails));
        this.onHistoryUpdated();
    }

    public void addToolHistory(String message, String toolCallId) {
        this.history.add(LLMMessage.toolChat(maid, message, toolCallId));
        this.onHistoryUpdated();
    }

    public EntityMaid getMaid() {
        return maid;
    }

    public Optional<CharacterSetting> getSetting() {
        String modelId = this.maid.getModelId();
        return SettingReader.getSetting(modelId);
    }

    protected void onHistoryUpdated() {
    }
}
