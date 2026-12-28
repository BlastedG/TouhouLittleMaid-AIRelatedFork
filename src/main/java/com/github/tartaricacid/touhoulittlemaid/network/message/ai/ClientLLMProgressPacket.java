package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.ClientSideLLMRequests;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

/**
 * 客户端 → 服务端：流式请求执行期间的推理片段预览与心跳通知。
 */
public record ClientLLMProgressPacket(UUID requestId, String snippet) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ClientLLMProgressPacket> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("client_llm_progress"));

    public static final int MAX_SNIPPET_BYTES = 512;

    public static final StreamCodec<ByteBuf, ClientLLMProgressPacket> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ClientLLMProgressPacket decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            return new ClientLLMProgressPacket(buf.readUUID(), buf.readUtf(MAX_SNIPPET_BYTES));
        }

        @Override
        public void encode(ByteBuf byteBuf, ClientLLMProgressPacket message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeUUID(message.requestId);
            buf.writeUtf(message.snippet, MAX_SNIPPET_BYTES);
        }
    };

    public static void handle(ClientLLMProgressPacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> ClientSideLLMRequests.onProgressOnServer(message, context));
        }
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
