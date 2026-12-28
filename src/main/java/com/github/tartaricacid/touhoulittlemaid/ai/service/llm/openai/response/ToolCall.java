package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.response;

import com.google.gson.annotations.SerializedName;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import javax.annotation.Nullable;
import java.util.Optional;

public class ToolCall {
    /**
     * extra_content 需要经 NBT 往返，故以 JSON 字符串形式存储
     */
    private static final Codec<JsonElement> EXTRA_CONTENT_CODEC = Codec.STRING.xmap(
            ToolCall::parseExtraContent,
            JsonElement::toString);

    public static Codec<ToolCall> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.optionalFieldOf("id").forGetter(s -> Optional.ofNullable(s.id)),
            FunctionToolCall.CODEC.optionalFieldOf("function").forGetter(s -> Optional.ofNullable(s.functionToolCall)),
            // Gemini 3.1+ 要求在回传工具调用时带上 thought_signature，而女仆历史会写入 NBT，
            // 因此这里必须持久化：否则存档重载后签名丢失，Gemini 会拒绝后续请求。
            EXTRA_CONTENT_CODEC.optionalFieldOf("extra_content").forGetter(s -> Optional.ofNullable(s.extraContent))
    ).apply(instance, (id, call, extra) ->
            new ToolCall(id.orElse(null), call.orElse(null), extra.orElse(null))));

    /**
     * 解析失败时返回 {@link JsonNull} 而非抛出，避免损坏的签名导致整段历史读取失败
     */
    private static JsonElement parseExtraContent(String raw) {
        try {
            return JsonParser.parseString(raw);
        } catch (JsonSyntaxException e) {
            return JsonNull.INSTANCE;
        }
    }

    @SerializedName("id")
    private String id;

    @SerializedName("type")
    private String type = "function";

    @SerializedName("function")
    private FunctionToolCall functionToolCall;

    // Added to preserve Gemini 3.1+ reasoning state (thought_signature)
    @SerializedName("extra_content")
    @Nullable
    private JsonElement extraContent = null;

    public ToolCall(String id, FunctionToolCall functionToolCall) {
        this(id, functionToolCall, null);
    }

    public ToolCall(String id, FunctionToolCall functionToolCall, @Nullable JsonElement extraContent) {
        this.id = id;
        this.functionToolCall = functionToolCall;
        this.extraContent = extraContent;
    }

    public String getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public FunctionToolCall getFunction() {
        return functionToolCall;
    }

    public JsonElement getExtraContent() {
        return extraContent;
    }

    public void setExtraContent(JsonElement extraContent) {
        this.extraContent = extraContent;
    }
}