package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

public class MaidAIChatSerializable {
    public static final String NO_TTS_SITE = "__none__";
    public static final String NO_SELF_TALK_SITE = "__none__";
    public static final String MAIN_SELF_TALK_SITE = "__main__";
    public static final String NO_FALLBACK_SITE = "__none__";
    public static final String NO_WEB_SEARCH_SITE = "__none__";
    public static final String MAIN_WEB_SEARCH_SITE = "__main__";

    public String llmSite = "";
    public String llmModel = "";
    public String fallbackLlmSite = NO_FALLBACK_SITE;
    public String fallbackLlmModel = "";
    public String webSearchSite = "";
    public String webSearchModel = "";
    public String selfTalkSite = "";
    public String selfTalkModel = "";

    public String ttsSite = "";
    public String ttsModel = "";
    public String ttsLanguage = "";
    public String chatLanguage = "";

    public String ownerName = "";
    public String customSetting = "";

    /**
     * 哨兵值，如果为此值，说明此时对当前女仆禁用 TTS 功能
     */
    public static boolean isNoTTSSite(String siteId) {
        return NO_TTS_SITE.equals(siteId);
    }

    /**
     * 哨兵值，如果为此值，说明当前女仆禁用自主发言功能
     */
    public static boolean isNoSelfTalkSite(String siteId) {
        return NO_SELF_TALK_SITE.equals(siteId);
    }

    /**
     * 为空或为此哨兵值时，说明自主发言跟随主聊天模型设置
     */
    public static boolean isMainSelfTalkSite(String siteId) {
        return siteId == null || siteId.isBlank() || MAIN_SELF_TALK_SITE.equals(siteId);
    }

    /**
     * 为空或为此哨兵值时，说明不启用备用模型
     */
    public static boolean isNoFallbackSite(String siteId) {
        return siteId == null || siteId.isBlank() || NO_FALLBACK_SITE.equals(siteId);
    }

    /**
     * 哨兵值，如果为此值，说明当前女仆禁用联网搜索工具
     */
    public static boolean isNoWebSearchSite(String siteId) {
        return NO_WEB_SEARCH_SITE.equals(siteId);
    }

    /**
     * 为空或为此哨兵值时，说明联网搜索跟随主聊天模型设置
     */
    public static boolean isMainWebSearchSite(String siteId) {
        return siteId == null || siteId.isBlank() || MAIN_WEB_SEARCH_SITE.equals(siteId);
    }

    public void decode(FriendlyByteBuf buf) {
        llmSite = buf.readUtf();
        llmModel = buf.readUtf();
        fallbackLlmSite = buf.readUtf();
        fallbackLlmModel = buf.readUtf();
        webSearchSite = buf.readUtf();
        webSearchModel = buf.readUtf();
        selfTalkSite = buf.readUtf();
        selfTalkModel = buf.readUtf();
        ttsSite = buf.readUtf();
        ttsModel = buf.readUtf();
        ttsLanguage = buf.readUtf();
        chatLanguage = buf.readUtf();
        ownerName = buf.readUtf();
        customSetting = buf.readUtf();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(llmSite);
        buf.writeUtf(llmModel);
        buf.writeUtf(fallbackLlmSite);
        buf.writeUtf(fallbackLlmModel);
        buf.writeUtf(webSearchSite);
        buf.writeUtf(webSearchModel);
        buf.writeUtf(selfTalkSite);
        buf.writeUtf(selfTalkModel);
        buf.writeUtf(ttsSite);
        buf.writeUtf(ttsModel);
        buf.writeUtf(ttsLanguage);
        buf.writeUtf(chatLanguage);
        buf.writeUtf(ownerName);
        buf.writeUtf(customSetting);
    }

    public void copyFrom(MaidAIChatSerializable data) {
        llmSite = data.llmSite;
        llmModel = data.llmModel;
        fallbackLlmSite = data.fallbackLlmSite;
        fallbackLlmModel = data.fallbackLlmModel;
        webSearchSite = data.webSearchSite;
        webSearchModel = data.webSearchModel;
        selfTalkSite = data.selfTalkSite;
        selfTalkModel = data.selfTalkModel;
        ttsSite = data.ttsSite;
        ttsModel = data.ttsModel;
        ttsLanguage = data.ttsLanguage;
        chatLanguage = data.chatLanguage;
        ownerName = data.ownerName;
        customSetting = data.customSetting;
    }

    public CompoundTag readFromTag(CompoundTag tag) {
        if (tag.contains("MaidAIChat")) {
            CompoundTag data = tag.getCompound("MaidAIChat");
            llmSite = data.getString("LLMSite");
            llmModel = data.getString("LLMModel");
            String rawFallbackSite = data.getString("FallbackLLMSite");
            fallbackLlmSite = isNoFallbackSite(rawFallbackSite) ? NO_FALLBACK_SITE : rawFallbackSite;
            fallbackLlmModel = data.getString("FallbackLLMModel");
            webSearchSite = data.getString("WebSearchSite");
            webSearchModel = data.getString("WebSearchModel");
            selfTalkSite = data.getString("SelfTalkSite");
            selfTalkModel = data.getString("SelfTalkModel");
            ttsSite = data.getString("TTSSiteName");
            ttsModel = data.getString("TTSModel");
            ttsLanguage = data.getString("TTSLanguage");
            chatLanguage = data.getString("ChatLanguage");
            ownerName = data.getString("OwnerName");
            customSetting = data.getString("CustomSetting");
        }
        return tag;
    }

    public CompoundTag writeToTag(CompoundTag tag) {
        CompoundTag data = new CompoundTag();
        {
            data.putString("LLMSite", llmSite);
            data.putString("LLMModel", llmModel);
            data.putString("FallbackLLMSite", fallbackLlmSite);
            data.putString("FallbackLLMModel", fallbackLlmModel);
            data.putString("WebSearchSite", webSearchSite);
            data.putString("WebSearchModel", webSearchModel);
            data.putString("SelfTalkSite", selfTalkSite);
            data.putString("SelfTalkModel", selfTalkModel);
            data.putString("TTSSiteName", ttsSite);
            data.putString("TTSModel", ttsModel);
            data.putString("TTSLanguage", ttsLanguage);
            data.putString("ChatLanguage", chatLanguage);
            data.putString("OwnerName", ownerName);
            data.putString("CustomSetting", customSetting);
        }
        tag.put("MaidAIChat", data);
        return tag;
    }

    public CompoundTag writeToTagForClientSync(CompoundTag tag) {
        return this.writeToTag(tag);
    }
}
