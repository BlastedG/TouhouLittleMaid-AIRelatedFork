package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.ChatClientInfo;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record RegenerateUserChatPacket(int maidId, ChatClientInfo clientInfo) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<RegenerateUserChatPacket> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("regenerate_user_chat"));
    public static final StreamCodec<ByteBuf, RegenerateUserChatPacket> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public RegenerateUserChatPacket decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            int maidId = buf.readVarInt();
            ChatClientInfo clientInfo = ChatClientInfo.decode(buf);
            return new RegenerateUserChatPacket(maidId, clientInfo);
        }

        @Override
        public void encode(ByteBuf byteBuf, RegenerateUserChatPacket message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeVarInt(message.maidId);
            message.clientInfo.encode(buf);
        }
    };

    @Override
    public @NotNull CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(RegenerateUserChatPacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> onHandle(message, context));
        }
    }

    private static void onHandle(RegenerateUserChatPacket message, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer sender)) {
            return;
        }
        Entity entity = sender.level.getEntity(message.maidId);
        if (entity instanceof EntityMaid maid && maid.isOwnedBy(sender) && maid.isAlive()) {
            MaidSelfTalkManager.setOwnerChatScreenOpen(sender.getUUID(), false);
            maid.getAiChatManager().regenerateChat(message.clientInfo, sender);
        }
    }
}
