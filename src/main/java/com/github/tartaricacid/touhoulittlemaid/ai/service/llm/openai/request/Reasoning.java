package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request;

import com.google.gson.annotations.SerializedName;

/**
 * 统一的 reasoning 对象，以嵌套的 {@code reasoning} 字段发送。
 * <p>
 * 与 {@code reasoning_effort}（OpenAI 旧式的顶层字符串）不同，这是 OpenRouter 文档化的现代写法。
 * 站点自行声明接受哪种形式，见 {@code LLMOpenAISite#usesReasoningObject()}。
 * <p>
 * 注意：reasoning token 会计入 max_completion_tokens 的预算。
 */
public class Reasoning {
    @SerializedName("effort")
    private final String effort;

    private Reasoning(String effort) {
        this.effort = effort;
    }

    /**
     * @param effort 取值参考 OpenRouter：max / xhigh / high / medium / low / minimal / none
     */
    public static Reasoning effort(String effort) {
        return new Reasoning(effort);
    }
}