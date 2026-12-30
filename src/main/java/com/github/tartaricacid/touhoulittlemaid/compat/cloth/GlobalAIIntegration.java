package com.github.tartaricacid.touhoulittlemaid.compat.cloth;

import com.github.tartaricacid.touhoulittlemaid.ai.service.stt.STTApiType;
import com.github.tartaricacid.touhoulittlemaid.client.sound.record.MicrophoneManager;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.OpenRouterWebSearchEngine;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.ReasoningEffort;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.UserInventoryContextMode;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.gui.entries.DropdownBoxEntry;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.LanguageInfo;
import net.minecraft.network.chat.Component;
import org.apache.commons.lang3.StringUtils;

import java.util.SortedMap;

public class GlobalAIIntegration {
    private static final String DEFAULT_LANGUAGE = "en_us";

    public static void aiChat(ConfigBuilder root, ConfigEntryBuilder entryBuilder) {
        ConfigCategory aiChat = root.getOrCreateCategory(Component.translatable("config.touhou_little_maid.global_ai"));
        llmConfig(entryBuilder, aiChat);
        selfTalkConfig(entryBuilder, aiChat);
        ttsConfig(entryBuilder, aiChat);
        sttConfig(entryBuilder, aiChat);
    }

    private static void sttConfig(ConfigEntryBuilder entryBuilder, ConfigCategory aiChat) {
        SubCategoryBuilder builder = entryBuilder.startSubCategory(Component.translatable("config.touhou_little_maid.global_ai.stt"));
        builder.setExpanded(true);

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.stt_enable"), AIConfig.STT_ENABLED.get())
                .setDefaultValue(true).setTooltip(Component.translatable("config.touhou_little_maid.global_ai.stt_enable.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.STT_ENABLED.set(s);
                    AIConfig.STT_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startEnumSelector(Component.translatable("config.touhou_little_maid.global_ai.stt_type"), STTApiType.class, AIConfig.STT_TYPE.get())
                .setDefaultValue(STTApiType.PLAYER2).setTooltip(Component.translatable("config.touhou_little_maid.global_ai.stt_type.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.STT_TYPE.set(s);
                    AIConfig.STT_TYPE.save();
                }).build());

        builder.add(entryBuilder.startSelector(Component.translatable("config.touhou_little_maid.global_ai.stt_microphone"),
                        MicrophoneManager.getAllMicrophoneName(), AIConfig.STT_MICROPHONE.get())
                .setDefaultValue(StringUtils.EMPTY).setTooltip(Component.translatable("config.touhou_little_maid.global_ai.stt_microphone.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.STT_MICROPHONE.set(s);
                    AIConfig.STT_MICROPHONE.save();
                }).build());

        builder.add(entryBuilder.startIntSlider(Component.translatable("config.touhou_little_maid.global_ai.maid_can_chat_distance"),
                        AIConfig.MAID_CAN_CHAT_DISTANCE.get(), 1, 256).setDefaultValue(12)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.maid_can_chat_distance.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.MAID_CAN_CHAT_DISTANCE.set(s);
                    AIConfig.MAID_CAN_CHAT_DISTANCE.save();
                }).build());

        builder.add(entryBuilder.startStrField(Component.translatable("config.touhou_little_maid.global_ai.stt_proxy_address"), AIConfig.STT_PROXY_ADDRESS.get())
                .setDefaultValue(StringUtils.EMPTY)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.stt_proxy_address.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.STT_PROXY_ADDRESS.set(s);
                    AIConfig.STT_PROXY_ADDRESS.save();
                }).build());

        aiChat.addEntry(builder.build());
    }

    private static void ttsConfig(ConfigEntryBuilder entryBuilder, ConfigCategory aiChat) {
        SubCategoryBuilder builder = entryBuilder.startSubCategory(Component.translatable("config.touhou_little_maid.global_ai.tts"));
        builder.setExpanded(true);

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.tts_enable"), AIConfig.TTS_ENABLED.get())
                .setDefaultValue(true).setTooltip(Component.translatable("config.touhou_little_maid.global_ai.tts_enable.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.TTS_ENABLED.set(s);
                    AIConfig.TTS_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startStrField(Component.translatable("config.touhou_little_maid.global_ai.tts_proxy_address"), AIConfig.TTS_PROXY_ADDRESS.get())
                .setDefaultValue(StringUtils.EMPTY)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.tts_proxy_address.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.TTS_PROXY_ADDRESS.set(s);
                    AIConfig.TTS_PROXY_ADDRESS.save();
                }).build());

        SortedMap<String, LanguageInfo> languages = Minecraft.getInstance().getLanguageManager().getLanguages();
        builder.add(entryBuilder.startStringDropdownMenu(Component.translatable("config.touhou_little_maid.global_ai.tts_language"),
                        AIConfig.TTS_LANGUAGE.get(), Component::literal, cell(languages)).setSelections(languages.keySet())
                .setDefaultValue(DEFAULT_LANGUAGE).setTooltip(Component.translatable("config.touhou_little_maid.global_ai.tts_language.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.TTS_LANGUAGE.set(s);
                    AIConfig.TTS_LANGUAGE.save();
                }).build());

        aiChat.addEntry(builder.build());
    }

    private static void llmConfig(ConfigEntryBuilder entryBuilder, ConfigCategory aiChat) {
        SubCategoryBuilder builder = entryBuilder.startSubCategory(Component.translatable("config.touhou_little_maid.global_ai.llm"));
        builder.setExpanded(true);

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.llm_enable"), AIConfig.LLM_ENABLED.get())
                .setDefaultValue(true).setTooltip(Component.translatable("config.touhou_little_maid.global_ai.llm_enable.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.LLM_ENABLED.set(s);
                    AIConfig.LLM_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.auto_gen_setting_enabled"), AIConfig.AUTO_GEN_SETTING_ENABLED.get())
                .setDefaultValue(true).setTooltip(Component.translatable("config.touhou_little_maid.global_ai.auto_gen_setting_enabled.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.AUTO_GEN_SETTING_ENABLED.set(s);
                    AIConfig.AUTO_GEN_SETTING_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startStrField(Component.translatable("config.touhou_little_maid.global_ai.llm_proxy_address"), AIConfig.LLM_PROXY_ADDRESS.get())
                .setDefaultValue(StringUtils.EMPTY)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.llm_proxy_address.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.LLM_PROXY_ADDRESS.set(s);
                    AIConfig.LLM_PROXY_ADDRESS.save();
                }).build());

        builder.add(entryBuilder.startIntField(Component.translatable("config.touhou_little_maid.global_ai.maid_history_compress_token_limit"),
                        AIConfig.MAID_HISTORY_COMPRESS_TOKEN_LIMIT.get())
                .setDefaultValue(48).setMin(8).setMax(1024)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.maid_history_compress_token_limit.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.MAID_HISTORY_COMPRESS_TOKEN_LIMIT.set(s);
                    AIConfig.MAID_HISTORY_COMPRESS_TOKEN_LIMIT.save();
                }).build());

        builder.add(entryBuilder.startIntField(Component.translatable("config.touhou_little_maid.global_ai.max_tokens_per_player"), AIConfig.MAX_TOKENS_PER_PLAYER.get())
                .setDefaultValue(Integer.MAX_VALUE)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.max_tokens_per_player.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.MAX_TOKENS_PER_PLAYER.set(s);
                    AIConfig.MAX_TOKENS_PER_PLAYER.save();
                }).build());

        builder.add(entryBuilder.startEnumSelector(Component.translatable("config.touhou_little_maid.global_ai.reasoning_effort"),
                        ReasoningEffort.class, AIConfig.REASONING_EFFORT.get())
                .setDefaultValue(ReasoningEffort.HIGH)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.reasoning_effort.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.REASONING_EFFORT.set(s);
                    AIConfig.REASONING_EFFORT.save();
                }).build());

        builder.add(entryBuilder.startIntField(Component.translatable("config.touhou_little_maid.global_ai.max_completion_tokens"),
                        AIConfig.MAX_COMPLETION_TOKENS.get())
                .setDefaultValue(0).setMin(0).setMax(Integer.MAX_VALUE)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.max_completion_tokens.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.MAX_COMPLETION_TOKENS.set(s);
                    AIConfig.MAX_COMPLETION_TOKENS.save();
                }).build());

        builder.add(entryBuilder.startDoubleField(Component.translatable("config.touhou_little_maid.global_ai.chat_temperature"),
                        AIConfig.CHAT_TEMPERATURE.get())
                .setDefaultValue(AIConfig.TEMPERATURE_OMIT).setMin(AIConfig.TEMPERATURE_OMIT).setMax(AIConfig.TEMPERATURE_MAX)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.chat_temperature.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.CHAT_TEMPERATURE.set(s);
                    AIConfig.CHAT_TEMPERATURE.save();
                }).build());

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.llm_streaming_enabled"), AIConfig.LLM_STREAMING_ENABLED.get())
                .setDefaultValue(true)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.llm_streaming_enabled.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.LLM_STREAMING_ENABLED.set(s);
                    AIConfig.LLM_STREAMING_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.llm_show_reasoning_preview"), AIConfig.LLM_SHOW_REASONING_PREVIEW.get())
                .setDefaultValue(true)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.llm_show_reasoning_preview.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.LLM_SHOW_REASONING_PREVIEW.set(s);
                    AIConfig.LLM_SHOW_REASONING_PREVIEW.save();
                }).build());

        builder.add(entryBuilder.startEnumSelector(Component.translatable("config.touhou_little_maid.global_ai.openrouter_web_search_engine"),
                        OpenRouterWebSearchEngine.class, AIConfig.OPEN_ROUTER_WEB_SEARCH_ENGINE.get())
                .setDefaultValue(OpenRouterWebSearchEngine.AUTO)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.openrouter_web_search_engine.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.OPEN_ROUTER_WEB_SEARCH_ENGINE.set(s);
                    AIConfig.OPEN_ROUTER_WEB_SEARCH_ENGINE.save();
                }).build());

        builder.add(entryBuilder.startEnumSelector(Component.translatable("config.touhou_little_maid.global_ai.user_inventory_context_mode"),
                        UserInventoryContextMode.class, AIConfig.USER_INVENTORY_CONTEXT_MODE.get())
                .setDefaultValue(UserInventoryContextMode.BASIC)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.user_inventory_context_mode.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.USER_INVENTORY_CONTEXT_MODE.set(s);
                    AIConfig.USER_INVENTORY_CONTEXT_MODE.save();
                }).build());

        aiChat.addEntry(builder.build());
    }

    private static void selfTalkConfig(ConfigEntryBuilder entryBuilder, ConfigCategory aiChat) {
        SubCategoryBuilder builder = entryBuilder.startSubCategory(Component.translatable("config.touhou_little_maid.global_ai.self_talk"));
        builder.setExpanded(true);

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.self_talk_enabled"),
                        AIConfig.SELF_TALK_ENABLED.get())
                .setDefaultValue(true)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_enabled.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_ENABLED.set(s);
                    AIConfig.SELF_TALK_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.self_talk_force_main_llm"),
                        AIConfig.SELF_TALK_FORCE_MAIN_LLM.get())
                .setDefaultValue(false)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_force_main_llm.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_FORCE_MAIN_LLM.set(s);
                    AIConfig.SELF_TALK_FORCE_MAIN_LLM.save();
                }).build());

        builder.add(entryBuilder.startIntField(Component.translatable("config.touhou_little_maid.global_ai.self_talk_min_interval_seconds"),
                        AIConfig.SELF_TALK_MIN_INTERVAL_SECONDS.get())
                .setDefaultValue(300).setMin(30).setMax(3600)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_min_interval_seconds.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_MIN_INTERVAL_SECONDS.set(s);
                    AIConfig.SELF_TALK_MIN_INTERVAL_SECONDS.save();
                }).build());

        builder.add(entryBuilder.startIntField(Component.translatable("config.touhou_little_maid.global_ai.self_talk_max_interval_seconds"),
                        AIConfig.SELF_TALK_MAX_INTERVAL_SECONDS.get())
                .setDefaultValue(600).setMin(30).setMax(7200)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_max_interval_seconds.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_MAX_INTERVAL_SECONDS.set(s);
                    AIConfig.SELF_TALK_MAX_INTERVAL_SECONDS.save();
                }).build());

        builder.add(entryBuilder.startIntField(Component.translatable("config.touhou_little_maid.global_ai.self_talk_reactive_cooldown_seconds"),
                        AIConfig.SELF_TALK_REACTIVE_COOLDOWN_SECONDS.get())
                .setDefaultValue(60).setMin(10).setMax(3600)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_reactive_cooldown_seconds.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_REACTIVE_COOLDOWN_SECONDS.set(s);
                    AIConfig.SELF_TALK_REACTIVE_COOLDOWN_SECONDS.save();
                }).build());

        builder.add(entryBuilder.startIntField(Component.translatable("config.touhou_little_maid.global_ai.self_talk_owner_cooldown_seconds"),
                        AIConfig.SELF_TALK_OWNER_COOLDOWN_SECONDS.get())
                .setDefaultValue(90).setMin(0).setMax(3600)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_owner_cooldown_seconds.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_OWNER_COOLDOWN_SECONDS.set(s);
                    AIConfig.SELF_TALK_OWNER_COOLDOWN_SECONDS.save();
                }).build());

        builder.add(entryBuilder.startIntSlider(Component.translatable("config.touhou_little_maid.global_ai.self_talk_max_owner_distance"),
                        AIConfig.SELF_TALK_MAX_OWNER_DISTANCE.get(), 1, 256)
                .setDefaultValue(25)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_max_owner_distance.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_MAX_OWNER_DISTANCE.set(s);
                    AIConfig.SELF_TALK_MAX_OWNER_DISTANCE.save();
                }).build());

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.self_talk_banter_enabled"),
                        AIConfig.SELF_TALK_BANTER_ENABLED.get())
                .setDefaultValue(true)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_banter_enabled.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_BANTER_ENABLED.set(s);
                    AIConfig.SELF_TALK_BANTER_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startBooleanToggle(Component.translatable("config.touhou_little_maid.global_ai.self_talk_banter_tools_enabled"),
                        AIConfig.SELF_TALK_BANTER_TOOLS_ENABLED.get())
                .setDefaultValue(true)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_banter_tools_enabled.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_BANTER_TOOLS_ENABLED.set(s);
                    AIConfig.SELF_TALK_BANTER_TOOLS_ENABLED.save();
                }).build());

        builder.add(entryBuilder.startIntSlider(Component.translatable("config.touhou_little_maid.global_ai.self_talk_banter_chance"),
                        AIConfig.SELF_TALK_BANTER_CHANCE.get(), 0, 100)
                .setDefaultValue(45)
                .setTooltip(Component.translatable("config.touhou_little_maid.global_ai.self_talk_banter_chance.tooltip"))
                .setSaveConsumer(s -> {
                    AIConfig.SELF_TALK_BANTER_CHANCE.set(s);
                    AIConfig.SELF_TALK_BANTER_CHANCE.save();
                }).build());

        aiChat.addEntry(builder.build());
    }

    private static DropdownBoxEntry.SelectionCellCreator<String> cell(SortedMap<String, LanguageInfo> languages) {
        LanguageInfo defaultLanguage = languages.get(DEFAULT_LANGUAGE);
        return new DropdownBoxEntry.DefaultSelectionCellCreator<>(i -> languages.getOrDefault(i, defaultLanguage).toComponent());
    }
}
