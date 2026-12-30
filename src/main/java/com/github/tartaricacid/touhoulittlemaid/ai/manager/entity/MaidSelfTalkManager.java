package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant;
import com.github.tartaricacid.touhoulittlemaid.block.BlockCChess;
import com.github.tartaricacid.touhoulittlemaid.block.BlockGomoku;
import com.github.tartaricacid.touhoulittlemaid.block.BlockWChess;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Maps;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Coordinates periodic and reactive autonomous self-talk triggers for a maid.
 */
public class MaidSelfTalkManager {
    public static final int MAX_CONSECUTIVE_PERIODIC = 3;
    public static final double MAX_BANTER_PARTNER_DISTANCE = 12.0;

    public static double getMaxOwnerDistance() {
        return AIConfig.SELF_TALK_MAX_OWNER_DISTANCE.get();
    }
    public static final int CLOSE_GRACE_FLOOR_TICKS = 15 * 20;

    private static final double MAX_BANTER_CONTINUE_DISTANCE = 16.0;
    private static final int BANTER_REPLY_DELAY_TICKS = 50;
    private static final long BANTER_SESSION_TIMEOUT_MS = 60_000L;
    private static final long CLOSE_GRACE_FLOOR_MS = 15_000L;
    private static final long CHAT_SCREEN_TIMEOUT_MS = 120_000L;
    private static final String CONSECUTIVE_COUNT_TAG = "MaidSelfTalkConsecutiveCount";
    private static final Pattern CONTROL_WHITESPACE_PATTERN = Pattern.compile("[\\r\\n\\t]+");
    private static final Pattern MULTI_SPACE_PATTERN = Pattern.compile(" {2,}");
    private static final AtomicLong BANTER_SESSION_SEQ = new AtomicLong(1L);
    private static final Map<UUID, Long> OWNER_LAST_SELF_TALK_MS = Maps.newConcurrentMap();
    private static final Map<UUID, Long> OWNER_CHAT_SCREEN_OPEN_MS = Maps.newConcurrentMap();
    private static final Map<UUID, Long> OWNER_CHAT_SCREEN_CLOSED_MS = Maps.newConcurrentMap();
    private static final Map<UUID, ActiveBanterSession> OWNER_ACTIVE_BANTER = Maps.newConcurrentMap();

    private final EntityMaid maid;
    private int consecutivePeriodicCount = 0;
    private int periodicTimerTicks = -1;
    private long lastReactiveTimestampMs = 0L;
    private boolean maidLowHealthTriggered = false;
    private @Nullable PendingBanterTurn pendingBanter;

    public MaidSelfTalkManager(EntityMaid maid) {
        this.maid = maid;
    }

    public void tick() {
        if (this.maid.level == null || this.maid.level.isClientSide) {
            return;
        }
        if (this.maid.getHealth() >= this.maid.getMaxHealth() * 0.35F) {
            this.maidLowHealthTriggered = false;
        }
        this.tickPendingBanterFollowUp();
        if (this.maid.tickCount % 20 != 0) {
            return;
        }
        if (this.maid.isSleeping()) {
            this.periodicTimerTicks = this.rollNextIntervalTicks();
            return;
        }
        if (this.periodicTimerTicks < 0) {
            this.periodicTimerTicks = this.rollNextIntervalTicks();
            return;
        }
        if (this.maid.getOwner() instanceof ServerPlayer owner && isOwnerChatScreenOpen(owner.getUUID())) {
            this.periodicTimerTicks = Math.max(this.periodicTimerTicks, CLOSE_GRACE_FLOOR_TICKS);
            return;
        }
        if (this.consecutivePeriodicCount >= MAX_CONSECUTIVE_PERIODIC) {
            return;
        }

        this.periodicTimerTicks -= 20;
        if (this.periodicTimerTicks > 0) {
            return;
        }

        if (!this.isEligibleForSelfTalk()) {
            this.periodicTimerTicks = this.rollNextIntervalTicks();
            return;
        }

        ServerPlayer owner = (ServerPlayer) this.maid.getOwner();
        if (hasActiveBanter(owner.getUUID())) {
            this.periodicTimerTicks = 200 + this.maid.getRandom().nextInt(201);
            return;
        }
        long remainingGraceMs = getRemainingCloseGraceMs(owner.getUUID());
        if (remainingGraceMs > 0L) {
            int graceTicks = (int) Math.max(20L, (remainingGraceMs + 49L) / 50L);
            this.periodicTimerTicks = Math.max(this.periodicTimerTicks, graceTicks);
            return;
        }
        long remainingMs = getRemainingOwnerCooldownMs(owner.getUUID());
        if (remainingMs > 0L) {
            int remainingTicks = (int) Math.min(Integer.MAX_VALUE / 2, remainingMs / 50L);
            this.periodicTimerTicks = remainingTicks + 200 + this.maid.getRandom().nextInt(401);
            return;
        }

        if (!this.tryStartBanter(owner) && this.maid.getAiChatManager().triggerSelfTalk(null, true)) {
            markOwnerSelfTalk(owner.getUUID());
        }
        this.periodicTimerTicks = this.rollNextIntervalTicks();
    }

    public void onPlayerChat() {
        UUID ownerUuid = this.maid.getOwnerUUID();
        if (ownerUuid != null) {
            OWNER_CHAT_SCREEN_OPEN_MS.remove(ownerUuid);
            OWNER_CHAT_SCREEN_CLOSED_MS.remove(ownerUuid);
            OWNER_ACTIVE_BANTER.remove(ownerUuid);
        }
        this.pendingBanter = null;
        this.consecutivePeriodicCount = 0;
        this.periodicTimerTicks = this.rollNextIntervalTicks();
    }

    public void resetPeriodicTimerOnly() {
        this.periodicTimerTicks = this.rollNextIntervalTicks();
    }

    public void onPeriodicSelfTalkSuccess() {
        this.consecutivePeriodicCount++;
    }

    public void onBoardGameFinished(boolean maidWon) {
        String gameName = this.resolveBoardGameName();
        String reason = maidWon
                ? "You just won a game of " + gameName + " against your owner."
                : "You just lost a game of " + gameName + " against your owner.";
        this.tryTriggerReactive(reason);
    }

    public void onFavorabilityLevelUp(int oldLevel, int newLevel) {
        if (newLevel > oldLevel) {
            this.tryTriggerReactive("Your bond with your owner just grew stronger.");
        }
    }

    public void onPickedUpByOwner() {
        this.tryTriggerReactive("Your owner just picked you up onto their shoulders to carry you.");
    }

    public void onMaidDamaged(DamageSource source, float amount) {
        if (this.maid.level == null || this.maid.level.isClientSide || amount <= 0.0F) {
            return;
        }
        float postHealth = this.maid.getHealth() - amount;
        float maxHealth = this.maid.getMaxHealth();
        if (postHealth > 0.0F && postHealth < maxHealth * 0.30F && !this.maidLowHealthTriggered) {
            this.maidLowHealthTriggered = true;
            String attacker = describeSource(source);
            this.tryTriggerReactive("You just took heavy damage from " + attacker + " and your health is below 30%.");
        }
    }

    public boolean onOwnerDamaged(ServerPlayer owner, DamageSource source, float damage, boolean underHalfHealth) {
        if (this.maid.getOwner() != owner) {
            return false;
        }
        String attacker = describeSource(source);
        String reason = underHalfHealth
                ? "Your owner was just hurt by " + attacker + " and is now below half health."
                : "Your owner just took a painful hit from " + attacker + ".";
        return this.tryTriggerReactive(reason);
    }

    public boolean isEligibleForSelfTalk() {
        if (this.maid.level == null || this.maid.level.isClientSide) {
            return false;
        }
        if (!this.maid.isAlive() || this.maid.isSleeping()) {
            return false;
        }
        if (!AIConfig.LLM_ENABLED.get() || !AIConfig.SELF_TALK_ENABLED.get()) {
            return false;
        }
        MaidAIChatManager chatManager = this.maid.getAiChatManager();
        if (MaidAIChatSerializable.isNoSelfTalkSite(chatManager.selfTalkSite)) {
            return false;
        }
        if (chatManager.getHistory().getDeque().isEmpty()) {
            return false;
        }
        if (StringUtils.isBlank(chatManager.customSetting) && chatManager.getSetting().isEmpty()) {
            return false;
        }
        if (chatManager.isChatInFlight() || chatManager.historySummaryRunning) {
            return false;
        }
        if (!(this.maid.getOwner() instanceof ServerPlayer owner) || !owner.isAlive() || owner.level != this.maid.level) {
            return false;
        }
        if (isOwnerChatScreenOpen(owner.getUUID())) {
            return false;
        }
        double maxOwnerDistance = getMaxOwnerDistance();
        if (this.maid.distanceToSqr(owner) > maxOwnerDistance * maxOwnerDistance) {
            return false;
        }
        return chatManager.getSelfTalkLLMSite() != null;
    }

    private boolean tryTriggerReactive(String eventReason) {
        if (!this.isEligibleForSelfTalk()) {
            return false;
        }
        long now = System.currentTimeMillis();
        long reactiveCooldownMs = AIConfig.SELF_TALK_REACTIVE_COOLDOWN_SECONDS.get() * 1000L;
        if (this.lastReactiveTimestampMs > 0L && now - this.lastReactiveTimestampMs < reactiveCooldownMs) {
            return false;
        }
        if (!(this.maid.getOwner() instanceof ServerPlayer owner)) {
            return false;
        }
        if (hasActiveBanter(owner.getUUID())) {
            return false;
        }
        if (getRemainingOwnerCooldownMs(owner.getUUID()) > 0L) {
            return false;
        }
        if (!this.maid.getAiChatManager().triggerSelfTalk(eventReason, false)) {
            return false;
        }
        this.lastReactiveTimestampMs = now;
        markOwnerSelfTalk(owner.getUUID());
        this.periodicTimerTicks = this.rollNextIntervalTicks();
        return true;
    }

    private int rollNextIntervalTicks() {
        int minSec = AIConfig.SELF_TALK_MIN_INTERVAL_SECONDS.get();
        int maxSec = Math.max(minSec, AIConfig.SELF_TALK_MAX_INTERVAL_SECONDS.get());
        int minTicks = Math.max(20, minSec * 20);
        int maxTicks = Math.max(minTicks, maxSec * 20);
        return minTicks + this.maid.getRandom().nextInt(maxTicks - minTicks + 1);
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

    private static String describeSource(DamageSource source) {
        if (source == null) {
            return "an attack";
        }
        return source.getEntity() != null ? source.getEntity().getDisplayName().getString() : source.getMsgId();
    }

    private static long getRemainingOwnerCooldownMs(UUID ownerUuid) {
        long cooldownMs = AIConfig.SELF_TALK_OWNER_COOLDOWN_SECONDS.get() * 1000L;
        if (cooldownMs <= 0L) {
            return 0L;
        }
        Long lastMs = OWNER_LAST_SELF_TALK_MS.get(ownerUuid);
        if (lastMs == null) {
            return 0L;
        }
        long elapsed = System.currentTimeMillis() - lastMs;
        return Math.max(0L, cooldownMs - elapsed);
    }

    private static void markOwnerSelfTalk(UUID ownerUuid) {
        OWNER_LAST_SELF_TALK_MS.put(ownerUuid, System.currentTimeMillis());
    }

    public static void setOwnerChatScreenOpen(UUID ownerUuid, boolean open) {
        if (open) {
            OWNER_CHAT_SCREEN_OPEN_MS.put(ownerUuid, System.currentTimeMillis());
            OWNER_ACTIVE_BANTER.remove(ownerUuid);
        } else if (OWNER_CHAT_SCREEN_OPEN_MS.remove(ownerUuid) != null) {
            OWNER_CHAT_SCREEN_CLOSED_MS.put(ownerUuid, System.currentTimeMillis());
        }
    }

    public static boolean isOwnerChatScreenOpen(UUID ownerUuid) {
        Long openedAt = OWNER_CHAT_SCREEN_OPEN_MS.get(ownerUuid);
        if (openedAt == null) {
            return false;
        }
        if (System.currentTimeMillis() - openedAt > CHAT_SCREEN_TIMEOUT_MS) {
            OWNER_CHAT_SCREEN_OPEN_MS.remove(ownerUuid, openedAt);
            return false;
        }
        return true;
    }

    private static long getRemainingCloseGraceMs(UUID ownerUuid) {
        Long closedAt = OWNER_CHAT_SCREEN_CLOSED_MS.get(ownerUuid);
        if (closedAt == null) {
            return 0L;
        }
        long elapsed = System.currentTimeMillis() - closedAt;
        return Math.max(0L, CLOSE_GRACE_FLOOR_MS - elapsed);
    }

    private boolean tryStartBanter(ServerPlayer owner) {
        if (!AIConfig.SELF_TALK_BANTER_ENABLED.get() || AIConfig.SELF_TALK_BANTER_CHANCE.get() <= 0) {
            return false;
        }
        AABB box = this.maid.getBoundingBox().inflate(MAX_BANTER_PARTNER_DISTANCE);
        double maxDistSqr = MAX_BANTER_PARTNER_DISTANCE * MAX_BANTER_PARTNER_DISTANCE;
        List<EntityMaid> partners = this.maid.level.getEntitiesOfClass(EntityMaid.class, box, candidate ->
                candidate != this.maid
                && candidate.isAlive()
                && owner.getUUID().equals(candidate.getOwnerUUID())
                && this.maid.distanceToSqr(candidate) <= maxDistSqr
                && candidate.getAiChatManager().getSelfTalkManager().pendingBanter == null
                && candidate.getAiChatManager().getSelfTalkManager().isEligibleForSelfTalk()
        );
        if (partners.isEmpty()) {
            return false;
        }
        if (this.maid.getRandom().nextInt(100) >= AIConfig.SELF_TALK_BANTER_CHANCE.get()) {
            return false;
        }

        EntityMaid partner = partners.get(this.maid.getRandom().nextInt(partners.size()));
        int totalTurns = AIConfig.SELF_TALK_BANTER_TOOLS_ENABLED.get()
                ? 3
                : (this.maid.getRandom().nextBoolean() ? 2 : 3);
        UUID ownerUuid = owner.getUUID();
        long sessionId = BANTER_SESSION_SEQ.getAndIncrement();
        ActiveBanterSession session = new ActiveBanterSession(sessionId, System.currentTimeMillis());
        OWNER_ACTIVE_BANTER.put(ownerUuid, session);

        String partnerName = resolveMaidName(partner);
        String distanceStr = "%.1f".formatted(this.maid.distanceTo(partner));
        String openPrompt = StringConstant.SELF_TALK_BANTER_OPEN_PROMPT
                .replace("${partner_name}", partnerName)
                .replace("${distance}", distanceStr);

        if (!this.maid.getAiChatManager().triggerBanterTurn(ownerUuid, sessionId, partner, 1, totalTurns, openPrompt, null)) {
            OWNER_ACTIVE_BANTER.remove(ownerUuid, session);
            return false;
        }

        this.maid.getLookControl().setLookAt(partner, 30.0F, 30.0F);
        partner.getLookControl().setLookAt(this.maid, 30.0F, 30.0F);
        partner.getAiChatManager().getSelfTalkManager().resetPeriodicTimerOnly();
        return true;
    }

    public static void onBanterTurnCompleted(
            UUID ownerUuid,
            long sessionId,
            EntityMaid speaker,
            EntityMaid partner,
            int turnIndex,
            int totalTurns,
            String spokenText,
            List<String> performedActions
    ) {
        if (!isBanterSessionActive(ownerUuid, sessionId)) {
            return;
        }
        String speakerName = resolveMaidName(speaker);
        if (turnIndex < totalTurns
            && partner != null
            && partner.isAlive()
            && partner.level == speaker.level
            && speaker.distanceToSqr(partner) <= MAX_BANTER_CONTINUE_DISTANCE * MAX_BANTER_CONTINUE_DISTANCE
            && partner.getAiChatManager().getSelfTalkManager().isEligibleForSelfTalk()) {
            refreshBanterSession(ownerUuid, sessionId, turnIndex);
            partner.getAiChatManager().getSelfTalkManager().scheduleBanterFollowUp(
                    ownerUuid, sessionId, speaker, turnIndex + 1, totalTurns, spokenText, performedActions
            );
            return;
        }

        if (partner != null && partner.isAlive()) {
            partner.getAiChatManager().getEpisodicEventManager().onMaidBanterHeard(speakerName, spokenText);
        }
        finishBanterSession(ownerUuid, sessionId);
    }

    public static void abortBanterSession(UUID ownerUuid, long sessionId) {
        ActiveBanterSession removed = OWNER_ACTIVE_BANTER.get(ownerUuid);
        if (removed != null && removed.sessionId == sessionId && OWNER_ACTIVE_BANTER.remove(ownerUuid, removed)) {
            if (removed.completedTurns > 0) {
                markOwnerSelfTalk(ownerUuid);
            }
        }
    }

    private void scheduleBanterFollowUp(
            UUID ownerUuid,
            long sessionId,
            EntityMaid speaker,
            int nextTurnIndex,
            int totalTurns,
            String spokenText,
            List<String> performedActions
    ) {
        List<String> safeActions = performedActions == null ? List.of() : List.copyOf(performedActions);
        this.pendingBanter = new PendingBanterTurn(
                ownerUuid, sessionId, speaker, nextTurnIndex, totalTurns, spokenText, safeActions, BANTER_REPLY_DELAY_TICKS
        );
        this.maid.getLookControl().setLookAt(speaker, 30.0F, 30.0F);
    }

    private void tickPendingBanterFollowUp() {
        PendingBanterTurn pending = this.pendingBanter;
        if (pending == null) {
            return;
        }
        if (!isBanterSessionActive(pending.ownerUuid, pending.sessionId)) {
            if (pending.speaker != null && pending.speaker.isAlive()) {
                this.maid.getAiChatManager().getEpisodicEventManager()
                        .onMaidBanterHeard(resolveMaidName(pending.speaker), pending.spokenText);
            }
            this.pendingBanter = null;
            return;
        }
        if (pending.delayTicks > 0) {
            pending.delayTicks--;
            return;
        }

        this.pendingBanter = null;
        EntityMaid prevSpeaker = pending.speaker;
        if (!this.isEligibleForSelfTalk()
            || prevSpeaker == null
            || !prevSpeaker.isAlive()
            || prevSpeaker.level != this.maid.level
            || this.maid.distanceToSqr(prevSpeaker) > MAX_BANTER_CONTINUE_DISTANCE * MAX_BANTER_CONTINUE_DISTANCE) {
            if (prevSpeaker != null && prevSpeaker.isAlive()) {
                this.maid.getAiChatManager().getEpisodicEventManager()
                        .onMaidBanterHeard(resolveMaidName(prevSpeaker), pending.spokenText);
            }
            finishBanterSession(pending.ownerUuid, pending.sessionId);
            return;
        }

        String partnerName = resolveMaidName(prevSpeaker);
        String cleanMessage = sanitizeBanterSnippet(pending.spokenText);
        String actionClause = formatPerformedActionsClause(pending.performedActions);
        String template = pending.turnIndex == 2
                ? StringConstant.SELF_TALK_BANTER_REPLY_PROMPT
                : StringConstant.SELF_TALK_BANTER_CLOSING_PROMPT;
        String prompt = template
                .replace("${partner_name}", partnerName)
                .replace("${partner_actions}", actionClause)
                .replace("${partner_message}", cleanMessage);
        String historyUserEntry = pending.turnIndex == 2
                ? "[Narrator: %s (a nearby maid)%s says to you: \"%s\"]".formatted(partnerName, actionClause, cleanMessage)
                : "[Narrator: %s (a nearby maid)%s replied to you: \"%s\"]".formatted(partnerName, actionClause, cleanMessage);

        this.maid.getLookControl().setLookAt(prevSpeaker, 30.0F, 30.0F);
        prevSpeaker.getLookControl().setLookAt(this.maid, 30.0F, 30.0F);
        this.periodicTimerTicks = this.rollNextIntervalTicks();

        if (!this.maid.getAiChatManager().triggerBanterTurn(
                pending.ownerUuid, pending.sessionId, prevSpeaker,
                pending.turnIndex, pending.totalTurns, prompt, historyUserEntry)) {
            this.maid.getAiChatManager().getEpisodicEventManager().onMaidBanterHeard(partnerName, pending.spokenText);
            finishBanterSession(pending.ownerUuid, pending.sessionId);
        }
    }

    @Nullable
    private static ActiveBanterSession getValidBanterSession(UUID ownerUuid) {
        ActiveBanterSession session = OWNER_ACTIVE_BANTER.get(ownerUuid);
        if (session == null) {
            return null;
        }
        if (System.currentTimeMillis() - session.lastActivityMs > BANTER_SESSION_TIMEOUT_MS) {
            OWNER_ACTIVE_BANTER.remove(ownerUuid, session);
            return null;
        }
        return session;
    }

    private static boolean hasActiveBanter(UUID ownerUuid) {
        return getValidBanterSession(ownerUuid) != null;
    }

    private static boolean isBanterSessionActive(UUID ownerUuid, long sessionId) {
        ActiveBanterSession session = getValidBanterSession(ownerUuid);
        return session != null && session.sessionId == sessionId;
    }

    private static void refreshBanterSession(UUID ownerUuid, long sessionId, int completedTurns) {
        ActiveBanterSession session = OWNER_ACTIVE_BANTER.get(ownerUuid);
        if (session != null && session.sessionId == sessionId) {
            session.lastActivityMs = System.currentTimeMillis();
            session.completedTurns = completedTurns;
        }
    }

    private static void finishBanterSession(UUID ownerUuid, long sessionId) {
        ActiveBanterSession session = OWNER_ACTIVE_BANTER.get(ownerUuid);
        if (session != null && session.sessionId == sessionId) {
            OWNER_ACTIVE_BANTER.remove(ownerUuid, session);
        }
        markOwnerSelfTalk(ownerUuid);
    }

    public static String resolveMaidName(EntityMaid target) {
        if (target.hasCustomName() && target.getCustomName() != null) {
            return target.getCustomName().getString();
        }
        String modelId = target.getModelId();
        if (StringUtils.isNotBlank(modelId)) {
            String raw = modelId.contains(":") ? modelId.substring(modelId.indexOf(':') + 1) : modelId;
            return raw.replace('_', ' ');
        }
        return target.getName().getString();
    }

    private static String sanitizeBanterSnippet(String text) {
        return MULTI_SPACE_PATTERN.matcher(
                CONTROL_WHITESPACE_PATTERN.matcher(text).replaceAll(" ")
        ).replaceAll(" ").replace('"', '\'').trim();
    }

    private static final class ActiveBanterSession {
        private final long sessionId;
        private volatile long lastActivityMs;
        private volatile int completedTurns = 0;

        private ActiveBanterSession(long sessionId, long lastActivityMs) {
            this.sessionId = sessionId;
            this.lastActivityMs = lastActivityMs;
        }
    }

    private static String formatPerformedActionsClause(List<String> performedActions) {
        if (performedActions == null || performedActions.isEmpty()) {
            return StringUtils.EMPTY;
        }
        return " (" + String.join(" and ", performedActions) + ")";
    }

    private static final class PendingBanterTurn {
        private final UUID ownerUuid;
        private final long sessionId;
        private final EntityMaid speaker;
        private final int turnIndex;
        private final int totalTurns;
        private final String spokenText;
        private final List<String> performedActions;
        private int delayTicks;

        private PendingBanterTurn(
                UUID ownerUuid,
                long sessionId,
                EntityMaid speaker,
                int turnIndex,
                int totalTurns,
                String spokenText,
                List<String> performedActions,
                int delayTicks
        ) {
            this.ownerUuid = ownerUuid;
            this.sessionId = sessionId;
            this.speaker = speaker;
            this.turnIndex = turnIndex;
            this.totalTurns = totalTurns;
            this.spokenText = spokenText;
            this.performedActions = performedActions;
            this.delayTicks = delayTicks;
        }
    }

    public void reset() {
        this.pendingBanter = null;
        this.consecutivePeriodicCount = 0;
        this.periodicTimerTicks = -1;
        this.lastReactiveTimestampMs = 0L;
        this.maidLowHealthTriggered = false;
    }

    public void readFromTag(CompoundTag tag) {
        this.consecutivePeriodicCount = Math.max(0, tag.getInt(CONSECUTIVE_COUNT_TAG));
    }

    public void writeToTag(CompoundTag tag) {
        if (this.consecutivePeriodicCount > 0) {
            tag.putInt(CONSECUTIVE_COUNT_TAG, this.consecutivePeriodicCount);
        }
    }
}

