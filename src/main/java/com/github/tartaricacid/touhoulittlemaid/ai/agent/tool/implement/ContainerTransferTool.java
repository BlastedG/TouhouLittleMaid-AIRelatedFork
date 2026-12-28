package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.SurroundingsMaidContexts;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.SurroundingsMaidContexts.ScannedContainer;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.BoolParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.IntegerParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class ContainerTransferTool implements ITool<ContainerTransferTool.Result> {
    public static final String TOOL_ID = "container_transfer";
    public static final double SCAN_RADIUS = SurroundingsMaidContexts.CONTAINER_SCAN_RADIUS;
    public static final double REACH_DISTANCE = 4.0;

    private static final String TOOL_DESC = "Fetch items from a nearby storage container (optionally bringing them to your owner) or deposit items from your backpack into a nearby container (max 24 blocks; walks over if >4 blocks away).";
    private static final String ACTION_PARAM = "action";
    private static final String ITEM_NAME_PARAM = "item_name";
    private static final String COUNT_PARAM = "count";
    private static final String DELIVER_PARAM = "deliver_to_owner";
    private static final String HINT_PARAM = "container_hint";
    private static final String X_PARAM = "x";
    private static final String Y_PARAM = "y";
    private static final String Z_PARAM = "z";
    private static final List<String> VALID_ACTIONS = List.of("fetch", "deposit");

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(ACTION_PARAM).forGetter(Result::action),
            Codec.STRING.fieldOf(ITEM_NAME_PARAM).forGetter(Result::itemName),
            Codec.INT.optionalFieldOf(COUNT_PARAM, 1).forGetter(Result::count),
            Codec.BOOL.optionalFieldOf(DELIVER_PARAM, false).forGetter(Result::deliverToOwner),
            Codec.STRING.optionalFieldOf(HINT_PARAM, StringUtils.EMPTY).forGetter(Result::containerHint),
            Codec.INT.optionalFieldOf(X_PARAM).forGetter(Result::x),
            Codec.INT.optionalFieldOf(Y_PARAM).forGetter(Result::y),
            Codec.INT.optionalFieldOf(Z_PARAM).forGetter(Result::z)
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
                .setDescription("'fetch' (take from container) or 'deposit' (store from backpack into container).")
                .addEnumValues("fetch", "deposit");
        StringParameter itemName = StringParameter.create()
                .setDescription("Item name or registry id to fetch or deposit.");
        IntegerParameter count = IntegerParameter.create()
                .setMinimum(-1)
                .setDescription("Amount (default 1; -1 for all matching items).");
        Parameter deliverToOwner = BoolParameter.create()
                .setDescription("For 'fetch': after grabbing the items, walk over and hand them to your owner (default false).");
        StringParameter hint = StringParameter.create()
                .setDescription("Optional label/landmark keyword to pick a specific container (e.g. 'furnace', 'ores', 'barrel').");
        IntegerParameter x = IntegerParameter.create().setDescription("Optional exact container X coordinate.");
        IntegerParameter y = IntegerParameter.create().setDescription("Optional exact container Y coordinate.");
        IntegerParameter z = IntegerParameter.create().setDescription("Optional exact container Z coordinate.");

        root.addProperties(ACTION_PARAM, action, true);
        root.addProperties(ITEM_NAME_PARAM, itemName, true);
        root.addProperties(COUNT_PARAM, count, false);
        root.addProperties(DELIVER_PARAM, deliverToOwner, false);
        root.addProperties(HINT_PARAM, hint, false);
        root.addProperties(X_PARAM, x, false);
        root.addProperties(Y_PARAM, y, false);
        root.addProperties(Z_PARAM, z, false);
        return root;
    }

    @Override
    public Codec<Result> codec() {
        return CODEC;
    }

    @Override
    public LLMCallback onCall(String toolCallId, Result result, LLMCallback callback) {
        EntityMaid maid = callback.getMaid();
        String action = result.action() == null ? StringUtils.EMPTY : result.action().trim().toLowerCase(Locale.ROOT);
        if (!VALID_ACTIONS.contains(action)) {
            return callback.addToolResult(
                    ITool.invalidParam(ACTION_PARAM, VALID_ACTIONS, "Unknown action '%s'".formatted(result.action())),
                    toolCallId
            );
        }

        String query = GiveItemTool.normalizeQuery(result.itemName());
        if (query.isEmpty()) {
            return callback.addToolResult("Please specify a valid `item_name`.", toolCallId);
        }

        boolean hasCoords = result.x().isPresent() && result.y().isPresent() && result.z().isPresent();
        String normalizedHint = GiveItemTool.normalizeQuery(result.containerHint());

        if ("fetch".equals(action)) {
            return handleFetch(maid, result, query, hasCoords, normalizedHint, toolCallId, callback);
        }
        return handleDeposit(maid, result, query, hasCoords, normalizedHint, toolCallId, callback);
    }

    private LLMCallback handleFetch(
            EntityMaid maid,
            Result result,
            String query,
            boolean hasCoords,
            String normalizedHint,
            String toolCallId,
            LLMCallback callback
    ) {
        ScannedContainer chosen = resolveFetchContainer(maid, result, query, hasCoords, normalizedHint);
        if (chosen == null) {
            if (hasCoords) {
                return callback.addToolResult("No accessible storage container found at (%d, %d, %d)."
                        .formatted(result.x().get(), result.y().get(), result.z().get()), toolCallId);
            }
            if (StringUtils.isNotBlank(normalizedHint)) {
                return callback.addToolResult("No nearby accessible container matching '%s' contains '%s'."
                        .formatted(result.containerHint(), result.itemName()), toolCallId);
            }
            return callback.addToolResult("No nearby accessible storage container within 24 blocks contains '%s'."
                    .formatted(result.itemName()), toolCallId);
        }

        int availableInChest = countMatchingInHandler(chosen.handler(), query);
        if (availableInChest <= 0) {
            return callback.addToolResult("'%s' was not found in %s."
                    .formatted(result.itemName(), chosen.displayLabel()), toolCallId);
        }

        int requestedCount = result.count() < 0 ? availableInChest : Math.min(Math.max(1, result.count()), availableInChest);
        if (chosen.distance() <= REACH_DISTANCE) {
            TransferOutcome outcome = performTransfer(chosen.handler(), maid.getAvailableBackpackInv(), query, requestedCount);
            if (outcome.movedCount <= 0) {
                return callback.addToolResult("Your backpack is full and cannot hold '%s' from %s."
                        .formatted(result.itemName(), chosen.displayLabel()), toolCallId);
            }
            playContainerFeedback(maid, chosen.pos(), true);
            String baseMsg = "Fetched %dx %s from %s".formatted(outcome.movedCount, outcome.displayName, chosen.displayLabel());
            if (outcome.destinationFull) {
                baseMsg += " (stopped early because your backpack is full)";
            }
            if (result.deliverToOwner()) {
                return callback.addToolResult(baseMsg + ". " + chainDeliverToOwner(maid, outcome.displayName, outcome.movedCount), toolCallId);
            }
            return callback.addToolResult(baseMsg + ".", toolCallId);
        }

        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "%s is %.1f blocks away, and you cannot walk over while sitting, sleeping, or riding."
                            .formatted(chosen.displayLabel(), chosen.distance()),
                    toolCallId
            );
        }

        BlockPos targetPos = chosen.pos();
        String itemName = result.itemName();
        boolean deliverAfter = result.deliverToOwner();
        callback.getChatManager().schedulePendingWorkstationAction(targetPos, () -> {
            ScannedContainer live = SurroundingsMaidContexts.inspectContainerAt(maid, targetPos);
            if (live == null) {
                return;
            }
            TransferOutcome outcome = performTransfer(live.handler(), maid.getAvailableBackpackInv(), query, requestedCount);
            if (outcome.movedCount > 0) {
                playContainerFeedback(maid, targetPos, true);
                if (deliverAfter) {
                    chainDeliverToOwner(maid, outcome.displayName, outcome.movedCount);
                }
            }
        });

        String walkMsg = "Walking over to %s (%.1f blocks away) to fetch %dx %s"
                .formatted(chosen.displayLabel(), chosen.distance(), requestedCount, itemName);
        if (deliverAfter) {
            walkMsg += " and bring it to your owner";
        }
        return callback.addToolResult(walkMsg + ".", toolCallId);
    }

    private LLMCallback handleDeposit(
            EntityMaid maid,
            Result result,
            String query,
            boolean hasCoords,
            String normalizedHint,
            String toolCallId,
            LLMCallback callback
    ) {
        IItemHandler backpack = maid.getAvailableBackpackInv();
        int availableInBackpack = countMatchingInHandler(backpack, query);
        if (availableInBackpack <= 0) {
            return callback.addToolResult("No item matching '%s' was found in your backpack.".formatted(result.itemName()), toolCallId);
        }

        ScannedContainer chosen = resolveDepositContainer(maid, result, query, hasCoords, normalizedHint);
        if (chosen == null) {
            if (hasCoords) {
                return callback.addToolResult("No accessible storage container found at (%d, %d, %d)."
                        .formatted(result.x().get(), result.y().get(), result.z().get()), toolCallId);
            }
            if (StringUtils.isNotBlank(normalizedHint)) {
                return callback.addToolResult("No nearby accessible container matching '%s' has free space."
                        .formatted(result.containerHint()), toolCallId);
            }
            return callback.addToolResult("No nearby accessible storage container within 24 blocks has free space.", toolCallId);
        }

        int requestedCount = result.count() < 0 ? availableInBackpack : Math.min(Math.max(1, result.count()), availableInBackpack);
        if (chosen.distance() <= REACH_DISTANCE) {
            TransferOutcome outcome = performTransfer(backpack, chosen.handler(), query, requestedCount);
            if (outcome.movedCount <= 0) {
                return callback.addToolResult("%s is full and cannot hold '%s'."
                        .formatted(chosen.displayLabel(), result.itemName()), toolCallId);
            }
            playContainerFeedback(maid, chosen.pos(), false);
            if (outcome.destinationFull) {
                return callback.addToolResult("Deposited %dx %s into %s (stopped early because the container is full)."
                        .formatted(outcome.movedCount, outcome.displayName, chosen.displayLabel()), toolCallId);
            }
            return callback.addToolResult("Deposited %dx %s into %s."
                    .formatted(outcome.movedCount, outcome.displayName, chosen.displayLabel()), toolCallId);
        }

        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "%s is %.1f blocks away, and you cannot walk over while sitting, sleeping, or riding."
                            .formatted(chosen.displayLabel(), chosen.distance()),
                    toolCallId
            );
        }

        BlockPos targetPos = chosen.pos();
        callback.getChatManager().schedulePendingWorkstationAction(targetPos, () -> {
            ScannedContainer live = SurroundingsMaidContexts.inspectContainerAt(maid, targetPos);
            if (live == null) {
                return;
            }
            TransferOutcome outcome = performTransfer(maid.getAvailableBackpackInv(), live.handler(), query, requestedCount);
            if (outcome.movedCount > 0) {
                playContainerFeedback(maid, targetPos, false);
            }
        });
        return callback.addToolResult(
                "Walking over to %s (%.1f blocks away) to deposit %dx %s."
                        .formatted(chosen.displayLabel(), chosen.distance(), requestedCount, result.itemName()),
                toolCallId
        );
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String action = result.action() == null ? "fetch" : result.action().trim().toLowerCase(Locale.ROOT);
        if ("deposit".equals(action)) {
            return Component.translatable("ai.touhou_little_maid.chat.tool_call.container_transfer.deposit", result.itemName())
                    .withStyle(ChatFormatting.GRAY);
        }
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.container_transfer.fetch", result.itemName())
                .withStyle(ChatFormatting.GRAY);
    }

    @Nullable
    private static ScannedContainer resolveFetchContainer(
            EntityMaid maid, Result result, String query, boolean hasCoords, String normalizedHint
    ) {
        if (hasCoords) {
            BlockPos pos = new BlockPos(result.x().get(), result.y().get(), result.z().get());
            if (maid.isHomeModeEnable() && !maid.isWithinRestriction(pos)) {
                return null;
            }
            ScannedContainer exact = SurroundingsMaidContexts.inspectContainerAt(maid, pos);
            if (exact != null && exact.distance() <= SCAN_RADIUS) {
                return exact;
            }
            return null;
        }

        List<ScannedContainer> nearby = SurroundingsMaidContexts.scanNearbyContainers(maid, SCAN_RADIUS);
        for (ScannedContainer candidate : nearby) {
            if (!candidate.matchesHint(normalizedHint)) {
                continue;
            }
            if (countMatchingInHandler(candidate.handler(), query) > 0) {
                return candidate;
            }
        }
        return null;
    }

    @Nullable
    private static ScannedContainer resolveDepositContainer(
            EntityMaid maid, Result result, String query, boolean hasCoords, String normalizedHint
    ) {
        if (hasCoords) {
            BlockPos pos = new BlockPos(result.x().get(), result.y().get(), result.z().get());
            if (maid.isHomeModeEnable() && !maid.isWithinRestriction(pos)) {
                return null;
            }
            ScannedContainer exact = SurroundingsMaidContexts.inspectContainerAt(maid, pos);
            if (exact != null && exact.distance() <= SCAN_RADIUS) {
                return exact;
            }
            return null;
        }

        List<ScannedContainer> nearby = SurroundingsMaidContexts.scanNearbyContainers(maid, SCAN_RADIUS);
        ItemStack sample = findFirstMatchingStack(maid.getAvailableBackpackInv(), query);

        // Pass 1: prefer a matching-hint container that already holds the same item and has room (smart sorting)
        if (!sample.isEmpty()) {
            for (ScannedContainer candidate : nearby) {
                if (!candidate.matchesHint(normalizedHint)) {
                    continue;
                }
                if (containsSameItem(candidate.handler(), sample) && canAcceptAtLeastOne(candidate.handler(), sample)) {
                    return candidate;
                }
            }
        }
        // Pass 2: nearest matching-hint container with free room
        for (ScannedContainer candidate : nearby) {
            if (!candidate.matchesHint(normalizedHint)) {
                continue;
            }
            if (sample.isEmpty() || canAcceptAtLeastOne(candidate.handler(), sample)) {
                return candidate;
            }
        }
        return null;
    }

    private static String chainDeliverToOwner(EntityMaid maid, String itemName, int count) {
        if (!(maid.getOwner() instanceof ServerPlayer owner) || !owner.isAlive() || owner.level != maid.level) {
            return "Your owner is not nearby to receive it.";
        }
        double distSqr = maid.distanceToSqr(owner);
        if (distSqr <= GiveItemTool.DELIVERY_DISTANCE * GiveItemTool.DELIVERY_DISTANCE) {
            GiveItemTool.DeliveryOutcome delivery = GiveItemTool.deliverMatchingItems(maid, owner, itemName, count, false, false);
            if (delivery.givenCount() > 0) {
                return "Handed %dx %s directly to your owner.".formatted(delivery.givenCount(), delivery.displayName());
            }
            return "Kept the items in your backpack.";
        }
        if (distSqr > GiveItemTool.MAX_TRIGGER_DISTANCE * GiveItemTool.MAX_TRIGGER_DISTANCE) {
            return "Kept in backpack because your owner is too far away (%.1f blocks).".formatted(Math.sqrt(distSqr));
        }
        if (maid.isHomeModeEnable() && !maid.isWithinRestriction(owner.blockPosition())) {
            return "Kept in backpack because your owner is outside your home area.";
        }
        maid.getAiChatManager().schedulePendingItemDelivery(owner.getUUID(), false, itemName, count, false, false);
        return "Walking over to your owner to hand it over.";
    }

    private static TransferOutcome performTransfer(IItemHandler src, IItemHandler dst, String normalizedQuery, int requestedCount) {
        int bestTier = findBestMatchTier(src, normalizedQuery);
        if (bestTier < 0) {
            return new TransferOutcome(0, false, StringUtils.EMPTY);
        }

        int remaining = requestedCount;
        int totalMoved = 0;
        boolean dstFull = false;
        String displayName = StringUtils.EMPTY;

        for (int i = 0; i < src.getSlots() && remaining > 0; i++) {
            ItemStack stack = src.getStackInSlot(i);
            if (GiveItemTool.matchItemNameTier(stack, normalizedQuery) != bestTier) {
                continue;
            }
            int want = Math.min(remaining, stack.getCount());
            ItemStack simExtracted = src.extractItem(i, want, true);
            if (simExtracted.isEmpty()) {
                continue;
            }
            ItemStack simRemainder = ItemHandlerHelper.insertItemStacked(dst, simExtracted.copy(), true);
            int accepted = simExtracted.getCount() - simRemainder.getCount();
            if (accepted < simExtracted.getCount()) {
                dstFull = true;
            }
            if (accepted <= 0) {
                continue;
            }
            ItemStack extracted = src.extractItem(i, accepted, false);
            if (extracted.isEmpty()) {
                continue;
            }
            displayName = extracted.getDisplayName().getString();
            ItemStack leftover = ItemHandlerHelper.insertItemStacked(dst, extracted.copy(), false);
            int actuallyInserted = extracted.getCount() - leftover.getCount();
            totalMoved += actuallyInserted;
            remaining -= actuallyInserted;
            if (!leftover.isEmpty()) {
                dstFull = true;
                ItemHandlerHelper.insertItemStacked(src, leftover, false);
            }
        }
        return new TransferOutcome(totalMoved, dstFull, displayName);
    }

    private static int findBestMatchTier(IItemHandler handler, String normalizedQuery) {
        int bestTier = Integer.MAX_VALUE;
        for (int i = 0; i < handler.getSlots(); i++) {
            int tier = GiveItemTool.matchItemNameTier(handler.getStackInSlot(i), normalizedQuery);
            if (tier >= 0 && tier < bestTier) {
                bestTier = tier;
                if (bestTier == 0) {
                    break;
                }
            }
        }
        return bestTier == Integer.MAX_VALUE ? -1 : bestTier;
    }

    private static int countMatchingInHandler(IItemHandler handler, String normalizedQuery) {
        int bestTier = findBestMatchTier(handler, normalizedQuery);
        if (bestTier < 0) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack stack = handler.getStackInSlot(i);
            if (GiveItemTool.matchItemNameTier(stack, normalizedQuery) == bestTier) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static ItemStack findFirstMatchingStack(IItemHandler handler, String normalizedQuery) {
        int bestTier = findBestMatchTier(handler, normalizedQuery);
        if (bestTier < 0) {
            return ItemStack.EMPTY;
        }
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack stack = handler.getStackInSlot(i);
            if (GiveItemTool.matchItemNameTier(stack, normalizedQuery) == bestTier) {
                return stack.copy();
            }
        }
        return ItemStack.EMPTY;
    }

    private static boolean containsSameItem(IItemHandler handler, ItemStack sample) {
        for (int i = 0; i < handler.getSlots(); i++) {
            if (ItemStack.isSameItem(handler.getStackInSlot(i), sample)) {
                return true;
            }
        }
        return false;
    }

    private static boolean canAcceptAtLeastOne(IItemHandler handler, ItemStack sample) {
        ItemStack one = sample.copyWithCount(1);
        return ItemHandlerHelper.insertItemStacked(handler, one, true).isEmpty();
    }

    private static void playContainerFeedback(EntityMaid maid, BlockPos pos, boolean isFetch) {
        maid.swing(InteractionHand.MAIN_HAND);
        Vec3 center = Vec3.atCenterOf(pos);
        maid.getLookControl().setLookAt(center.x, center.y, center.z, 30.0F, 30.0F);
        maid.level.playSound(null, pos, isFetch ? SoundEvents.CHEST_OPEN : SoundEvents.CHEST_CLOSE,
                SoundSource.BLOCKS, 0.45F, 1.05F);
    }

    private record TransferOutcome(int movedCount, boolean destinationFull, String displayName) {
    }

    public record Result(
            String action,
            String itemName,
            int count,
            boolean deliverToOwner,
            String containerHint,
            Optional<Integer> x,
            Optional<Integer> y,
            Optional<Integer> z
    ) {
    }
}
