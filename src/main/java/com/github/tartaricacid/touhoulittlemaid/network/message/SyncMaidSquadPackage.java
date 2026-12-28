package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.data.MaidSquadAttachment;
import com.google.common.collect.Lists;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record SyncMaidSquadPackage(
        List<MaidSquadAttachment.SyncedSquadEntry> entries,
        int cooldownRemainingMs
) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SyncMaidSquadPackage> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("sync_maid_squad"));

    public static final StreamCodec<ByteBuf, SyncMaidSquadPackage> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SyncMaidSquadPackage decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            int size = Math.min(buf.readVarInt(), MaidSquadAttachment.MAX_SLOTS);
            List<MaidSquadAttachment.SyncedSquadEntry> list = Lists.newArrayListWithCapacity(Math.max(0, size));
            for (int i = 0; i < size; i++) {
                UUID uuid = buf.readUUID();
                String name = buf.readUtf(64);
                int bondLevel = buf.readVarInt();
                boolean loadedInSameDim = buf.readBoolean();
                boolean inHomeMode = buf.readBoolean();
                boolean nearby = buf.readBoolean();
                list.add(new MaidSquadAttachment.SyncedSquadEntry(uuid, name, bondLevel, loadedInSameDim, inHomeMode, nearby));
            }
            int cooldownMs = Math.max(0, buf.readVarInt());
            return new SyncMaidSquadPackage(list, cooldownMs);
        }

        @Override
        public void encode(ByteBuf byteBuf, SyncMaidSquadPackage message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            int size = Math.min(message.entries.size(), MaidSquadAttachment.MAX_SLOTS);
            buf.writeVarInt(size);
            for (int i = 0; i < size; i++) {
                MaidSquadAttachment.SyncedSquadEntry entry = message.entries.get(i);
                buf.writeUUID(entry.maidUuid());
                buf.writeUtf(entry.name() == null ? "Maid" : entry.name(), 64);
                buf.writeVarInt(entry.bondLevel());
                buf.writeBoolean(entry.loadedInSameDim());
                buf.writeBoolean(entry.inHomeMode());
                buf.writeBoolean(entry.nearby());
            }
            buf.writeVarInt(Math.max(0, message.cooldownRemainingMs));
        }
    };

    private static volatile List<MaidSquadAttachment.SyncedSquadEntry> CLIENT_ENTRIES = List.of();
    private static volatile long CLIENT_COOLDOWN_UNTIL_MS = 0L;

    public static void sendTo(ServerPlayer player) {
        MaidSquadAttachment squad = player.getData(com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment.MAID_SQUAD);
        List<MaidSquadAttachment.SyncedSquadEntry> synced = squad.buildSyncedEntries(player);
        int cooldownMs = (int) Math.min(Integer.MAX_VALUE, MaidSquadAttachment.getRemainingCooldownMs(player.getUUID()));
        PacketDistributor.sendToPlayer(player, new SyncMaidSquadPackage(synced, cooldownMs));
    }

    public static List<MaidSquadAttachment.SyncedSquadEntry> getClientEntries() {
        return CLIENT_ENTRIES;
    }

    public static boolean isClientPinned(UUID maidUuid) {
        if (maidUuid == null) {
            return false;
        }
        for (MaidSquadAttachment.SyncedSquadEntry entry : CLIENT_ENTRIES) {
            if (entry.maidUuid().equals(maidUuid)) {
                return true;
            }
        }
        return false;
    }

    public static int getClientCooldownSeconds() {
        long rem = CLIENT_COOLDOWN_UNTIL_MS - System.currentTimeMillis();
        if (rem <= 0L) {
            return 0;
        }
        return (int) ((rem + 999L) / 1000L);
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(SyncMaidSquadPackage message, IPayloadContext context) {
        if (context.flow().isClientbound()) {
            context.enqueueWork(() -> {
                CLIENT_ENTRIES = Collections.unmodifiableList(Lists.newArrayList(message.entries));
                CLIENT_COOLDOWN_UNTIL_MS = message.cooldownRemainingMs > 0
                        ? System.currentTimeMillis() + message.cooldownRemainingMs
                        : 0L;
            });
        }
    }
}
