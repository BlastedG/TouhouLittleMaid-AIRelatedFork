package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.prompts;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.AbstractMaidContext;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.EffectsMaidContexts;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.apache.commons.lang3.StringUtils;

import java.util.Locale;

public final class MaidContexts {
    public static final String CATEGORY = "status";
    private static final String SUMMARY = "Self some status";

    private MaidContexts() {
    }

    public static String formatHealth(float health, float maxHealth) {
        return formatHealthValue(health) + "/" + formatHealthValue(maxHealth);
    }

    private static String formatHealthValue(float value) {
        float rounded = Math.round(value * 10.0F) / 10.0F;
        if (rounded == (int) rounded) {
            return Integer.toString((int) rounded);
        }
        return String.format(Locale.ROOT, "%.1f", rounded);
    }

    public static void registerAll(GameContextRegister register) {
        register.registerCategory(CATEGORY, SUMMARY, true);
        register.registerContext(CATEGORY, new CustomNameContext());
        register.registerContext(CATEGORY, new MaidHealthContext());
        register.registerContext(CATEGORY, new MaidIsSleepContext());
        register.registerContext(CATEGORY, new FollowStateContext());
        register.registerContext(CATEGORY, new SittingContext());
        register.registerContext(CATEGORY, new RideContext());
        register.registerContext(CATEGORY, new ScheduleModeContext());
        register.registerContext(CATEGORY, new CurrentActivityContext());
        register.registerContext(CATEGORY, new CurrentTaskContext());
        register.registerContext(CATEGORY, new FavorabilityContext());
        register.registerContext(CATEGORY, new MoodContext());
        register.registerContext(CATEGORY, new ActiveEffectsContext());
        register.registerContext(CATEGORY, new RecentEventsContext());
    }

    private static final class CustomNameContext extends AbstractMaidContext {
        private CustomNameContext() {
            super("custom_name", "Custom name");
        }

        @Override
        public String getValue(EntityMaid maid) {
            if (maid.hasCustomName() && maid.getCustomName() != null) {
                return maid.getCustomName().getString();
            }
            return StringUtils.EMPTY;
        }
    }

    private static final class MaidHealthContext extends AbstractMaidContext {
        private MaidHealthContext() {
            super("healthy", "Health");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return formatHealth(maid.getHealth(), maid.getMaxHealth());
        }
    }

    private static final class MaidIsSleepContext extends AbstractMaidContext {
        private MaidIsSleepContext() {
            super("sleep_state", "Sleeping");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return maid.isSleeping() ? "yes" : StringUtils.EMPTY;
        }
    }

    private static final class FollowStateContext extends AbstractMaidContext {
        private FollowStateContext() {
            super("follow_state", "Following");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return maid.isHomeModeEnable() ? "no" : "yes";
        }
    }

    private static final class SittingContext extends AbstractMaidContext {
        private SittingContext() {
            super("sitting", "Sitting");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return maid.isMaidInSittingPose() ? "yes" : StringUtils.EMPTY;
        }
    }

    private static final class RideContext extends AbstractMaidContext {
        private RideContext() {
            super("riding", "Riding");
        }

        @Override
        public String getValue(EntityMaid maid) {
            Entity vehicle = maid.getVehicle();
            if (vehicle == null) {
                return StringUtils.EMPTY;
            }
            ResourceLocation type = BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType());
            if (type == null) {
                return StringUtils.EMPTY;
            }
            return "minecraft".equals(type.getNamespace()) ? type.getPath() : type.toString();
        }
    }

    private static final class ScheduleModeContext extends AbstractMaidContext {
        private ScheduleModeContext() {
            super("schedule", "Schedule");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return switch (maid.getSchedule()) {
                case DAY -> "DAY";
                case NIGHT -> "NIGHT";
                case ALL -> "ALL";
            };
        }
    }

    private static final class CurrentActivityContext extends AbstractMaidContext {
        private CurrentActivityContext() {
            super("activity", "Activity");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return maid.getScheduleDetail().getName();
        }
    }

    private static final class CurrentTaskContext extends AbstractMaidContext {
        private CurrentTaskContext() {
            super("work_task", "Work task");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return maid.getTask().getUid().toString();
        }
    }

    private static final class FavorabilityContext extends AbstractMaidContext {
        private FavorabilityContext() {
            super("favorability", "Bond");
        }

        @Override
        public String getValue(EntityMaid maid) {
            int level = maid.getFavorabilityManager().getLevel();
            return switch (level) {
                case 0 -> "newly acquainted (polite, slightly guarded)";
                case 1 -> "friendly (warm, comfortable)";
                case 2 -> "close companion (trusting, affectionate)";
                default -> "deeply devoted (intimate, fiercely loyal)";
            };
        }
    }

    private static final class MoodContext extends AbstractMaidContext {
        private MoodContext() {
            super("mood", "Mood");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return maid.getFavorabilityManager().getMood().promptDescription();
        }
    }

    private static final class ActiveEffectsContext extends AbstractMaidContext {
        private ActiveEffectsContext() {
            super("active_effects", "Effects");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return EffectsMaidContexts.formatEffects(maid);
        }
    }

    private static final class RecentEventsContext extends AbstractMaidContext {
        private RecentEventsContext() {
            super("recent_events", "Events since last chat");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return maid.getAiChatManager().getEpisodicEventManager().formatForPrompt();
        }
    }
}
