package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.BanterCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.BoolParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.IntegerParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.compat.gun.common.GunCommonUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.item.ItemHakureiGohei;
import com.github.tartaricacid.touhoulittlemaid.item.bauble.BaubleManager;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public class GiveItemTool implements ITool<GiveItemTool.Result> {
    public static final String TOOL_ID = "give_item";
    public static final double MAX_TRIGGER_DISTANCE = 16.0;
    public static final double DELIVERY_DISTANCE = 2.8;
    public static final int DELIVERY_TIMEOUT_TICKS = 200;

    private static final double TARGET_SEARCH_RADIUS = 32.0;
    private static final String TOOL_DESC = "Give an item from your inventory to your owner or a nearby allied maid (max 16 blocks; walks over if >2 blocks away). Use exact `item_name` from `<context>`.";

    private static final String ITEM_NAME_PARAM = "item_name";
    private static final String COUNT_PARAM = "count";
    private static final String INCLUDE_EQUIPPED_PARAM = "include_equipped";
    private static final String TARGET_PARAM = "target";

    private static final EquipmentSlot[] ALL_EQUIP_SLOTS = {
            EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(ITEM_NAME_PARAM).forGetter(Result::itemName),
            Codec.INT.optionalFieldOf(COUNT_PARAM, 1).forGetter(Result::count),
            Codec.BOOL.optionalFieldOf(INCLUDE_EQUIPPED_PARAM, false).forGetter(Result::includeEquipped),
            Codec.STRING.optionalFieldOf(TARGET_PARAM, StringUtils.EMPTY).forGetter(Result::target)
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
                .setDescription("Exact item name from `<context>` (or id/keyword).");
        IntegerParameter count = IntegerParameter.create()
                .setMinimum(-1)
                .setDescription("Amount (default 1; -1 for all).");
        Parameter includeEquipped = BoolParameter.create()
                .setDescription("Include equipped gear (default false).");
        StringParameter target = StringParameter.create()
                .setDescription("Recipient: 'owner' (default in player chat) or a nearby allied maid's name or entity id from `<context>`.");

        root.addProperties(ITEM_NAME_PARAM, itemName, true);
        root.addProperties(COUNT_PARAM, count, false);
        root.addProperties(INCLUDE_EQUIPPED_PARAM, includeEquipped, false);
        root.addProperties(TARGET_PARAM, target, false);
        return root;
    }

    @Override
    public Codec<Result> codec() {
        return CODEC;
    }

    @Override
    public LLMCallback onCall(String toolCallId, Result result, LLMCallback callback) {
        EntityMaid maid = callback.getMaid();
        boolean banterMode = callback instanceof BanterCallback;

        TargetResolution targetResolution = resolveRecipient(maid, result.target(), callback, MAX_TRIGGER_DISTANCE);
        if (targetResolution.recipient == null) {
            return callback.addToolResult(targetResolution.error, toolCallId);
        }

        LivingEntity recipient = targetResolution.recipient;
        boolean recipientIsMaid = recipient instanceof EntityMaid;
        String recipientLabel = recipientIsMaid
                ? MaidSelfTalkManager.resolveMaidName((EntityMaid) recipient)
                : "your owner";

        double distSqr = maid.distanceToSqr(recipient);
        if (distSqr > MAX_TRIGGER_DISTANCE * MAX_TRIGGER_DISTANCE) {
            return callback.addToolResult("%s is too far away (%.1f blocks; must be within 16 blocks)."
                    .formatted(capitalizeFirst(recipientLabel), Math.sqrt(distSqr)), toolCallId);
        }

        String normalizedQuery = normalizeQuery(result.itemName());
        if (normalizedQuery.isEmpty()) {
            return callback.addToolResult("Please specify a valid `item_name` from `<context>`.", toolCallId);
        }

        boolean effectiveIncludeEquipped = !banterMode && result.includeEquipped();
        int rawAvailable = countMatchingItems(maid, normalizedQuery, effectiveIncludeEquipped);
        if (rawAvailable <= 0) {
            if (!effectiveIncludeEquipped && countMatchingItems(maid, normalizedQuery, true) > 0) {
                if (banterMode) {
                    return callback.addToolResult(
                            "Item '%s' is currently equipped; keep your worn gear during casual maid banter."
                                    .formatted(result.itemName()),
                            toolCallId
                    );
                }
                return callback.addToolResult(
                        "Item '%s' is currently equipped rather than in your backpack. Set include_equipped=true if you should hand over equipped gear."
                                .formatted(result.itemName()),
                        toolCallId
                );
            }
            return callback.addToolResult("No item matching '%s' was found in your inventory."
                    .formatted(result.itemName()), toolCallId);
        }

        TransferAvailability availability = computeTransferAvailability(maid, normalizedQuery, effectiveIncludeEquipped, banterMode);
        if (availability.maxTransferable <= 0) {
            return callback.addToolResult(
                    "Kept your only %s; during casual banter you should keep at least one copy of important gear."
                            .formatted(StringUtils.defaultIfBlank(availability.sampleDisplayName, result.itemName())),
                    toolCallId
            );
        }

        int targetCount = result.count() < 0
                ? availability.maxTransferable
                : Math.min(Math.max(1, result.count()), availability.maxTransferable);
        boolean cappedToKeepLast = banterMode
                                   && availability.keptLastImportant
                                   && (result.count() < 0 || result.count() > availability.maxTransferable);

        if (distSqr <= DELIVERY_DISTANCE * DELIVERY_DISTANCE) {
            DeliveryOutcome outcome = deliverMatchingItems(
                    maid, recipient, result.itemName(), targetCount, effectiveIncludeEquipped, banterMode
            );
            if (outcome.givenCount <= 0) {
                if (outcome.targetFull) {
                    return callback.addToolResult("%s's backpack is full and cannot hold '%s'."
                            .formatted(recipientLabel, result.itemName()), toolCallId);
                }
                return callback.addToolResult("Failed to deliver '%s' (item no longer available or bound)."
                        .formatted(result.itemName()), toolCallId);
            }
            if (callback instanceof BanterCallback banterCallback) {
                String actionTarget = recipient.equals(banterCallback.getPartner()) ? "you" : recipientLabel;
                String itemSummary = outcome.givenCount == 1
                        ? outcome.displayName
                        : outcome.givenCount + "x " + outcome.displayName;
                banterCallback.recordPerformedAction("gave %s to %s".formatted(itemSummary, actionTarget));
            }
            return callback.addToolResult(
                    formatImmediateOutcome(outcome, recipientLabel, cappedToKeepLast),
                    toolCallId
            );
        }

        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "%s is %.1f blocks away, and you cannot walk over while sitting, sleeping, or riding."
                            .formatted(capitalizeFirst(recipientLabel), Math.sqrt(distSqr)),
                    toolCallId
            );
        }
        if (maid.isHomeModeEnable() && !maid.isWithinRestriction(recipient.blockPosition())) {
            return callback.addToolResult(
                    "%s is %.1f blocks away and outside your home work area; ask them to step closer."
                            .formatted(capitalizeFirst(recipientLabel), Math.sqrt(distSqr)),
                    toolCallId
            );
        }

        callback.getChatManager().schedulePendingItemDelivery(
                recipient.getUUID(), recipientIsMaid, result.itemName(), targetCount, effectiveIncludeEquipped, banterMode
        );
        if (callback instanceof BanterCallback banterCallback) {
            String actionTarget = recipient.equals(banterCallback.getPartner()) ? "you" : recipientLabel;
            String itemSummary = targetCount == 1 ? result.itemName() : targetCount + "x " + result.itemName();
            banterCallback.recordPerformedAction("walked over to hand %s to %s".formatted(itemSummary, actionTarget));
        }
        String walkMsg = "Walking over to %s (%.1f blocks away) to hand over %dx %s once within 2 blocks."
                .formatted(recipientLabel, Math.sqrt(distSqr), targetCount, result.itemName());
        if (cappedToKeepLast) {
            walkMsg += " (Kept at least one copy of important gear for yourself.)";
        }
        return callback.addToolResult(walkMsg, toolCallId);
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String rawTarget = result.target() == null ? StringUtils.EMPTY : result.target().trim();
        if (rawTarget.isEmpty() || "owner".equalsIgnoreCase(rawTarget)) {
            return Component.translatable("ai.touhou_little_maid.chat.tool_call.give_item", result.itemName())
                    .withStyle(ChatFormatting.GRAY);
        }
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.give_item.target", result.itemName(), rawTarget)
                .withStyle(ChatFormatting.GRAY);
    }

    public static DeliveryOutcome deliverMatchingItems(
            EntityMaid maid,
            LivingEntity recipient,
            String itemName,
            int requestedCount,
            boolean includeEquipped,
            boolean banterMode
    ) {
        String query = normalizeQuery(itemName);
        if (query.isEmpty() || requestedCount <= 0 || recipient == null || !recipient.isAlive()) {
            return DeliveryOutcome.empty();
        }
        boolean effectiveIncludeEquipped = !banterMode && includeEquipped;

        List<ItemSource> matches = collectMatchingSources(maid, query, effectiveIncludeEquipped, banterMode);
        if (matches.isEmpty()) {
            return DeliveryOutcome.empty();
        }

        int bestTier = matches.getFirst().tier;
        Map<Item, Integer> ownedCounts = banterMode ? collectOwnedItemCounts(maid) : null;
        IItemHandler targetMaidBackpack = recipient instanceof EntityMaid targetMaid
                ? targetMaid.getAvailableBackpackInv()
                : null;

        int remainingToTake = requestedCount;
        int totalGiven = 0;
        int droppedOverflow = 0;
        boolean targetFull = false;
        String displayName = matches.getFirst().displayName;

        for (ItemSource source : matches) {
            if (source.tier != bestTier || remainingToTake <= 0) {
                continue;
            }
            ItemStack preview = source.peek(maid);
            if (preview.isEmpty()) {
                continue;
            }

            int maxFromSlot = Math.min(remainingToTake, preview.getCount());
            if (banterMode && source.important && ownedCounts != null) {
                int totalOwned = ownedCounts.getOrDefault(preview.getItem(), 0);
                int spare = Math.max(0, totalOwned - 1);
                maxFromSlot = Math.min(maxFromSlot, spare);
                if (maxFromSlot <= 0) {
                    continue;
                }
            }

            if (targetMaidBackpack != null) {
                ItemStack simStack = preview.copyWithCount(maxFromSlot);
                ItemStack simRemainder = ItemHandlerHelper.insertItemStacked(targetMaidBackpack, simStack, true);
                int accepted = maxFromSlot - simRemainder.getCount();
                if (accepted < maxFromSlot) {
                    targetFull = true;
                }
                if (accepted <= 0) {
                    continue;
                }
                maxFromSlot = accepted;
            }

            ItemStack extracted = source.extract(maid, maxFromSlot);
            if (extracted.isEmpty()) {
                continue;
            }
            int taken = extracted.getCount();
            if (ownedCounts != null) {
                ownedCounts.merge(extracted.getItem(), -taken, Integer::sum);
            }
            displayName = extracted.getDisplayName().getString();

            if (recipient instanceof ServerPlayer owner) {
                totalGiven += taken;
                remainingToTake -= taken;
                ItemStack toGive = extracted.copy();
                owner.getInventory().add(toGive);
                if (!toGive.isEmpty()) {
                    droppedOverflow += toGive.getCount();
                    spawnOverflowItem(maid, owner, toGive);
                }
            } else if (targetMaidBackpack != null) {
                ItemStack remainder = ItemHandlerHelper.insertItemStacked(targetMaidBackpack, extracted.copy(), false);
                int inserted = taken - remainder.getCount();
                totalGiven += inserted;
                remainingToTake -= inserted;
                if (!remainder.isEmpty()) {
                    targetFull = true;
                    // Return any unexpected remainder back to giver so nothing is lost
                    ItemStack backRemainder = ItemHandlerHelper.insertItemStacked(maid.getAvailableBackpackInv(), remainder, false);
                    if (!backRemainder.isEmpty() && !banterMode) {
                        droppedOverflow += backRemainder.getCount();
                        spawnOverflowItem(maid, recipient, backRemainder);
                    }
                }
            }
        }

        if (totalGiven > 0) {
            maid.swing(InteractionHand.MAIN_HAND);
            maid.getLookControl().setLookAt(recipient, 30.0F, 30.0F);
            if (recipient instanceof EntityMaid targetMaid) {
                targetMaid.getLookControl().setLookAt(maid, 30.0F, 30.0F);
                targetMaid.getAiChatManager().getEpisodicEventManager().onMaidItemReceived(
                        MaidSelfTalkManager.resolveMaidName(maid), totalGiven, displayName
                );
            }
            recipient.level().playSound(null, recipient.getX(), recipient.getY(), recipient.getZ(),
                    SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.2F,
                    ((maid.getRandom().nextFloat() - maid.getRandom().nextFloat()) * 0.7F + 1.0F) * 2.0F);
        }
        return new DeliveryOutcome(totalGiven, droppedOverflow, targetFull, displayName);
    }

    private static String formatImmediateOutcome(DeliveryOutcome outcome, String recipientLabel, boolean cappedToKeepLast) {
        StringBuilder sb = new StringBuilder();
        sb.append("Gave %dx %s to %s".formatted(outcome.givenCount, outcome.displayName, recipientLabel));
        if (outcome.droppedOverflow > 0) {
            sb.append(" (%d overflow dropped at their feet because their inventory was full)"
                    .formatted(outcome.droppedOverflow));
        } else if (outcome.targetFull) {
            sb.append(" (stopped early because %s's backpack is full)".formatted(recipientLabel));
        }
        sb.append('.');
        if (cappedToKeepLast) {
            sb.append(" Kept at least one copy of important gear for yourself.");
        }
        return sb.toString();
    }

    static TargetResolution resolveRecipient(
            EntityMaid maid,
            @Nullable String rawTargetInput,
            LLMCallback callback,
            double maxTriggerDistance
    ) {
        String rawTarget = rawTargetInput == null ? StringUtils.EMPTY : rawTargetInput.trim();
        ServerPlayer owner = maid.getOwner() instanceof ServerPlayer sp ? sp : null;

        if (rawTarget.isEmpty()) {
            if (callback instanceof BanterCallback banterCallback) {
                EntityMaid partner = banterCallback.getPartner();
                if (partner != null && partner.isAlive() && partner.level == maid.level && isSameOwner(maid, partner)) {
                    return TargetResolution.ok(partner);
                }
                return TargetResolution.error("Your banter partner is no longer nearby.");
            }
            if (owner == null || !owner.isAlive() || owner.level != maid.level) {
                return TargetResolution.error("Your owner is not nearby.");
            }
            return TargetResolution.ok(owner);
        }

        if (isOwnerAlias(rawTarget, maid, owner)) {
            if (owner == null || !owner.isAlive() || owner.level != maid.level) {
                return TargetResolution.error("Your owner is not nearby.");
            }
            return TargetResolution.ok(owner);
        }

        UUID ownerUuid = maid.getOwnerUUID();
        if (ownerUuid == null) {
            return TargetResolution.error("You do not have an owner to verify allied maids.");
        }

        Integer parsedId = parseEntityId(rawTarget);
        if (parsedId != null) {
            if (parsedId == maid.getId()) {
                return TargetResolution.error("Cannot give items to yourself.");
            }
            Entity byId = maid.level.getEntity(parsedId);
            if (byId instanceof EntityMaid candidate && candidate.isAlive() && ownerUuid.equals(candidate.getOwnerUUID())) {
                return TargetResolution.ok(candidate);
            }
            if (byId instanceof ServerPlayer player && owner != null && player.getUUID().equals(owner.getUUID())) {
                return TargetResolution.ok(owner);
            }
            return TargetResolution.error("No nearby allied maid with entity id %d was found.".formatted(parsedId));
        }

        String normalizedTarget = normalizeQuery(rawTarget);
        AABB searchBox = maid.getBoundingBox().inflate(TARGET_SEARCH_RADIUS);
        double maxSearchSqr = TARGET_SEARCH_RADIUS * TARGET_SEARCH_RADIUS;
        List<EntityMaid> nearbyAllies = maid.level.getEntitiesOfClass(
                EntityMaid.class,
                searchBox,
                candidate -> candidate != maid
                             && candidate.isAlive()
                             && ownerUuid.equals(candidate.getOwnerUUID())
                             && maid.distanceToSqr(candidate) <= maxSearchSqr
        );

        int bestTier = Integer.MAX_VALUE;
        List<EntityMaid> bestMatches = Lists.newArrayList();
        for (EntityMaid ally : nearbyAllies) {
            int tier = matchMaidNameTier(ally, normalizedTarget);
            if (tier < 0) {
                continue;
            }
            if (tier < bestTier) {
                bestTier = tier;
                bestMatches.clear();
                bestMatches.add(ally);
            } else if (tier == bestTier) {
                bestMatches.add(ally);
            }
        }

        if (bestMatches.isEmpty()) {
            if (matchMaidNameTier(maid, normalizedTarget) >= 0) {
                return TargetResolution.error("Cannot target yourself.");
            }
            return TargetResolution.error("No nearby allied maid matching '%s' was found within %.0f blocks."
                    .formatted(rawTarget, maxTriggerDistance));
        }

        bestMatches.sort(Comparator.comparingDouble(ally -> ally.distanceToSqr(maid)));
        double triggerDistSqr = maxTriggerDistance * maxTriggerDistance;
        List<EntityMaid> inRange = bestMatches.stream()
                .filter(ally -> maid.distanceToSqr(ally) <= triggerDistSqr)
                .toList();

        if (inRange.isEmpty()) {
            EntityMaid closest = bestMatches.getFirst();
            return TargetResolution.error("%s is too far away (%.1f blocks; must be within %.0f blocks)."
                    .formatted(MaidSelfTalkManager.resolveMaidName(closest), maid.distanceTo(closest), maxTriggerDistance));
        }

        if (inRange.size() > 1) {
            List<String> options = Lists.newArrayList();
            for (int i = 0; i < Math.min(inRange.size(), 5); i++) {
                EntityMaid ally = inRange.get(i);
                options.add("%s (id=%d, %.1fm)".formatted(
                        MaidSelfTalkManager.resolveMaidName(ally), ally.getId(), maid.distanceTo(ally)
                ));
            }
            return TargetResolution.error("Multiple nearby allied maids match '%s': %s. Specify the entity id."
                    .formatted(rawTarget, String.join(", ", options)));
        }

        return TargetResolution.ok(inRange.getFirst());
    }

    private static boolean isOwnerAlias(String rawTarget, EntityMaid maid, @Nullable ServerPlayer owner) {
        String lower = rawTarget.toLowerCase(Locale.ROOT);
        if ("owner".equals(lower) || "master".equals(lower) || "user".equals(lower) || "player".equals(lower)) {
            return true;
        }
        String configuredOwnerName = maid.getAiChatManager().ownerName;
        if (StringUtils.isNotBlank(configuredOwnerName) && configuredOwnerName.trim().equalsIgnoreCase(rawTarget)) {
            return true;
        }
        if (owner != null) {
            if (owner.getScoreboardName().equalsIgnoreCase(rawTarget)) {
                return true;
            }
            return owner.getDisplayName().getString().equalsIgnoreCase(rawTarget);
        }
        return false;
    }

    @Nullable
    private static Integer parseEntityId(String raw) {
        String cleaned = raw.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith("id=")) {
            cleaned = cleaned.substring(3).trim();
        } else if (cleaned.startsWith("id:")) {
            cleaned = cleaned.substring(3).trim();
        } else if (cleaned.startsWith("#")) {
            cleaned = cleaned.substring(1).trim();
        }
        if (cleaned.isEmpty()) {
            return null;
        }
        for (int i = 0; i < cleaned.length(); i++) {
            if (!Character.isDigit(cleaned.charAt(i))) {
                return null;
            }
        }
        try {
            return Integer.parseInt(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * @return {@code 0} for exact custom or resolved model name, {@code 1} for exact model path/display name,
     * {@code 2} for substring match, or {@code -1} if no match.
     */
    static int matchMaidNameTier(EntityMaid candidate, String normalizedQuery) {
        if (candidate == null || StringUtils.isEmpty(normalizedQuery)) {
            return -1;
        }
        String resolvedName = MaidSelfTalkManager.resolveMaidName(candidate).toLowerCase(Locale.ROOT);
        String customName = (candidate.hasCustomName() && candidate.getCustomName() != null)
                ? candidate.getCustomName().getString().toLowerCase(Locale.ROOT)
                : StringUtils.EMPTY;
        String displayName = candidate.getName().getString().toLowerCase(Locale.ROOT);
        String modelId = StringUtils.defaultString(candidate.getModelId()).toLowerCase(Locale.ROOT);
        String modelPath = modelId.contains(":") ? modelId.substring(modelId.indexOf(':') + 1) : modelId;

        if ((!customName.isEmpty() && customName.equals(normalizedQuery)) || resolvedName.equals(normalizedQuery)) {
            return 0;
        }
        if (displayName.equals(normalizedQuery) || modelPath.equals(normalizedQuery) || modelId.equals(normalizedQuery)) {
            return 1;
        }
        if ((!customName.isEmpty() && customName.contains(normalizedQuery))
            || resolvedName.contains(normalizedQuery)
            || displayName.contains(normalizedQuery)
            || modelPath.contains(normalizedQuery)) {
            return 2;
        }
        return -1;
    }

    private static boolean isSameOwner(EntityMaid first, EntityMaid second) {
        UUID firstOwner = first.getOwnerUUID();
        return firstOwner != null && Objects.equals(firstOwner, second.getOwnerUUID());
    }

    /**
     * Identifies valuable or combat-critical gear that a maid should not give away during
     * autonomous banter unless she owns at least one spare copy of the same item.
     * Everyday stackables and utility non-stackables (such as water buckets or shears) return {@code false}.
     */
    static boolean isImportantGearOrValuable(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        if (stack.isEnchanted() || stack.getRarity() != Rarity.COMMON || stack.has(DataComponents.CUSTOM_NAME)) {
            return true;
        }
        Item item = stack.getItem();
        if (item instanceof ArmorItem
            || item instanceof SwordItem
            || item instanceof BowItem
            || item instanceof CrossbowItem
            || item instanceof TridentItem
            || item instanceof MaceItem
            || item instanceof ShieldItem
            || item instanceof ItemHakureiGohei) {
            return true;
        }
        if (GunCommonUtil.isGun(stack) || BaubleManager.getBauble(stack) != null) {
            return true;
        }
        return item instanceof BlockItem blockItem && blockItem.getBlock() instanceof ShulkerBoxBlock;
    }

    private static Map<Item, Integer> collectOwnedItemCounts(EntityMaid maid) {
        Map<Item, Integer> counts = Maps.newHashMap();
        IItemHandler backpack = maid.getAvailableBackpackInv();
        for (int i = 0; i < backpack.getSlots(); i++) {
            ItemStack stack = backpack.getStackInSlot(i);
            if (!stack.isEmpty()) {
                counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        for (EquipmentSlot slot : ALL_EQUIP_SLOTS) {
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

    private static TransferAvailability computeTransferAvailability(
            EntityMaid maid,
            String normalizedQuery,
            boolean includeEquipped,
            boolean banterMode
    ) {
        List<ItemSource> matches = collectMatchingSources(maid, normalizedQuery, includeEquipped, banterMode);
        if (matches.isEmpty()) {
            return new TransferAvailability(0, false, StringUtils.EMPTY);
        }
        int bestTier = matches.getFirst().tier;
        String sampleName = matches.getFirst().displayName;
        if (!banterMode) {
            int total = 0;
            for (ItemSource match : matches) {
                if (match.tier == bestTier) {
                    total += match.count;
                }
            }
            return new TransferAvailability(total, false, sampleName);
        }

        Map<Item, Integer> ownedCounts = collectOwnedItemCounts(maid);
        int transferable = 0;
        boolean keptLastImportant = false;
        for (ItemSource match : matches) {
            if (match.tier != bestTier) {
                continue;
            }
            if (match.important) {
                int totalOwned = ownedCounts.getOrDefault(match.item, 0);
                int spare = Math.max(0, totalOwned - 1);
                int canGive = Math.min(match.count, spare);
                if (canGive < match.count) {
                    keptLastImportant = true;
                }
                if (canGive > 0) {
                    ownedCounts.put(match.item, totalOwned - canGive);
                    transferable += canGive;
                }
            } else {
                transferable += match.count;
            }
        }
        return new TransferAvailability(transferable, keptLastImportant, sampleName);
    }

    private static void spawnOverflowItem(EntityMaid maid, LivingEntity recipient, ItemStack overflow) {
        ItemEntity itemEntity = new ItemEntity(recipient.level(), recipient.getX(), recipient.getY() + 0.5, recipient.getZ(), overflow);
        itemEntity.setThrower(maid);
        itemEntity.setPickUpDelay(10);
        itemEntity.setDeltaMovement(0.0, 0.1, 0.0);
        recipient.level().addFreshEntity(itemEntity);
    }

    private static int countMatchingItems(EntityMaid maid, String normalizedQuery, boolean includeEquipped) {
        List<ItemSource> matches = collectMatchingSources(maid, normalizedQuery, includeEquipped, false);
        if (matches.isEmpty()) {
            return 0;
        }
        int bestTier = matches.getFirst().tier;
        int total = 0;
        for (ItemSource match : matches) {
            if (match.tier == bestTier) {
                total += match.count;
            }
        }
        return total;
    }

    private static List<ItemSource> collectMatchingSources(
            EntityMaid maid,
            String normalizedQuery,
            boolean includeEquipped,
            boolean preferLessValuableFirst
    ) {
        List<ItemSource> matches = Lists.newArrayList();
        IItemHandler backpack = maid.getAvailableBackpackInv();
        for (int i = 0; i < backpack.getSlots(); i++) {
            ItemStack stack = backpack.getStackInSlot(i);
            int tier = matchItemNameTier(stack, normalizedQuery);
            if (tier >= 0) {
                matches.add(new ItemSource(
                        tier, -1, i, null, stack.getItem(), stack.getCount(),
                        stack.getDisplayName().getString(),
                        isImportantGearOrValuable(stack),
                        stack.isEnchanted() ? 1 : 0
                ));
            }
        }
        if (includeEquipped) {
            for (EquipmentSlot slot : ALL_EQUIP_SLOTS) {
                ItemStack stack = maid.getItemBySlot(slot);
                if (stack.isEmpty()) {
                    continue;
                }
                if (slot.isArmor() && EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE)) {
                    continue;
                }
                int tier = matchItemNameTier(stack, normalizedQuery);
                if (tier >= 0) {
                    matches.add(new ItemSource(
                            tier, 1, -1, slot, stack.getItem(), stack.getCount(),
                            stack.getDisplayName().getString(),
                            isImportantGearOrValuable(stack),
                            stack.isEnchanted() ? 1 : 0
                    ));
                }
            }
        }
        matches.sort((a, b) -> {
            int tierCmp = Integer.compare(a.tier, b.tier);
            if (tierCmp != 0) {
                return tierCmp;
            }
            int srcCmp = Integer.compare(a.sourcePriority, b.sourcePriority);
            if (srcCmp != 0) {
                return srcCmp;
            }
            if (preferLessValuableFirst) {
                int importantCmp = Boolean.compare(a.important, b.important);
                if (importantCmp != 0) {
                    return importantCmp;
                }
                return Integer.compare(a.enchantRank, b.enchantRank);
            }
            return 0;
        });
        return matches;
    }

    static String normalizeQuery(String raw) {
        return raw == null ? StringUtils.EMPTY : raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String capitalizeFirst(String text) {
        if (StringUtils.isEmpty(text)) {
            return text;
        }
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /**
     * @return {@code 0} for exact display name, {@code 1} for exact registry id/path,
     * {@code 2} for substring match, or {@code -1} if no match.
     */
    static int matchItemNameTier(ItemStack stack, String normalizedQuery) {
        if (stack.isEmpty() || StringUtils.isEmpty(normalizedQuery)) {
            return -1;
        }
        String displayName = stack.getDisplayName().getString().toLowerCase(Locale.ROOT);
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String fullId = key.toString().toLowerCase(Locale.ROOT);
        String path = key.getPath().toLowerCase(Locale.ROOT);

        if (displayName.equals(normalizedQuery)) {
            return 0;
        }
        if (path.equals(normalizedQuery) || fullId.equals(normalizedQuery)) {
            return 1;
        }
        if (displayName.contains(normalizedQuery) || path.contains(normalizedQuery)) {
            return 2;
        }
        return -1;
    }

    record TargetResolution(@Nullable LivingEntity recipient, String error) {
        private static TargetResolution ok(LivingEntity recipient) {
            return new TargetResolution(recipient, StringUtils.EMPTY);
        }

        private static TargetResolution error(String message) {
            return new TargetResolution(null, message);
        }
    }

    private record TransferAvailability(int maxTransferable, boolean keptLastImportant, String sampleDisplayName) {
    }

    private record ItemSource(int tier, int sourcePriority, int backpackSlot, @Nullable EquipmentSlot equipmentSlot,
                              Item item, int count, String displayName, boolean important, int enchantRank) {
        private ItemStack peek(EntityMaid maid) {
            if (this.backpackSlot >= 0) {
                return maid.getAvailableBackpackInv().getStackInSlot(this.backpackSlot);
            }
            if (this.equipmentSlot != null) {
                return maid.getItemBySlot(this.equipmentSlot);
            }
            return ItemStack.EMPTY;
        }

        private ItemStack extract(EntityMaid maid, int amount) {
            if (this.backpackSlot >= 0) {
                return maid.getAvailableBackpackInv().extractItem(this.backpackSlot, amount, false);
            }
            if (this.equipmentSlot != null) {
                ItemStack current = maid.getItemBySlot(this.equipmentSlot);
                if (current.isEmpty()) {
                    return ItemStack.EMPTY;
                }
                if (amount >= current.getCount()) {
                    maid.setItemSlot(this.equipmentSlot, ItemStack.EMPTY);
                    return current;
                }
                return current.split(amount);
            }
            return ItemStack.EMPTY;
        }
    }

    public record DeliveryOutcome(int givenCount, int droppedOverflow, boolean targetFull, String displayName) {
        private static DeliveryOutcome empty() {
            return new DeliveryOutcome(0, 0, false, StringUtils.EMPTY);
        }
    }

    public record Result(String itemName, int count, boolean includeEquipped, String target) {
    }
}
