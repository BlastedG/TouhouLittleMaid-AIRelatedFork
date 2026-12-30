package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.ClientSideLLMExecutor;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

/**
 * 服务端 → 客户端：请求由玩家客户端代为执行一次 LLM 调用。
 * <p>
 * 只传递站点 id 与请求体，不传递 URL、密钥或任何站点配置：
 * 客户端从自己本地的 sites 配置中解析该 id，因此密钥不会经过服务端与网络。
 *
 * @param requestId        用于匹配响应的关联 id
 * @param siteId           站点 id，由客户端在本机配置中解析
 * @param body             已序列化好的请求体，客户端按原样发送
 * @param allowTemperature 本次请求是否允许客户端按本地模型配置注入 temperature
 */
public record ClientLLMRequestPacket(UUID requestId, String siteId, String body, boolean allowTemperature) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<ClientLLMRequestPacket> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("client_llm_request"));

    /**
     * 请求体的字节上限。
     * <p>
     * 必须显式指定：{@code writeUtf}/{@code readUtf} 的默认上限只有 32767 字节，
     * 而带历史的请求体（系统提示词约 17K 字符再加历史记录）很容易超过它。
     * 同时要低于 Minecraft 自定义数据包 1 MiB 的硬上限，为 UUID、长度前缀等留出余量。
     */
    public static final int MAX_BODY_BYTES = 1_000_000;

    /**
     * 请求体是否超出可发送上限。发送前需先检查，否则编码阶段会抛异常而不是给出可读的错误。
     */
    public static boolean isBodyTooLarge(String body) {
        return body.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES;
    }

    public static final StreamCodec<ByteBuf, ClientLLMRequestPacket> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ClientLLMRequestPacket decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            return new ClientLLMRequestPacket(buf.readUUID(), buf.readUtf(), buf.readUtf(MAX_BODY_BYTES), buf.readBoolean());
        }

        @Override
        public void encode(ByteBuf byteBuf, ClientLLMRequestPacket message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeUUID(message.requestId);
            buf.writeUtf(message.siteId);
            buf.writeUtf(message.body, MAX_BODY_BYTES);
            buf.writeBoolean(message.allowTemperature);
        }
    };

    public static void handle(ClientLLMRequestPacket message, IPayloadContext context) {
        if (context.flow().isClientbound()) {
            context.enqueueWork(() -> onHandle(message));
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static void onHandle(ClientLLMRequestPacket message) {
        ClientSideLLMExecutor.execute(message.requestId, message.siteId, message.body, message.allowTemperature);
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}