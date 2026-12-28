package com.github.tartaricacid.touhoulittlemaid.entity.favorability;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidFavorabilityLevelChangeEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.SpawnParticlePackage;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bond 2.0 manager: handles favorability progression (0-384 / Levels 0-3),
 * bounded bond-coupled Mood (0-100, never reducing permanent Bond), food variety tracking,
 * and unlockable Role Perks (1 slot per Bond Level) with seamless migration for existing maids.
 */
public class FavorabilityManager {
    public static final Map<String, Type> TYPES = Maps.newHashMap();

    public static final int MAX_MOOD = 100;
    public static final int RECENT_FOOD_WINDOW = 4;

    private static final int LEVEL_0 = 0;
    private static final int LEVEL_1 = 1;
    private static final int LEVEL_2 = 2;
    private static final int LEVEL_3 = 3;

    private static final int LEVEL_0_POINT = 0;
    private static final int LEVEL_1_POINT = 64;
    private static final int LEVEL_2_POINT = 192;
    private static final int LEVEL_3_POINT = 384;

    private static final int LEVEL_0_HEALTH = 20;
    private static final int LEVEL_1_HEALTH = 30;
    private static final int LEVEL_2_HEALTH = 40;
    private static final int LEVEL_3_HEALTH = 80;

    private static final int LEVEL_0_ATTACK_DAMAGE = 2;
    private static final int LEVEL_1_ATTACK_DAMAGE = 3;
    private static final int LEVEL_2_ATTACK_DAMAGE = 4;
    private static final int LEVEL_3_ATTACK_DAMAGE = 6;

    private static final int LEVEL_0_ATTACK_DISTANCE_PLUS = 0;
    private static final int LEVEL_1_ATTACK_DISTANCE_PLUS = 1;
    private static final int LEVEL_2_ATTACK_DISTANCE_PLUS = 3;
    private static final int LEVEL_3_ATTACK_DISTANCE_PLUS = 5;

    private static final double LEVEL_0_SWEEP_RANGE = 1;
    private static final double LEVEL_1_SWEEP_RANGE = 2;
    private static final double LEVEL_2_SWEEP_RANGE = 3;
    private static final double LEVEL_3_SWEEP_RANGE = 4;

    private static final int MOOD_DRIFT_INTERVAL_TICKS = 1200;
    private static final int RADIANT_HEAL_INTERVAL_TICKS = 200;

    private static final String TAG_NAME = "FavorabilityManagerCounter";
    private static final String MOOD_TAG = "MaidBondMood";
    private static final String PERKS_TAG = "MaidBondPerks";
    private static final String RECENT_FOODS_TAG = "MaidBondRecentFoods";

    private static final ResourceLocation VANGUARD_ARMOR_ID = ResourceLocation.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "bond_perk_vanguard_armor");
    private static final ResourceLocation VANGUARD_TOUGHNESS_ID = ResourceLocation.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "bond_perk_vanguard_toughness");
    private static final ResourceLocation VANGUARD_KNOCKBACK_ID = ResourceLocation.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "bond_perk_vanguard_knockback");
    private static final ResourceLocation SWIFT_SPEED_ID = ResourceLocation.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "bond_perk_swift_speed");
    private static final ResourceLocation SWIFT_ATTACK_SPEED_ID = ResourceLocation.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "bond_perk_swift_attack_speed");

    private final Map<String, Time> counter;
    private final Deque<String> recentFoods = new ArrayDeque<>(RECENT_FOOD_WINDOW);
    private final EntityMaid maid;
    private int moodDriftCounter = 0;
    private int radiantHealCounter = 0;

    public FavorabilityManager(EntityMaid maid) {
        this.counter = Maps.newHashMap();
        this.maid = maid;
    }

    public void tick() {
        counter.values().forEach(Time::tick);
        if (this.maid.level == null || this.maid.level.isClientSide) {
            return;
        }
        int moodStep = this.maid.isSleeping() ? 2 : 1;
        this.moodDriftCounter += moodStep;
        if (this.moodDriftCounter >= MOOD_DRIFT_INTERVAL_TICKS) {
            this.moodDriftCounter = 0;
            this.driftMoodTowardBaseline();
        }
        if (this.getMood() == MaidMood.RADIANT) {
            this.radiantHealCounter++;
            if (this.radiantHealCounter >= RADIANT_HEAL_INTERVAL_TICKS) {
                this.radiantHealCounter = 0;
                if (this.maid.isAlive() && this.maid.getHealth() < this.maid.getMaxHealth()) {
                    this.maid.heal(0.5F);
                }
            }
        } else {
            this.radiantHealCounter = 0;
        }
    }

    public void apply(String type) {
        Type typeInstance = TYPES.get(type);
        if (typeInstance != null) {
            this.apply(typeInstance);
        }
    }

    public void apply(Type type) {
        if (this.canAdd(type.getTypeName())) {
            if (type.isReduce()) {
                this.reduce(type.getPoint());
            } else {
                this.add(type.getPoint());
            }
            this.applyMoodForType(type);
            this.addCooldown(type.getTypeName(), type.getCooldown());
        }
    }

    public void apply(Type type, int point) {
        if (this.canAdd(type.getTypeName())) {
            if (type.isReduce()) {
                this.reduce(point);
            } else {
                this.add(point);
            }
            this.applyMoodForType(type);
            this.addCooldown(type.getTypeName(), type.getCooldown());
        }
    }

    /**
     * Applies meal favorability with a food-variety bonus: eating a food not in the maid's
     * last {@value #RECENT_FOOD_WINDOW} meals grants +1 bonus bond point and +8 mood;
     * repeated foods still grant normal points without any penalty.
     */
    public int applyMealWithVariety(Type mealType, int basePoints, ItemStack foodStack) {
        if (!this.canAdd(mealType.getTypeName())) {
            return 0;
        }
        String foodId = foodStack.isEmpty()
                ? StringUtils.EMPTY
                : BuiltInRegistries.ITEM.getKey(foodStack.getItem()).toString();
        int priorOccurrences = 0;
        if (StringUtils.isNotBlank(foodId)) {
            for (String prev : this.recentFoods) {
                if (prev.equals(foodId)) {
                    priorOccurrences++;
                }
            }
            while (this.recentFoods.size() >= RECENT_FOOD_WINDOW) {
                this.recentFoods.removeFirst();
            }
            this.recentFoods.addLast(foodId);
        }

        int finalPoints = basePoints;
        int moodGain;
        if (priorOccurrences == 0 && StringUtils.isNotBlank(foodId)) {
            finalPoints = basePoints + 1;
            moodGain = 8;
        } else if (priorOccurrences == 1) {
            moodGain = 4;
        } else {
            moodGain = 1;
        }

        if (finalPoints > 0) {
            this.add(finalPoints);
        }
        this.adjustMood(moodGain);
        this.addCooldown(mealType.getTypeName(), mealType.getCooldown());
        return finalPoints;
    }

    public int getRecentFoodVarietyCount() {
        return Sets.newHashSet(this.recentFoods).size();
    }

    public int getMoodValue() {
        return this.maid.getBondMood();
    }

    public MaidMood getMood() {
        return MaidMood.fromValue(this.getMoodValue());
    }

    /**
     * Higher Bond Levels maintain a happier natural resting mood.
     */
    public int getMoodBaseline() {
        return switch (this.getLevel()) {
            case LEVEL_1 -> 65;
            case LEVEL_2 -> 75;
            case LEVEL_3 -> 85;
            default -> 55;
        };
    }

    /**
     * Higher Bond Levels protect the maid from dropping into miserable mood floors.
     */
    public int getMoodFloor() {
        return switch (this.getLevel()) {
            case LEVEL_1 -> 10;
            case LEVEL_2 -> 20;
            case LEVEL_3 -> 30;
            default -> 0;
        };
    }

    public void adjustMood(int delta) {
        if (delta == 0) {
            return;
        }
        int current = this.getMoodValue();
        int minAllowed = Math.min(current, this.getMoodFloor());
        int next = Mth.clamp(current + delta, minAllowed, MAX_MOOD);
        if (next != current) {
            this.maid.setBondMood(next);
        }
    }

    private void driftMoodTowardBaseline() {
        int current = this.getMoodValue();
        int baseline = this.getMoodBaseline();
        if (current < baseline) {
            this.maid.setBondMood(Math.min(baseline, current + 2));
        } else if (current > baseline) {
            this.maid.setBondMood(Math.max(baseline, current - 1));
        }
    }

    private void applyMoodForType(Type type) {
        if (type == Type.DEATH) {
            this.adjustMood(-15);
        } else if (type == Type.BOSS_VICTORY) {
            this.adjustMood(15);
        } else if (type == Type.GOMOKU_WIN || type == Type.CCHESS_WIN || type == Type.WCHESS_WIN) {
            this.adjustMood(10);
        } else if (type == Type.SLEEP || type == Type.BOOKSHELF || type == Type.COMPUTER
                   || type == Type.KEYBOARD || type == Type.GOMOKU || type == Type.ON_HOME_MEAL) {
            this.adjustMood(6);
        } else if (type == Type.CHAT_CARE) {
            this.adjustMood(4);
        } else if (type == Type.STEAL_EDIBLE_BLOCK || type == Type.HOME_MEAL || type == Type.WORK_MEAL) {
            this.adjustMood(3);
        }
    }

    public int getUnlockedPerkSlots() {
        return this.getLevel();
    }

    public List<BondPerk> getActivePerks() {
        String raw = this.maid.getBondPerksRaw();
        if (StringUtils.isBlank(raw)) {
            return List.of();
        }
        int limit = this.getUnlockedPerkSlots();
        if (limit <= 0) {
            return List.of();
        }
        List<BondPerk> perks = Lists.newArrayList();
        for (String token : raw.split(",")) {
            BondPerk perk = BondPerk.fromId(token);
            if (perk != null && !perks.contains(perk)) {
                perks.add(perk);
                if (perks.size() >= limit) {
                    break;
                }
            }
        }
        return perks;
    }

    public boolean hasPerk(BondPerk perk) {
        if (perk == null || this.getUnlockedPerkSlots() <= 0) {
            return false;
        }
        return this.getActivePerks().contains(perk);
    }

    public void setActivePerks(Collection<BondPerk> requested) {
        int limit = this.getUnlockedPerkSlots();
        List<BondPerk> sanitized = Lists.newArrayList();
        if (requested != null && limit > 0) {
            for (BondPerk perk : requested) {
                if (perk != null && !sanitized.contains(perk)) {
                    sanitized.add(perk);
                    if (sanitized.size() >= limit) {
                        break;
                    }
                }
            }
        }
        String encoded = sanitized.stream().map(BondPerk::id).collect(Collectors.joining(","));
        this.maid.setBondPerksRaw(encoded);
        this.refreshPerkAttributes();
    }

    public void refreshPerkAttributes() {
        if (this.maid.level == null || this.maid.level.isClientSide) {
            return;
        }
        Set<BondPerk> active = Sets.newHashSet(this.getActivePerks());

        applyTransientModifier(Attributes.ARMOR, VANGUARD_ARMOR_ID, 4.0, AttributeModifier.Operation.ADD_VALUE, active.contains(BondPerk.VANGUARD));
        applyTransientModifier(Attributes.ARMOR_TOUGHNESS, VANGUARD_TOUGHNESS_ID, 2.0, AttributeModifier.Operation.ADD_VALUE, active.contains(BondPerk.VANGUARD));
        applyTransientModifier(Attributes.KNOCKBACK_RESISTANCE, VANGUARD_KNOCKBACK_ID, 0.35, AttributeModifier.Operation.ADD_VALUE, active.contains(BondPerk.VANGUARD));

        applyTransientModifier(Attributes.MOVEMENT_SPEED, SWIFT_SPEED_ID, 0.15, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, active.contains(BondPerk.SWIFT_STRIDE));
        applyTransientModifier(Attributes.ATTACK_SPEED, SWIFT_ATTACK_SPEED_ID, 0.10, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, active.contains(BondPerk.SWIFT_STRIDE));
    }

    private void applyTransientModifier(
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
            ResourceLocation modifierId,
            double amount,
            AttributeModifier.Operation operation,
            boolean enabled
    ) {
        AttributeInstance instance = this.maid.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        boolean hasModifier = instance.hasModifier(modifierId);
        if (enabled && !hasModifier) {
            instance.addTransientModifier(new AttributeModifier(modifierId, amount, operation));
        } else if (!enabled && hasModifier) {
            instance.removeModifier(modifierId);
        }
    }

    private void trimPerksToUnlockedSlots() {
        List<BondPerk> trimmed = this.getActivePerks();
        String encoded = trimmed.stream().map(BondPerk::id).collect(Collectors.joining(","));
        if (!encoded.equals(this.maid.getBondPerksRaw())) {
            this.maid.setBondPerksRaw(encoded);
        }
        this.refreshPerkAttributes();
    }

    private void addCooldown(String type, int tickCount) {
        this.counter.put(type, new Time(tickCount));
    }

    public boolean canAdd(String type) {
        if (this.counter.containsKey(type)) {
            return this.counter.get(type).isZero();
        }
        return true;
    }

    public int getLevel() {
        return this.getLevel(maid.getFavorability());
    }

    private int getLevel(int favorability) {
        if (favorability < LEVEL_1_POINT) {
            return LEVEL_0;
        } else if (favorability < LEVEL_2_POINT) {
            return LEVEL_1;
        } else if (favorability < LEVEL_3_POINT) {
            return LEVEL_2;
        } else {
            return LEVEL_3;
        }
    }

    public double getLevelPercent() {
        int favorability = this.maid.getFavorability();
        if (favorability < LEVEL_1_POINT) {
            return favorability / (double) LEVEL_1_POINT;
        } else if (favorability < LEVEL_2_POINT) {
            return (favorability - LEVEL_1_POINT) / (double) (LEVEL_2_POINT - LEVEL_1_POINT);
        } else if (favorability < LEVEL_3_POINT) {
            return (favorability - LEVEL_2_POINT) / (double) (LEVEL_3_POINT - LEVEL_2_POINT);
        } else {
            return 1.0;
        }
    }

    public int nextLevelPoint() {
        int level = this.getLevel();
        if (level == LEVEL_3) {
            return 0;
        }
        int pointByLevel = getPointByLevel(level + 1);
        return pointByLevel - this.maid.getFavorability();
    }

    public int getHealthByLevel(int level) {
        return switch (level) {
            case LEVEL_1 -> LEVEL_1_HEALTH;
            case LEVEL_2 -> LEVEL_2_HEALTH;
            case LEVEL_3 -> LEVEL_3_HEALTH;
            default -> LEVEL_0_HEALTH;
        };
    }

    public int getAttackByLevel(int level) {
        return switch (level) {
            case LEVEL_1 -> LEVEL_1_ATTACK_DAMAGE;
            case LEVEL_2 -> LEVEL_2_ATTACK_DAMAGE;
            case LEVEL_3 -> LEVEL_3_ATTACK_DAMAGE;
            default -> LEVEL_0_ATTACK_DAMAGE;
        };
    }

    public int getAttackDistancePlusByPoint(int favorability) {
        if (favorability < LEVEL_1_POINT) {
            return LEVEL_0_ATTACK_DISTANCE_PLUS;
        } else if (favorability < LEVEL_2_POINT) {
            return LEVEL_1_ATTACK_DISTANCE_PLUS;
        } else if (favorability < LEVEL_3_POINT) {
            return LEVEL_2_ATTACK_DISTANCE_PLUS;
        } else {
            return LEVEL_3_ATTACK_DISTANCE_PLUS;
        }
    }

    public AABB getSweepRange(Entity target, int favorability) {
        AABB boundingBox = target.getBoundingBox();
        if (favorability < LEVEL_1_POINT) {
            return sweepRangeTransform(boundingBox, LEVEL_0_SWEEP_RANGE);
        } else if (favorability < LEVEL_2_POINT) {
            return sweepRangeTransform(boundingBox, LEVEL_1_SWEEP_RANGE);
        } else if (favorability < LEVEL_3_POINT) {
            return sweepRangeTransform(boundingBox, LEVEL_2_SWEEP_RANGE);
        } else {
            return sweepRangeTransform(boundingBox, LEVEL_3_SWEEP_RANGE);
        }
    }

    private AABB sweepRangeTransform(AABB boundingBox, double range) {
        return boundingBox.inflate(range, Math.max(range / 4, 0.25), range);
    }

    public int getPointByLevel(int level) {
        return switch (level) {
            case LEVEL_1 -> LEVEL_1_POINT;
            case LEVEL_2 -> LEVEL_2_POINT;
            case LEVEL_3 -> LEVEL_3_POINT;
            default -> LEVEL_0_POINT;
        };
    }

    public void add(int addPoint) {
        int favorability = maid.getFavorability();
        int levelBefore = getLevel();
        int result = Mth.clamp(favorability + addPoint, 0, LEVEL_3_POINT);
        maid.setFavorability(result);
        int levelAfter = getLevel();

        if (levelBefore < levelAfter) {
            AttributeInstance attack = maid.getAttribute(Attributes.ATTACK_DAMAGE);
            AttributeInstance health = maid.getAttribute(Attributes.MAX_HEALTH);

            if (attack != null) {
                attack.setBaseValue(this.getAttackByLevel(levelAfter));
            }

            if (health != null) {
                if (maid.isStruckByLightning()) {
                    health.setBaseValue(this.getHealthByLevel(levelAfter) + 20);
                } else {
                    health.setBaseValue(this.getHealthByLevel(levelAfter));
                }
                if (maid.getHealth() > maid.getMaxHealth()) {
                    maid.setHealth(maid.getMaxHealth());
                }
                if (maid.getMaxHealth() >= 100 && maid.getOwner() instanceof ServerPlayer serverPlayer) {
                    InitTrigger.MAID_EVENT.get().trigger(serverPlayer, TriggerType.MAID_100_HEALTHY);
                }
            }

            // Celebrate Bond level-up with a mood lift up to at least the new baseline
            if (this.getMoodValue() < this.getMoodBaseline()) {
                this.maid.setBondMood(this.getMoodBaseline());
            } else {
                this.adjustMood(10);
            }

            if (maid.getOwner() instanceof ServerPlayer serverPlayer) {
                InitTrigger.MAID_EVENT.get().trigger(serverPlayer, TriggerType.FAVORABILITY_INCREASED);
                if (levelAfter == LEVEL_3) {
                    InitTrigger.MAID_EVENT.get().trigger(serverPlayer, TriggerType.FAVORABILITY_INCREASED_MAX);
                }
            }

            // 最后触发事件和饰品
            this.onFavorabilityLevelChange(levelBefore, levelAfter);
        }
        NetworkHandler.sendToNearby(maid, new SpawnParticlePackage(maid.getId(), SpawnParticlePackage.Type.HEART));
    }

    public void reduce(int reducePoint) {
        int favorability = maid.getFavorability();
        int pointByLevel = getPointByLevel(getLevel());
        int result = Mth.clamp(favorability - reducePoint, pointByLevel, LEVEL_3_POINT);
        maid.setFavorability(result);
    }

    public void reduceWithoutLevel(int reducePoint) {
        int favorability = maid.getFavorability();
        int levelBefore = getLevel();
        int result = Mth.clamp(favorability - reducePoint, 0, LEVEL_3_POINT);
        maid.setFavorability(result);
        int levelAfter = getLevel();

        if (levelBefore > levelAfter) {
            AttributeInstance attack = maid.getAttribute(Attributes.ATTACK_DAMAGE);
            AttributeInstance health = maid.getAttribute(Attributes.MAX_HEALTH);

            if (attack != null) {
                attack.setBaseValue(this.getAttackByLevel(levelAfter));
            }

            if (health != null) {
                if (maid.isStruckByLightning()) {
                    health.setBaseValue(this.getHealthByLevel(levelAfter) + 20);
                } else {
                    health.setBaseValue(this.getHealthByLevel(levelAfter));
                }
                if (maid.getHealth() > maid.getMaxHealth()) {
                    maid.setHealth(maid.getMaxHealth());
                }
            }

            this.trimPerksToUnlockedSlots();
            // 最后触发事件和饰品
            this.onFavorabilityLevelChange(levelBefore, levelAfter);
        }
    }

    public void onFavorabilityLevelChange(int oldLevel, int newLevel) {
        // 最后触发事件和饰品
        this.maid.getMaidBauble().fireEvent((b, s) -> {
            b.onFavorabilityLevelChange(this.maid, s, oldLevel, newLevel);
            return false;
        });
        NeoForge.EVENT_BUS.post(new MaidFavorabilityLevelChangeEvent(maid, oldLevel, newLevel));
    }

    public void max() {
        this.add(LEVEL_3_POINT);
    }

    public void addAdditionalSaveData(CompoundTag compound) {
        CompoundTag data = new CompoundTag();
        this.counter.forEach((name, time) -> data.putInt(name, time.getTickCount()));
        compound.put(TAG_NAME, data);

        compound.putInt(MOOD_TAG, this.getMoodValue());
        String perksRaw = this.maid.getBondPerksRaw();
        if (StringUtils.isNotBlank(perksRaw)) {
            compound.putString(PERKS_TAG, perksRaw);
        }
        if (!this.recentFoods.isEmpty()) {
            ListTag foodList = new ListTag();
            this.recentFoods.forEach(foodId -> foodList.add(StringTag.valueOf(foodId)));
            compound.put(RECENT_FOODS_TAG, foodList);
        }
    }

    public void readAdditionalSaveData(CompoundTag compound) {
        if (compound.contains(TAG_NAME, Tag.TAG_COMPOUND)) {
            CompoundTag data = compound.getCompound(TAG_NAME);
            for (String name : data.getAllKeys()) {
                this.counter.put(name, new Time(data.getInt(name)));
            }
        }

        // Seamless upgrade migration: existing maids without MaidBondMood start at their Bond Level's happy baseline
        if (compound.contains(MOOD_TAG, Tag.TAG_INT)) {
            this.maid.setBondMood(Math.max(this.getMoodFloor(), compound.getInt(MOOD_TAG)));
        } else {
            this.maid.setBondMood(this.getMoodBaseline());
        }

        if (compound.contains(PERKS_TAG, Tag.TAG_STRING)) {
            this.maid.setBondPerksRaw(compound.getString(PERKS_TAG));
        } else {
            this.maid.setBondPerksRaw(StringUtils.EMPTY);
        }

        this.recentFoods.clear();
        if (compound.contains(RECENT_FOODS_TAG, Tag.TAG_LIST)) {
            ListTag foodList = compound.getList(RECENT_FOODS_TAG, Tag.TAG_STRING);
            for (int i = 0; i < foodList.size(); i++) {
                String foodId = foodList.getString(i);
                if (StringUtils.isNotBlank(foodId)) {
                    while (this.recentFoods.size() >= RECENT_FOOD_WINDOW) {
                        this.recentFoods.removeFirst();
                    }
                    this.recentFoods.addLast(foodId);
                }
            }
        }

        this.trimPerksToUnlockedSlots();
    }

    public static class Time {
        private int tickCount;

        public Time(int tickCount) {
            this.tickCount = tickCount;
        }

        public int getTickCount() {
            return tickCount;
        }

        public void setTickCount(int tickCount) {
            this.tickCount = tickCount;
        }

        public void tick() {
            if (tickCount > 0) {
                tickCount--;
            }
        }

        public boolean isZero() {
            return this.tickCount <= 0;
        }
    }
}
