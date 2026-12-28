package com.github.tartaricacid.touhoulittlemaid.ai.service;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;

public final class ErrorCode {
    public static final int REQUEST_SENDING_ERROR = 0;
    public static final int REQUEST_RECEIVED_ERROR = 1;
    public static final int JSON_DECODE_ERROR = 2;
    public static final int CHAT_CHOICE_IS_EMPTY = 3;
    public static final int CHAT_TEXT_IS_EMPTY = 4;
    public static final int MICROPHONE_NOT_FOUND = 5;
    public static final int CHAT_TOKEN_LIMIT_EXCEEDED = 6;
    /**
     * 网关以 HTTP 200 返回了语义上的失败（例如 OpenRouter 的 {@code finish_reason=error}），
     * 与「模型输出为空」是两回事，需要区分开以免误导排查方向
     */
    public static final int LLM_PROVIDER_ERROR = 7;
    /**
     * 该站点需要由玩家客户端代为请求，但客户端侧的配置缺失或请求失败
     */
    public static final int CLIENT_SIDE_ERROR = 8;

    private static final int MAX_MESSAGE_LENGTH = 1000;

    public static String sanitizeMessage(@Nullable String message) {
        if (StringUtils.isBlank(message)) {
            return "Unknown error";
        }
        return StringUtils.abbreviate(message, MAX_MESSAGE_LENGTH);
    }

    public static MutableComponent getErrorMessage(ServiceType serviceType, int errorCode, @Nullable String message) {
        String safeMessage = sanitizeMessage(message);
        if (serviceType == ServiceType.LLM) {
            switch (errorCode) {
                case ErrorCode.REQUEST_SENDING_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.llm.request_sending_error", safeMessage);
                }
                case ErrorCode.REQUEST_RECEIVED_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.llm.request_received_error", safeMessage);
                }
                case ErrorCode.JSON_DECODE_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.llm.json_decode_error", safeMessage);
                }
                case ErrorCode.CHAT_CHOICE_IS_EMPTY -> {
                    return Component.translatable("ai.touhou_little_maid.chat.llm.chat_choice_is_empty", safeMessage);
                }
                case ErrorCode.CHAT_TEXT_IS_EMPTY -> {
                    return Component.translatable("ai.touhou_little_maid.chat.llm.chat_text_is_empty", safeMessage);
                }
                case ErrorCode.LLM_PROVIDER_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.llm.provider_error", safeMessage);
                }
                case ErrorCode.CLIENT_SIDE_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.llm.client_side_error", safeMessage);
                }
                case ErrorCode.CHAT_TOKEN_LIMIT_EXCEEDED -> {
                    return Component.translatable("message.touhou_little_maid.ai_chat.max_tokens_limit");
                }
            }
        }

        if (serviceType == ServiceType.TTS) {
            switch (errorCode) {
                case ErrorCode.REQUEST_SENDING_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.tts.request_sending_error", safeMessage);
                }
                case ErrorCode.REQUEST_RECEIVED_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.tts.request_received_error", safeMessage);
                }
            }
        }

        if (serviceType == ServiceType.STT) {
            switch (errorCode) {
                case ErrorCode.REQUEST_SENDING_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.stt.request_sending_error", safeMessage);
                }
                case ErrorCode.REQUEST_RECEIVED_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.stt.request_received_error", safeMessage);
                }
                case ErrorCode.JSON_DECODE_ERROR -> {
                    return Component.translatable("ai.touhou_little_maid.chat.stt.json_decode_error", safeMessage);
                }
                case ErrorCode.MICROPHONE_NOT_FOUND -> {
                    return Component.translatable("ai.touhou_little_maid.chat.stt.no_microphone");
                }
            }
        }

        return Component.empty();
    }
}
