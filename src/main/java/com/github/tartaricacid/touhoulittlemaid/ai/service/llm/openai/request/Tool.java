package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.request;

import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.FunctionTool;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

import javax.annotation.Nullable;

public class Tool {
    /**
     * 一般情况下都是这个值，仅在子 Agent 调用模型内置工具（如联网搜索）时为其他值
     */
    @SerializedName("type")
    private String type = "function";

    @SerializedName("function")
    private FunctionTool function;

    @SerializedName("web_search")
    private JsonObject webSearch = null;

    public Tool(FunctionTool function) {
        this.function = function;
    }

    private Tool(String type, @Nullable FunctionTool function, @Nullable JsonObject webSearch) {
        this.type = type;
        this.function = function;
        this.webSearch = webSearch;
    }

    /**
     * 构建 Kimi (Moonshot) 内置的 $web_search 工具声明：
     * {@code {"type": "builtin_function", "function": {"name": "$web_search"}}}
     */
    public static Tool kimiBuiltinWebSearch() {
        FunctionTool fn = FunctionTool.create().setName("$web_search").setStrict(null);
        return new Tool("builtin_function", fn, null);
    }

    /**
     * 构建智谱 GLM 内置的 web_search 工具声明：
     * {@code {"type": "web_search", "web_search": {"enable": true, "search_result": true}}}
     */
    public static Tool zhipuWebSearch() {
        JsonObject ws = new JsonObject();
        ws.addProperty("enable", true);
        ws.addProperty("search_result", true);
        return new Tool("web_search", null, ws);
    }

    /**
     * 构建通用的内置工具声明（如 {@code {"type": "web_search"}}）
     */
    public static Tool builtinType(String type) {
        return new Tool(type, null, null);
    }
}
