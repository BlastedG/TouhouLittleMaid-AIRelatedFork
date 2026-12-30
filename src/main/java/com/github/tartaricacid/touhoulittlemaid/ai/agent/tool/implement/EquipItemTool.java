package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.BanterCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.wrapper.CombinedInvWrapper;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;

public class EquipItemTool implements ITool<EquipItemTool.Result> {
    public static final String TOOL_ID = "equip_item";

    private static final String TOOL_DESC = "Equip/unequip armor, weapons, or off-hand items using exact `item_name` from `<context>` ('best'/'any' for `all_armor` or unequip). Armor slots match compatible gear first.";

    private static final String ACTION_PARAM = "action";
    private static final String SLOT_PARAM = "slot";
    private static final String ITEM_NAME_PARAM = "item_name";

    private static final List<String> VALID_ACTIONS = List.of("equip", "unequip");
    private static final List<String> VALID_SLOTS = List.of("head", "chest", "legs", "feet", "all_armor", "mainhand", "offhand");
    static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(ACTION_PARAM).forGetter(Result::action),
            Codec.STRING.fieldOf(SLOT_PARAM).forGetter(Result::slot),
            Codec.STRING.fieldOf(ITEM_NAME_PARAM).forGetter(Result::itemName)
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
                .setDescription("equip or unequip.")
                .addEnumValues("equip", "unequip");
        StringParameter slot = StringParameter.create()
                .setDescription("Target slot or 'all_armor'.")
                .addEnumValues("head", "chest", "legs", "feet", "all_armor", "mainhand", "offhand");
        StringParameter itemName = StringParameter.create()
                .setDescription("Exact `<context>` name (or 'best'/'any' for all_armor/unequip).");

        root.addProperties(ACTION_PARAM, action, true);
        root.addProperties(SLOT_PARAM, slot, true);
        root.addProperties(ITEM_NAME_PARAM, itemName, true);
        return root;
    }

    @Override
    public Codec<Result> codec() {
        return CODEC;
    }

    @Override
    public LLMCallback onCall(String toolCallId, Result result, LLMCallback callback) {
        String action = result.action().trim().toLowerCase(Locale.ROOT);
        if (!VALID_ACTIONS.contains(action)) {
            return callback.addToolResult(
                    ITool.invalidParam(ACTION_PARAM, VALID_ACTIONS, "Unknown action '%s'".formatted(result.action())),
                    toolCallId
            );
        }

        String slotKey = result.slot().trim().toLowerCase(Locale.ROOT);
        if (!VALID_SLOTS.contains(slotKey)) {
            return callback.addToolResult(
                    ITool.invalidParam(SLOT_PARAM, VALID_SLOTS, "Unknown slot '%s'".formatted(result.slot())),
                    toolCallId
            );
        }

        EntityMaid maid = callback.getMaid();
        String query = GiveItemTool.normalizeQuery(result.itemName());

        if ("unequip".equals(action)) {
            String msg = "all_armor".equals(slotKey)
                    ? this.unequipAllArmor(maid, query)
                    : this.unequipSingleSlot(maid, parseSlot(slotKey), query);
            if (callback instanceof BanterCallback banterCallback && msg.startsWith("Unequipped ")) {
                banterCallback.recordPerformedAction(msg.replaceFirst("^Unequipped ", "put away ").replaceFirst("\\.$", ""));
            }
            return callback.addToolResult(msg, toolCallId);
        }

        String msg = "all_armor".equals(slotKey)
                ? equipAllArmor(maid, query)
                : this.equipSingleSlot(maid, parseSlot(slotKey), result.itemName(), query);
        if (callback instanceof BanterCallback banterCallback && msg.startsWith("Equipped ")) {
            banterCallback.recordPerformedAction(msg.replaceFirst("^Equipped ", "equipped ").replaceFirst("\\.$", ""));
        }
        return callback.addToolResult(msg, toolCallId);
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String action = result.action().trim().toLowerCase(Locale.ROOT);
        if ("unequip".equals(action)) {
            return Component.translatable("ai.touhou_little_maid.chat.tool_call.equip_item.unequip", result.slot())
                    .withStyle(ChatFormatting.GRAY);
        }
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.equip_item.equip", result.itemName())
                .withStyle(ChatFormatting.GRAY);
    }

    private String equipSingleSlot(EntityMaid maid, EquipmentSlot targetSlot, String rawName, String query) {
        ItemStack current = maid.getItemBySlot(targetSlot);
        if (isBoundArmor(targetSlot, current)) {
            return "Cannot change %s slot: currently wearing %s with Curse of Binding."
                    .formatted(slotDisplayName(targetSlot), current.getDisplayName().getString());
        }

        List<Candidate> eligible = collectSlotEligible(maid, targetSlot);
        if (eligible.isEmpty()) {
            return "No compatible item for %s slot found in your backpack."
                    .formatted(slotDisplayName(targetSlot));
        }

        Candidate chosen = pickBestMatch(eligible, query);
        if (chosen == null) {
            return "No %s-compatible item matching '%s' found in your backpack. Available for this slot: %s."
                    .formatted(slotDisplayName(targetSlot), rawName, summarizeCandidates(eligible));
        }

        String swapError = performSwap(maid, targetSlot, chosen);
        if (swapError != null) {
            return swapError;
        }

        String equippedName = chosen.stack.getDisplayName().getString();
        if (!current.isEmpty()) {
            return "Equipped %s in %s slot (returned %s to backpack)."
                    .formatted(equippedName, slotDisplayName(targetSlot), current.getDisplayName().getString());
        }
        return "Equipped %s in %s slot.".formatted(equippedName, slotDisplayName(targetSlot));
    }

    static String equipBestArmor(EntityMaid maid) {
        return equipAllArmor(maid, "best");
    }

    private static String equipAllArmor(EntityMaid maid, String query) {
        boolean wildcard = isWildcardQuery(query);
        List<String> equipped = Lists.newArrayList();
        List<String> skipped = Lists.newArrayList();

        for (EquipmentSlot armorSlot : ARMOR_SLOTS) {
            ItemStack current = maid.getItemBySlot(armorSlot);
            if (isBoundArmor(armorSlot, current)) {
                skipped.add(slotDisplayName(armorSlot) + " (Curse of Binding)");
                continue;
            }
            List<Candidate> eligible = collectSlotEligible(maid, armorSlot);
            if (eligible.isEmpty()) {
                continue;
            }
            Candidate chosen = pickBestMatch(eligible, query);
            if (chosen == null) {
                continue;
            }
            if (wildcard && !current.isEmpty() && scoreEquipment(current, armorSlot) >= chosen.score) {
                continue;
            }
            String swapError = performSwap(maid, armorSlot, chosen);
            if (swapError != null) {
                skipped.add(slotDisplayName(armorSlot) + " (backpack full)");
                continue;
            }
            equipped.add(chosen.stack.getDisplayName().getString() + " (" + slotDisplayName(armorSlot) + ")");
        }

        if (equipped.isEmpty() && skipped.isEmpty()) {
            return wildcard
                    ? "No better armor found in your backpack to equip."
                    : "No matching armor pieces found in your backpack.";
        }
        StringBuilder sb = new StringBuilder();
        if (!equipped.isEmpty()) {
            sb.append("Equipped armor: ").append(String.join(", ", equipped)).append('.');
        }
        if (!skipped.isEmpty()) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append("Skipped: ").append(String.join(", ", skipped)).append('.');
        }
        return sb.toString();
    }

    private String unequipSingleSlot(EntityMaid maid, EquipmentSlot targetSlot, String query) {
        ItemStack current = maid.getItemBySlot(targetSlot);
        if (current.isEmpty()) {
            return "%s slot is already empty.".formatted(slotDisplayName(targetSlot));
        }
        if (!isWildcardQuery(query) && GiveItemTool.matchItemNameTier(current, query) < 0) {
            return "Currently wearing/holding %s in %s slot, which does not match '%s'."
                    .formatted(current.getDisplayName().getString(), slotDisplayName(targetSlot), query);
        }
        UnequipOutcome outcome = performUnequip(maid, targetSlot);
        return switch (outcome.status) {
            case EMPTY -> "%s slot is already empty.".formatted(slotDisplayName(targetSlot));
            case BOUND -> "Cannot unequip %s from %s slot: Curse of Binding."
                    .formatted(outcome.itemName, slotDisplayName(targetSlot));
            case FULL -> "Backpack is full; cannot unequip %s cleanly.".formatted(outcome.itemName);
            case OK -> "Unequipped %s from %s slot into backpack.".formatted(outcome.itemName, slotDisplayName(targetSlot));
        };
    }

    private String unequipAllArmor(EntityMaid maid, String query) {
        List<String> unequipped = Lists.newArrayList();
        List<String> skipped = Lists.newArrayList();
        boolean wildcard = isWildcardQuery(query) || "all".equals(query);

        for (EquipmentSlot armorSlot : ARMOR_SLOTS) {
            ItemStack current = maid.getItemBySlot(armorSlot);
            if (current.isEmpty()) {
                continue;
            }
            if (!wildcard && GiveItemTool.matchItemNameTier(current, query) < 0) {
                continue;
            }
            UnequipOutcome outcome = performUnequip(maid, armorSlot);
            switch (outcome.status) {
                case BOUND -> skipped.add(outcome.itemName + " (Curse of Binding)");
                case FULL -> skipped.add(outcome.itemName + " (backpack full)");
                case OK -> unequipped.add(outcome.itemName);
                case EMPTY -> {
                }
            }
        }

        if (unequipped.isEmpty() && skipped.isEmpty()) {
            return "No matching armor is currently worn.";
        }
        StringBuilder sb = new StringBuilder();
        if (!unequipped.isEmpty()) {
            sb.append("Unequipped: ").append(String.join(", ", unequipped)).append('.');
        }
        if (!skipped.isEmpty()) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append("Could not unequip: ").append(String.join(", ", skipped)).append('.');
        }
        return sb.toString();
    }

    static UnequipOutcome performUnequip(EntityMaid maid, EquipmentSlot targetSlot) {
        ItemStack current = maid.getItemBySlot(targetSlot);
        if (current.isEmpty()) {
            return new UnequipOutcome(UnequipStatus.EMPTY, "");
        }
        String name = current.getDisplayName().getString();
        if (isBoundArmor(targetSlot, current)) {
            return new UnequipOutcome(UnequipStatus.BOUND, name);
        }
        CombinedInvWrapper backpack = maid.getAvailableBackpackInv();
        if (!ItemHandlerHelper.insertItemStacked(backpack, current.copy(), true).isEmpty()) {
            return new UnequipOutcome(UnequipStatus.FULL, name);
        }
        ItemHandlerHelper.insertItemStacked(backpack, current.copy(), false);
        maid.setItemSlot(targetSlot, ItemStack.EMPTY);
        return new UnequipOutcome(UnequipStatus.OK, name);
    }

    @Nullable
    static String swapFromBackpack(EntityMaid maid, EquipmentSlot targetSlot, int backpackSlotIndex) {
        CombinedInvWrapper backpack = maid.getAvailableBackpackInv();
        if (backpackSlotIndex < 0 || backpackSlotIndex >= backpack.getSlots()) {
            return "Selected item slot is out of range.";
        }
        ItemStack stack = backpack.getStackInSlot(backpackSlotIndex);
        if (stack.isEmpty()) {
            return "Selected item is no longer available in your backpack.";
        }
        return performSwap(maid, targetSlot, new Candidate(backpackSlotIndex, stack, scoreEquipment(stack, targetSlot)));
    }

    @Nullable
    private static String performSwap(EntityMaid maid, EquipmentSlot targetSlot, Candidate chosen) {
        CombinedInvWrapper backpack = maid.getAvailableBackpackInv();
        ItemStack current = maid.getItemBySlot(targetSlot);
        int extractCount = targetSlot.isArmor() ? 1 : chosen.stack.getCount();

        if (!current.isEmpty()) {
            boolean directSlotSwap = chosen.stack.getCount() <= extractCount;
            if (!directSlotSwap && !ItemHandlerHelper.insertItemStacked(backpack, current.copy(), true).isEmpty()) {
                return "Backpack is full; cannot swap %s without dropping your current %s."
                        .formatted(chosen.stack.getDisplayName().getString(), current.getDisplayName().getString());
            }
            ItemStack extracted = backpack.extractItem(chosen.slotIndex, extractCount, false);
            if (extracted.isEmpty()) {
                return "Selected item is no longer available in your backpack.";
            }
            if (directSlotSwap && backpack.getStackInSlot(chosen.slotIndex).isEmpty()) {
                backpack.setStackInSlot(chosen.slotIndex, current.copy());
            } else {
                ItemHandlerHelper.insertItemStacked(backpack, current.copy(), false);
            }
            maid.setItemSlot(targetSlot, extracted);
            return null;
        }

        ItemStack extracted = backpack.extractItem(chosen.slotIndex, extractCount, false);
        if (extracted.isEmpty()) {
            return "Selected item is no longer available in your backpack.";
        }
        maid.setItemSlot(targetSlot, extracted);
        return null;
    }

    private static List<Candidate> collectSlotEligible(EntityMaid maid, EquipmentSlot targetSlot) {
        CombinedInvWrapper backpack = maid.getAvailableBackpackInv();
        List<Candidate> eligible = Lists.newArrayList();
        for (int i = 0; i < backpack.getSlots(); i++) {
            ItemStack stack = backpack.getStackInSlot(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (targetSlot.isArmor() && maid.getEquipmentSlotForItem(stack) != targetSlot) {
                continue;
            }
            eligible.add(new Candidate(i, stack, scoreEquipment(stack, targetSlot)));
        }
        return eligible;
    }

    @Nullable
    private static Candidate pickBestMatch(List<Candidate> eligible, String query) {
        if (isWildcardQuery(query)) {
            return eligible.stream()
                    .max((a, b) -> Double.compare(a.score, b.score))
                    .orElse(null);
        }

        int bestTier = Integer.MAX_VALUE;
        Candidate best = null;
        for (Candidate candidate : eligible) {
            int tier = GiveItemTool.matchItemNameTier(candidate.stack, query);
            if (tier < 0) {
                continue;
            }
            if (tier < bestTier || (tier == bestTier && (best == null || candidate.score > best.score))) {
                bestTier = tier;
                best = candidate;
            }
        }
        return best;
    }

    static double scoreEquipment(ItemStack stack, EquipmentSlot targetSlot) {
        double score = 0.0;
        for (var entry : stack.getAttributeModifiers().modifiers()) {
            if (!entry.slot().test(targetSlot)) {
                continue;
            }
            double amount = entry.modifier().amount();
            if (entry.attribute().is(Attributes.ARMOR)) {
                score += amount * 10.0;
            } else if (entry.attribute().is(Attributes.ARMOR_TOUGHNESS)) {
                score += amount * 6.0;
            } else if (entry.attribute().is(Attributes.ATTACK_DAMAGE)) {
                score += amount * 10.0;
            }
        }
        ItemEnchantments enchantments = EnchantmentHelper.getEnchantmentsForCrafting(stack);
        for (var entry : enchantments.entrySet()) {
            score += entry.getIntValue() * 2.0;
        }
        if (stack.isDamageableItem() && stack.getMaxDamage() > 0) {
            score += 1.0 - (double) stack.getDamageValue() / stack.getMaxDamage();
        }
        return score;
    }

    private static String summarizeCandidates(List<Candidate> candidates) {
        List<String> names = Lists.newArrayList();
        for (Candidate c : candidates) {
            String name = c.stack.getDisplayName().getString();
            if (!names.contains(name)) {
                names.add(name);
            }
            if (names.size() >= 6) {
                break;
            }
        }
        return String.join(", ", names);
    }

    private static boolean isWildcardQuery(String query) {
        return query.isEmpty() || "any".equals(query) || "best".equals(query);
    }

    static boolean isBoundArmor(EquipmentSlot slot, ItemStack stack) {
        return slot.isArmor()
               && !stack.isEmpty()
               && EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE);
    }

    private static EquipmentSlot parseSlot(String slotKey) {
        return switch (slotKey) {
            case "head" -> EquipmentSlot.HEAD;
            case "chest" -> EquipmentSlot.CHEST;
            case "legs" -> EquipmentSlot.LEGS;
            case "feet" -> EquipmentSlot.FEET;
            case "offhand" -> EquipmentSlot.OFFHAND;
            default -> EquipmentSlot.MAINHAND;
        };
    }

    static String slotDisplayName(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> "head";
            case CHEST -> "chest";
            case LEGS -> "legs";
            case FEET -> "feet";
            case OFFHAND -> "offhand";
            default -> "mainhand";
        };
    }

    enum UnequipStatus {
        EMPTY, BOUND, FULL, OK
    }

    record UnequipOutcome(UnequipStatus status, String itemName) {
    }

    private record Candidate(int slotIndex, ItemStack stack, double score) {
    }

    public record Result(String action, String slot, String itemName) {
    }
}

