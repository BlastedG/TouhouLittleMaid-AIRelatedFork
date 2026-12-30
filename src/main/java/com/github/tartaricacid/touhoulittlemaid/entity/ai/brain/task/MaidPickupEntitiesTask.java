package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidPathFindingBFS;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.google.common.base.Predicates;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;

import java.util.List;
import java.util.function.Predicate;

public class MaidPickupEntitiesTask extends MaidCheckRateTask {
    private static final int NORMAL_CHECK_RATE = 10;
    private static final int UNREACHABLE_BACKOFF_MIN = 40;
    private static final int UNREACHABLE_BACKOFF_VARIANCE = 20;

    private final Predicate<EntityMaid> predicate;
    private final float speedModifier;

    public MaidPickupEntitiesTask(float speedModifier) {
        this(Predicates.alwaysTrue(), speedModifier);
    }

    public MaidPickupEntitiesTask(Predicate<EntityMaid> predicate, float speedModifier) {
        super(ImmutableMap.of(InitEntities.VISIBLE_PICKUP_ENTITIES.get(), MemoryStatus.VALUE_PRESENT,
                MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_ABSENT));
        this.predicate = predicate;
        this.speedModifier = speedModifier;
        this.setMaxCheckRate(NORMAL_CHECK_RATE);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel worldIn, EntityMaid owner) {
        return owner.isTame()
               && owner.canBrainMoving()
               && predicate.test(owner)
               && super.checkExtraStartConditions(worldIn, owner);
    }

    @Override
    protected void start(ServerLevel worldIn, EntityMaid maid, long gameTimeIn) {
        List<Entity> items = this.getItems(maid);
        if (items.isEmpty()) {
            return;
        }

        List<Entity> candidates = null;
        for (Entity entity : items) {
            if (entity.isAlive()
                && !entity.isInWater()
                && maid.isWithinRestriction(entity.blockPosition())) {
                if (maid.distanceToSqr(entity) <= 2.25 && Math.abs(entity.getY() - maid.getY()) <= 1.5) {
                    BehaviorUtils.setWalkAndLookTargetMemories(maid, entity, this.speedModifier, 0);
                    return;
                }
                if (candidates == null) {
                    candidates = Lists.newArrayListWithCapacity(items.size());
                }
                candidates.add(entity);
            }
        }
        if (candidates == null) {
            this.setNextCheckTickCount(20 + maid.getRandom().nextInt(15));
            return;
        }

        var pathFinding = new MaidPathFindingBFS(maid.getNavigation().getNodeEvaluator(), worldIn, maid);
        boolean foundReachable = false;
        for (Entity entity : candidates) {
            BlockPos blockPos = entity.blockPosition();
            if (pathFinding.canPathReach(blockPos)) {
                BehaviorUtils.setWalkAndLookTargetMemories(maid, entity, this.speedModifier, 0);
                foundReachable = true;
                break;
            }
        }
        pathFinding.finish();
        if (!foundReachable) {
            // Back off when visible items are unreachable (e.g. behind fences/walls/roofs)
            // instead of re-flooding the entire search volume every tick.
            this.setNextCheckTickCount(UNREACHABLE_BACKOFF_MIN + maid.getRandom().nextInt(UNREACHABLE_BACKOFF_VARIANCE));
        }
    }

    private List<Entity> getItems(EntityMaid maid) {
        return maid.getBrain().getMemory(InitEntities.VISIBLE_PICKUP_ENTITIES.get()).orElse(Lists.newArrayList());
    }
}
