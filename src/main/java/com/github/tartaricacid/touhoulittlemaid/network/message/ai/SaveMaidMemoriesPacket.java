package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record SaveMaidMemoriesPacket(int entityId, List<String> memories) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SaveMaidMemoriesPacket> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("save_maid_memories"));
    public static final StreamCodec<ByteBuf, SaveMaidMemoriesPacket> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SaveMaidMemoriesPacket decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            int entityId = buf.readVarInt();
            int size = Math.min(buf.readVarInt(), MaidAIChatData.MAX_PINNED_MEMORIES);
            List<String> memories = Lists.newArrayListWithCapacity(Math.max(0, size));
            for (int i = 0; i < size; i++) {
                memories.add(buf.readUtf(MaidAIChatData.MAX_MEMORY_LENGTH));
            }
            return new SaveMaidMemoriesPacket(entityId, memories);
        }

        @Override
        public void encode(ByteBuf byteBuf, SaveMaidMemoriesPacket message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeVarInt(message.entityId);
            int count = Math.min(message.memories.size(), MaidAIChatData.MAX_PINNED_MEMORIES);
            buf.writeVarInt(count);
            for (int i = 0; i < count; i++) {
                String normalized = MaidAIChatData.normalizeMemoryEntry(message.memories.get(i));
                buf.writeUtf(normalized, MaidAIChatData.MAX_MEMORY_LENGTH);
            }
        }
    };

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(SaveMaidMemoriesPacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> handle(message, (ServerPlayer) context.player()));
        }
    }

    private static void handle(SaveMaidMemoriesPacket message, @Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }
        Entity entity = player.level.getEntity(message.entityId);
        if (entity instanceof EntityMaid maid && maid.isOwnedBy(player)) {
            maid.getAiChatManager().setPinnedMemories(message.memories);
        }
    }
}

