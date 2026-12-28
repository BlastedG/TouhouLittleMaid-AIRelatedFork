package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.ClientSideLLMRequests;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

/**
 * 客户端 → 服务端：回传一次由客户端代为执行的 LLM 调用结果。
 * <p>
 * 响应体由服务端解析，客户端只是传输层：工具调用、历史写入与 token 统计
 * 全部仍在服务端完成。
 *
 * @param requestId  与请求对应的关联 id
 * @param statusCode HTTP 状态码，出错时无意义
 * @param body       HTTP 响应体，出错时为 null
 * @param error      客户端侧的失败原因（站点缺失、网络异常等），成功时为 null
 */
public record ClientLLMResponsePacket(UUID requestId, int statusCode,
                                      @Nullable String body, @Nullable String error) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ClientLLMResponsePacket> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("client_llm_response"));

    /**
     * 响应体与错误信息的字节上限，理由同 {@link ClientLLMRequestPacket#MAX_BODY_BYTES}：
     * 默认的 32767 字节上限对 LLM 响应而言过小。
     */
    public static final int MAX_BODY_BYTES = 1_000_000;

    public static final StreamCodec<ByteBuf, ClientLLMResponsePacket> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ClientLLMResponsePacket decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            UUID requestId = buf.readUUID();
            int statusCode = buf.readVarInt();
            String body = buf.readBoolean() ? buf.readUtf(MAX_BODY_BYTES) : null;
            String error = buf.readBoolean() ? buf.readUtf(MAX_BODY_BYTES) : null;
            return new ClientLLMResponsePacket(requestId, statusCode, body, error);
        }

        @Override
        public void encode(ByteBuf byteBuf, ClientLLMResponsePacket message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeUUID(message.requestId);
            buf.writeVarInt(message.statusCode);
            buf.writeBoolean(message.body != null);
            if (message.body != null) {
                buf.writeUtf(message.body, MAX_BODY_BYTES);
            }
            buf.writeBoolean(message.error != null);
            if (message.error != null) {
                buf.writeUtf(message.error, MAX_BODY_BYTES);
            }
        }
    };

    public static void handle(ClientLLMResponsePacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> ClientSideLLMRequests.completeOnServer(message, context));
        }
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}