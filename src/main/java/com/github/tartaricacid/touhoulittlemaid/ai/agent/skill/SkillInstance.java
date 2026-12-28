package com.github.tartaricacid.touhoulittlemaid.ai.agent.skill;

import javax.annotation.Nullable;
import java.util.Map;

/**
 *
 * @param name        Skill 的名称；最多 64 个字符，仅限小写字母、数字和连字符，不得以连字符开头或结尾
 * @param description 描述 Skill 的效果以及何时使用；最多 1024 个字符，非空
 * @param metadata    元数据，任意字符串键值映射
 * @param body        Skill 的主体内容，包含技能说明等，格式没有限制
 * @param references  参考资料，键为参考资料名称（带拓展名），值为对应文件的内容
 */
public record SkillInstance(
        String name,
        String description,
        @Nullable Map<String, String> metadata,
        String body,
        Map<String, String> references
) {
    public static final String TLM_TYPE = "tlm-type";
    public static final String KNOWLEDGE = "knowledge";

    /**
     * 是否为知识库类型 skill。
     * <p>
     * 该标记目前仅用于展示（例如 {@code /tlm aichat skills} 的列表标注），
     * 不再影响检索方式：所有 skill 都会把正文与对应语言的参考文件原样回填给模型。
     * 早期版本会把此类型交给子 agent 做信息提取，但那会丢失未被当前问题覆盖的内容，
     * 并把来源错误地标成 Minecraft Wiki，故已移除。
     */
    public boolean isKnowledgeType() {
        if (this.metadata == null || this.metadata.isEmpty() || !this.metadata.containsKey(TLM_TYPE)) {
            return false;
        }
        String type = this.metadata.get(TLM_TYPE);
        return KNOWLEDGE.equalsIgnoreCase(type);
    }
}
