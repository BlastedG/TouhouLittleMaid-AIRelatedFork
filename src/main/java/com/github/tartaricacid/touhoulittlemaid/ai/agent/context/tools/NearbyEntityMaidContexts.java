package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.AbstractMaidContext;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.registries.BuiltInRegistries;
import org.apache.commons.lang3.StringUtils;

import java.util.Comparator;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.LIST_SEPARATORS;

public final class NearbyEntityMaidContexts {
    public static final String CATEGORY = "nearby_entities";
    private static final String SUMMARY = "Nearby living entities, including type, entity id, distance to self, and distance to user.";
    private static final double SCAN_RADIUS = 32.0;
    private static final int MAX_ENTITIES = 12;
    /**
     * 长度兜底：条目名可能来自命名牌，长度不可控，避免个别超长名把每轮上下文撑大。
     */
    private static final int MAX_PROMPT_LENGTH = 1200;

    private NearbyEntityMaidContexts() {
    }

    public static void registerAll(GameContextRegister register) {
        // 注入到每条用户消息：这是模型几乎每轮都要问的信息，
        // 提前给出比让它多跑一次 query_game_context 更省 token（参考装备与背包的取舍）
        register.registerCategory(CATEGORY, SUMMARY, true);
        register.registerContext(CATEGORY, new NearbyEntitiesContext());
    }

    private static final class NearbyEntitiesContext extends AbstractMaidContext {
        private NearbyEntitiesContext() {
            super("nearby_entities", "Nearby entities");
        }

        @Override
        public String getValue(EntityMaid maid) {
            double maxDistSqr = SCAN_RADIUS * SCAN_RADIUS;
            AABB scanBox = maid.getBoundingBox().inflate(SCAN_RADIUS);
            LivingEntity owner = maid.getOwner();
            List<LivingEntity> entities = maid.level.getEntitiesOfClass(
                    LivingEntity.class,
                    scanBox,
                    e -> e != maid && e != owner && e.isAlive() && !e.isSpectator() && !e.isInvisible() && maid.distanceToSqr(e) <= maxDistSqr
            );

            if (entities.isEmpty()) {
                return StringUtils.EMPTY;
            }

            List<String> entries = Lists.newArrayList();

            entities.stream()
                    .sorted(Comparator.comparingDouble(e -> e.distanceToSqr(maid)))
                    .limit(MAX_ENTITIES)
                    .forEach(entity -> {
                        ResourceLocation type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                        if (type == null) {
                            return;
                        }

                        int id = entity.getId();
                        float distToMaid = maid.distanceTo(entity);
                        String typeLabel = "minecraft".equals(type.getNamespace()) ? type.getPath() : type.toString();

                        String displayString;
                        if (entity instanceof Player player) {
                            displayString = "%s [%s]".formatted(player.getScoreboardName(), typeLabel);
                        } else {
                            String entityName;
                            if (entity.hasCustomName() && entity.getCustomName() != null) {
                                // 1. Priority: Name Tags
                                entityName = entity.getCustomName().getString();
                            } else if (entity instanceof EntityMaid otherMaid) {
                                // 2. Priority: Other Maid Identities
                                String modelId = otherMaid.getModelId();
                                if (modelId != null) {
                                    // Converts "touhou_little_maid:hakurei_reimu" to "hakurei reimu"
                                    entityName = modelId.contains(":") ? modelId.substring(modelId.indexOf(':') + 1) : modelId;
                                    entityName = entityName.replace('_', ' ');
                                } else {
                                    entityName = entity.getName().getString();
                                }
                            } else {
                                // 3. Fallback: Standard translated mob name (e.g., "Zombie", "Cow")
                                entityName = entity.getName().getString();
                            }

                            String normalizedPath = type.getPath().replace('_', ' ');
                            if (entityName.equalsIgnoreCase(normalizedPath)) {
                                displayString = entityName;
                            } else {
                                displayString = "%s [%s]".formatted(entityName, typeLabel);
                            }
                        }

                        String entry;
                        if (owner != null) {
                            entry = "%s (id=%d, self=%s, owner=%s)".formatted(
                                    displayString, id, formatDistance(distToMaid), formatDistance(owner.distanceTo(entity)));
                        } else {
                            entry = "%s (id=%d, self=%s)".formatted(displayString, id, formatDistance(distToMaid));
                        }

                        entries.add(entry);
                    });

            if (entries.isEmpty()) {
                return StringUtils.EMPTY;
            }

            StringBuilder sb = new StringBuilder();
            int included = 0;
            for (String entry : entries) {
                if (sb.isEmpty()) {
                    sb.append(StringUtils.abbreviate(entry, MAX_PROMPT_LENGTH));
                    included++;
                    continue;
                }
                if (sb.length() + LIST_SEPARATORS.length() + entry.length() > MAX_PROMPT_LENGTH) {
                    break;
                }
                sb.append(LIST_SEPARATORS).append(entry);
                included++;
            }
            int remaining = entities.size() - included;
            if (remaining > 0) {
                sb.append(" (+").append(remaining).append(" more)");
            }
            return sb.toString();
        }
    }

    private static String formatDistance(float distance) {
        return distance < 10.0F ? "%.1fm".formatted(distance) : "%.0fm".formatted(distance);
    }
}