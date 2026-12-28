package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record MaidAIChatStatePacket(boolean open) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<MaidAIChatStatePacket> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("maid_ai_chat_state"));
    public static final StreamCodec<ByteBuf, MaidAIChatStatePacket> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, MaidAIChatStatePacket::open,
            MaidAIChatStatePacket::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(MaidAIChatStatePacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> handle(message, (ServerPlayer) context.player()));
        }
    }

    private static void handle(MaidAIChatStatePacket message, @Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }
        MaidSelfTalkManager.setOwnerChatScreenOpen(player.getUUID(), message.open);
    }
}

