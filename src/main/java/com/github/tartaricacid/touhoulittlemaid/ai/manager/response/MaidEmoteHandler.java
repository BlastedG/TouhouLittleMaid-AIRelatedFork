package com.github.tartaricacid.touhoulittlemaid.ai.manager.response;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidAnimationPackage;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.Set;

/**
 * Validates and executes inline {@code [emote:emotion]}, {@code [emote:motion]}, and
 * {@code [emote:emotion,motion]} expressions (plus legacy {@code <emote:...>}) in the world.
 */
public final class MaidEmoteHandler {
    public static final Set<String> VALID_EMOTIONS = Set.of(
            "happy", "love", "cheerful", "angry", "nervous", "amazed", "sigh"
    );
    public static final Set<String> VALID_MOTIONS = Set.of(
            "none", "hop", "wave", "look"
    );

    private MaidEmoteHandler() {
    }

    public static boolean isValidEmotion(@Nullable String emotion) {
        return emotion != null && VALID_EMOTIONS.contains(emotion.trim().toLowerCase(Locale.ROOT));
    }

    public static boolean isValidMotion(@Nullable String motion) {
        return motion != null && VALID_MOTIONS.contains(motion.trim().toLowerCase(Locale.ROOT));
    }

    public static boolean isActionableMotion(@Nullable String motion) {
        if (motion == null) {
            return false;
        }
        String normalized = motion.trim().toLowerCase(Locale.ROOT);
        return !"none".equals(normalized) && VALID_MOTIONS.contains(normalized);
    }

    public static boolean hasEmote(@Nullable String emotion, @Nullable String motion) {
        return isValidEmotion(emotion) || isActionableMotion(motion);
    }

    public static void perform(EntityMaid maid, @Nullable String emotion, @Nullable String motion, @Nullable LivingEntity lookTarget) {
        if (maid == null || !maid.isAlive() || !(maid.level instanceof ServerLevel serverLevel)) {
            return;
        }
        boolean validEmotion = isValidEmotion(emotion);
        boolean validMotion = isActionableMotion(motion);
        if (!validEmotion && !validMotion) {
            return;
        }
        if (validEmotion) {
            spawnEmotionParticles(serverLevel, maid, emotion.trim().toLowerCase(Locale.ROOT));
        }
        if (validMotion) {
            performMotion(maid, motion.trim().toLowerCase(Locale.ROOT), lookTarget);
        }
        triggerModelAnimation(maid, validEmotion ? emotion.trim().toLowerCase(Locale.ROOT) : null,
                validMotion ? motion.trim().toLowerCase(Locale.ROOT) : null);
    }

    private static void triggerModelAnimation(EntityMaid maid, @Nullable String emotion, @Nullable String motion) {
        // Only send GeckoLib emote sync when not sleeping, not using YSM, and not interrupting gameplay animations
        if (maid.isSleeping() || maid.isYsmModel()) {
            return;
        }
        if (maid.animationId != MaidAnimationPackage.NONE && !MaidAnimationPackage.isEmoteAnimation(maid.animationId)) {
            return;
        }
        int animationId = resolveEmoteAnimationId(emotion, motion);
        if (animationId != MaidAnimationPackage.NONE) {
            PacketDistributor.sendToPlayersTrackingEntity(maid, MaidAnimationPackage.emote(maid, animationId));
        }
    }

    private static int resolveEmoteAnimationId(@Nullable String emotion, @Nullable String motion) {
        if (emotion != null) {
            return switch (emotion) {
                case "happy" -> MaidAnimationPackage.EMOTE_HAPPY;
                case "love" -> MaidAnimationPackage.EMOTE_LOVE;
                case "cheerful" -> MaidAnimationPackage.EMOTE_CHEERFUL;
                case "angry" -> MaidAnimationPackage.EMOTE_ANGRY;
                case "nervous" -> MaidAnimationPackage.EMOTE_NERVOUS;
                case "amazed" -> MaidAnimationPackage.EMOTE_AMAZED;
                case "sigh" -> MaidAnimationPackage.EMOTE_SIGH;
                default -> MaidAnimationPackage.NONE;
            };
        }
        if (motion != null) {
            return switch (motion) {
                case "wave" -> MaidAnimationPackage.EMOTE_WAVE;
                case "hop" -> MaidAnimationPackage.EMOTE_HOP;
                default -> MaidAnimationPackage.NONE;
            };
        }
        return MaidAnimationPackage.NONE;
    }

    private static void spawnEmotionParticles(ServerLevel serverLevel, EntityMaid maid, String emotion) {
        ParticleOptions particle;
        int count;
        double speed;
        switch (emotion) {
            case "love" -> {
                particle = ParticleTypes.HEART;
                count = 5;
                speed = 0.02;
            }
            case "cheerful" -> {
                particle = ParticleTypes.NOTE;
                count = 5;
                speed = 1.0;
            }
            case "angry" -> {
                particle = ParticleTypes.ANGRY_VILLAGER;
                count = 5;
                speed = 0.02;
            }
            case "nervous" -> {
                particle = ParticleTypes.SPLASH;
                count = 8;
                speed = 0.05;
            }
            case "amazed" -> {
                particle = ParticleTypes.END_ROD;
                count = 7;
                speed = 0.02;
            }
            case "sigh" -> {
                particle = ParticleTypes.CLOUD;
                count = 5;
                speed = 0.01;
            }
            default -> {
                particle = ParticleTypes.HAPPY_VILLAGER;
                count = 6;
                speed = 0.02;
            }
        }
        double y = maid.getY() + maid.getBbHeight() * 0.85;
        serverLevel.sendParticles(particle, maid.getX(), y, maid.getZ(), count, 0.35, 0.25, 0.35, speed);
    }

    private static void performMotion(EntityMaid maid, String motion, @Nullable LivingEntity lookTarget) {
        if ("none".equals(motion) || maid.isSleeping()) {
            return;
        }
        LivingEntity resolvedTarget = null;
        if (lookTarget != null && lookTarget.isAlive() && lookTarget.level == maid.level) {
            resolvedTarget = lookTarget;
        } else {
            LivingEntity owner = maid.getOwner();
            if (owner != null && owner.isAlive() && owner.level == maid.level) {
                resolvedTarget = owner;
            }
        }
        if (resolvedTarget != null) {
            maid.getLookControl().setLookAt(resolvedTarget, 30.0F, 30.0F);
        }
        if ("wave".equals(motion)) {
            maid.swing(InteractionHand.MAIN_HAND);
            return;
        }
        if ("hop".equals(motion)) {
            if (maid.onGround()
                && !maid.isMaidInSittingPose()
                && !maid.isPassenger()
                && !maid.isInWater()
                && !maid.isInLava()) {
                maid.getJumpControl().jump();
            }
        }
    }
}
