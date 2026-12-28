package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.compat.gun.common.GunCommonUtil;
import com.github.tartaricacid.touhoulittlemaid.compat.gun.common.task.TaskGunAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBowAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCrossBowAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskIdle;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskTridentAttack;
import com.google.common.collect.Lists;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.items.wrapper.CombinedInvWrapper;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class ApplyLoadoutPresetTool implements ITool<ApplyLoadoutPresetTool.Result> {
    public static final String TOOL_ID = "apply_loadout_preset";

    private static final String TOOL_DESC = "Apply a combat preset (best matching weapon, shield, armor, and task; 'combat' auto-picks style) or 'casual' (stows gear, sets idle).";

    private static final String PRESET_PARAM = "preset";

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(PRESET_PARAM).forGetter(Result::preset)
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
        List<String> presets = getAvailablePresets();
        StringParameter presetParam = StringParameter.create()
                .setDescription("Preset: 'combat' (auto), style name, or 'casual'.")
                .addEnumValues(presets.toArray(new String[0]));

        root.addProperties(PRESET_PARAM, presetParam, true);
        return root;
    }

    @Override
    public Codec<Result> codec() {
        return CODEC;
    }

    @Override
    public LLMCallback onCall(String toolCallId, Result result, LLMCallback callback) {
        String preset = result.preset().trim().toLowerCase(Locale.ROOT);
        List<String> validPresets = getAvailablePresets();

        if ("gun".equals(preset) && !isGunPresetAvailable()) {
            return callback.addToolResult("Gun preset is unavailable because no compatible gun mod (TaCZ / Superb Warfare) is active.", toolCallId);
        }
        if (!validPresets.contains(preset)) {
            return callback.addToolResult(
                    ITool.invalidParam(PRESET_PARAM, validPresets, "Unknown preset '%s'".formatted(result.preset())),
                    toolCallId
            );
        }

        EntityMaid maid = callback.getMaid();
        if ("casual".equals(preset)) {
            return callback.addToolResult(applyCasualPreset(maid), toolCallId);
        }

        String resolvedStyle = "combat".equals(preset) ? resolveAutoCombatPreset(maid) : preset;
        return callback.addToolResult(applyCombatPreset(maid, preset, resolvedStyle), toolCallId);
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.apply_loadout_preset", result.preset())
                .withStyle(ChatFormatting.GRAY);
    }

    private static List<String> getAvailablePresets() {
        List<String> presets = Lists.newArrayList("combat");
        if (isGunPresetAvailable()) {
            presets.add("gun");
        }
        presets.add("danmaku");
        presets.add("melee");
        presets.add("bow");
        presets.add("crossbow");
        presets.add("trident");
        presets.add("casual");
        return presets;
    }

    private static boolean isGunPresetAvailable() {
        return GunCommonUtil.isInstalled() && TaskManager.findTask(TaskGunAttack.UID).isPresent();
    }

    public static void applyAutoCombatPreset(EntityMaid maid) {
        String resolvedStyle = resolveAutoCombatPreset(maid);
        applyCombatPreset(maid, "combat", resolvedStyle);
    }

    @Nullable
    private static String resolveAutoCombatPreset(EntityMaid maid) {
        List<String> priorityOrder = isGunPresetAvailable()
                ? List.of("gun", "danmaku", "melee", "bow", "crossbow", "trident")
                : List.of("danmaku", "melee", "bow", "crossbow", "trident");
        for (String style : priorityOrder) {
            if (hasWeaponForPreset(maid, style)) {
                return style;
            }
        }
        return null;
    }

    private static String applyCombatPreset(EntityMaid maid, String requestedPreset, @Nullable String style) {
        List<String> actions = Lists.newArrayList();
        List<String> notes = Lists.newArrayList();

        if (style != null) {
            equipBestWeaponForStyle(maid, style, actions, notes);
            ResourceLocation taskUid = taskUidForStyle(style);
            if (taskUid != null) {
                Optional<IMaidTask> targetTask = TaskManager.findTask(taskUid);
                if (targetTask.isPresent()) {
                    if (maid.getTask() != targetTask.get()) {
                        maid.setTask(targetTask.get());
                    }
                    actions.add("task -> " + taskUid.getPath());
                }
            }
        } else {
            notes.add("no combat weapon found in inventory for preset '%s'".formatted(requestedPreset));
        }

        equipBestShieldOffhand(maid, actions, notes);
        String armorSummary = EquipItemTool.equipBestArmor(maid);
        if (!armorSummary.startsWith("No better armor")) {
            actions.add(armorSummary);
        }

        if (actions.isEmpty() && notes.isEmpty()) {
            return "Already equipped with optimal %s gear.".formatted(style != null ? style : requestedPreset);
        }

        StringBuilder sb = new StringBuilder("Applied preset '").append(requestedPreset).append('\'');
        if ("combat".equals(requestedPreset) && style != null) {
            sb.append(" (selected style: ").append(style).append(')');
        }
        sb.append(':');
        if (!actions.isEmpty()) {
            sb.append(' ').append(String.join("; ", actions)).append('.');
        }
        if (!notes.isEmpty()) {
            sb.append(" Notes: ").append(String.join("; ", notes)).append('.');
        }
        return sb.toString();
    }

    private static String applyCasualPreset(EntityMaid maid) {
        List<String> unequipped = Lists.newArrayList();
        List<String> skipped = Lists.newArrayList();

        EquipmentSlot[] allSlots = {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
                EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND
        };
        for (EquipmentSlot slot : allSlots) {
            EquipItemTool.UnequipOutcome outcome = EquipItemTool.performUnequip(maid, slot);
            switch (outcome.status()) {
                case BOUND -> skipped.add(outcome.itemName() + " (Curse of Binding)");
                case FULL -> skipped.add(outcome.itemName() + " (backpack full)");
                case OK -> unequipped.add(outcome.itemName());
                case EMPTY -> {
                }
            }
        }

        boolean switchedToIdle = false;
        Optional<IMaidTask> idleTask = TaskManager.findTask(TaskIdle.UID);
        if (idleTask.isPresent() && maid.getTask() != idleTask.get()) {
            maid.setTask(idleTask.get());
            switchedToIdle = true;
        }

        StringBuilder sb = new StringBuilder("Applied preset 'casual':");
        if (!unequipped.isEmpty()) {
            sb.append(" unequipped ").append(String.join(", ", unequipped)).append(';');
        } else {
            sb.append(" no equipment stowed;");
        }
        if (switchedToIdle) {
            sb.append(" task -> idle.");
        } else {
            sb.append(" task is idle.");
        }
        if (!skipped.isEmpty()) {
            sb.append(" Kept equipped: ").append(String.join(", ", skipped)).append('.');
        }
        return sb.toString();
    }

    private static boolean hasWeaponForPreset(EntityMaid maid, String style) {
        if (scoreWeaponForStyle(maid, style, maid.getMainHandItem()) >= 0.0) {
            return true;
        }
        CombinedInvWrapper backpack = maid.getAvailableBackpackInv();
        for (int i = 0; i < backpack.getSlots(); i++) {
            if (scoreWeaponForStyle(maid, style, backpack.getStackInSlot(i)) >= 0.0) {
                return true;
            }
        }
        return false;
    }

    private static void equipBestWeaponForStyle(EntityMaid maid, String style, List<String> actions, List<String> notes) {
        ItemStack currentMainhand = maid.getMainHandItem();
        double bestScore = scoreWeaponForStyle(maid, style, currentMainhand);
        int bestSlot = -1;

        CombinedInvWrapper backpack = maid.getAvailableBackpackInv();
        for (int i = 0; i < backpack.getSlots(); i++) {
            ItemStack stack = backpack.getStackInSlot(i);
            double score = scoreWeaponForStyle(maid, style, stack);
            if (score >= 0.0 && score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        if (bestSlot >= 0) {
            String chosenName = backpack.getStackInSlot(bestSlot).getDisplayName().getString();
            String error = EquipItemTool.swapFromBackpack(maid, EquipmentSlot.MAINHAND, bestSlot);
            if (error == null) {
                actions.add("mainhand -> " + chosenName);
            } else {
                notes.add("mainhand swap skipped (" + error + ")");
            }
        } else if (bestScore < 0.0) {
            notes.add("no matching " + style + " weapon in inventory");
        } else {
            actions.add("kept mainhand -> " + currentMainhand.getDisplayName().getString());
        }
    }

    private static void equipBestShieldOffhand(EntityMaid maid, List<String> actions, List<String> notes) {
        ItemStack currentOffhand = maid.getOffhandItem();
        double bestScore = isShield(currentOffhand) ? EquipItemTool.scoreEquipment(currentOffhand, EquipmentSlot.OFFHAND) : -1.0;
        int bestSlot = -1;

        CombinedInvWrapper backpack = maid.getAvailableBackpackInv();
        for (int i = 0; i < backpack.getSlots(); i++) {
            ItemStack stack = backpack.getStackInSlot(i);
            if (!isShield(stack)) {
                continue;
            }
            double score = EquipItemTool.scoreEquipment(stack, EquipmentSlot.OFFHAND);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        if (bestSlot >= 0) {
            String shieldName = backpack.getStackInSlot(bestSlot).getDisplayName().getString();
            String error = EquipItemTool.swapFromBackpack(maid, EquipmentSlot.OFFHAND, bestSlot);
            if (error == null) {
                actions.add("offhand -> " + shieldName);
            } else {
                notes.add("shield swap skipped (" + error + ")");
            }
        }
    }

    private static double scoreWeaponForStyle(EntityMaid maid, String style, ItemStack stack) {
        if (stack.isEmpty()) {
            return -1.0;
        }
        if ("gun".equals(style)) {
            return GunCommonUtil.isGun(stack) ? GunCommonUtil.getGunCategoryPriority(stack) : -1.0;
        }
        if ("melee".equals(style) && GunCommonUtil.isGun(stack)) {
            return -1.0;
        }
        ResourceLocation taskUid = taskUidForStyle(style);
        if (taskUid == null) {
            return -1.0;
        }
        Optional<IMaidTask> task = TaskManager.findTask(taskUid);
        if (task.isEmpty() || !(task.get() instanceof IAttackTask attackTask) || !attackTask.isWeapon(maid, stack)) {
            return -1.0;
        }
        return EquipItemTool.scoreEquipment(stack, EquipmentSlot.MAINHAND);
    }

    @Nullable
    private static ResourceLocation taskUidForStyle(String style) {
        return switch (style) {
            case "gun" -> TaskGunAttack.UID;
            case "danmaku" -> TaskDanmakuAttack.UID;
            case "melee" -> TaskAttack.UID;
            case "bow" -> TaskBowAttack.UID;
            case "crossbow" -> TaskCrossBowAttack.UID;
            case "trident" -> TaskTridentAttack.UID;
            default -> null;
        };
    }

    private static boolean isShield(ItemStack stack) {
        return !stack.isEmpty() && stack.canPerformAction(ItemAbilities.SHIELD_BLOCK);
    }

    public record Result(String preset) {
    }
}

