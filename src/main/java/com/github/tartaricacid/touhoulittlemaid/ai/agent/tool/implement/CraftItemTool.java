package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.IntegerParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.CraftingTableBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public class CraftItemTool implements ITool<CraftItemTool.Result> {
    public static final String TOOL_ID = "craft_item";
    public static final double WORKSTATION_SCAN_RADIUS = 16.0;
    public static final double WORKSTATION_REACH_DISTANCE = 4.0;
    private static final int WORKSTATION_SCAN_VERTICAL = 6;
    private static final int MAX_REQUESTED_COUNT = 64;

    private static final String TOOL_DESC = "Craft an item using materials in your backpack. 2x2 recipes work anywhere; 3x3 recipes use your Crafting Table Backpack or a nearby Crafting Table (walks over if >4 blocks away).";
    private static final String ITEM_NAME_PARAM = "item_name";
    private static final String COUNT_PARAM = "count";

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(ITEM_NAME_PARAM).forGetter(Result::itemName),
            Codec.INT.optionalFieldOf(COUNT_PARAM, 1).forGetter(Result::count)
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
        StringParameter itemName = StringParameter.create()
                .setDescription("Target output item name or registry id (e.g. 'Torch', 'Iron Pickaxe', 'oak_planks').");
        IntegerParameter count = IntegerParameter.create()
                .setMinimum(1)
                .setMaximum(MAX_REQUESTED_COUNT)
                .setDescription("Desired quantity to craft (1-64; crafts enough batches to produce at least this amount).");
        root.addProperties(ITEM_NAME_PARAM, itemName, true);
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
        String query = GiveItemTool.normalizeQuery(result.itemName());
        if (query.isEmpty()) {
            return callback.addToolResult("Please specify a valid `item_name` to craft.", toolCallId);
        }
        int requestedCount = Math.max(1, Math.min(MAX_REQUESTED_COUNT, result.count()));

        List<MatchedRecipe> matched = findMatchingRecipes(maid, query);
        if (matched.isEmpty()) {
            return callback.addToolResult("No crafting recipe matching '%s' was found.".formatted(result.itemName()), toolCallId);
        }

        boolean hasCraftingBackpack = maid.getMaidBackpackType() instanceof CraftingTableBackpack;
        @Nullable BlockPos nearbyTable = hasCraftingBackpack ? null : findNearestCraftingTable(maid);
        boolean canUse3x3Now = hasCraftingBackpack || (nearbyTable != null && isWithinReach(maid, nearbyTable));
        boolean canUse3x3AfterWalk = nearbyTable != null && !canUse3x3Now;

        // First try recipes we can craft right now (2x2 anywhere, or 3x3 with backpack / adjacent table)
        CraftPlan immediatePlan = selectCraftablePlan(maid, matched, requestedCount, canUse3x3Now);
        if (immediatePlan != null) {
            CraftExecution execution = executeCraftPlan(maid, immediatePlan, nearbyTable);
            if (execution.craftedItems > 0) {
                if (execution.stoppedBySpace) {
                    return callback.addToolResult("Crafted %dx %s (stopped early because your backpack is full)."
                            .formatted(execution.craftedItems, execution.resultName), toolCallId);
                }
                return callback.addToolResult("Crafted %dx %s.".formatted(execution.craftedItems, execution.resultName), toolCallId);
            }
            return callback.addToolResult("Cannot craft %s right now: your backpack does not have enough free space."
                    .formatted(execution.resultName), toolCallId);
        }

        // If a 3x3 recipe is craftable at a nearby Crafting Table we need to walk to, walk over and craft on arrival
        if (canUse3x3AfterWalk) {
            CraftPlan walkPlan = selectCraftablePlan(maid, matched, requestedCount, true);
            if (walkPlan != null) {
                if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
                    return callback.addToolResult(
                            "A Crafting Table is %.1f blocks away, and you cannot walk over while sitting, sleeping, or riding."
                                    .formatted(distanceToBlock(maid, nearbyTable)),
                            toolCallId
                    );
                }
                callback.getChatManager().schedulePendingWorkstationAction(
                        nearbyTable,
                        () -> executeCraft(maid, result.itemName(), requestedCount, nearbyTable)
                );
                return callback.addToolResult(
                        "Walking over to the Crafting Table (%.1f blocks away) to craft %dx %s."
                                .formatted(distanceToBlock(maid, nearbyTable), walkPlan.targetOutputCount, walkPlan.resultName),
                        toolCallId
                );
            }
        }

        // Diagnose why crafting failed: missing workstation vs missing ingredients
        boolean any3x3Only = matched.stream().allMatch(m -> !m.fitsIn2x2);
        if (any3x3Only && !hasCraftingBackpack && nearbyTable == null) {
            String sampleName = matched.getFirst().resultStack.getDisplayName().getString();
            return callback.addToolResult(
                    "Crafting %s requires a 3x3 Crafting Table (wear a Crafting Table Backpack or stand within 16 blocks of a Crafting Table)."
                            .formatted(sampleName),
                    toolCallId
            );
        }

        MatchedRecipe best = matched.getFirst();
        String missingSummary = describeMissingIngredients(maid, best.recipe);
        return callback.addToolResult(
                "Cannot craft %s: missing %s in your backpack."
                        .formatted(best.resultStack.getDisplayName().getString(), missingSummary),
                toolCallId
        );
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.craft_item", result.itemName())
                .withStyle(ChatFormatting.GRAY);
    }

    public static void executeCraft(EntityMaid maid, String itemName, int requestedCount, @Nullable BlockPos tablePos) {
        String query = GiveItemTool.normalizeQuery(itemName);
        if (query.isEmpty() || requestedCount <= 0) {
            return;
        }
        if (tablePos != null && !(maid.level.getBlockState(tablePos).getBlock() instanceof CraftingTableBlock)) {
            return;
        }
        List<MatchedRecipe> matched = findMatchingRecipes(maid, query);
        if (matched.isEmpty()) {
            return;
        }
        boolean allow3x3 = maid.getMaidBackpackType() instanceof CraftingTableBackpack
                           || (tablePos != null && isWithinReach(maid, tablePos));
        CraftPlan plan = selectCraftablePlan(maid, matched, requestedCount, allow3x3);
        if (plan != null) {
            executeCraftPlan(maid, plan, tablePos);
        }
    }

    private static List<MatchedRecipe> findMatchingRecipes(EntityMaid maid, String normalizedQuery) {
        RegistryAccess access = maid.level.registryAccess();
        int bestTier = Integer.MAX_VALUE;
        List<MatchedRecipe> best = Lists.newArrayList();

        for (RecipeHolder<CraftingRecipe> holder : maid.level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            CraftingRecipe recipe = holder.value();
            if (recipe.isSpecial()) {
                continue;
            }
            ItemStack resultStack = recipe.getResultItem(access);
            if (resultStack.isEmpty()) {
                continue;
            }
            int tier = GiveItemTool.matchItemNameTier(resultStack, normalizedQuery);
            if (tier < 0) {
                continue;
            }
            if (tier < bestTier) {
                bestTier = tier;
                best.clear();
            }
            if (tier == bestTier) {
                best.add(new MatchedRecipe(recipe, resultStack.copy(), recipe.canCraftInDimensions(2, 2)));
            }
        }

        // Prefer 2x2 recipes when tied so maids do not unnecessarily need a table
        best.sort(Comparator.comparing((MatchedRecipe m) -> !m.fitsIn2x2));
        return best;
    }

    @Nullable
    private static CraftPlan selectCraftablePlan(
            EntityMaid maid,
            List<MatchedRecipe> matched,
            int requestedCount,
            boolean allow3x3
    ) {
        IItemHandler backpack = maid.getAvailableBackpackInv();
        for (MatchedRecipe candidate : matched) {
            if (!candidate.fitsIn2x2 && !allow3x3) {
                continue;
            }
            int perBatch = Math.max(1, candidate.resultStack.getCount());
            int desiredBatches = (requestedCount + perBatch - 1) / perBatch;
            int maxBatches = countCraftableBatches(backpack, candidate.recipe, desiredBatches);
            if (maxBatches > 0) {
                return new CraftPlan(
                        candidate.recipe,
                        candidate.resultStack,
                        maxBatches,
                        maxBatches * perBatch,
                        candidate.resultStack.getDisplayName().getString()
                );
            }
        }
        return null;
    }

    private static int countCraftableBatches(IItemHandler backpack, CraftingRecipe recipe, int maxNeeded) {
        List<Ingredient> required = Lists.newArrayList();
        for (Ingredient ingredient : recipe.getIngredients()) {
            if (!ingredient.isEmpty()) {
                required.add(ingredient);
            }
        }
        if (required.isEmpty()) {
            return 0;
        }

        int slots = backpack.getSlots();
        int[] virtualCounts = new int[slots];
        for (int i = 0; i < slots; i++) {
            virtualCounts[i] = backpack.getStackInSlot(i).getCount();
        }

        int batches = 0;
        while (batches < maxNeeded) {
            int[] snapshot = virtualCounts.clone();
            boolean ok = true;
            for (Ingredient ingredient : required) {
                int slot = findMatchingSlot(backpack, snapshot, ingredient);
                if (slot < 0) {
                    ok = false;
                    break;
                }
                snapshot[slot]--;
            }
            if (!ok) {
                break;
            }
            virtualCounts = snapshot;
            batches++;
        }
        return batches;
    }

    private static CraftExecution executeCraftPlan(EntityMaid maid, CraftPlan plan, @Nullable BlockPos tablePos) {
        IItemHandler backpack = maid.getAvailableBackpackInv();
        List<Ingredient> required = Lists.newArrayList();
        for (Ingredient ingredient : plan.recipe.getIngredients()) {
            if (!ingredient.isEmpty()) {
                required.add(ingredient);
            }
        }

        int craftedItems = 0;
        boolean stoppedBySpace = false;

        for (int batch = 0; batch < plan.batches; batch++) {
            List<Integer> chosenSlots = pickSlotsForBatch(backpack, required);
            if (chosenSlots == null) {
                break;
            }
            if (!canFitBatchResult(backpack, chosenSlots, plan.resultStack)) {
                stoppedBySpace = true;
                break;
            }

            List<ItemStack> remainders = Lists.newArrayList();
            boolean extractedAll = true;
            List<ItemStack> extractedBackups = Lists.newArrayList();
            for (int slot : chosenSlots) {
                ItemStack extracted = backpack.extractItem(slot, 1, false);
                if (extracted.isEmpty()) {
                    extractedAll = false;
                    break;
                }
                extractedBackups.add(extracted);
                if (extracted.hasCraftingRemainingItem()) {
                    ItemStack remainder = extracted.getCraftingRemainingItem();
                    if (!remainder.isEmpty()) {
                        remainders.add(remainder);
                    }
                }
            }
            if (!extractedAll) {
                for (ItemStack backup : extractedBackups) {
                    ItemHandlerHelper.insertItemStacked(backpack, backup, false);
                }
                break;
            }

            ItemStack output = plan.resultStack.copy();
            ItemHandlerHelper.insertItemStacked(backpack, output, false);
            for (ItemStack remainder : remainders) {
                ItemHandlerHelper.insertItemStacked(backpack, remainder, false);
            }
            craftedItems += plan.resultStack.getCount();
        }

        if (craftedItems > 0) {
            maid.swing(InteractionHand.MAIN_HAND);
            if (tablePos != null) {
                Vec3 center = Vec3.atCenterOf(tablePos);
                maid.getLookControl().setLookAt(center.x, center.y, center.z, 30.0F, 30.0F);
            }
            maid.level.playSound(null, maid.getX(), maid.getY(), maid.getZ(),
                    SoundEvents.WOOD_PLACE, SoundSource.NEUTRAL, 0.5F, 1.2F);
        }

        return new CraftExecution(craftedItems, stoppedBySpace, plan.resultName);
    }

    @Nullable
    private static List<Integer> pickSlotsForBatch(IItemHandler backpack, List<Ingredient> required) {
        int slots = backpack.getSlots();
        int[] virtualCounts = new int[slots];
        for (int i = 0; i < slots; i++) {
            virtualCounts[i] = backpack.getStackInSlot(i).getCount();
        }
        List<Integer> chosen = Lists.newArrayListWithCapacity(required.size());
        for (Ingredient ingredient : required) {
            int slot = findMatchingSlot(backpack, virtualCounts, ingredient);
            if (slot < 0) {
                return null;
            }
            virtualCounts[slot]--;
            chosen.add(slot);
        }
        return chosen;
    }

    private static boolean canFitBatchResult(IItemHandler backpack, List<Integer> chosenSlots, ItemStack resultStack) {
        ItemStackHandler sim = new ItemStackHandler(backpack.getSlots());
        for (int i = 0; i < backpack.getSlots(); i++) {
            sim.setStackInSlot(i, backpack.getStackInSlot(i).copy());
        }
        List<ItemStack> remainders = Lists.newArrayList();
        for (int slot : chosenSlots) {
            ItemStack extracted = sim.extractItem(slot, 1, false);
            if (extracted.isEmpty()) {
                return false;
            }
            if (extracted.hasCraftingRemainingItem()) {
                ItemStack remainder = extracted.getCraftingRemainingItem();
                if (!remainder.isEmpty()) {
                    remainders.add(remainder);
                }
            }
        }
        if (!ItemHandlerHelper.insertItemStacked(sim, resultStack.copy(), false).isEmpty()) {
            return false;
        }
        for (ItemStack remainder : remainders) {
            if (!ItemHandlerHelper.insertItemStacked(sim, remainder.copy(), false).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static int findMatchingSlot(IItemHandler backpack, int[] virtualCounts, Ingredient ingredient) {
        int fallbackSlot = -1;
        for (int i = 0; i < virtualCounts.length; i++) {
            if (virtualCounts[i] <= 0) {
                continue;
            }
            ItemStack stack = backpack.getStackInSlot(i);
            if (stack.isEmpty() || !ingredient.test(stack)) {
                continue;
            }
            // Prefer ordinary unenchanted items before enchanted/renamed items
            if (!stack.isEnchanted()) {
                return i;
            }
            if (fallbackSlot < 0) {
                fallbackSlot = i;
            }
        }
        return fallbackSlot;
    }

    private static String describeMissingIngredients(EntityMaid maid, CraftingRecipe recipe) {
        IItemHandler backpack = maid.getAvailableBackpackInv();
        int[] virtualCounts = new int[backpack.getSlots()];
        for (int i = 0; i < virtualCounts.length; i++) {
            virtualCounts[i] = backpack.getStackInSlot(i).getCount();
        }
        Map<String, Integer> missing = Maps.newLinkedHashMap();
        for (Ingredient ingredient : recipe.getIngredients()) {
            if (ingredient.isEmpty()) {
                continue;
            }
            int slot = findMatchingSlot(backpack, virtualCounts, ingredient);
            if (slot >= 0) {
                virtualCounts[slot]--;
            } else {
                ItemStack[] options = ingredient.getItems();
                String name = options.length > 0 ? options[0].getDisplayName().getString() : "ingredient";
                missing.merge(name, 1, Integer::sum);
            }
        }
        if (missing.isEmpty()) {
            return "required materials";
        }
        List<String> parts = Lists.newArrayList();
        missing.forEach((name, cnt) -> parts.add(cnt == 1 ? name : cnt + "x " + name));
        return String.join(", ", parts);
    }

    @Nullable
    private static BlockPos findNearestCraftingTable(EntityMaid maid) {
        BlockPos origin = maid.blockPosition();
        int r = (int) WORKSTATION_SCAN_RADIUS;
        double maxDistSqr = WORKSTATION_SCAN_RADIUS * WORKSTATION_SCAN_RADIUS;
        BlockPos best = null;
        double bestDistSqr = Double.MAX_VALUE;

        for (BlockPos pos : BlockPos.betweenClosed(
                origin.offset(-r, -WORKSTATION_SCAN_VERTICAL, -r),
                origin.offset(r, WORKSTATION_SCAN_VERTICAL, r)
        )) {
            if (!maid.level.isLoaded(pos)) {
                continue;
            }
            if (maid.isHomeModeEnable() && !maid.isWithinRestriction(pos)) {
                continue;
            }
            double distSqr = maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (distSqr > maxDistSqr || distSqr >= bestDistSqr) {
                continue;
            }
            if (maid.level.getBlockState(pos).getBlock() instanceof CraftingTableBlock) {
                best = pos.immutable();
                bestDistSqr = distSqr;
            }
        }
        return best;
    }

    private static boolean isWithinReach(EntityMaid maid, BlockPos pos) {
        return maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
               <= WORKSTATION_REACH_DISTANCE * WORKSTATION_REACH_DISTANCE;
    }

    private static double distanceToBlock(EntityMaid maid, BlockPos pos) {
        return Math.sqrt(maid.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
    }

    private record MatchedRecipe(CraftingRecipe recipe, ItemStack resultStack, boolean fitsIn2x2) {
    }

    private record CraftPlan(CraftingRecipe recipe, ItemStack resultStack, int batches, int targetOutputCount, String resultName) {
    }

    private record CraftExecution(int craftedItems, boolean stoppedBySpace, String resultName) {
    }

    public record Result(String itemName, int count) {
    }
}
