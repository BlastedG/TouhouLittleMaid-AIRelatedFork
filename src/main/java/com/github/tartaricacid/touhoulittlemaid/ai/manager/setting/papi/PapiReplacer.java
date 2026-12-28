package com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.skill.SkillLoader;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSSite;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Maps;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.core.lookup.StrSubstitutor;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.*;

/**
 * 因为现在的大语言模型基本都有多语言支持，故直接用英文写设定文件
 * <p>
 * 此类仅负责部分固定的提示词中的关键词替换与语言格式化
 * <p>
 * 女仆实时上下文的注册与取值由 context skill 系统负责
 */
public class PapiReplacer {
    private static final Map<String, String> LANGUAGE_DISPLAY_CACHE = new ConcurrentHashMap<>();

    private PapiReplacer() {
    }

    /**
     * 基础设定提示词的关键字替换
     */
    public static String replaceSetting(String input, EntityMaid maid, String language) {
        String ttsLanguage = maid.getAiChatManager().getTTSLanguage();
        boolean ttsEnabled = isTtsEnabled(maid);
        return replaceSetting(
                input,
                getOwnerName(maid),
                language,
                ttsLanguage,
                SkillLoader.getSkillSummary(),
                SharedConstants.getCurrentVersion().getName(),
                ttsEnabled
        );
    }

    static String replaceSetting(String input, String ownerName, String chatLanguage, String ttsLanguage,
                                 String availableSkills, String gameVersion, boolean ttsEnabled) {
        Map<String, String> valueMap = Util.make(Maps.newHashMap(), map -> {
            map.put("main_setting", input);
            map.put("owner_name", ownerName);
            map.put("chat_language", getChatLanguage(chatLanguage));
            map.put("tts_language", language(ttsLanguage));
            map.put("available_skills", availableSkills);
            map.put("game_version", gameVersion);
        });

        StrSubstitutor substitutor = new StrSubstitutor(valueMap);
        String base = substitutor.replace(FULL_SETTING);
        boolean sameLanguage = normalizeLanguageTag(chatLanguage).equals(normalizeLanguageTag(ttsLanguage));
        if (!ttsEnabled || sameLanguage) {
            return base + substitutor.replace(OUTPUT_FORMAT_REQUIREMENTS_SAME_LANGUAGES);
        }
        return base + substitutor.replace(OUTPUT_FORMAT_REQUIREMENTS_DIFFERENT_LANGUAGES);
    }

    public static String getChatLanguage(String languageTag) {
        return language(languageTag);
    }

    public static String getTtsLanguage(EntityMaid maid) {
        return language(maid.getAiChatManager().getTTSLanguage());
    }

    public static String getOwnerName(EntityMaid maid) {
        String ownerName = maid.getAiChatManager().ownerName;
        if (StringUtils.isBlank(ownerName)) {
            return DEFAULT_OWNER_NAME;
        }
        return ownerName;
    }

    private static boolean isTtsEnabled(EntityMaid maid) {
        boolean configEnabled = true;
        if (AIConfig.TTS_ENABLED != null) {
            try {
                configEnabled = AIConfig.TTS_ENABLED.get();
            } catch (IllegalStateException ignored) {
                // Config not loaded yet; default to enabled
            }
        }
        if (!configEnabled) {
            return false;
        }
        TTSSite site = maid.getAiChatManager().getTTSSite();
        return site != null && site.enabled();
    }

    static String normalizeLanguageTag(String languageTag) {
        if (StringUtils.isBlank(languageTag)) {
            return StringUtils.EMPTY;
        }
        return languageTag.trim().replace('-', '_').toLowerCase(Locale.ENGLISH);
    }

    /**
     * 不能调用 LanguageManager，那个是客户端方法
     */
    private static String language(String languageTag) {
        String safeTag = StringUtils.defaultString(languageTag);
        return LANGUAGE_DISPLAY_CACHE.computeIfAbsent(safeTag, tag -> {
            String normalized = tag;
            String[] parts = normalized.split("_");
            if (parts.length == 2) {
                normalized = parts[0] + "-" + parts[1].toUpperCase(Locale.ENGLISH);
            }
            Locale locale = Locale.forLanguageTag(normalized);
            return LANGUAGE_FORMAT.formatted(locale.getDisplayLanguage(), locale.getDisplayCountry());
        });
    }

}
