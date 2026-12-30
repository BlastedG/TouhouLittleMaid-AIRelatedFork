package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.EquipmentMaidContexts;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.SurroundingsMaidContexts;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.SurroundingsMaidContexts.ScannedContainer;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.BanterCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager.DeliveryItem;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ArrayParameter;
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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public class ContainerTransferTool implements ITool<ContainerTransferTool.Result> {
    public static final String TOOL_ID = "container_transfer";
    public static final double SCAN_RADIUS = SurroundingsMaidContexts.CONTAINER_SCAN_RADIUS;
    public static final double REACH_DISTANCE = 4.0;
    public static final int MAX_ITEMS_PER_CALL = 12;

    private static final String TOOL_DESC = "Fetch or deposit one or multiple item types in a single call with a nearby container (max 24 blocks; walks over if >4 blocks away). Pass 'items' for multiple item types (or 'item_name'+'count' for one); 'count' may exceed 64 or be -1 for all.";
    private static final String ACTION_PARAM = "action";
    private static final String ITEMS_PARAM = "items";
    private static final String ITEM_NAME_PARAM = "item_name";
    private static final String COUNT_PARAM = "count";
    private static final String DELIVER_PARAM = "deliver_to_owner";
    private static final String HINT_PARAM = "container_hint";
    private static final String X_PARAM = "x";
    private static final String Y_PARAM = "y";
    private static final String Z_PARAM = "z";
    private static final List<String> VALID_ACTIONS = List.of("fetch", "deposit");

    static final Codec<ItemRequest> ITEM_REQUEST_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(ITEM_NAME_PARAM).forGetter(ItemRequest::itemName),
            Codec.INT.optionalFieldOf(COUNT_PARAM, 1).forGetter(ItemRequest::count)
    ).apply(instance, ItemRequest::new));

    static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(ACTION_PARAM).forGetter(Result::action),
            Codec.STRING.optionalFieldOf(ITEM_NAME_PARAM, StringUtils.EMPTY).forGetter(Result::itemName),
            Codec.INT.optionalFieldOf(COUNT_PARAM, 1).forGetter(Result::count),
            ITEM_REQUEST_CODEC.listOf().optionalFieldOf(ITEMS_PARAM, List.of()).forGetter(Result::items),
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
                .setDescription("'fetch' (take from container) or 'deposit' (store from inventory into container).")
                .addEnumValues("fetch", "deposit");
        ArrayParameter itemsParam = ArrayParameter.create()
                .setMaxItems(MAX_ITEMS_PER_CALL)
                .setDescription("List of items to fetch or deposit in this call (each with item_name and optional count; count may exceed 64 or be -1 for all).")
                .setItems(ObjectParameter.create()
                        .addProperties(ITEM_NAME_PARAM, StringParameter.create()
                                .setDescription("Item name or registry id."), true)
                        .addProperties(COUNT_PARAM, IntegerParameter.create()
                                .setMinimum(-1)
                                .setDescription("Amount (default 1; -1 for all; may exceed 64)."), false));
        StringParameter itemName = StringParameter.create()
                .setDescription("Single-item shorthand: item name or registry id to fetch or deposit.");
        IntegerParameter count = IntegerParameter.create()
                .setMinimum(-1)
                .setDescription("Single-item shorthand amount (default 1; -1 for all; may exceed 64).");
        Parameter deliverToOwner = BoolParameter.create()
                .setDescription("For 'fetch': after grabbing the items, walk over and hand them to your owner (default false).");
        StringParameter hint = StringParameter.create()
                .setDescription("Optional label/landmark keyword to pick a specific container (e.g. 'furnace', 'ores', 'barrel').");
        IntegerParameter x = IntegerParameter.create().setDescription("Optional exact container X coordinate.");
        IntegerParameter y = IntegerParameter.create().setDescription("Optional exact container Y coordinate.");
        IntegerParameter z = IntegerParameter.create().setDescription("Optional exact container Z coordinate.");

        root.addProperties(ACTION_PARAM, action, true);
        root.addProperties(ITEMS_PARAM, itemsParam, false);
        root.addProperties(ITEM_NAME_PARAM, itemName, false);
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

    static List<ItemRequest> resolveRequestedItems(Result result) {
        List<ItemRequest> rawEntries = new ArrayList<>();
        if (result.items() != null) {
            rawEntries.addAll(result.items());
        }
        if (StringUtils.isNotBlank(result.itemName())) {
            rawEntries.add(new ItemRequest(result.itemName(), result.count()));
        }

        Map<String, ItemRequest> merged = new LinkedHashMap<>();
        for (ItemRequest entry : rawEntries) {
            if (entry == null || StringUtils.isBlank(entry.itemName())) {
                continue;
            }
            String normalized = GiveItemTool.normalizeQuery(entry.itemName());
            if (normalized.isEmpty()) {
                continue;
            }
            ItemRequest existing = merged.get(normalized);
            if (existing == null) {
                if (merged.size() >= MAX_ITEMS_PER_CALL) {
                    continue;
                }
                int count = entry.count() < 0 ? -1 : Math.max(1, entry.count());
                merged.put(normalized, new ItemRequest(entry.itemName().trim(), count));
            } else {
                int mergedCount;
                if (existing.count() < 0 || entry.count() < 0) {
                    mergedCount = -1;
                } else {
                    try {
                        mergedCount = Math.addExact(existing.count(), Math.max(1, entry.count()));
                    } catch (ArithmeticException e) {
                        mergedCount = Integer.MAX_VALUE;
                    }
                }
                merged.put(normalized, new ItemRequest(existing.itemName(), mergedCount));
            }
        }
        return List.copyOf(merged.values());
    }

    static String formatSummaryLabel(List<ItemRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return "items";
        }
        if (requests.size() == 1) {
            return requests.getFirst().itemName();
        }
        return "%s (+%d)".formatted(requests.getFirst().itemName(), requests.size() - 1);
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

        List<ItemRequest> requests = resolveRequestedItems(result);
        if (requests.isEmpty()) {
            return callback.addToolResult("Please specify at least one valid item via `items` or `item_name`.", toolCallId);
        }

        boolean hasCoords = result.x().isPresent() && result.y().isPresent() && result.z().isPresent();
        String normalizedHint = GiveItemTool.normalizeQuery(result.containerHint());

        if ("fetch".equals(action)) {
            return handleFetch(maid, result, requests, hasCoords, normalizedHint, toolCallId, callback);
        }
        return handleDeposit(maid, result, requests, hasCoords, normalizedHint, toolCallId, callback);
    }

    private LLMCallback handleFetch(
            EntityMaid maid,
            Result result,
            List<ItemRequest> requests,
            boolean hasCoords,
            String normalizedHint,
            String toolCallId,
            LLMCallback callback
    ) {
        FetchResolution resolution = resolveFetchContainer(maid, result, requests, hasCoords, normalizedHint);
        ScannedContainer chosen = resolution.chosen();
        if (chosen == null) {
            String names = formatRequestNames(requests);
            if (hasCoords) {
                return callback.addToolResult("No accessible storage container found at (%d, %d, %d)."
                        .formatted(result.x().get(), result.y().get(), result.z().get()), toolCallId);
            }
            if (StringUtils.isNotBlank(normalizedHint)) {
                return callback.addToolResult("No nearby accessible container matching '%s' contains %s."
                        .formatted(result.containerHint(), names), toolCallId);
            }
            return callback.addToolResult("No nearby accessible storage container within 24 blocks contains %s."
                    .formatted(names), toolCallId);
        }

        List<PlannedItem> planned = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (ItemRequest req : requests) {
            String query = GiveItemTool.normalizeQuery(req.itemName());
            int availableInChest = countMatchingInHandler(chosen.handler(), query);
            if (availableInChest <= 0) {
                String alt = findAlternateContainerHint(resolution.nearby(), chosen.pos(), query);
                missing.add(alt != null ? "%s (found in %s)".formatted(req.itemName(), alt) : req.itemName());
                continue;
            }
            int requestedCount = req.count() < 0 ? availableInChest : Math.min(Math.max(1, req.count()), availableInChest);
            planned.add(new PlannedItem(req.itemName(), query, requestedCount));
        }
        if (planned.isEmpty()) {
            return callback.addToolResult("None of %s were found in %s."
                    .formatted(formatRequestNames(requests), chosen.displayLabel()), toolCallId);
        }

        boolean banterMode = callback instanceof BanterCallback;
        boolean deliverAfter = result.deliverToOwner() && !banterMode;
        if (chosen.distance() <= REACH_DISTANCE) {
            IItemHandler backpack = maid.getAvailableBackpackInv();
            List<DeliveryItem> movedEntries = new ArrayList<>();
            List<String> fullSkipped = new ArrayList<>();
            boolean anyFull = false;

            for (PlannedItem plan : planned) {
                TransferOutcome outcome = performTransfer(chosen.handler(), backpack, plan.query(), plan.count());
                if (outcome.movedCount > 0) {
                    movedEntries.add(new DeliveryItem(outcome.displayName, outcome.movedCount));
                    if (outcome.destinationFull) {
                        anyFull = true;
                    }
                } else {
                    fullSkipped.add(plan.rawName());
                    anyFull = true;
                }
            }

            if (movedEntries.isEmpty()) {
                return callback.addToolResult("Your backpack is full %s and cannot hold the requested items from %s."
                        .formatted(EquipmentMaidContexts.formatBackpackSpaceNote(maid), chosen.displayLabel()), toolCallId);
            }

            playContainerFeedback(maid, chosen.pos(), true);
            String movedSummary = formatDeliveryList(movedEntries);
            if (callback instanceof BanterCallback banterCallback) {
                banterCallback.recordPerformedAction("fetched %s from %s".formatted(movedSummary, chosen.displayLabel()));
            }

            StringBuilder sb = new StringBuilder();
            sb.append("Fetched %s from %s.".formatted(movedSummary, chosen.displayLabel()));
            if (!fullSkipped.isEmpty()) {
                sb.append(" Could not fit (backpack full): %s.".formatted(String.join(", ", fullSkipped)));
            } else if (anyFull) {
                sb.append(" Stopped early on some items because your backpack is full.");
            }
            if (!missing.isEmpty()) {
                sb.append(" Not in this container: %s.".formatted(String.join(", ", missing)));
            }
            if (deliverAfter) {
                sb.append(' ').append(chainDeliverToOwner(maid, movedEntries));
            }
            sb.append(" Backpack space: %s.".formatted(EquipmentMaidContexts.formatBackpackSpaceNote(maid)));
            return callback.addToolResult(sb.toString(), toolCallId);
        }

        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "%s is %.1f blocks away, and you cannot walk over while sitting, sleeping, or riding."
                            .formatted(chosen.displayLabel(), chosen.distance()),
                    toolCallId
            );
        }

        if (EquipmentMaidContexts.countFreeBackpackSlots(maid) == 0) {
            IItemHandler backpack = maid.getAvailableBackpackInv();
            boolean anyCanFit = false;
            for (PlannedItem plan : planned) {
                ItemStack sample = findFirstMatchingStack(chosen.handler(), plan.query());
                if (!sample.isEmpty() && canAcceptAtLeastOne(backpack, sample)) {
                    anyCanFit = true;
                    break;
                }
            }
            if (!anyCanFit) {
                return callback.addToolResult("Your backpack is full %s and cannot hold any of the requested items."
                        .formatted(EquipmentMaidContexts.formatBackpackSpaceNote(maid)), toolCallId);
            }
        }

        BlockPos targetPos = chosen.pos();
        List<PlannedItem> plannedCopy = List.copyOf(planned);
        callback.getChatManager().schedulePendingWorkstationAction(targetPos, () -> {
            ScannedContainer live = SurroundingsMaidContexts.inspectContainerAt(maid, targetPos);
            if (live == null) {
                return;
            }
            IItemHandler backpack = maid.getAvailableBackpackInv();
            List<DeliveryItem> movedForDelivery = new ArrayList<>();
            for (PlannedItem plan : plannedCopy) {
                TransferOutcome outcome = performTransfer(live.handler(), backpack, plan.query(), plan.count());
                if (outcome.movedCount > 0) {
                    movedForDelivery.add(new DeliveryItem(outcome.displayName, outcome.movedCount));
                }
            }
            if (!movedForDelivery.isEmpty()) {
                playContainerFeedback(maid, targetPos, true);
                if (deliverAfter) {
                    chainDeliverToOwner(maid, movedForDelivery);
                }
            }
        });

        String planSummary = formatPlanList(planned);
        if (callback instanceof BanterCallback banterCallback) {
            banterCallback.recordPerformedAction("walked over to fetch %s from %s".formatted(planSummary, chosen.displayLabel()));
        }

        StringBuilder walkMsg = new StringBuilder();
        walkMsg.append("Walking over to %s (%.1f blocks away) to fetch %s"
                .formatted(chosen.displayLabel(), chosen.distance(), planSummary));
        if (deliverAfter) {
            walkMsg.append(" and bring them to your owner");
        }
        walkMsg.append('.');
        if (!missing.isEmpty()) {
            walkMsg.append(" Not in this container: %s.".formatted(String.join(", ", missing)));
        }
        walkMsg.append(" Backpack space: %s.".formatted(EquipmentMaidContexts.formatBackpackSpaceNote(maid)));
        return callback.addToolResult(walkMsg.toString(), toolCallId);
    }

    private LLMCallback handleDeposit(
            EntityMaid maid,
            Result result,
            List<ItemRequest> requests,
            boolean hasCoords,
            String normalizedHint,
            String toolCallId,
            LLMCallback callback
    ) {
        boolean banterMode = callback instanceof BanterCallback;
        IItemHandler maidInv = maid.getAvailableInv(false);

        List<PlannedItem> depositablePlan = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> banterProtected = new ArrayList<>();
        for (ItemRequest req : requests) {
            String query = GiveItemTool.normalizeQuery(req.itemName());
            int rawAvailable = countMatchingInHandler(maidInv, query);
            if (rawAvailable <= 0) {
                missing.add(req.itemName());
                continue;
            }
            int depositable = countDepositable(maid, maidInv, query, banterMode);
            if (depositable <= 0) {
                banterProtected.add(req.itemName());
                continue;
            }
            int requestedCount = req.count() < 0 ? depositable : Math.min(Math.max(1, req.count()), depositable);
            depositablePlan.add(new PlannedItem(req.itemName(), query, requestedCount));
        }

        if (depositablePlan.isEmpty()) {
            StringBuilder err = new StringBuilder();
            if (!missing.isEmpty()) {
                err.append("No items matching %s were found in your inventory.".formatted(String.join(", ", missing)));
            }
            if (!banterProtected.isEmpty()) {
                if (!err.isEmpty()) {
                    err.append(' ');
                }
                err.append("Kept your only %s; during casual banter you should keep at least one copy of important gear."
                        .formatted(String.join(", ", banterProtected)));
            }
            return callback.addToolResult(err.toString(), toolCallId);
        }

        ScannedContainer chosen = resolveDepositContainer(maid, maidInv, result, depositablePlan, hasCoords, normalizedHint);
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

        if (chosen.distance() <= REACH_DISTANCE) {
            List<DeliveryItem> movedEntries = new ArrayList<>();
            List<String> fullSkipped = new ArrayList<>();
            boolean anyFull = false;

            for (PlannedItem plan : depositablePlan) {
                TransferOutcome outcome = performDepositTransfer(maid, maidInv, chosen.handler(), plan.query(), plan.count(), banterMode);
                if (outcome.movedCount > 0) {
                    movedEntries.add(new DeliveryItem(outcome.displayName, outcome.movedCount));
                    if (outcome.destinationFull) {
                        anyFull = true;
                    }
                } else {
                    fullSkipped.add(plan.rawName());
                    anyFull = true;
                }
            }

            if (movedEntries.isEmpty()) {
                return callback.addToolResult("%s is full and cannot hold the requested items."
                        .formatted(chosen.displayLabel()), toolCallId);
            }

            playContainerFeedback(maid, chosen.pos(), false);
            String movedSummary = formatDeliveryList(movedEntries);
            if (callback instanceof BanterCallback banterCallback) {
                banterCallback.recordPerformedAction("deposited %s into %s".formatted(movedSummary, chosen.displayLabel()));
            }

            StringBuilder sb = new StringBuilder();
            sb.append("Deposited %s into %s.".formatted(movedSummary, chosen.displayLabel()));
            if (!fullSkipped.isEmpty()) {
                sb.append(" Container full, could not store: %s.".formatted(String.join(", ", fullSkipped)));
            } else if (anyFull) {
                sb.append(" Stopped early on some items because the container is full.");
            }
            if (!missing.isEmpty()) {
                sb.append(" Not in inventory: %s.".formatted(String.join(", ", missing)));
            }
            if (!banterProtected.isEmpty()) {
                sb.append(" Kept your only %s during banter.".formatted(String.join(", ", banterProtected)));
            }
            sb.append(" Backpack space: %s.".formatted(EquipmentMaidContexts.formatBackpackSpaceNote(maid)));
            return callback.addToolResult(sb.toString(), toolCallId);
        }

        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "%s is %.1f blocks away, and you cannot walk over while sitting, sleeping, or riding."
                            .formatted(chosen.displayLabel(), chosen.distance()),
                    toolCallId
            );
        }

        BlockPos targetPos = chosen.pos();
        List<PlannedItem> planCopy = List.copyOf(depositablePlan);
        callback.getChatManager().schedulePendingWorkstationAction(targetPos, () -> {
            ScannedContainer live = SurroundingsMaidContexts.inspectContainerAt(maid, targetPos);
            if (live == null) {
                return;
            }
            IItemHandler liveInv = maid.getAvailableInv(false);
            boolean movedAny = false;
            for (PlannedItem plan : planCopy) {
                TransferOutcome outcome = performDepositTransfer(maid, liveInv, live.handler(), plan.query(), plan.count(), banterMode);
                if (outcome.movedCount > 0) {
                    movedAny = true;
                }
            }
            if (movedAny) {
                playContainerFeedback(maid, targetPos, false);
            }
        });

        String planSummary = formatPlanList(depositablePlan);
        if (callback instanceof BanterCallback banterCallback) {
            banterCallback.recordPerformedAction("walked over to deposit %s into %s".formatted(planSummary, chosen.displayLabel()));
        }

        StringBuilder walkMsg = new StringBuilder();
        walkMsg.append("Walking over to %s (%.1f blocks away) to deposit %s."
                .formatted(chosen.displayLabel(), chosen.distance(), planSummary));
        if (!missing.isEmpty()) {
            walkMsg.append(" Not in inventory: %s.".formatted(String.join(", ", missing)));
        }
        if (!banterProtected.isEmpty()) {
            walkMsg.append(" Kept your only %s during banter.".formatted(String.join(", ", banterProtected)));
        }
        walkMsg.append(" Backpack space: %s.".formatted(EquipmentMaidContexts.formatBackpackSpaceNote(maid)));
        return callback.addToolResult(walkMsg.toString(), toolCallId);
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String action = result.action() == null ? "fetch" : result.action().trim().toLowerCase(Locale.ROOT);
        String label = formatSummaryLabel(resolveRequestedItems(result));
        if ("deposit".equals(action)) {
            return Component.translatable("ai.touhou_little_maid.chat.tool_call.container_transfer.deposit", label)
                    .withStyle(ChatFormatting.GRAY);
        }
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.container_transfer.fetch", label)
                .withStyle(ChatFormatting.GRAY);
    }

    private static FetchResolution resolveFetchContainer(
            EntityMaid maid, Result result, List<ItemRequest> requests, boolean hasCoords, String normalizedHint
    ) {
        if (hasCoords) {
            BlockPos pos = new BlockPos(result.x().get(), result.y().get(), result.z().get());
            if (maid.isHomeModeEnable() && !maid.isWithinRestriction(pos)) {
                return new FetchResolution(null, List.of());
            }
            ScannedContainer exact = SurroundingsMaidContexts.inspectContainerAt(maid, pos);
            if (exact != null && exact.distance() <= SCAN_RADIUS) {
                return new FetchResolution(exact, List.of());
            }
            return new FetchResolution(null, List.of());
        }

        List<ScannedContainer> nearby = SurroundingsMaidContexts.scanNearbyContainers(maid, SCAN_RADIUS);
        ScannedContainer best = null;
        int bestMatches = 0;
        for (ScannedContainer candidate : nearby) {
            if (!candidate.matchesHint(normalizedHint)) {
                continue;
            }
            int matches = 0;
            for (ItemRequest req : requests) {
                if (countMatchingInHandler(candidate.handler(), GiveItemTool.normalizeQuery(req.itemName())) > 0) {
                    matches++;
                }
            }
            if (matches > bestMatches) {
                bestMatches = matches;
                best = candidate;
            }
        }
        return new FetchResolution(best, nearby);
    }

    @Nullable
    private static String findAlternateContainerHint(List<ScannedContainer> nearby, BlockPos excludedPos, String query) {
        for (ScannedContainer candidate : nearby) {
            if (candidate.pos().equals(excludedPos)) {
                continue;
            }
            if (countMatchingInHandler(candidate.handler(), query) > 0) {
                return "%s at (%d, %d, %d)".formatted(
                        candidate.displayLabel(), candidate.pos().getX(), candidate.pos().getY(), candidate.pos().getZ()
                );
            }
        }
        return null;
    }

    @Nullable
    private static ScannedContainer resolveDepositContainer(
            EntityMaid maid, IItemHandler sourceInv, Result result, List<PlannedItem> plans, boolean hasCoords, String normalizedHint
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
        List<ItemStack> samples = new ArrayList<>();
        for (PlannedItem plan : plans) {
            ItemStack sample = findFirstMatchingStack(sourceInv, plan.query());
            if (!sample.isEmpty()) {
                samples.add(sample);
            }
        }

        // Pass 1: prefer a matching-hint container that already holds the most requested items with room (smart sorting)
        if (!samples.isEmpty()) {
            ScannedContainer bestMatch = null;
            int bestScore = 0;
            for (ScannedContainer candidate : nearby) {
                if (!candidate.matchesHint(normalizedHint)) {
                    continue;
                }
                int score = 0;
                for (ItemStack sample : samples) {
                    if (containsSameItem(candidate.handler(), sample) && canAcceptAtLeastOne(candidate.handler(), sample)) {
                        score++;
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestMatch = candidate;
                }
            }
            if (bestMatch != null) {
                return bestMatch;
            }
        }

        // Pass 2: nearest matching-hint container that can accept at least one requested item
        for (ScannedContainer candidate : nearby) {
            if (!candidate.matchesHint(normalizedHint)) {
                continue;
            }
            if (samples.isEmpty()) {
                return candidate;
            }
            for (ItemStack sample : samples) {
                if (canAcceptAtLeastOne(candidate.handler(), sample)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static String chainDeliverToOwner(EntityMaid maid, List<DeliveryItem> items) {
        if (items.isEmpty()) {
            return "Kept the items in your backpack.";
        }
        if (!(maid.getOwner() instanceof ServerPlayer owner) || !owner.isAlive() || owner.level != maid.level) {
            return "Your owner is not nearby to receive them.";
        }
        double distSqr = maid.distanceToSqr(owner);
        if (distSqr <= GiveItemTool.DELIVERY_DISTANCE * GiveItemTool.DELIVERY_DISTANCE) {
            List<DeliveryItem> delivered = new ArrayList<>();
            for (DeliveryItem item : items) {
                GiveItemTool.DeliveryOutcome delivery = GiveItemTool.deliverMatchingItems(
                        maid, owner, item.itemName(), item.count(), false, false
                );
                if (delivery.givenCount() > 0) {
                    delivered.add(new DeliveryItem(delivery.displayName(), delivery.givenCount()));
                }
            }
            if (!delivered.isEmpty()) {
                return "Handed %s directly to your owner.".formatted(formatDeliveryList(delivered));
            }
            return "Kept the items in your backpack.";
        }
        if (distSqr > GiveItemTool.MAX_TRIGGER_DISTANCE * GiveItemTool.MAX_TRIGGER_DISTANCE) {
            return "Kept in backpack because your owner is too far away (%.1f blocks).".formatted(Math.sqrt(distSqr));
        }
        if (maid.isHomeModeEnable() && !maid.isWithinRestriction(owner.blockPosition())) {
            return "Kept in backpack because your owner is outside your home area.";
        }
        maid.getAiChatManager().schedulePendingItemDelivery(owner.getUUID(), false, items, false, false);
        return "Walking over to your owner to hand them over.";
    }

    private static Map<Item, Integer> collectOwnedCountsForDeposit(EntityMaid maid, IItemHandler maidInv) {
        Map<Item, Integer> counts = new HashMap<>();
        for (int i = 0; i < maidInv.getSlots(); i++) {
            ItemStack stack = maidInv.getStackInSlot(i);
            if (!stack.isEmpty()) {
                counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack stack = maid.getItemBySlot(slot);
            if (!stack.isEmpty()) {
                counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        IItemHandler baubles = maid.getMaidBauble();
        for (int i = 0; i < baubles.getSlots(); i++) {
            ItemStack stack = baubles.getStackInSlot(i);
            if (!stack.isEmpty()) {
                counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    private static int countDepositable(EntityMaid maid, IItemHandler src, String normalizedQuery, boolean banterMode) {
        if (!banterMode) {
            return countMatchingInHandler(src, normalizedQuery);
        }
        int bestTier = findBestMatchTier(src, normalizedQuery);
        if (bestTier < 0) {
            return 0;
        }
        Map<Item, Integer> ownedCounts = collectOwnedCountsForDeposit(maid, src);
        int total = 0;
        for (int i = 0; i < src.getSlots(); i++) {
            ItemStack stack = src.getStackInSlot(i);
            if (GiveItemTool.matchItemNameTier(stack, normalizedQuery) != bestTier) {
                continue;
            }
            if (GiveItemTool.isImportantGearOrValuable(stack)) {
                int owned = ownedCounts.getOrDefault(stack.getItem(), 0);
                int spare = Math.max(0, owned - 1);
                int canMove = Math.min(stack.getCount(), spare);
                if (canMove > 0) {
                    ownedCounts.put(stack.getItem(), owned - canMove);
                    total += canMove;
                }
            } else {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static TransferOutcome performDepositTransfer(
            EntityMaid maid, IItemHandler src, IItemHandler dst, String normalizedQuery, int requestedCount, boolean banterMode
    ) {
        if (!banterMode) {
            return performTransfer(src, dst, normalizedQuery, requestedCount);
        }
        int bestTier = findBestMatchTier(src, normalizedQuery);
        if (bestTier < 0) {
            return new TransferOutcome(0, false, StringUtils.EMPTY);
        }
        Map<Item, Integer> ownedCounts = collectOwnedCountsForDeposit(maid, src);
        int remaining = requestedCount;
        int totalMoved = 0;
        boolean dstFull = false;
        String displayName = StringUtils.EMPTY;

        for (int i = 0; i < src.getSlots() && remaining > 0; i++) {
            while (remaining > 0) {
                ItemStack stack = src.getStackInSlot(i);
                if (stack.isEmpty() || GiveItemTool.matchItemNameTier(stack, normalizedQuery) != bestTier) {
                    break;
                }
                int maxChunk = Math.max(1, stack.getMaxStackSize());
                int want = Math.min(remaining, Math.min(stack.getCount(), maxChunk));
                if (GiveItemTool.isImportantGearOrValuable(stack)) {
                    int owned = ownedCounts.getOrDefault(stack.getItem(), 0);
                    int spare = Math.max(0, owned - 1);
                    want = Math.min(want, spare);
                    if (want <= 0) {
                        break;
                    }
                }
                ItemStack simExtracted = src.extractItem(i, want, true);
                if (simExtracted.isEmpty()) {
                    break;
                }
                ItemStack simRemainder = ItemHandlerHelper.insertItemStacked(dst, simExtracted.copy(), true);
                int accepted = simExtracted.getCount() - simRemainder.getCount();
                if (accepted < simExtracted.getCount()) {
                    dstFull = true;
                }
                if (accepted <= 0) {
                    break;
                }
                ItemStack extracted = src.extractItem(i, accepted, false);
                if (extracted.isEmpty()) {
                    break;
                }
                ownedCounts.merge(extracted.getItem(), -extracted.getCount(), Integer::sum);
                displayName = extracted.getDisplayName().getString();
                ItemStack leftover = ItemHandlerHelper.insertItemStacked(dst, extracted.copy(), false);
                int actuallyInserted = extracted.getCount() - leftover.getCount();
                totalMoved += actuallyInserted;
                remaining -= actuallyInserted;
                if (!leftover.isEmpty()) {
                    dstFull = true;
                    ItemHandlerHelper.insertItemStacked(src, leftover, false);
                }
                if (actuallyInserted <= 0) {
                    break;
                }
            }
        }
        return new TransferOutcome(totalMoved, dstFull, displayName);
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
            while (remaining > 0) {
                ItemStack stack = src.getStackInSlot(i);
                if (stack.isEmpty() || GiveItemTool.matchItemNameTier(stack, normalizedQuery) != bestTier) {
                    break;
                }
                int maxChunk = Math.max(1, stack.getMaxStackSize());
                int want = Math.min(remaining, Math.min(stack.getCount(), maxChunk));
                ItemStack simExtracted = src.extractItem(i, want, true);
                if (simExtracted.isEmpty()) {
                    break;
                }
                ItemStack simRemainder = ItemHandlerHelper.insertItemStacked(dst, simExtracted.copy(), true);
                int accepted = simExtracted.getCount() - simRemainder.getCount();
                if (accepted < simExtracted.getCount()) {
                    dstFull = true;
                }
                if (accepted <= 0) {
                    break;
                }
                ItemStack extracted = src.extractItem(i, accepted, false);
                if (extracted.isEmpty()) {
                    break;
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
                if (actuallyInserted <= 0) {
                    break;
                }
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

    private static String formatRequestNames(List<ItemRequest> requests) {
        List<String> names = new ArrayList<>(requests.size());
        for (ItemRequest req : requests) {
            names.add("'%s'".formatted(req.itemName()));
        }
        return String.join(", ", names);
    }

    private static String formatDeliveryList(List<DeliveryItem> items) {
        List<String> parts = new ArrayList<>(items.size());
        for (DeliveryItem item : items) {
            parts.add("%dx %s".formatted(item.count(), item.itemName()));
        }
        return String.join(", ", parts);
    }

    private static String formatPlanList(List<PlannedItem> plans) {
        List<String> parts = new ArrayList<>(plans.size());
        for (PlannedItem plan : plans) {
            parts.add("%dx %s".formatted(plan.count(), plan.rawName()));
        }
        return String.join(", ", parts);
    }

    private static void playContainerFeedback(EntityMaid maid, BlockPos pos, boolean isFetch) {
        maid.swing(InteractionHand.MAIN_HAND);
        Vec3 center = Vec3.atCenterOf(pos);
        maid.getLookControl().setLookAt(center.x, center.y, center.z, 30.0F, 30.0F);
        maid.level.playSound(null, pos, isFetch ? SoundEvents.CHEST_OPEN : SoundEvents.CHEST_CLOSE,
                SoundSource.BLOCKS, 0.45F, 1.05F);
    }

    private record FetchResolution(@Nullable ScannedContainer chosen, List<ScannedContainer> nearby) {
    }

    private record PlannedItem(String rawName, String query, int count) {
    }

    private record TransferOutcome(int movedCount, boolean destinationFull, String displayName) {
    }

    public record ItemRequest(String itemName, int count) {
    }

    public record Result(
            String action,
            String itemName,
            int count,
            List<ItemRequest> items,
            boolean deliverToOwner,
            String containerHint,
            Optional<Integer> x,
            Optional<Integer> y,
            Optional<Integer> z
    ) {
    }
}
