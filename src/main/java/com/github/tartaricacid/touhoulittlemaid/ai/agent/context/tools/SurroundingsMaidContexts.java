package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.AbstractMaidContext;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.api.bauble.IChestType;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.inventory.chest.ChestManager;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Nameable;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BrewingStandBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.level.block.GrindstoneBlock;
import net.minecraft.world.level.block.LoomBlock;
import net.minecraft.world.level.block.SmithingTableBlock;
import net.minecraft.world.level.block.StonecutterBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.ITEM_AND_COUNT_FORMAT;
import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.LIST_SEPARATORS;

public final class SurroundingsMaidContexts {
    public static final String CATEGORY = "surroundings";
    public static final double CONTAINER_SCAN_RADIUS = 24.0;

    private static final String SUMMARY = "Nearby storage containers (with labels, landmarks, coordinates, and contents) and nearby workstations/landmarks.";
    private static final int MAX_CONTAINERS_SHOWN = 14;
    private static final int MAX_ITEMS_PER_CONTAINER = 10;
    private static final int MAX_CONTAINERS_CHARS = 4_000;
    private static final int MAX_LANDMARKS_SHOWN = 16;
    private static final int LANDMARK_SCAN_RADIUS = 16;
    private static final int LANDMARK_SCAN_VERTICAL = 5;

    private SurroundingsMaidContexts() {
    }

    public static void registerAll(GameContextRegister register) {
        register.registerCategory(CATEGORY, SUMMARY, false);
        register.registerContext(CATEGORY, new NearbyContainersContext());
        register.registerContext(CATEGORY, new NearbyLandmarksContext());
    }

    public static List<ScannedContainer> scanNearbyContainers(EntityMaid maid, double maxRadius) {
        Level level = maid.level;
        BlockPos origin = maid.blockPosition();
        double maxDistSqr = maxRadius * maxRadius;
        int chunkRadius = ((int) maxRadius >> 4) + 1;
        ChunkPos centerChunk = new ChunkPos(origin);

        List<BlockEntity> rawEntities = Lists.newArrayList();
        Set<BlockPos> seenPositions = Sets.newHashSet();

        for (int cx = centerChunk.x - chunkRadius; cx <= centerChunk.x + chunkRadius; cx++) {
            for (int cz = centerChunk.z - chunkRadius; cz <= centerChunk.z + chunkRadius; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    continue;
                }
                LevelChunk chunk = level.getChunk(cx, cz);
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getBlockPos();
                    if (!seenPositions.add(pos)) {
                        continue;
                    }
                    if (!isAccessibleStorageBlockEntity(be)) {
                        continue;
                    }
                    if (maid.isHomeModeEnable() && !maid.isWithinRestriction(pos)) {
                        continue;
                    }
                    double distSqr = maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (distSqr > maxDistSqr) {
                        continue;
                    }
                    rawEntities.add(be);
                }
            }
        }

        // Deduplicate double chests so each double chest appears once
        Set<BlockPos> skippedHalves = Sets.newHashSet();
        for (BlockEntity be : rawEntities) {
            if (be instanceof ChestBlockEntity) {
                BlockState state = be.getBlockState();
                if (state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) == ChestType.RIGHT) {
                    BlockPos partner = be.getBlockPos().relative(ChestBlock.getConnectedDirection(state));
                    if (seenPositions.contains(partner)) {
                        skippedHalves.add(be.getBlockPos());
                    }
                }
            }
        }

        List<ScannedContainer> results = Lists.newArrayList();
        for (BlockEntity be : rawEntities) {
            BlockPos pos = be.getBlockPos();
            if (skippedHalves.contains(pos)) {
                continue;
            }
            if (isCurrentlyOpenByPlayer(level, pos, be)) {
                continue;
            }
            IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
            if (handler == null || handler.getSlots() <= 0) {
                continue;
            }
            String blockName = be.getBlockState().getBlock().getName().getString();
            String customName = (be instanceof Nameable nameable && nameable.hasCustomName() && nameable.getCustomName() != null)
                    ? nameable.getCustomName().getString()
                    : StringUtils.EMPTY;
            String signLabel = findAttachedSignText(level, pos);
            String frameLabel = findAttachedItemFrameLabel(level, pos);
            String landmark = findAdjacentLandmark(level, pos);
            double distance = Math.sqrt(maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));

            results.add(new ScannedContainer(
                    pos.immutable(), blockName, customName, signLabel, frameLabel, landmark, distance, handler
            ));
        }

        results.sort(Comparator.comparingDouble(ScannedContainer::distance));
        return results;
    }

    @Nullable
    public static ScannedContainer inspectContainerAt(EntityMaid maid, BlockPos pos) {
        Level level = maid.level;
        if (!level.isLoaded(pos)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isAccessibleStorageBlockEntity(be)) {
            return null;
        }
        if (isCurrentlyOpenByPlayer(level, pos, be)) {
            return null;
        }
        IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
        if (handler == null || handler.getSlots() <= 0) {
            return null;
        }
        String blockName = be.getBlockState().getBlock().getName().getString();
        String customName = (be instanceof Nameable nameable && nameable.hasCustomName() && nameable.getCustomName() != null)
                ? nameable.getCustomName().getString()
                : StringUtils.EMPTY;
        String signLabel = findAttachedSignText(level, pos);
        String frameLabel = findAttachedItemFrameLabel(level, pos);
        String landmark = findAdjacentLandmark(level, pos);
        double distance = Math.sqrt(maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
        return new ScannedContainer(pos.immutable(), blockName, customName, signLabel, frameLabel, landmark, distance, handler);
    }

    public static boolean isAccessibleStorageBlockEntity(BlockEntity be) {
        if (be instanceof AbstractFurnaceBlockEntity
            || be instanceof BrewingStandBlockEntity
            || be instanceof BeaconBlockEntity
            || be instanceof HopperBlockEntity
            || be instanceof DispenserBlockEntity
            || be instanceof CrafterBlockEntity
            || be instanceof ChiseledBookShelfBlockEntity
            || be instanceof JukeboxBlockEntity) {
            return false;
        }
        return true;
    }

    public static boolean isCurrentlyOpenByPlayer(Level level, BlockPos pos, BlockEntity be) {
        for (IChestType type : ChestManager.getAllChestTypes()) {
            if (type.isChest(be)) {
                return type.getOpenCount(level, pos, be) > 0;
            }
        }
        return false;
    }

    private static String findAttachedSignText(Level level, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            BlockPos adj = pos.relative(dir);
            if (!level.isLoaded(adj)) {
                continue;
            }
            BlockEntity be = level.getBlockEntity(adj);
            if (be instanceof SignBlockEntity sign) {
                String text = extractSignText(sign.getFrontText());
                if (StringUtils.isBlank(text)) {
                    text = extractSignText(sign.getBackText());
                }
                if (StringUtils.isNotBlank(text)) {
                    return text;
                }
            }
        }
        return StringUtils.EMPTY;
    }

    private static String extractSignText(SignText signText) {
        List<String> lines = Lists.newArrayList();
        for (int i = 0; i < 4; i++) {
            Component msg = signText.getMessage(i, false);
            String str = msg.getString().trim();
            if (!str.isEmpty()) {
                lines.add(str);
            }
        }
        return StringUtils.abbreviate(String.join(" ", lines), 48);
    }

    private static String findAttachedItemFrameLabel(Level level, BlockPos pos) {
        AABB box = new AABB(pos).inflate(0.85);
        List<ItemFrame> frames = level.getEntitiesOfClass(ItemFrame.class, box, frame -> !frame.getItem().isEmpty());
        if (frames.isEmpty()) {
            return StringUtils.EMPTY;
        }
        return frames.getFirst().getItem().getDisplayName().getString();
    }

    private static String findAdjacentLandmark(Level level, BlockPos pos) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    BlockPos check = pos.offset(dx, dy, dz);
                    if (!level.isLoaded(check)) {
                        continue;
                    }
                    String landmark = classifyLandmarkBlock(level, check, level.getBlockState(check));
                    if (StringUtils.isNotBlank(landmark)) {
                        return landmark;
                    }
                }
            }
        }
        return StringUtils.EMPTY;
    }

    @Nullable
    private static String classifyLandmarkBlock(Level level, BlockPos pos, BlockState state) {
        Block block = state.getBlock();
        if (block instanceof CraftingTableBlock
            || block instanceof EnchantingTableBlock
            || block instanceof AnvilBlock
            || block instanceof BrewingStandBlock
            || block instanceof SmithingTableBlock
            || block instanceof StonecutterBlock
            || block instanceof GrindstoneBlock
            || block instanceof LoomBlock
            || block instanceof BedBlock) {
            return block.getName().getString();
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof AbstractFurnaceBlockEntity) {
            return block.getName().getString();
        }
        return null;
    }

    private static int countFreeSlots(IItemHandler handler) {
        int free = 0;
        for (int i = 0; i < handler.getSlots(); i++) {
            if (handler.getStackInSlot(i).isEmpty()) {
                free++;
            }
        }
        return free;
    }

    private static String summarizeContents(IItemHandler handler) {
        Map<String, Integer> counts = Maps.newLinkedHashMap();
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack stack = handler.getStackInSlot(i);
            if (!stack.isEmpty()) {
                counts.merge(stack.getDisplayName().getString(), stack.getCount(), Integer::sum);
            }
        }
        if (counts.isEmpty()) {
            return "empty";
        }
        List<String> parts = Lists.newArrayList();
        int shown = 0;
        for (var entry : counts.entrySet()) {
            if (shown >= MAX_ITEMS_PER_CONTAINER) {
                break;
            }
            int cnt = entry.getValue();
            parts.add(cnt == 1 ? entry.getKey() : ITEM_AND_COUNT_FORMAT.formatted(entry.getKey(), cnt));
            shown++;
        }
        String joined = String.join(LIST_SEPARATORS, parts);
        int remaining = counts.size() - shown;
        if (remaining > 0) {
            joined += " (+%d more)".formatted(remaining);
        }
        return joined;
    }

    private static final class NearbyContainersContext extends AbstractMaidContext {
        private NearbyContainersContext() {
            super("nearby_containers", "Nearby containers");
        }

        @Override
        public String getValue(EntityMaid maid) {
            List<ScannedContainer> containers = scanNearbyContainers(maid, CONTAINER_SCAN_RADIUS);
            if (containers.isEmpty()) {
                return "none within 24 blocks";
            }

            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (ScannedContainer c : containers) {
                if (shown >= MAX_CONTAINERS_SHOWN) {
                    break;
                }
                String line = "\n  * " + c.formatSummary();
                if (sb.length() + line.length() > MAX_CONTAINERS_CHARS) {
                    break;
                }
                sb.append(line);
                shown++;
            }
            int remaining = containers.size() - shown;
            if (remaining > 0) {
                sb.append("\n  (+").append(remaining).append(" more containers)");
            }
            return sb.toString();
        }
    }

    private static final class NearbyLandmarksContext extends AbstractMaidContext {
        private NearbyLandmarksContext() {
            super("nearby_landmarks", "Nearby workstations & landmarks");
        }

        @Override
        public String getValue(EntityMaid maid) {
            Level level = maid.level;
            BlockPos origin = maid.blockPosition();
            List<LandmarkEntry> entries = Lists.newArrayList();
            Set<String> seenBlocks = Sets.newHashSet();

            for (BlockPos pos : BlockPos.betweenClosed(
                    origin.offset(-LANDMARK_SCAN_RADIUS, -LANDMARK_SCAN_VERTICAL, -LANDMARK_SCAN_RADIUS),
                    origin.offset(LANDMARK_SCAN_RADIUS, LANDMARK_SCAN_VERTICAL, LANDMARK_SCAN_RADIUS)
            )) {
                if (!level.isLoaded(pos)) {
                    continue;
                }
                if (maid.isHomeModeEnable() && !maid.isWithinRestriction(pos)) {
                    continue;
                }
                BlockState state = level.getBlockState(pos);
                String name = classifyLandmarkBlock(level, pos, state);
                if (name == null) {
                    continue;
                }
                // Deduplicate multi-block beds or clusters of identical stations within 2 blocks
                String dedupKey = name + ":" + (pos.getX() >> 1) + ":" + (pos.getY() >> 1) + ":" + (pos.getZ() >> 1);
                if (!seenBlocks.add(dedupKey)) {
                    continue;
                }
                double dist = Math.sqrt(maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
                entries.add(new LandmarkEntry(name, pos.immutable(), dist));
            }

            if (entries.isEmpty()) {
                return StringUtils.EMPTY;
            }
            entries.sort(Comparator.comparingDouble(LandmarkEntry::distance));

            List<String> formatted = Lists.newArrayList();
            for (int i = 0; i < Math.min(entries.size(), MAX_LANDMARKS_SHOWN); i++) {
                LandmarkEntry e = entries.get(i);
                formatted.add("%s at (%d, %d, %d) (%.1fm)".formatted(
                        e.name, e.pos.getX(), e.pos.getY(), e.pos.getZ(), e.distance
                ));
            }
            return String.join(LIST_SEPARATORS, formatted);
        }
    }

    private record LandmarkEntry(String name, BlockPos pos, double distance) {
    }

    public record ScannedContainer(
            BlockPos pos,
            String blockName,
            String customName,
            String signLabel,
            String frameLabel,
            String adjacentLandmark,
            double distance,
            IItemHandler handler
    ) {
        public String displayLabel() {
            if (StringUtils.isNotBlank(this.customName)) {
                return "%s \"%s\"".formatted(this.blockName, this.customName);
            }
            if (StringUtils.isNotBlank(this.signLabel)) {
                return "%s [%s]".formatted(this.blockName, this.signLabel);
            }
            if (StringUtils.isNotBlank(this.frameLabel)) {
                return "%s [%s]".formatted(this.blockName, this.frameLabel);
            }
            if (StringUtils.isNotBlank(this.adjacentLandmark)) {
                return "%s (by %s)".formatted(this.blockName, this.adjacentLandmark);
            }
            return this.blockName;
        }

        public boolean matchesHint(String normalizedHint) {
            if (StringUtils.isBlank(normalizedHint)) {
                return true;
            }
            String combined = (this.blockName + " " + this.customName + " " + this.signLabel + " "
                               + this.frameLabel + " " + this.adjacentLandmark).toLowerCase(Locale.ROOT);
            for (String token : normalizedHint.split("\\s+")) {
                if (token.isEmpty()) {
                    continue;
                }
                if (!combined.contains(token)) {
                    return false;
                }
            }
            return true;
        }

        public String formatSummary() {
            List<String> annotations = Lists.newArrayList();
            if (StringUtils.isNotBlank(this.adjacentLandmark)) {
                annotations.add("next to " + this.adjacentLandmark);
            }
            if (StringUtils.isNotBlank(this.signLabel)) {
                annotations.add("sign: \"" + this.signLabel + "\"");
            }
            if (StringUtils.isNotBlank(this.frameLabel)) {
                annotations.add("frame: " + this.frameLabel);
            }
            annotations.add("%.1fm".formatted(this.distance));
            int totalSlots = this.handler.getSlots();
            int freeSlots = countFreeSlots(this.handler);
            annotations.add(freeSlots == 0 ? "FULL" : "%d/%d slots free".formatted(freeSlots, totalSlots));

            String title = StringUtils.isNotBlank(this.customName)
                    ? "%s \"%s\"".formatted(this.blockName, this.customName)
                    : this.blockName;
            return "%s at (%d, %d, %d) [%s]: %s".formatted(
                    title, this.pos.getX(), this.pos.getY(), this.pos.getZ(),
                    String.join(", ", annotations),
                    summarizeContents(this.handler)
            );
        }
    }
}
