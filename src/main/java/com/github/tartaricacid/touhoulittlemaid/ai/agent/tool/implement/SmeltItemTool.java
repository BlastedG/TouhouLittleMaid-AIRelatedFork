package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.IntegerParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class SmeltItemTool implements ITool<SmeltItemTool.Result> {
    public static final String TOOL_ID = "smelt_item";
    public static final double FURNACE_SCAN_RADIUS = 16.0;
    public static final double FURNACE_REACH_DISTANCE = 4.0;

    private static final int INPUT_SLOT = 0;
    private static final int FUEL_SLOT = 1;
    private static final int OUTPUT_SLOT = 2;
    private static final int STANDARD_COOK_TIME = 200;

    private static final String TOOL_DESC = "Smelt/cook items, collect finished outputs, or check furnace status using your Furnace Backpack or a nearby Furnace/Smoker/Blast Furnace (walks over if >4 blocks away).";
    private static final String ACTION_PARAM = "action";
    private static final String ITEM_NAME_PARAM = "item_name";
    private static final String COUNT_PARAM = "count";
    private static final List<String> VALID_ACTIONS = List.of("smelt", "collect", "status");

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.optionalFieldOf(ACTION_PARAM, "smelt").forGetter(Result::action),
            Codec.STRING.optionalFieldOf(ITEM_NAME_PARAM, StringUtils.EMPTY).forGetter(Result::itemName),
            Codec.INT.optionalFieldOf(COUNT_PARAM, -1).forGetter(Result::count)
    ).apply(instance, Result::new));

    @Override
    public String id() {
        return TOOL_ID;
    }

    @Override
    public String summary(EntityMaid maid) {
        return TOOL_DESC;
    }

    @Override
    public Parameter parameters(ObjectParameter root, EntityMaid maid) {
        StringParameter action = StringParameter.create()
                .setDescription("'smelt' (load input + fuel), 'collect' (take finished outputs), or 'status'.")
                .addEnumValues("smelt", "collect", "status");
        StringParameter itemName = StringParameter.create()
                .setDescription("Item name from `<context>` to smelt/cook (required for action='smelt').");
        IntegerParameter count = IntegerParameter.create()
                .setMinimum(-1)
                .setDescription("Amount to load (default -1 for all matching up to a stack).");

        root.addProperties(ACTION_PARAM, action, false);
        root.addProperties(ITEM_NAME_PARAM, itemName, false);
        root.addProperties(COUNT_PARAM, count, false);
        return root;
    }

    @Override
    public Codec<Result> codec() {
        return CODEC;
    }

    @Override
    public LLMCallback onCall(String toolCallId, Result result, LLMCallback callback) {
        EntityMaid maid = callback.getMaid();
        String action = result.action() == null ? "smelt" : result.action().trim().toLowerCase(Locale.ROOT);
        if (!VALID_ACTIONS.contains(action)) {
            return callback.addToolResult(
                    ITool.invalidParam(ACTION_PARAM, VALID_ACTIONS, "Unknown action '%s'".formatted(result.action())),
                    toolCallId
            );
        }

        if (maid.getBackpackData() instanceof FurnaceBackpackData furnaceData) {
            FurnaceTarget target = new FurnaceTarget(furnaceData, RecipeType.SMELTING, null, "Furnace Backpack",
                    furnaceData.getDataAccess().get(0) > 0);
            return callback.addToolResult(executeAction(maid, target, action, result.itemName(), result.count()), toolCallId);
        }

        if ("smelt".equals(action)) {
            String query = GiveItemTool.normalizeQuery(result.itemName());
            if (query.isEmpty()) {
                return callback.addToolResult("Please specify `item_name` from `<context>` to smelt.", toolCallId);
            }
            ItemStack sample = findBestBackpackMatch(maid, query);
            if (sample.isEmpty()) {
                return callback.addToolResult("No item matching '%s' was found in your backpack.".formatted(result.itemName()), toolCallId);
            }
            FurnaceTarget nearby = findNearestFurnaceForItem(maid, sample);
            if (nearby == null) {
                boolean hasAnyFurnace = findNearestAnyFurnace(maid) != null;
                if (hasAnyFurnace) {
                    return callback.addToolResult("'%s' cannot be smelted or cooked in any nearby furnace."
                            .formatted(sample.getDisplayName().getString()), toolCallId);
                }
                return callback.addToolResult("No Furnace Backpack equipped and no Furnace, Smoker, or Blast Furnace found within 16 blocks.", toolCallId);
            }
            return handlePhysicalFurnace(maid, nearby, action, result.itemName(), result.count(), toolCallId, callback);
        }

        FurnaceTarget nearby = findNearestAnyFurnace(maid);
        if (nearby == null) {
            return callback.addToolResult("No Furnace Backpack equipped and no Furnace, Smoker, or Blast Furnace found within 16 blocks.", toolCallId);
        }
        if ("status".equals(action)) {
            return callback.addToolResult(describeStatus(nearby), toolCallId);
        }
        return handlePhysicalFurnace(maid, nearby, action, result.itemName(), result.count(), toolCallId, callback);
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String action = result.action() == null ? "smelt" : result.action().trim().toLowerCase(Locale.ROOT);
        return switch (action) {
            case "collect" -> Component.translatable("ai.touhou_little_maid.chat.tool_call.smelt_item.collect")
                    .withStyle(ChatFormatting.GRAY);
            case "status" -> Component.translatable("ai.touhou_little_maid.chat.tool_call.smelt_item.status")
                    .withStyle(ChatFormatting.GRAY);
            default -> Component.translatable("ai.touhou_little_maid.chat.tool_call.smelt_item.smelt", result.itemName())
                    .withStyle(ChatFormatting.GRAY);
        };
    }

    private static LLMCallback handlePhysicalFurnace(
            EntityMaid maid,
            FurnaceTarget target,
            String action,
            String itemName,
            int count,
            String toolCallId,
            LLMCallback callback
    ) {
        BlockPos pos = target.blockPos;
        if (pos == null || isWithinReach(maid, pos)) {
            return callback.addToolResult(executeAction(maid, target, action, itemName, count), toolCallId);
        }
        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "The %s is %.1f blocks away, and you cannot walk over while sitting, sleeping, or riding."
                            .formatted(target.label, distanceToBlock(maid, pos)),
                    toolCallId
            );
        }
        callback.getChatManager().schedulePendingWorkstationAction(pos, () -> {
            FurnaceTarget liveTarget = resolveLivePhysicalFurnace(maid, pos);
            if (liveTarget != null) {
                executeAction(maid, liveTarget, action, itemName, count);
            }
        });
        String desc = "collect".equals(action)
                ? "Walking over to the %s (%.1f blocks away) to collect finished items.".formatted(target.label, distanceToBlock(maid, pos))
                : "Walking over to the %s (%.1f blocks away) to smelt %s.".formatted(target.label, distanceToBlock(maid, pos), itemName);
        return callback.addToolResult(desc, toolCallId);
    }

    private static String executeAction(
            EntityMaid maid,
            FurnaceTarget target,
            String action,
            String itemName,
            int requestedCount
    ) {
        if ("status".equals(action)) {
            return describeStatus(target);
        }
        if ("collect".equals(action)) {
            return collectOutput(maid, target);
        }
        return loadForSmelting(maid, target, itemName, requestedCount);
    }

    private static String describeStatus(FurnaceTarget target) {
        ItemStack input = target.container.getItem(INPUT_SLOT);
        ItemStack fuel = target.container.getItem(FUEL_SLOT);
        ItemStack output = target.container.getItem(OUTPUT_SLOT);
        List<String> parts = Lists.newArrayList();
        parts.add(target.lit ? "lit" : "idle");
        if (!input.isEmpty()) {
            parts.add("input: " + input.getDisplayName().getString() + " x" + input.getCount());
        }
        if (!fuel.isEmpty()) {
            parts.add("fuel: " + fuel.getDisplayName().getString() + " x" + fuel.getCount());
        }
        if (!output.isEmpty()) {
            parts.add("ready output: " + output.getDisplayName().getString() + " x" + output.getCount());
        }
        return target.label + " (" + String.join(", ", parts) + ").";
    }

    private static String collectOutput(EntityMaid maid, FurnaceTarget target) {
        ItemStack output = target.container.getItem(OUTPUT_SLOT);
        if (output.isEmpty()) {
            return "There are no finished items ready to collect in the %s.".formatted(target.label);
        }
        IItemHandler backpack = maid.getAvailableBackpackInv();
        String outputName = output.getDisplayName().getString();
        int before = output.getCount();
        ItemStack remainder = ItemHandlerHelper.insertItemStacked(backpack, output.copy(), false);
        int taken = before - remainder.getCount();
        if (taken <= 0) {
            return "Your backpack is full and cannot hold %s from the %s.".formatted(outputName, target.label);
        }
        target.container.setItem(OUTPUT_SLOT, remainder);
        target.container.setChanged();
        playInteractFeedback(maid, target.blockPos);
        if (!remainder.isEmpty()) {
            return "Collected %dx %s from the %s (%d left because your backpack is full)."
                    .formatted(taken, outputName, target.label, remainder.getCount());
        }
        return "Collected %dx %s from the %s.".formatted(taken, outputName, target.label);
    }

    private static String loadForSmelting(EntityMaid maid, FurnaceTarget target, String itemName, int requestedCount) {
        String query = GiveItemTool.normalizeQuery(itemName);
        if (query.isEmpty()) {
            return "Please specify `item_name` from `<context>` to smelt.";
        }
        IItemHandler backpack = maid.getAvailableBackpackInv();
        ItemStack sample = findBestBackpackMatch(maid, query);
        if (sample.isEmpty()) {
            return "No item matching '%s' was found in your backpack.".formatted(itemName);
        }
        if (!canCookIn(maid, target.recipeType, sample)) {
            return "'%s' cannot be smelted or cooked in the %s."
                    .formatted(sample.getDisplayName().getString(), target.label);
        }

        // Collect finished output first if there is space so smelting never stalls
        String collectedNote = StringUtils.EMPTY;
        ItemStack existingOutput = target.container.getItem(OUTPUT_SLOT);
        if (!existingOutput.isEmpty()) {
            int before = existingOutput.getCount();
            String outName = existingOutput.getDisplayName().getString();
            ItemStack rem = ItemHandlerHelper.insertItemStacked(backpack, existingOutput.copy(), false);
            int taken = before - rem.getCount();
            if (taken > 0) {
                target.container.setItem(OUTPUT_SLOT, rem);
                collectedNote = "Collected %dx %s first. ".formatted(taken, outName);
            }
        }

        ItemStack currentInput = target.container.getItem(INPUT_SLOT);
        if (!currentInput.isEmpty() && !ItemStack.isSameItemSameComponents(currentInput, sample)) {
            return "%sThe %s is already smelting %s x%d; wait or collect it first."
                    .formatted(collectedNote, target.label, currentInput.getDisplayName().getString(), currentInput.getCount());
        }

        int maxStack = Math.min(target.container.getMaxStackSize(), sample.getMaxStackSize());
        int freeInputSpace = maxStack - currentInput.getCount();
        if (freeInputSpace <= 0) {
            return "%sThe %s input slot is already full with %s."
                    .formatted(collectedNote, target.label, currentInput.getDisplayName().getString());
        }

        int desiredLoad = requestedCount < 0 ? freeInputSpace : Math.min(Math.max(1, requestedCount), freeInputSpace);
        int loaded = 0;
        String loadedName = sample.getDisplayName().getString();
        for (int i = 0; i < backpack.getSlots() && loaded < desiredLoad; i++) {
            ItemStack slotStack = backpack.getStackInSlot(i);
            if (slotStack.isEmpty() || !ItemStack.isSameItemSameComponents(slotStack, sample)) {
                continue;
            }
            int take = Math.min(desiredLoad - loaded, slotStack.getCount());
            ItemStack extracted = backpack.extractItem(i, take, false);
            if (!extracted.isEmpty()) {
                loaded += extracted.getCount();
            }
        }
        if (loaded <= 0) {
            return "Could not extract '%s' from your backpack.".formatted(itemName);
        }

        ItemStack newInput = currentInput.isEmpty()
                ? sample.copyWithCount(loaded)
                : currentInput.copyWithCount(currentInput.getCount() + loaded);
        target.container.setItem(INPUT_SLOT, newInput);

        // Load fuel if needed
        String fuelNote = ensureFuelLoaded(maid, target, newInput.getCount());
        target.container.setChanged();
        playInteractFeedback(maid, target.blockPos);

        return "%sLoaded %dx %s into the %s%s."
                .formatted(collectedNote, loaded, loadedName, target.label, fuelNote);
    }

    private static String ensureFuelLoaded(EntityMaid maid, FurnaceTarget target, int totalInputItems) {
        ItemStack existingFuel = target.container.getItem(FUEL_SLOT);
        if (!existingFuel.isEmpty() && existingFuel.getBurnTime(target.recipeType) > 0) {
            return StringUtils.EMPTY;
        }
        if (!existingFuel.isEmpty()) {
            // E.g. leftover empty bucket in fuel slot: try moving it to backpack
            ItemStack rem = ItemHandlerHelper.insertItemStacked(maid.getAvailableBackpackInv(), existingFuel.copy(), false);
            if (!rem.isEmpty()) {
                return target.lit
                        ? " (already lit)"
                        : " (fuel slot is occupied by " + existingFuel.getDisplayName().getString() + ")";
            }
            target.container.setItem(FUEL_SLOT, ItemStack.EMPTY);
        }

        IItemHandler backpack = maid.getAvailableBackpackInv();
        int bestSlot = findBestSafeFuelSlot(backpack, target.recipeType);
        if (bestSlot < 0) {
            return target.lit
                    ? " (already lit)"
                    : " (no safe fuel found in your backpack to light it)";
        }

        ItemStack fuelSample = backpack.getStackInSlot(bestSlot);
        int burnTicks = fuelSample.getBurnTime(target.recipeType);
        int neededTicks = Math.max(STANDARD_COOK_TIME, totalInputItems * STANDARD_COOK_TIME);
        int neededFuel = Math.max(1, (neededTicks + burnTicks - 1) / burnTicks);
        int maxFuel = Math.min(neededFuel, Math.min(target.container.getMaxStackSize(), fuelSample.getMaxStackSize()));

        int loadedFuel = 0;
        String fuelName = fuelSample.getDisplayName().getString();
        for (int i = 0; i < backpack.getSlots() && loadedFuel < maxFuel; i++) {
            ItemStack slotStack = backpack.getStackInSlot(i);
            if (slotStack.isEmpty() || !ItemStack.isSameItemSameComponents(slotStack, fuelSample)) {
                continue;
            }
            int take = Math.min(maxFuel - loadedFuel, slotStack.getCount());
            ItemStack extracted = backpack.extractItem(i, take, false);
            if (!extracted.isEmpty()) {
                loadedFuel += extracted.getCount();
            }
        }
        if (loadedFuel > 0) {
            target.container.setItem(FUEL_SLOT, fuelSample.copyWithCount(loadedFuel));
            return " with %dx %s as fuel".formatted(loadedFuel, fuelName);
        }
        return " (no safe fuel found in your backpack)";
    }

    private static int findBestSafeFuelSlot(IItemHandler backpack, RecipeType<? extends AbstractCookingRecipe> recipeType) {
        int bestSlot = -1;
        int bestPriority = Integer.MAX_VALUE;
        for (int i = 0; i < backpack.getSlots(); i++) {
            ItemStack stack = backpack.getStackInSlot(i);
            if (stack.isEmpty()) {
                continue;
            }
            int burn = stack.getBurnTime(recipeType);
            if (burn <= 0) {
                continue;
            }
            // Never burn enchanted/renamed/combat gear or wooden tools as fuel
            if (GiveItemTool.isImportantGearOrValuable(stack) || stack.getItem() instanceof DiggerItem) {
                continue;
            }
            int priority = getFuelPriority(stack.getItem(), burn);
            if (priority < bestPriority) {
                bestPriority = priority;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private static int getFuelPriority(Item item, int burnTicks) {
        if (item == Items.COAL || item == Items.CHARCOAL) {
            return 0;
        }
        if (item == Items.COAL_BLOCK || item == Items.BLAZE_ROD || item == Items.DRIED_KELP_BLOCK) {
            return 1;
        }
        if (item == Items.LAVA_BUCKET) {
            return 2;
        }
        if (burnTicks >= 300) {
            return 3;
        }
        return 4;
    }

    private static ItemStack findBestBackpackMatch(EntityMaid maid, String normalizedQuery) {
        IItemHandler backpack = maid.getAvailableBackpackInv();
        int bestTier = Integer.MAX_VALUE;
        ItemStack best = ItemStack.EMPTY;
        for (int i = 0; i < backpack.getSlots(); i++) {
            ItemStack stack = backpack.getStackInSlot(i);
            int tier = GiveItemTool.matchItemNameTier(stack, normalizedQuery);
            if (tier >= 0 && tier < bestTier) {
                bestTier = tier;
                best = stack.copy();
                if (bestTier == 0) {
                    break;
                }
            }
        }
        return best;
    }

    @Nullable
    private static FurnaceTarget findNearestFurnaceForItem(EntityMaid maid, ItemStack sample) {
        List<FurnaceTarget> candidates = scanNearbyFurnaces(maid);
        candidates.removeIf(target -> !canCookIn(maid, target.recipeType, sample));
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(Comparator.comparingDouble(t -> {
            double dist = t.blockPos == null ? 0.0 : maid.distanceToSqr(t.blockPos.getX() + 0.5, t.blockPos.getY() + 0.5, t.blockPos.getZ() + 0.5);
            // Slightly prefer specialized smoker/blast furnace when nearby
            double bonus = t.recipeType != RecipeType.SMELTING ? -4.0 : 0.0;
            return dist + bonus;
        }));
        return candidates.getFirst();
    }

    @Nullable
    private static FurnaceTarget findNearestAnyFurnace(EntityMaid maid) {
        List<FurnaceTarget> candidates = scanNearbyFurnaces(maid);
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(Comparator.comparingDouble(t -> {
            double dist = t.blockPos == null ? 0.0 : maid.distanceToSqr(t.blockPos.getX() + 0.5, t.blockPos.getY() + 0.5, t.blockPos.getZ() + 0.5);
            boolean hasOutput = !t.container.getItem(OUTPUT_SLOT).isEmpty();
            return dist + (hasOutput ? -36.0 : 0.0);
        }));
        return candidates.getFirst();
    }

    private static List<FurnaceTarget> scanNearbyFurnaces(EntityMaid maid) {
        List<FurnaceTarget> results = Lists.newArrayList();
        BlockPos origin = maid.blockPosition();
        double maxDistSqr = FURNACE_SCAN_RADIUS * FURNACE_SCAN_RADIUS;
        int chunkRadius = ((int) FURNACE_SCAN_RADIUS >> 4) + 1;
        ChunkPos centerChunk = new ChunkPos(origin);

        for (int cx = centerChunk.x - chunkRadius; cx <= centerChunk.x + chunkRadius; cx++) {
            for (int cz = centerChunk.z - chunkRadius; cz <= centerChunk.z + chunkRadius; cz++) {
                if (!maid.level.hasChunk(cx, cz)) {
                    continue;
                }
                LevelChunk chunk = maid.level.getChunk(cx, cz);
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof AbstractFurnaceBlockEntity furnace)) {
                        continue;
                    }
                    BlockPos pos = furnace.getBlockPos();
                    if (maid.isHomeModeEnable() && !maid.isWithinRestriction(pos)) {
                        continue;
                    }
                    double distSqr = maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (distSqr > maxDistSqr) {
                        continue;
                    }
                    results.add(wrapPhysicalFurnace(furnace));
                }
            }
        }
        return results;
    }

    @Nullable
    private static FurnaceTarget resolveLivePhysicalFurnace(EntityMaid maid, BlockPos pos) {
        if (!maid.level.isLoaded(pos)) {
            return null;
        }
        BlockEntity be = maid.level.getBlockEntity(pos);
        if (be instanceof AbstractFurnaceBlockEntity furnace) {
            return wrapPhysicalFurnace(furnace);
        }
        return null;
    }

    private static FurnaceTarget wrapPhysicalFurnace(AbstractFurnaceBlockEntity furnace) {
        RecipeType<? extends AbstractCookingRecipe> recipeType;
        String label;
        if (furnace instanceof SmokerBlockEntity) {
            recipeType = RecipeType.SMOKING;
            label = "Smoker";
        } else if (furnace instanceof BlastFurnaceBlockEntity) {
            recipeType = RecipeType.BLASTING;
            label = "Blast Furnace";
        } else {
            recipeType = RecipeType.SMELTING;
            label = "Furnace";
        }
        boolean lit = furnace.getBlockState().hasProperty(AbstractFurnaceBlock.LIT)
                      && furnace.getBlockState().getValue(AbstractFurnaceBlock.LIT);
        return new FurnaceTarget(furnace, recipeType, furnace.getBlockPos().immutable(), label, lit);
    }

    private static boolean canCookIn(
            EntityMaid maid,
            RecipeType<? extends AbstractCookingRecipe> recipeType,
            ItemStack stack
    ) {
        return maid.level.getRecipeManager()
                .getRecipeFor(recipeType, new SingleRecipeInput(stack), maid.level)
                .isPresent();
    }

    private static void playInteractFeedback(EntityMaid maid, @Nullable BlockPos pos) {
        maid.swing(InteractionHand.MAIN_HAND);
        if (pos != null) {
            Vec3 center = Vec3.atCenterOf(pos);
            maid.getLookControl().setLookAt(center.x, center.y, center.z, 30.0F, 30.0F);
        }
        maid.level.playSound(null, maid.getX(), maid.getY(), maid.getZ(),
                SoundEvents.FURNACE_FIRE_CRACKLE, SoundSource.NEUTRAL, 0.5F, 1.0F);
    }

    private static boolean isWithinReach(EntityMaid maid, BlockPos pos) {
        return maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
               <= FURNACE_REACH_DISTANCE * FURNACE_REACH_DISTANCE;
    }

    private static double distanceToBlock(EntityMaid maid, BlockPos pos) {
        return Math.sqrt(maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
    }

    private record FurnaceTarget(
            Container container,
            RecipeType<? extends AbstractCookingRecipe> recipeType,
            @Nullable BlockPos blockPos,
            String label,
            boolean lit
    ) {
    }

    public record Result(String action, String itemName, int count) {
    }
}
