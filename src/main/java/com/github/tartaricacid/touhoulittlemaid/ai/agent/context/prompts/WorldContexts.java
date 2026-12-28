package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.prompts;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.AbstractMaidContext;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.*;

public final class WorldContexts {
    public static final String CATEGORY = "world";
    private static final String SUMMARY = "Time, weather, dimension, biome, and local environment around";

    private WorldContexts() {
    }

    public static void registerAll(GameContextRegister register) {
        register.registerCategory(CATEGORY, SUMMARY, true);
        register.registerContext(CATEGORY, new GameTimeContext());
        register.registerContext(CATEGORY, new WeatherContext());
        register.registerContext(CATEGORY, new DimensionContext());
        register.registerContext(CATEGORY, new BiomeContext());
        register.registerContext(CATEGORY, new EnvironmentContext());
    }

    private static final class GameTimeContext extends AbstractMaidContext {
        private GameTimeContext() {
            super("game_time", "Time");
        }

        @Override
        public String getValue(EntityMaid maid) {
            long dayTime = Math.floorMod(maid.level.getDayTime(), 24000L);
            long hours = (dayTime / 1000 + 6) % 24;
            long minutes = (dayTime % 1000) * 60 / 1000;
            return TIME_FORMAT.formatted(hours, minutes);
        }
    }

    private static final class WeatherContext extends AbstractMaidContext {
        private WeatherContext() {
            super("weather", "Weather");
        }

        @Override
        public String getValue(EntityMaid maid) {
            Level level = maid.level;
            if (level.isThundering()) {
                return THUNDERING;
            }
            if (level.isRaining()) {
                return RAINING;
            }
            return SUNNY;
        }
    }

    private static final class DimensionContext extends AbstractMaidContext {
        private DimensionContext() {
            super("dimension", "Dimension");
        }

        @Override
        public String getValue(EntityMaid maid) {
            ResourceKey<Level> dimension = maid.level.dimension();
            if (dimension == Level.OVERWORLD) {
                return OVERWORLD;
            }
            if (dimension == Level.NETHER) {
                return NETHER;
            }
            if (dimension == Level.END) {
                return END;
            }
            return dimension.location().toString();
        }
    }

    private static final class BiomeContext extends AbstractMaidContext {
        private BiomeContext() {
            super("biome", "Biome");
        }

        @Override
        public String getValue(EntityMaid maid) {
            Biome biome = maid.level.getBiome(maid.blockPosition()).value();
            ResourceLocation key = maid.level.registryAccess().registryOrThrow(Registries.BIOME).getKey(biome);
            if (key == null) {
                return UNKNOWN_BIOME;
            }
            return "minecraft".equals(key.getNamespace()) ? key.getPath() : key.toString();
        }
    }

    private static final class EnvironmentContext extends AbstractMaidContext {
        private EnvironmentContext() {
            super("environment", "Environment");
        }

        @Override
        public String getValue(EntityMaid maid) {
            Level level = maid.level;
            BlockPos eyePos = BlockPos.containing(maid.getX(), maid.getEyeY(), maid.getZ());
            List<String> parts = Lists.newArrayList();

            if (level.dimensionType().hasCeiling()) {
                parts.add("cavernous");
            } else if (level.dimensionType().hasSkyLight()) {
                boolean canSeeSky = level.canSeeSky(eyePos);
                int skyLight = level.getBrightness(LightLayer.SKY, eyePos);
                if (canSeeSky) {
                    parts.add(level.isRainingAt(eyePos) ? "outdoors (rain)" : "outdoors");
                } else if (skyLight > 0 || eyePos.getY() >= level.getSeaLevel() - 4) {
                    parts.add(level.isRaining() ? "indoors (sheltered)" : "indoors");
                } else {
                    parts.add("underground");
                }
            } else {
                parts.add(level.canSeeSky(eyePos) ? "outdoors" : "indoors");
            }

            if (maid.isInLava()) {
                parts.add("in lava");
            } else if (maid.isUnderWater()) {
                parts.add("underwater");
            } else if (maid.isInWater()) {
                parts.add("in water");
            }
            if (maid.isOnFire()) {
                parts.add("on fire");
            }

            int effectiveLight = level.getMaxLocalRawBrightness(eyePos);
            if (effectiveLight <= 4) {
                parts.add("dark");
            } else if (effectiveLight <= 9) {
                parts.add("dim");
            } else {
                parts.add("lit");
            }

            return StringUtils.join(parts, LIST_SEPARATORS);
        }
    }
}
