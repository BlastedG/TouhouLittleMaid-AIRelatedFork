package com.github.tartaricacid.touhoulittlemaid.ai.service.llm;


import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.Client;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ErrorCode;
import com.google.gson.JsonSyntaxException;

import javax.annotation.Nullable;
import java.lang.reflect.Type;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.function.Consumer;

public interface LLMClient extends Client {
    /**
     * 大语言模型聊天接口
     *
     * @param callback 聊天回调，执行具体的二次对话逻辑或者后续游戏逻辑
     */
    void chat(LLMCallback callback);

    /**
     * 提供的工具方法，用来处理 HTTP 响应信息
     *
     * @param callback  回调
     * @param response  响应信息
     * @param throwable 响应的错误，没有错误时为 null
     * @param request   之前 HTTP 发送的的请求
     */
    default <T> void handleResponse(LLMCallback callback, HttpResponse<String> response,
                                    @Nullable Throwable throwable, @Nullable HttpRequest request,
                                    Consumer<T> onSuccess, Type type) {
        if (throwable != null) {
            callback.onFailure(request, throwable, ErrorCode.REQUEST_SENDING_ERROR);
            return;
        }
        handleResponse(callback, response.statusCode(), response.body(), null, request, onSuccess, type);
    }

    /**
     * 与上者等价，但直接接收状态码与响应体。
     * <p>
     * 用于响应并非由本进程的 HTTP 调用产生的场景（例如请求由玩家客户端代为执行），
     * 使两种传输方式共用同一套解析与错误处理逻辑。
     *
     * @param request 无对应 HTTP 请求时可为 null
     */
    default <T> void handleResponse(LLMCallback callback, int statusCode, @Nullable String body,
                                    @Nullable Throwable throwable, @Nullable HttpRequest request,
                                    Consumer<T> onSuccess, Type type) {
        if (throwable != null) {
            callback.onFailure(request, throwable, ErrorCode.REQUEST_SENDING_ERROR);
            return;
        }
        try {
            if (200 <= statusCode && statusCode < 300) {
                T message = GSON.fromJson(body, type);
                onSuccess.accept(message);
            } else {
                String message = "HTTP Error Code: %d, Response: %s".formatted(statusCode, body);
                callback.onFailure(request, new Throwable(message), ErrorCode.REQUEST_RECEIVED_ERROR);
            }
        } catch (JsonSyntaxException e) {
            String message = "Exception %s, JSON is: %s".formatted(e.getLocalizedMessage(), body);
            callback.onFailure(request, new Throwable(message), ErrorCode.JSON_DECODE_ERROR);
        }
    }
}
