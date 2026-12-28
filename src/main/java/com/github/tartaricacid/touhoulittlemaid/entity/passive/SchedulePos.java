package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.util.TeleportHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.schedule.Activity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class SchedulePos {
    public static final int MAX_WAYPOINTS = 6;
    public static final int DEFAULT_DWELL_SECONDS = 45;
    public static final int MIN_DWELL_SECONDS = 10;
    public static final int MAX_DWELL_SECONDS = 300;
    private static final int MAX_TELEPORT_ATTEMPTS_TIMES = 10;
    private static final int MAX_TRANSITION_TICKS = 800;
    private static final double MAX_WALK_TRANSITION_DIST_SQR = 96.0 * 96.0;

    private BlockPos workPos;
    private BlockPos idlePos;
    private BlockPos sleepPos;
    private ResourceLocation dimension;
    private boolean configured = false;
    private List<BlockPos> waypoints = new ArrayList<>();
    private boolean waypointRandom = false;
    private int waypointDwellSeconds = DEFAULT_DWELL_SECONDS;
    private int currentWaypointIndex = 0;
    private int waypointDwellTicks = 0;
    private boolean transitioningWaypoint = false;
    private int waypointTransitionTicks = 0;

    public static final StreamCodec<RegistryFriendlyByteBuf, SchedulePos> SCHEDULE_POS_STREAM_CODEC = StreamCodec.of(
            (buf, pos) -> {
                BlockPos.STREAM_CODEC.encode(buf, pos.workPos != null ? pos.workPos : BlockPos.ZERO);
                BlockPos.STREAM_CODEC.encode(buf, pos.idlePos != null ? pos.idlePos : BlockPos.ZERO);
                BlockPos.STREAM_CODEC.encode(buf, pos.sleepPos != null ? pos.sleepPos : BlockPos.ZERO);
                ResourceLocation.STREAM_CODEC.encode(buf, pos.dimension);
                buf.writeVarInt(pos.waypoints.size());
                for (BlockPos wp : pos.waypoints) {
                    BlockPos.STREAM_CODEC.encode(buf, wp);
                }
                buf.writeBoolean(pos.waypointRandom);
                buf.writeVarInt(pos.waypointDwellSeconds);
                buf.writeVarInt(pos.currentWaypointIndex);
            },
            buf -> {
                BlockPos workPos = BlockPos.STREAM_CODEC.decode(buf);
                BlockPos idlePos = BlockPos.STREAM_CODEC.decode(buf);
                BlockPos sleepPos = BlockPos.STREAM_CODEC.decode(buf);
                ResourceLocation dimension = ResourceLocation.STREAM_CODEC.decode(buf);
                SchedulePos schedulePos = new SchedulePos(workPos, idlePos, sleepPos, dimension);
                int count = Math.min(MAX_WAYPOINTS, Math.max(0, buf.readVarInt()));
                List<BlockPos> waypoints = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    waypoints.add(BlockPos.STREAM_CODEC.decode(buf));
                }
                schedulePos.waypoints = waypoints;
                schedulePos.waypointRandom = buf.readBoolean();
                schedulePos.waypointDwellSeconds = clampDwellSeconds(buf.readVarInt());
                schedulePos.currentWaypointIndex = waypoints.isEmpty() ? 0 : Math.max(0, Math.min(waypoints.size() - 1, buf.readVarInt()));
                return schedulePos;
            }
    );

    public SchedulePos(BlockPos workPos, BlockPos idlePos, BlockPos sleepPos, ResourceLocation dimension) {
        this.workPos = workPos;
        this.idlePos = idlePos;
        this.sleepPos = sleepPos;
        this.dimension = dimension;
    }

    public SchedulePos(BlockPos workPos, BlockPos idlePos, ResourceLocation dimension) {
        this(workPos, idlePos, idlePos, dimension);
    }

    public SchedulePos(BlockPos workPos, ResourceLocation dimension) {
        this(workPos, workPos, dimension);
    }

    public static int clampDwellSeconds(int seconds) {
        return Math.max(MIN_DWELL_SECONDS, Math.min(MAX_DWELL_SECONDS, seconds));
    }

    public void setWorkPos(BlockPos workPos) {
        this.workPos = workPos;
    }

    public void setIdlePos(BlockPos idlePos) {
        this.idlePos = idlePos;
    }

    public void setSleepPos(BlockPos sleepPos) {
        this.sleepPos = sleepPos;
    }

    public void setDimension(ResourceLocation dimension) {
        this.dimension = dimension;
    }

    public List<BlockPos> getWaypoints() {
        return Collections.unmodifiableList(this.waypoints);
    }

    public boolean hasWaypoints() {
        return !this.waypoints.isEmpty();
    }

    public boolean isWaypointPatrolActive() {
        return this.waypoints.size() >= 2;
    }

    public boolean isWaypointRandom() {
        return this.waypointRandom;
    }

    public int getWaypointDwellSeconds() {
        return this.waypointDwellSeconds;
    }

    public int getCurrentWaypointIndex() {
        if (this.waypoints.isEmpty()) {
            return 0;
        }
        return Math.max(0, Math.min(this.waypoints.size() - 1, this.currentWaypointIndex));
    }

    public BlockPos getActiveWaypointPos() {
        if (this.waypoints.isEmpty()) {
            return this.workPos;
        }
        this.currentWaypointIndex = getCurrentWaypointIndex();
        return this.waypoints.get(this.currentWaypointIndex);
    }

    public void applyWaypoints(EntityMaid maid, List<BlockPos> newWaypoints, boolean random, int dwellSeconds, ResourceLocation dimension) {
        List<BlockPos> cleaned = new ArrayList<>();
        for (BlockPos pos : newWaypoints) {
            if (pos != null && cleaned.size() < MAX_WAYPOINTS) {
                cleaned.add(pos.immutable());
            }
        }
        if (cleaned.isEmpty()) {
            return;
        }
        boolean keepExistingSleep = this.configured
                && this.dimension != null
                && this.dimension.equals(dimension)
                && this.sleepPos != null
                && !this.sleepPos.equals(BlockPos.ZERO);

        this.waypoints = cleaned;
        this.waypointRandom = random;
        this.waypointDwellSeconds = clampDwellSeconds(dwellSeconds);
        this.dimension = dimension;
        this.workPos = cleaned.get(0);
        this.idlePos = cleaned.get(0);
        if (!keepExistingSleep) {
            this.sleepPos = cleaned.get(0);
        }
        this.configured = true;
        this.currentWaypointIndex = findNearestWaypointIndex(maid.blockPosition());
        this.waypointDwellTicks = 0;
        this.transitioningWaypoint = false;
        this.waypointTransitionTicks = 0;
        this.restrictTo(maid);
    }

    public void clearWaypoints() {
        this.waypoints.clear();
        this.waypointRandom = false;
        this.waypointDwellSeconds = DEFAULT_DWELL_SECONDS;
        this.currentWaypointIndex = 0;
        this.waypointDwellTicks = 0;
        this.transitioningWaypoint = false;
        this.waypointTransitionTicks = 0;
    }

    public void tick(EntityMaid maid) {
        if (maid.tickCount % 40 != 0) {
            return;
        }
        if (!maid.isHomeModeEnable()) {
            this.transitioningWaypoint = false;
            this.waypointTransitionTicks = 0;
        }
        this.restrictTo(maid);

        if (maid.isHomeModeEnable() && this.isWaypointPatrolActive() && maid.getScheduleDetail() != Activity.REST) {
            this.tickWaypointPatrol(maid);
            return;
        }

        if (maid.isWithinRestriction()) {
            return;
        }
        if (!maid.canBrainMoving()) {
            return;
        }
        if (maid.getAiChatManager().hasPendingMovement()) {
            return;
        }
        double distanceSqr = maid.getRestrictCenter().distSqr(maid.blockPosition());
        int minTeleportDistance = (int) maid.getRestrictRadius() + 4;
        if (distanceSqr > (minTeleportDistance * minTeleportDistance) && !this.sameWithRestrictCenter(maid)) {
            teleport(maid);
        } else {
            BehaviorUtils.setWalkAndLookTargetMemories(maid, maid.getRestrictCenter(), 0.7f, 3);
        }
    }

    private void tickWaypointPatrol(EntityMaid maid) {
        if (!maid.canBrainMoving()) {
            return;
        }
        if (maid.getAiChatManager().hasPendingMovement()) {
            return;
        }
        if (maid.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)) {
            return;
        }

        if (maid.isWithinRestriction()) {
            this.transitioningWaypoint = false;
            this.waypointTransitionTicks = 0;
            this.waypointDwellTicks += 40;
            int dwellThresholdTicks = clampDwellSeconds(this.waypointDwellSeconds) * 20;
            if (this.waypointDwellTicks >= dwellThresholdTicks) {
                advanceWaypoint(maid);
                this.waypointDwellTicks = 0;
                this.transitioningWaypoint = true;
                this.waypointTransitionTicks = 0;
                this.restrictTo(maid);
                this.walkStepTowardRestrictCenter(maid);
            }
            return;
        }

        double distanceSqr = maid.getRestrictCenter().distSqr(maid.blockPosition());
        if (this.transitioningWaypoint) {
            this.waypointTransitionTicks += 40;
            if (this.waypointTransitionTicks <= MAX_TRANSITION_TICKS && distanceSqr <= MAX_WALK_TRANSITION_DIST_SQR) {
                this.walkStepTowardRestrictCenter(maid);
            } else {
                this.transitioningWaypoint = false;
                this.waypointTransitionTicks = 0;
                teleport(maid);
            }
            return;
        }

        int minTeleportDistance = (int) maid.getRestrictRadius() + 4;
        if (distanceSqr > (minTeleportDistance * minTeleportDistance) && !this.sameWithRestrictCenter(maid)) {
            teleport(maid);
        } else {
            this.walkStepTowardRestrictCenter(maid);
        }
    }

    private void advanceWaypoint(EntityMaid maid) {
        int size = this.waypoints.size();
        if (size <= 1) {
            this.currentWaypointIndex = 0;
            return;
        }
        int current = getCurrentWaypointIndex();
        if (this.waypointRandom) {
            int next = maid.getRandom().nextInt(size - 1);
            if (next >= current) {
                next++;
            }
            this.currentWaypointIndex = next;
        } else {
            this.currentWaypointIndex = (current + 1) % size;
        }
    }

    private void walkStepTowardRestrictCenter(EntityMaid maid) {
        BlockPos target = maid.getRestrictCenter();
        BlockPos current = maid.blockPosition();
        double distSqr = target.distSqr(current);
        if (distSqr <= 16.0 * 16.0) {
            BehaviorUtils.setWalkAndLookTargetMemories(maid, target, 0.7f, 3);
            return;
        }
        double dist = Math.sqrt(distSqr);
        double ratio = 14.0 / dist;
        int stepX = current.getX() + (int) Math.round((target.getX() - current.getX()) * ratio);
        int stepY = current.getY() + (int) Math.round((target.getY() - current.getY()) * ratio);
        int stepZ = current.getZ() + (int) Math.round((target.getZ() - current.getZ()) * ratio);
        BehaviorUtils.setWalkAndLookTargetMemories(maid, new BlockPos(stepX, stepY, stepZ), 0.7f, 2);
    }

    private int findNearestWaypointIndex(BlockPos origin) {
        if (this.waypoints.isEmpty()) {
            return 0;
        }
        int bestIdx = 0;
        double bestDist = origin.distSqr(this.waypoints.get(0));
        for (int i = 1; i < this.waypoints.size(); i++) {
            double dist = origin.distSqr(this.waypoints.get(i));
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    public void save(CompoundTag compound) {
        CompoundTag data = new CompoundTag();
        data.put("Work", NbtUtils.writeBlockPos(this.workPos));
        data.put("Idle", NbtUtils.writeBlockPos(this.idlePos));
        data.put("Sleep", NbtUtils.writeBlockPos(this.sleepPos));
        data.putString("Dimension", this.dimension.toString());
        data.putBoolean("Configured", this.configured);
        if (!this.waypoints.isEmpty()) {
            long[] packed = new long[this.waypoints.size()];
            for (int i = 0; i < this.waypoints.size(); i++) {
                packed[i] = this.waypoints.get(i).asLong();
            }
            data.putLongArray("Waypoints", packed);
            data.putBoolean("WaypointRandom", this.waypointRandom);
            data.putInt("WaypointDwellSeconds", this.waypointDwellSeconds);
            data.putInt("CurrentWaypointIndex", getCurrentWaypointIndex());
        }
        compound.put("MaidSchedulePos", data);
    }

    public void load(CompoundTag compound, EntityMaid maid) {
        if (compound.contains("MaidSchedulePos", Tag.TAG_COMPOUND)) {
            CompoundTag data = compound.getCompound("MaidSchedulePos");
            this.workPos = NbtUtils.readBlockPos(data, "Work").orElse(null);
            this.idlePos = NbtUtils.readBlockPos(data, "Idle").orElse(null);
            this.sleepPos = NbtUtils.readBlockPos(data, "Sleep").orElse(null);
            this.dimension = ResourceLocation.parse(data.getString("Dimension"));
            this.configured = data.getBoolean("Configured");

            this.waypoints.clear();
            if (data.contains("Waypoints", Tag.TAG_LONG_ARRAY)) {
                long[] packed = data.getLongArray("Waypoints");
                for (int i = 0; i < Math.min(MAX_WAYPOINTS, packed.length); i++) {
                    this.waypoints.add(BlockPos.of(packed[i]));
                }
            }
            this.waypointRandom = data.getBoolean("WaypointRandom");
            this.waypointDwellSeconds = data.contains("WaypointDwellSeconds", Tag.TAG_INT)
                    ? clampDwellSeconds(data.getInt("WaypointDwellSeconds"))
                    : DEFAULT_DWELL_SECONDS;
            this.currentWaypointIndex = this.waypoints.isEmpty()
                    ? 0
                    : Math.max(0, Math.min(this.waypoints.size() - 1, data.getInt("CurrentWaypointIndex")));
            this.waypointDwellTicks = 0;
            this.transitioningWaypoint = false;
            this.waypointTransitionTicks = 0;

            this.restrictTo(maid);
        }
    }

    public void restrictTo(EntityMaid maid) {
        if (!maid.isHomeModeEnable()) {
            return;
        }
        Activity activity = maid.getScheduleDetail();
        if (activity == Activity.REST) {
            maid.restrictTo(this.sleepPos, MaidConfig.MAID_SLEEP_RANGE.get());
            return;
        }
        if (this.hasWaypoints()) {
            int range = activity == Activity.IDLE ? MaidConfig.MAID_IDLE_RANGE.get() : MaidConfig.MAID_WORK_RANGE.get();
            maid.restrictTo(this.getActiveWaypointPos(), range);
            return;
        }
        if (activity == Activity.WORK) {
            maid.restrictTo(this.workPos, MaidConfig.MAID_WORK_RANGE.get());
            return;
        }
        if (activity == Activity.IDLE) {
            maid.restrictTo(this.idlePos, MaidConfig.MAID_IDLE_RANGE.get());
        }
    }

    public void setConfigured(boolean configured) {
        this.configured = configured;
    }

    public BlockPos getWorkPos() {
        return workPos;
    }

    public BlockPos getIdlePos() {
        return idlePos;
    }

    public BlockPos getSleepPos() {
        return sleepPos;
    }

    public boolean isConfigured() {
        return configured;
    }

    public ResourceLocation getDimension() {
        return dimension;
    }

    public void clear(EntityMaid maid) {
        this.idlePos = this.workPos;
        this.sleepPos = this.workPos;
        this.configured = false;
        this.clearWaypoints();
        this.dimension = maid.level.dimension().location();
        this.restrictTo(maid);
    }

    public void setHomeModeEnable(EntityMaid maid, BlockPos pos) {
        if (!this.configured) {
            this.workPos = pos;
            this.idlePos = pos;
            this.sleepPos = pos;
            this.dimension = maid.level.dimension().location();
        } else if (this.hasWaypoints()) {
            this.currentWaypointIndex = findNearestWaypointIndex(pos);
            this.waypointDwellTicks = 0;
            this.transitioningWaypoint = false;
            this.waypointTransitionTicks = 0;
        }
        this.restrictTo(maid);
    }

    @Nullable
    public BlockPos getNearestPos(EntityMaid maid) {
        if (this.configured) {
            BlockPos maidPos = maid.blockPosition();
            BlockPos pos = this.workPos;
            double bestDistance = maidPos.distSqr(this.workPos);
            double idleDistance = maidPos.distSqr(this.idlePos);
            double sleepDistance = maidPos.distSqr(this.sleepPos);
            if (bestDistance > idleDistance) {
                pos = this.idlePos;
                bestDistance = idleDistance;
            }
            if (bestDistance > sleepDistance) {
                pos = this.sleepPos;
                bestDistance = sleepDistance;
            }
            for (BlockPos wp : this.waypoints) {
                double wpDistance = maidPos.distSqr(wp);
                if (wpDistance < bestDistance) {
                    pos = wp;
                    bestDistance = wpDistance;
                }
            }
            return pos;
        }
        return null;
    }

    private boolean sameWithRestrictCenter(EntityMaid maid) {
        BlockPos restrictCenter = maid.getRestrictCenter();
        return maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                .filter(walkTarget -> walkTarget.getTarget().currentBlockPosition().equals(restrictCenter))
                .isPresent();
    }

    private void teleport(EntityMaid maid) {
        for (int i = 0; i < MAX_TELEPORT_ATTEMPTS_TIMES; ++i) {
            if (TeleportHelper.teleportToRestrictCenter(maid)) {
                return;
            }
        }
    }
}
