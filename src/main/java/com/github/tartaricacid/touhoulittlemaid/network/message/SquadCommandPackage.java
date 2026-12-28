package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ApplyLoadoutPresetTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.data.MaidSquadAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.google.common.collect.Lists;
import io.netty.buffer.ByteBuf;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record SquadCommandPackage(
        int actionId,
        int targetEntityId,
        UUID targetMaidUuid
) implements CustomPacketPayload {
    public static final int ACTION_SYNC = 0;
    public static final int ACTION_TOGGLE_PIN = 1;
    public static final int ACTION_FOLLOW_ALL = 2;
    public static final int ACTION_HOLD_POSITION = 3;
    public static final int ACTION_FOCUS_TARGET = 4;
    public static final int ACTION_COMBAT_MODE = 5;
    public static final int ACTION_RETREAT_PASSIVE = 6;
    public static final int ACTION_CALL_ONE_PINNED = 7;
    public static final int ACTION_CALL_ALL_PINNED = 8;
    public static final int ACTION_UNPIN_UUID = 9;

    public static final UUID EMPTY_UUID = new UUID(0L, 0L);
    private static final double SQUAD_ORDER_RADIUS = 32.0;

    public static final CustomPacketPayload.Type<SquadCommandPackage> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("squad_command"));

    public static final StreamCodec<ByteBuf, SquadCommandPackage> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SquadCommandPackage decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            int actionId = buf.readVarInt();
            int targetEntityId = buf.readVarInt();
            UUID uuid = buf.readUUID();
            return new SquadCommandPackage(actionId, targetEntityId, uuid);
        }

        @Override
        public void encode(ByteBuf byteBuf, SquadCommandPackage message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeVarInt(message.actionId);
            buf.writeVarInt(message.targetEntityId);
            buf.writeUUID(message.targetMaidUuid == null ? EMPTY_UUID : message.targetMaidUuid);
        }
    };

    public static SquadCommandPackage simple(int actionId) {
        return new SquadCommandPackage(actionId, -1, EMPTY_UUID);
    }

    public static SquadCommandPackage withEntity(int actionId, int entityId) {
        return new SquadCommandPackage(actionId, entityId, EMPTY_UUID);
    }

    public static SquadCommandPackage withMaidUuid(int actionId, UUID maidUuid) {
        return new SquadCommandPackage(actionId, -1, maidUuid == null ? EMPTY_UUID : maidUuid);
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(SquadCommandPackage message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> handle(message, (ServerPlayer) context.player()));
        }
    }

    private static void handle(SquadCommandPackage message, @Nullable ServerPlayer player) {
        if (player == null || !player.isAlive()) {
            return;
        }
        MaidSquadAttachment squad = player.getData(InitDataAttachment.MAID_SQUAD);
        switch (message.actionId) {
            case ACTION_SYNC -> SyncMaidSquadPackage.sendTo(player);
            case ACTION_TOGGLE_PIN -> handleTogglePin(player, squad, message.targetEntityId);
            case ACTION_UNPIN_UUID -> handleUnpinUuid(player, squad, message.targetMaidUuid);
            case ACTION_FOLLOW_ALL -> handleFollowAll(player, squad);
            case ACTION_HOLD_POSITION -> handleHoldPosition(player, squad);
            case ACTION_FOCUS_TARGET -> handleFocusTarget(player, squad, message.targetEntityId);
            case ACTION_COMBAT_MODE -> handleCombatMode(player, squad);
            case ACTION_RETREAT_PASSIVE -> handleRetreatPassive(player, squad);
            case ACTION_CALL_ONE_PINNED -> handleCallOnePinned(player, squad, message.targetMaidUuid);
            case ACTION_CALL_ALL_PINNED -> handleCallAllPinned(player, squad);
            default -> {
            }
        }
    }

    private static void handleTogglePin(ServerPlayer player, MaidSquadAttachment squad, int entityId) {
        Entity entity = player.serverLevel().getEntity(entityId);
        if (!(entity instanceof EntityMaid maid) || !maid.isAlive() || !maid.isOwnedBy(player)) {
            return;
        }
        String name = MaidSelfTalkManager.resolveMaidName(maid);
        int outcome = squad.togglePin(maid);
        if (outcome > 0) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.pinned", name)
                    .withStyle(ChatFormatting.GREEN), true);
        } else if (outcome < 0) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.unpinned", name)
                    .withStyle(ChatFormatting.YELLOW), true);
        } else {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.full", MaidSquadAttachment.MAX_SLOTS)
                    .withStyle(ChatFormatting.RED), true);
        }
        SyncMaidSquadPackage.sendTo(player);
    }

    private static void handleUnpinUuid(ServerPlayer player, MaidSquadAttachment squad, UUID maidUuid) {
        if (squad.removePin(maidUuid)) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.unpinned_generic")
                    .withStyle(ChatFormatting.YELLOW), true);
            SyncMaidSquadPackage.sendTo(player);
        }
    }

    private static void handleFollowAll(ServerPlayer player, MaidSquadAttachment squad) {
        List<EntityMaid> targets = resolveLocalOrderTargets(player, squad);
        if (targets.isEmpty()) {
            notifyNoTargets(player, squad);
            return;
        }
        for (EntityMaid maid : targets) {
            maid.setHomeModeEnable(false);
            maid.setInSittingPose(false);
            maid.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            BehaviorUtils.setWalkAndLookTargetMemories(maid, player, 0.7F, 2);
        }
        playCommandSound(player);
        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.order.follow", targets.size())
                .withStyle(ChatFormatting.AQUA), true);
        SyncMaidSquadPackage.sendTo(player);
    }

    private static void handleHoldPosition(ServerPlayer player, MaidSquadAttachment squad) {
        List<EntityMaid> targets = resolveLocalOrderTargets(player, squad);
        if (targets.isEmpty()) {
            notifyNoTargets(player, squad);
            return;
        }
        for (EntityMaid maid : targets) {
            maid.setInSittingPose(true);
            maid.getNavigation().stop();
            maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        }
        playCommandSound(player);
        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.order.hold", targets.size())
                .withStyle(ChatFormatting.GOLD), true);
        SyncMaidSquadPackage.sendTo(player);
    }

    private static void handleFocusTarget(ServerPlayer player, MaidSquadAttachment squad, int targetEntityId) {
        Entity rawTarget = targetEntityId >= 0 ? player.serverLevel().getEntity(targetEntityId) : null;
        if (!(rawTarget instanceof LivingEntity livingTarget)
            || !livingTarget.isAlive()
            || livingTarget.equals(player)
            || (livingTarget instanceof EntityMaid otherMaid && otherMaid.isOwnedBy(player))) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.order.focus_no_target")
                    .withStyle(ChatFormatting.RED), true);
            return;
        }

        List<EntityMaid> targets = resolveLocalOrderTargets(player, squad);
        if (targets.isEmpty()) {
            notifyNoTargets(player, squad);
            return;
        }

        int ordered = 0;
        for (EntityMaid maid : targets) {
            if (!(maid.getTask() instanceof IAttackTask)) {
                ApplyLoadoutPresetTool.applyAutoCombatPreset(maid);
            }
            if (maid.getTask() instanceof IAttackTask) {
                maid.setInSittingPose(false);
                maid.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, livingTarget);
                maid.getLookControl().setLookAt(livingTarget, 30.0F, 30.0F);
                ordered++;
            }
        }
        if (ordered <= 0) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.order.focus_no_combat")
                    .withStyle(ChatFormatting.YELLOW), true);
            return;
        }
        playCommandSound(player);
        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.order.focus",
                ordered, livingTarget.getDisplayName()).withStyle(ChatFormatting.RED), true);
        SyncMaidSquadPackage.sendTo(player);
    }

    private static void handleCombatMode(ServerPlayer player, MaidSquadAttachment squad) {
        List<EntityMaid> targets = resolveLocalOrderTargets(player, squad);
        if (targets.isEmpty()) {
            notifyNoTargets(player, squad);
            return;
        }
        for (EntityMaid maid : targets) {
            maid.setInSittingPose(false);
            ApplyLoadoutPresetTool.applyAutoCombatPreset(maid);
        }
        playCommandSound(player);
        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.order.combat", targets.size())
                .withStyle(ChatFormatting.GOLD), true);
        SyncMaidSquadPackage.sendTo(player);
    }

    private static void handleRetreatPassive(ServerPlayer player, MaidSquadAttachment squad) {
        List<EntityMaid> targets = resolveLocalOrderTargets(player, squad);
        if (targets.isEmpty()) {
            notifyNoTargets(player, squad);
            return;
        }
        for (EntityMaid maid : targets) {
            maid.setTask(TaskManager.getIdleTask());
            maid.setHomeModeEnable(false);
            maid.setInSittingPose(false);
            maid.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            BehaviorUtils.setWalkAndLookTargetMemories(maid, player, 0.75F, 2);
        }
        playCommandSound(player);
        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.order.retreat", targets.size())
                .withStyle(ChatFormatting.GREEN), true);
        SyncMaidSquadPackage.sendTo(player);
    }

    private static void handleCallOnePinned(ServerPlayer player, MaidSquadAttachment squad, UUID maidUuid) {
        if (!squad.isPinned(maidUuid)) {
            return;
        }
        long remainingMs = MaidSquadAttachment.getRemainingCooldownMs(player.getUUID());
        if (remainingMs > 0L) {
            int sec = (int) ((remainingMs + 999L) / 1000L);
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.cooldown", sec)
                    .withStyle(ChatFormatting.YELLOW), true);
            SyncMaidSquadPackage.sendTo(player);
            return;
        }

        Entity found = player.serverLevel().getEntity(maidUuid);
        if (!(found instanceof EntityMaid maid) || !maid.isAlive() || !maid.isOwnedBy(player)) {
            reportUnloadedMaidLocation(player, maidUuid);
            SyncMaidSquadPackage.sendTo(player);
            return;
        }

        String name = MaidSelfTalkManager.resolveMaidName(maid);
        if (maid.getFavorabilityManager().getLevel() < MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.bond_locked",
                    name, MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL).withStyle(ChatFormatting.RED), true);
            SyncMaidSquadPackage.sendTo(player);
            return;
        }

        recallMaidToOwner(maid, player);
        MaidSquadAttachment.markCallInUsed(player.getUUID());
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.2F, 1.2F);
        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.single", name)
                .withStyle(ChatFormatting.LIGHT_PURPLE), true);
        SyncMaidSquadPackage.sendTo(player);
    }

    private static void handleCallAllPinned(ServerPlayer player, MaidSquadAttachment squad) {
        List<MaidSquadAttachment.SquadEntry> entries = squad.getEntries();
        if (entries.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.none_pinned")
                    .withStyle(ChatFormatting.YELLOW), true);
            return;
        }

        long remainingMs = MaidSquadAttachment.getRemainingCooldownMs(player.getUUID());
        if (remainingMs > 0L) {
            int sec = (int) ((remainingMs + 999L) / 1000L);
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.cooldown", sec)
                    .withStyle(ChatFormatting.YELLOW), true);
            SyncMaidSquadPackage.sendTo(player);
            return;
        }

        int called = 0;
        int bondLocked = 0;
        int unloaded = 0;
        for (MaidSquadAttachment.SquadEntry entry : entries) {
            Entity found = player.serverLevel().getEntity(entry.maidUuid());
            if (!(found instanceof EntityMaid maid) || !maid.isAlive() || !maid.isOwnedBy(player)) {
                unloaded++;
                continue;
            }
            if (maid.getFavorabilityManager().getLevel() < MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL) {
                bondLocked++;
                continue;
            }
            recallMaidToOwner(maid, player);
            called++;
        }

        if (called > 0) {
            MaidSquadAttachment.markCallInUsed(player.getUUID());
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.4F, 1.15F);
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.multi", called)
                    .withStyle(ChatFormatting.LIGHT_PURPLE), true);
        } else if (bondLocked > 0) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.all_bond_locked",
                    MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL).withStyle(ChatFormatting.RED), true);
        } else if (unloaded > 0) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.unloaded")
                    .withStyle(ChatFormatting.YELLOW), true);
        }
        SyncMaidSquadPackage.sendTo(player);
    }

    /**
     * Switches a recalled maid out of Home Mode and sitting pose so she stays with the player
     * instead of immediately teleporting back to her home restriction center.
     */
    private static void recallMaidToOwner(EntityMaid maid, ServerPlayer player) {
        if (maid.isHomeModeEnable()) {
            maid.setHomeModeEnable(false);
        }
        if (maid.isMaidInSittingPose()) {
            maid.setInSittingPose(false);
        }
        if (maid.isPassenger()) {
            maid.stopRiding();
        }
        if (maid.isSleeping()) {
            maid.stopSleeping();
        }
        double offsetX = (player.getRandom().nextDouble() - 0.5) * 2.4;
        double offsetZ = (player.getRandom().nextDouble() - 0.5) * 2.4;
        maid.teleportTo(player.getX() + offsetX, player.getY(), player.getZ() + offsetZ);
        maid.getNavigation().stop();
        maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        maid.getLookControl().setLookAt(player, 30.0F, 30.0F);
        NetworkHandler.sendToNearby(maid, new SpawnParticlePackage(maid.getId(), SpawnParticlePackage.Type.HEART));
    }

    private static void reportUnloadedMaidLocation(ServerPlayer player, UUID maidUuid) {
        MaidWorldData data = MaidWorldData.get(player.serverLevel());
        if (data != null) {
            List<MaidInfo> infos = data.getPlayerMaidInfos(player);
            if (infos != null) {
                Optional<MaidInfo> match = infos.stream().filter(i -> i.getEntityId().equals(maidUuid)).findFirst();
                if (match.isPresent()) {
                    MaidInfo info = match.get();
                    String playerDim = player.serverLevel().dimension().location().toString();
                    if (!info.getDimension().equals(playerDim)) {
                        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.wrong_dim",
                                info.getDimension()).withStyle(ChatFormatting.YELLOW), true);
                        return;
                    }
                    BlockPos pos = info.getChunkPos();
                    if (pos != null) {
                        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.unloaded_pos",
                                pos.getX(), pos.getY(), pos.getZ()).withStyle(ChatFormatting.YELLOW), true);
                        return;
                    }
                }
            }
        }
        player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.call.unloaded")
                .withStyle(ChatFormatting.YELLOW), true);
    }

    private static List<EntityMaid> resolveLocalOrderTargets(ServerPlayer player, MaidSquadAttachment squad) {
        List<MaidSquadAttachment.SquadEntry> pinned = squad.getEntries();
        double maxDistSqr = SQUAD_ORDER_RADIUS * SQUAD_ORDER_RADIUS;
        if (!pinned.isEmpty()) {
            List<EntityMaid> result = Lists.newArrayList();
            for (MaidSquadAttachment.SquadEntry entry : pinned) {
                Entity entity = player.serverLevel().getEntity(entry.maidUuid());
                if (entity instanceof EntityMaid maid
                    && maid.isAlive()
                    && maid.isOwnedBy(player)
                    && !maid.isSleeping()
                    && maid.distanceToSqr(player) <= maxDistSqr) {
                    result.add(maid);
                }
            }
            return result;
        }

        // Fallback when no maids are pinned: command nearby non-home owned maids so home workers aren't disrupted
        AABB box = player.getBoundingBox().inflate(SQUAD_ORDER_RADIUS);
        return player.serverLevel().getEntitiesOfClass(
                EntityMaid.class,
                box,
                maid -> maid.isAlive()
                        && maid.isOwnedBy(player)
                        && !maid.isSleeping()
                        && !maid.isHomeModeEnable()
                        && maid.distanceToSqr(player) <= maxDistSqr
        );
    }

    private static void notifyNoTargets(ServerPlayer player, MaidSquadAttachment squad) {
        if (!squad.getEntries().isEmpty()) {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.no_pinned_nearby")
                    .withStyle(ChatFormatting.YELLOW), true);
        } else {
            player.displayClientMessage(Component.translatable("message.touhou_little_maid.squad.no_following_nearby")
                    .withStyle(ChatFormatting.YELLOW), true);
        }
    }

    private static void playCommandSound(ServerPlayer player) {
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.45F, 1.35F);
    }
}
