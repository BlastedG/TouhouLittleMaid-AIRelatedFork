package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.AbstractMaidContext;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.LIST_SEPARATORS;
import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.NONE;

public final class EffectsMaidContexts {
    public static final String CATEGORY = "effects";
    private static final String SUMMARY = "Self active effects.";

    private EffectsMaidContexts() {
    }

    public static void registerAll(GameContextRegister register) {
        register.registerCategory(CATEGORY, SUMMARY, false);
        register.registerContext(CATEGORY, new MaidEffectsContext());
    }

    /**
     * Formats a living entity's active potion effects with display names, levels, and remaining seconds.
     */
    public static String formatEffects(LivingEntity entity) {
        if (entity == null || entity.getActiveEffects().isEmpty()) {
            return StringUtils.EMPTY;
        }
        List<String> names = Lists.newArrayList();
        for (MobEffectInstance effect : entity.getActiveEffects()) {
            String name = effect.getEffect().value().getDisplayName().getString();
            int level = effect.getAmplifier() + 1;
            String levelStr = level > 1 ? " " + level : StringUtils.EMPTY;
            String durationStr = effect.isInfiniteDuration() ? "infinite" : (effect.getDuration() / 20) + "s";
            names.add("%s%s (%s)".formatted(name, levelStr, durationStr));
        }
        return StringUtils.join(names, LIST_SEPARATORS);
    }

    private static final class MaidEffectsContext extends AbstractMaidContext {
        private MaidEffectsContext() {
            super("effects", "Self effects");
        }

        @Override
        public String getValue(EntityMaid maid) {
            String formatted = formatEffects(maid);
            return StringUtils.isBlank(formatted) ? NONE : formatted;
        }
    }
}
