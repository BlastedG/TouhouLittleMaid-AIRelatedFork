package com.github.tartaricacid.touhoulittlemaid.data;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.attachment.AttachmentType;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class MaidSquadAttachment {
    public static final int MAX_SLOTS = 6;
    public static final int CALL_IN_MIN_BOND_LEVEL = 2;
    public static final long CALL_IN_COOLDOWN_MS = 15_000L;

    private static final Map<UUID, Long> LAST_CALL_IN_MS = Maps.newConcurrentMap();

    public static final Codec<SquadEntry> ENTRY_CODEC = RecordCodecBuilder.create(ins -> ins.group(
            UUIDUtil.STRING_CODEC.fieldOf("uuid").forGetter(SquadEntry::maidUuid),
            Codec.STRING.optionalFieldOf("name", "Maid").forGetter(SquadEntry::name),
            Codec.INT.optionalFieldOf("bond_level", 0).forGetter(SquadEntry::bondLevel)
    ).apply(ins, SquadEntry::new));

    public static final AttachmentType<MaidSquadAttachment> TYPE = AttachmentType.builder(() -> new MaidSquadAttachment(Lists.newArrayList()))
            .serialize(RecordCodecBuilder.create(ins -> ins.group(
                    ENTRY_CODEC.listOf().optionalFieldOf("entries", List.of()).forGetter(o -> o.entries)
            ).apply(ins, entries -> new MaidSquadAttachment(Lists.newArrayList(entries)))))
            .build();

    private final List<SquadEntry> entries;

    public MaidSquadAttachment(List<SquadEntry> entries) {
        this.entries = Lists.newArrayList();
        if (entries != null) {
            for (SquadEntry entry : entries) {
                if (this.entries.size() >= MAX_SLOTS) {
                    break;
                }
                if (entry != null && !this.isPinned(entry.maidUuid())) {
                    this.entries.add(entry);
                }
            }
        }
    }

    public List<SquadEntry> getEntries() {
        return Collections.unmodifiableList(this.entries);
    }

    public boolean isPinned(UUID maidUuid) {
        if (maidUuid == null) {
            return false;
        }
        for (SquadEntry entry : this.entries) {
            if (entry.maidUuid().equals(maidUuid)) {
                return true;
            }
        }
        return false;
    }

    public boolean removePin(UUID maidUuid) {
        if (maidUuid == null) {
            return false;
        }
        return this.entries.removeIf(e -> e.maidUuid().equals(maidUuid));
    }

    /**
     * @return {@code 1} if newly pinned, {@code -1} if unpinned, {@code 0} if squad is already full.
     */
    public int togglePin(EntityMaid maid) {
        UUID uuid = maid.getUUID();
        if (this.removePin(uuid)) {
            return -1;
        }
        if (this.entries.size() >= MAX_SLOTS) {
            return 0;
        }
        this.entries.add(new SquadEntry(
                uuid,
                MaidSelfTalkManager.resolveMaidName(maid),
                maid.getFavorabilityManager().getLevel()
        ));
        return 1;
    }

    public List<SyncedSquadEntry> buildSyncedEntries(ServerPlayer player) {
        List<SyncedSquadEntry> synced = Lists.newArrayListWithCapacity(this.entries.size());
        ServerLevel level = player.serverLevel();
        for (int i = 0; i < this.entries.size(); i++) {
            SquadEntry entry = this.entries.get(i);
            Entity found = level.getEntity(entry.maidUuid());
            if (found instanceof EntityMaid maid && maid.isAlive() && maid.isOwnedBy(player)) {
                String liveName = MaidSelfTalkManager.resolveMaidName(maid);
                int liveBond = maid.getFavorabilityManager().getLevel();
                if (!liveName.equals(entry.name()) || liveBond != entry.bondLevel()) {
                    this.entries.set(i, new SquadEntry(entry.maidUuid(), liveName, liveBond));
                }
                synced.add(new SyncedSquadEntry(
                        entry.maidUuid(),
                        liveName,
                        liveBond,
                        true,
                        maid.isHomeModeEnable(),
                        maid.distanceTo(player) <= 32.0F
                ));
            } else {
                synced.add(new SyncedSquadEntry(
                        entry.maidUuid(),
                        entry.name(),
                        entry.bondLevel(),
                        false,
                        false,
                        false
                ));
            }
        }
        return synced;
    }

    public static long getRemainingCooldownMs(UUID playerUuid) {
        Long lastMs = LAST_CALL_IN_MS.get(playerUuid);
        if (lastMs == null) {
            return 0L;
        }
        long elapsed = System.currentTimeMillis() - lastMs;
        return Math.max(0L, CALL_IN_COOLDOWN_MS - elapsed);
    }

    public static void markCallInUsed(UUID playerUuid) {
        LAST_CALL_IN_MS.put(playerUuid, System.currentTimeMillis());
    }

    public record SquadEntry(UUID maidUuid, String name, int bondLevel) {
    }

    public record SyncedSquadEntry(
            UUID maidUuid,
            String name,
            int bondLevel,
            boolean loadedInSameDim,
            boolean inHomeMode,
            boolean nearby
    ) {
    }
}
