package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.entity.favorability.BondPerk;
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

public record SaveMaidBondPerksPacket(int entityId, List<String> perkIds) implements CustomPacketPayload {
    private static final int MAX_PERKS = BondPerk.values().length;
    private static final int MAX_ID_LENGTH = 64;

    public static final CustomPacketPayload.Type<SaveMaidBondPerksPacket> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("save_maid_bond_perks"));

    public static final StreamCodec<ByteBuf, SaveMaidBondPerksPacket> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SaveMaidBondPerksPacket decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            int entityId = buf.readVarInt();
            int size = Math.min(buf.readVarInt(), MAX_PERKS);
            List<String> perkIds = Lists.newArrayListWithCapacity(Math.max(0, size));
            for (int i = 0; i < size; i++) {
                perkIds.add(buf.readUtf(MAX_ID_LENGTH));
            }
            return new SaveMaidBondPerksPacket(entityId, perkIds);
        }

        @Override
        public void encode(ByteBuf byteBuf, SaveMaidBondPerksPacket message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeVarInt(message.entityId);
            int count = Math.min(message.perkIds.size(), MAX_PERKS);
            buf.writeVarInt(count);
            for (int i = 0; i < count; i++) {
                String id = message.perkIds.get(i);
                buf.writeUtf(id == null ? "" : id, MAX_ID_LENGTH);
            }
        }
    };

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(SaveMaidBondPerksPacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> handle(message, (ServerPlayer) context.player()));
        }
    }

    private static void handle(SaveMaidBondPerksPacket message, @Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }
        Entity entity = player.level.getEntity(message.entityId);
        if (entity instanceof EntityMaid maid && maid.isOwnedBy(player)) {
            List<BondPerk> perks = Lists.newArrayList();
            for (String perkId : message.perkIds) {
                BondPerk perk = BondPerk.fromId(perkId);
                if (perk != null && !perks.contains(perk)) {
                    perks.add(perk);
                }
            }
            maid.getFavorabilityManager().setActivePerks(perks);
        }
    }
}
