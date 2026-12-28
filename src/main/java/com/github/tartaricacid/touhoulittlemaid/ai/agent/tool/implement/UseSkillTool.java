package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.skill.SkillInstance;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.skill.SkillLoader;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request.ChatCompletion;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.mojang.serialization.Codec;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class UseSkillTool implements ITool<String> {
    public static final String TOOL_ID = "use_skill";
    private static final String NAME_PARAMETER_ID = "name";
    /**
     * 单次回填内容的上限。skill 由用户提供，大小不可控，
     * 过大的正文会长期占据上下文，因此截断并明确告知模型。
     */
    private static final int MAX_CONTENT_CHARS = 16_000;
    private static final String SUMMARY = "Load detailed instructions for an available skill matching the task.";
    private static final String PARAMETER_DESC = "Exact available skill name.";

    private static final Codec<String> CODEC = Codec.STRING.fieldOf(NAME_PARAMETER_ID).codec();

    @Override
    public String id() {
        return TOOL_ID;
    }

    @Override
    public String summary(EntityMaid maid) {
        return SUMMARY;
    }

    @Override
    public Parameter parameters(ObjectParameter root, EntityMaid maid) {
        Map<String, SkillInstance> skills = SkillLoader.getAllSkills();
        StringParameter skillId = StringParameter.create();
        skillId.setDescription(PARAMETER_DESC);
        if (!skills.isEmpty()) {
            skillId.addEnumValues(skills.keySet().toArray(String[]::new));
        }
        root.addProperties(NAME_PARAMETER_ID, skillId);
        return root;
    }

    @Override
    public Codec<String> codec() {
        return CODEC;
    }

    @Override
    public boolean trigger(EntityMaid maid, ChatCompletion chatCompletion) {
        return !SkillLoader.isEmpty();
    }

    @Override
    public LLMCallback onCall(String toolCallId, String result, LLMCallback callback) {
        SkillInstance selected = SkillLoader.getSkill(result);

        if (selected == null) {
            List<String> values = Lists.newArrayList(SkillLoader.getAllSkills().keySet());
            String text = "Unknown skill name '%s'".formatted(result);
            String invalidMsg = ITool.invalidParam(NAME_PARAMETER_ID, values, text);
            return callback.addToolResult(invalidMsg, toolCallId);
        }

        // 直接返回 skill 正文与其对应语言的参考文件，不再交给子 agent 做"信息提取"。
        // 之前的做法会把 skill 送进为 wiki 设计的 grounded 提取流程，代价是：
        // 1) 未被当前问题覆盖的内容会被判成 Unknown 而丢失——但 skill 本来就是给人读的整理好的知识；
        // 2) 结果被固定标成 "Source: Minecraft Wiki"，来源错误；
        // 3) 多一次请求 + 10 秒超时，超时会以 "Error: null" 的形式静默失败（慢模型必现）。
        String content = this.buildSkillContent(selected, callback.getChatManager());
        return callback.addToolResult(content, toolCallId);
    }

    /**
     * 拼出要回填给主 agent 的完整 skill 内容：正文 + 对应语言的参考文件。
     * <p>
     * 参考文件里往往是真正的细节（内置 skill 的知识几乎全在 references/en_us.md），
     * 因此不能只返回 body。
     */
    private String buildSkillContent(SkillInstance selected, MaidAIChatManager chatManager) {
        return formatSkillBody(selected, chatManager.getChatLanguage());
    }

    public static String formatSkillBody(SkillInstance selected, @Nullable String chatLanguage) {
        StringBuilder builder = new StringBuilder(selected.body().trim());

        // 把 en-US 这样的改成 en_us 这样的规范格式
        String rawLang = StringUtils.defaultIfBlank(chatLanguage, "en_us");
        String langKey = rawLang
                .replace('-', '_')
                .toLowerCase(Locale.ENGLISH);

        var references = selected.references();
        String reference = references.get(langKey + ".md");
        if (reference == null) {
            reference = references.get("en_us.md");
        }
        if (StringUtils.isNotBlank(reference)) {
            builder.append("\n\n").append(reference.trim());
        }

        // skill 由用户提供，大小不可控；截断上限保证单次工具结果不会挤占上下文
        if (builder.length() > MAX_CONTENT_CHARS) {
            builder.setLength(MAX_CONTENT_CHARS);
            builder.append("\n\n[Skill content truncated at %d characters]".formatted(MAX_CONTENT_CHARS));
        }
        return builder.toString();
    }

    @Override
    public String invocationSummary(String result) {
        return "%s { %s }".formatted(TOOL_ID, result);
    }
}
