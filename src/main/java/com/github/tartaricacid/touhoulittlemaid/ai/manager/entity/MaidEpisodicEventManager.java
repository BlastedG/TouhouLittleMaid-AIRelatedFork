package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant;
import com.github.tartaricacid.touhoulittlemaid.block.BlockCChess;
import com.github.tartaricacid.touhoulittlemaid.block.BlockGomoku;
import com.github.tartaricacid.touhoulittlemaid.block.BlockWChess;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.apache.commons.lang3.StringUtils;

import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Tracks notable roleplay events experienced by a maid between chat turns and renders them
 * using qualitative time buckets, emitting nothing when no notable activity has occurred.
 */
public class MaidEpisodicEventManager {
    private static final String TAG_NAME = "MaidEpisodicEvents";
    private static final String LAST_DIMENSION_TAG = "MaidLastDimension";

    private static final int MAX_EVENTS = 16;
    private static final Pattern CONTROL_WHITESPACE_PATTERN = Pattern.compile("[\\r\\n\\t]+");
    private static final Pattern MULTI_SPACE_PATTERN = Pattern.compile(" {2,}");
    private static final long JUST_NOW_TICKS = 2_400L;
    private static final long EARLIER_TODAY_TICKS = 24_000L;
    private static final long ROUTINE_TTL_TICKS = 24_000L;
    private static final long COMBAT_TTL_TICKS = 48_000L;
    private static final long MILESTONE_TTL_TICKS = 240_000L;

    private static final String CATEGORY_KILL = "kill";
    private static final String CATEGORY_HURT = "hurt";
    private static final String CATEGORY_DEATH = "death";
    private static final String CATEGORY_FAVORABILITY = "favorability";
    private static final String CATEGORY_GAME = "game";
    private static final String CATEGORY_SLEEP = "sleep";
    private static final String CATEGORY_EAT = "eat";
    private static final String CATEGORY_CARE = "care";
    private static final String CATEGORY_DIMENSION = "dimension";
    private static final String CATEGORY_BANTER = "banter";
    private static final String CATEGORY_EXCHANGE = "exchange";

    private final EntityMaid maid;
    private final List<EpisodicEvent> events = Lists.newArrayList();
    private String lastDimension = StringUtils.EMPTY;

    public MaidEpisodicEventManager(EntityMaid maid) {
        this.maid = maid;
    }

    public synchronized void onTargetDeath(LivingEntity target) {
        if (this.maid.level.isClientSide || target == null) {
            return;
        }
        boolean isBoss = isBossEntity(target);
        if (!isBoss && !isOwnerNearby(64.0)) {
            return;
        }
        String label = target.getDisplayName().getString();
        String targetKey = target.hasCustomName()
                ? "named:" + label
                : target.getType().toShortString();
        long ttl = isBoss ? MILESTONE_TTL_TICKS : COMBAT_TTL_TICKS;
        recordAggregated(CATEGORY_KILL, targetKey, "defeated", label, isBoss, ttl);
    }

    public synchronized void onHurt(DamageSource source, float amount) {
        if (this.maid.level.isClientSide || amount <= 0.0F) {
            return;
        }
        float maxHealth = this.maid.getMaxHealth();
        float postHealth = this.maid.getHealth() - amount;
        boolean heavyHit = postHealth <= maxHealth * 0.35F || amount >= maxHealth * 0.25F || amount >= 8.0F;
        if (!heavyHit) {
            return;
        }
        if (!isOwnerNearby(64.0) && postHealth > maxHealth * 0.25F) {
            return;
        }
        String attacker = source.getEntity() != null
                ? source.getEntity().getDisplayName().getString()
                : source.getMsgId();
        boolean nearDeath = postHealth <= maxHealth * 0.25F;
        String desc = nearDeath
                ? "was badly hurt and nearly died from " + attacker
                : "took heavy damage from " + attacker;
        boolean milestone = postHealth <= maxHealth * 0.20F;
        dedupAndAppend(CATEGORY_HURT, attacker, desc, milestone, COMBAT_TTL_TICKS);
    }

    public synchronized void onDeath(DamageSource source) {
        if (this.maid.level.isClientSide) {
            return;
        }
        long now = currentGameTime();
        // Avoid duplicating the same fatal blow as both a heavy hit and a death
        this.events.removeIf(e -> e.category.equals(CATEGORY_HURT) && e.gameTime == now);
        String desc = source.getEntity() != null
                ? "was slain by " + source.getEntity().getDisplayName().getString()
                : "died (" + source.getMsgId() + ")";
        appendEvent(new EpisodicEvent(CATEGORY_DEATH, "death", desc, 1, now, true, MILESTONE_TTL_TICKS));
    }

    public synchronized void onFavorabilityLevelChange(int oldLevel, int newLevel) {
        if (this.maid.level.isClientSide || oldLevel == newLevel) {
            return;
        }
        String desc = newLevel > oldLevel
                ? "grew closer to owner (bond increased)"
                : "felt bond with owner weaken";
        replaceCategoryEvent(CATEGORY_FAVORABILITY, new EpisodicEvent(
                CATEGORY_FAVORABILITY, "favorability", desc, 1, currentGameTime(), true, MILESTONE_TTL_TICKS
        ));
    }

    public synchronized void onBoardGameFinished(boolean maidWon) {
        if (this.maid.level.isClientSide) {
            return;
        }
        String gameName = resolveBoardGameName();
        String desc = (maidWon ? "won a game of " : "lost a game of ") + gameName + " against owner";
        appendEvent(new EpisodicEvent(CATEGORY_GAME, gameName, desc, 1, currentGameTime(), true, MILESTONE_TTL_TICKS));
    }

    public synchronized void onSleep() {
        if (this.maid.level.isClientSide || !isOwnerNearby(64.0)) {
            return;
        }
        replaceCategoryEvent(CATEGORY_SLEEP, new EpisodicEvent(
                CATEGORY_SLEEP, "sleep", "went to sleep in a bed", 1, currentGameTime(), false, ROUTINE_TTL_TICKS
        ));
    }

    public synchronized void onEat(ItemStack food) {
        if (this.maid.level.isClientSide || food.isEmpty() || !isOwnerNearby(48.0)) {
            return;
        }
        String foodName = food.getDisplayName().getString();
        recordAggregated(CATEGORY_EAT, foodName, "ate", foodName, false, ROUTINE_TTL_TICKS);
    }

    public synchronized void onOwnerCare(String actionDescription) {
        if (this.maid.level.isClientSide || StringUtils.isBlank(actionDescription)) {
            return;
        }
        dedupAndAppend(CATEGORY_CARE, actionDescription, actionDescription, false, COMBAT_TTL_TICKS);
    }

    public synchronized void onMaidBanterHeard(String partnerName, String spokenText) {
        if (this.maid.level == null || this.maid.level.isClientSide
            || StringUtils.isBlank(partnerName) || StringUtils.isBlank(spokenText)) {
            return;
        }
        String normalized = MULTI_SPACE_PATTERN.matcher(
                CONTROL_WHITESPACE_PATTERN.matcher(spokenText).replaceAll(" ")
        ).replaceAll(" ").trim();
        String snippet = StringUtils.abbreviate(normalized, 160);
        String desc = "%s replied to you: \"%s\"".formatted(partnerName, snippet);
        dedupAndAppend(CATEGORY_BANTER, partnerName, desc, false, ROUTINE_TTL_TICKS);
    }

    public synchronized void onMaidItemReceived(String senderName, int count, String itemName) {
        if (this.maid.level == null || this.maid.level.isClientSide
            || StringUtils.isBlank(senderName) || StringUtils.isBlank(itemName) || count <= 0) {
            return;
        }
        String label = count == 1 ? itemName : count + "x " + itemName;
        String desc = "received %s from %s".formatted(label, senderName);
        dedupAndAppend(CATEGORY_EXCHANGE, senderName + ":" + itemName, desc, false, ROUTINE_TTL_TICKS);
    }

    public synchronized void checkDimensionChange() {
        if (this.maid.level == null || this.maid.level.isClientSide) {
            return;
        }
        ResourceKey<Level> dimension = this.maid.level.dimension();
        String currentDim = dimension.location().toString();
        if (StringUtils.isNotBlank(this.lastDimension) && !this.lastDimension.equals(currentDim)) {
            String desc = "traveled to dimension " + formatDimensionName(dimension);
            replaceCategoryEvent(CATEGORY_DIMENSION, new EpisodicEvent(
                    CATEGORY_DIMENSION, currentDim, desc, 1, currentGameTime(), false, COMBAT_TTL_TICKS
            ));
        }
        this.lastDimension = currentDim;
    }

    public synchronized String formatForPrompt() {
        checkDimensionChange();
        long now = currentGameTime();
        pruneExpired(now);
        if (this.events.isEmpty()) {
            return StringUtils.EMPTY;
        }

        List<String> justNow = Lists.newArrayList();
        List<String> earlierToday = Lists.newArrayList();
        List<String> pastFewDays = Lists.newArrayList();

        for (EpisodicEvent event : this.events) {
            long age = Math.max(0L, now - event.gameTime);
            if (age < JUST_NOW_TICKS) {
                justNow.add(event.text);
            } else if (age < EARLIER_TODAY_TICKS) {
                earlierToday.add(event.text);
            } else {
                pastFewDays.add(event.text);
            }
        }

        List<String> buckets = Lists.newArrayList();
        if (!justNow.isEmpty()) {
            buckets.add("just now: " + String.join(", ", justNow));
        }
        if (!earlierToday.isEmpty()) {
            buckets.add("earlier today: " + String.join(", ", earlierToday));
        }
        if (!pastFewDays.isEmpty()) {
            buckets.add("over the past few days: " + String.join(", ", pastFewDays));
        }
        return String.join("; ", buckets);
    }

    public synchronized void clear() {
        this.events.clear();
    }

    public synchronized void readFromTag(CompoundTag tag) {
        this.events.clear();
        this.lastDimension = tag.getString(LAST_DIMENSION_TAG);
        if (!tag.contains(TAG_NAME, Tag.TAG_LIST)) {
            return;
        }
        ListTag list = tag.getList(TAG_NAME, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            EpisodicEvent event = EpisodicEvent.fromTag(list.getCompound(i));
            if (event != null) {
                this.events.add(event);
            }
        }
    }

    public synchronized void writeToTag(CompoundTag tag) {
        if (StringUtils.isNotBlank(this.lastDimension)) {
            tag.putString(LAST_DIMENSION_TAG, this.lastDimension);
        }
        pruneExpired(currentGameTime());
        if (this.events.isEmpty()) {
            return;
        }
        ListTag list = new ListTag();
        for (EpisodicEvent event : this.events) {
            list.add(event.toTag());
        }
        tag.put(TAG_NAME, list);
    }

    private long currentGameTime() {
        return this.maid.level != null ? this.maid.level.getGameTime() : 0L;
    }

    private boolean isOwnerNearby(double maxDistance) {
        LivingEntity owner = this.maid.getOwner();
        return owner != null && owner.level == this.maid.level && this.maid.distanceToSqr(owner) <= maxDistance * maxDistance;
    }

    private static boolean isBossEntity(LivingEntity target) {
        return target instanceof WitherBoss || target instanceof EnderDragon || target.getMaxHealth() >= 100.0F;
    }

    private String resolveBoardGameName() {
        if (this.maid.getVehicle() instanceof EntitySit sit) {
            Block block = this.maid.level.getBlockState(sit.getAssociatedBlockPos()).getBlock();
            if (block instanceof BlockGomoku) {
                return "Gomoku";
            }
            if (block instanceof BlockCChess) {
                return "Chinese Chess";
            }
            if (block instanceof BlockWChess) {
                return "Chess";
            }
        }
        return "a board game";
    }

    private static String formatDimensionName(ResourceKey<Level> dimension) {
        if (dimension == Level.OVERWORLD) {
            return StringConstant.OVERWORLD;
        }
        if (dimension == Level.NETHER) {
            return StringConstant.NETHER;
        }
        if (dimension == Level.END) {
            return StringConstant.END;
        }
        return dimension.location().toString();
    }

    private void recordAggregated(String category, String targetKey, String verb, String label, boolean milestone, long ttlTicks) {
        long now = currentGameTime();
        pruneExpired(now);
        EpisodicEvent existing = removeMatching(category, targetKey);
        int newCount = existing != null ? existing.count + 1 : 1;
        boolean combinedMilestone = milestone || (existing != null && existing.milestone);
        long combinedTtl = existing != null ? Math.max(ttlTicks, existing.ttlTicks) : ttlTicks;
        String text = newCount == 1
                ? verb + " " + label
                : verb + " " + newCount + "x " + label;
        appendEvent(new EpisodicEvent(category, targetKey, text, newCount, now, combinedMilestone, combinedTtl));
    }

    private void dedupAndAppend(String category, String targetKey, String text, boolean milestone, long ttlTicks) {
        long now = currentGameTime();
        pruneExpired(now);
        EpisodicEvent existing = removeMatching(category, targetKey);
        boolean combinedMilestone = milestone || (existing != null && existing.milestone);
        long combinedTtl = existing != null ? Math.max(ttlTicks, existing.ttlTicks) : ttlTicks;
        appendEvent(new EpisodicEvent(category, targetKey, text, 1, now, combinedMilestone, combinedTtl));
    }

    private void replaceCategoryEvent(String category, EpisodicEvent event) {
        pruneExpired(event.gameTime);
        this.events.removeIf(e -> e.category.equals(category));
        appendEvent(event);
    }

    private EpisodicEvent removeMatching(String category, String targetKey) {
        Iterator<EpisodicEvent> iterator = this.events.iterator();
        while (iterator.hasNext()) {
            EpisodicEvent event = iterator.next();
            if (event.category.equals(category) && event.targetKey.equals(targetKey)) {
                iterator.remove();
                return event;
            }
        }
        return null;
    }

    private void appendEvent(EpisodicEvent event) {
        pruneExpired(event.gameTime);
        this.events.add(event);
        enforceCapacity();
    }

    private void pruneExpired(long now) {
        this.events.removeIf(event -> now >= event.gameTime && (now - event.gameTime) > event.ttlTicks);
    }

    private void enforceCapacity() {
        while (this.events.size() > MAX_EVENTS) {
            int removeIdx = -1;
            for (int i = 0; i < this.events.size(); i++) {
                if (!this.events.get(i).milestone) {
                    removeIdx = i;
                    break;
                }
            }
            if (removeIdx < 0) {
                removeIdx = 0;
            }
            this.events.remove(removeIdx);
        }
    }

    private static final class EpisodicEvent {
        private final String category;
        private final String targetKey;
        private final String text;
        private final int count;
        private final long gameTime;
        private final boolean milestone;
        private final long ttlTicks;

        private EpisodicEvent(String category, String targetKey, String text, int count, long gameTime, boolean milestone, long ttlTicks) {
            this.category = category;
            this.targetKey = targetKey;
            this.text = text;
            this.count = count;
            this.gameTime = gameTime;
            this.milestone = milestone;
            this.ttlTicks = ttlTicks;
        }

        private CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putString("Category", this.category);
            tag.putString("TargetKey", this.targetKey);
            tag.putString("Text", this.text);
            tag.putInt("Count", this.count);
            tag.putLong("GameTime", this.gameTime);
            tag.putBoolean("Milestone", this.milestone);
            tag.putLong("TtlTicks", this.ttlTicks);
            return tag;
        }

        private static EpisodicEvent fromTag(CompoundTag tag) {
            String category = tag.getString("Category");
            String text = tag.getString("Text");
            if (StringUtils.isBlank(category) || StringUtils.isBlank(text)) {
                return null;
            }
            String targetKey = tag.getString("TargetKey");
            int count = Math.max(1, tag.getInt("Count"));
            long gameTime = tag.getLong("GameTime");
            boolean milestone = tag.getBoolean("Milestone");
            long ttlTicks = tag.contains("TtlTicks", Tag.TAG_LONG) ? tag.getLong("TtlTicks") : COMBAT_TTL_TICKS;
            return new EpisodicEvent(category, targetKey, text, count, gameTime, milestone, ttlTicks);
        }
    }
}
