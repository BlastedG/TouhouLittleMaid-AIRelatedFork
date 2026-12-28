package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.prompts.MaidContexts;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.EquipmentMaidContexts;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.UserContexts;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 在用户每次主动对话前，在开头插入一小段上下文
 */
public class UserPromptContexts {
    public static final String CONTEXT_START = "<context>";
    public static final String CONTEXT_END = "</context>";
    public static final Pattern CONTEXT_REG = Pattern.compile(CONTEXT_START + "[\\s\\S]*?" + CONTEXT_END);
    private static final Pattern INNER_CONTEXT_TAG = Pattern.compile("(?i)</?context>");

    public static String removeContext(String message) {
        if (message.startsWith(CONTEXT_START) && message.contains(CONTEXT_END)) {
            return CONTEXT_REG.matcher(message).replaceFirst("").trim();
        }
        return message;
    }

    public static String addContext(EntityMaid maid, String userMsg) {
        StringBuilder builder = new StringBuilder(512);

        builder.append(CONTEXT_START).append("\n");
        appendContext(builder, maid, null);
        builder.append(CONTEXT_END).append("\n");

        builder.append(userMsg);

        return builder.toString();
    }

    /**
     * Builds a banter-specific prompt context that omits owner equipment/inventory
     * and injects the banter partner's status, gear, and backpack summary instead.
     */
    public static String addBanterContext(EntityMaid maid, @Nullable EntityMaid partner, String banterPrompt) {
        if (partner == null || !partner.isAlive()) {
            return addContext(maid, banterPrompt);
        }
        StringBuilder builder = new StringBuilder(512);

        builder.append(CONTEXT_START).append("\n");
        appendContext(builder, maid, UserContexts.CATEGORY);
        appendPartnerContext(builder, maid, partner);
        builder.append(CONTEXT_END).append("\n");

        builder.append(banterPrompt);

        return builder.toString();
    }

    private static void appendContext(StringBuilder builder, EntityMaid maid, @Nullable String excludedCategory) {
        GameContextRegister.allPromptCategories().forEach(category -> {
            String id = category.id();
            if (excludedCategory != null && excludedCategory.equals(id)) {
                return;
            }
            List<String> context = GameContextRegister.getContext(id, maid);
            if (context != null && !context.isEmpty()) {
                // One entry per line. Joining with ", " produced a single run-on line that got
                // unreadable once entries carried long values, such as equipment.
                for (String line : context) {
                    builder.append(sanitizeContextLine(line)).append("\n");
                }
            }
        });
    }

    private static void appendPartnerContext(StringBuilder builder, EntityMaid maid, EntityMaid partner) {
        List<String> lines = Lists.newArrayList();
        String partnerName = MaidSelfTalkManager.resolveMaidName(partner);
        lines.add("- Banter partner: %s (id=%d, distance=%.1fm)".formatted(
                partnerName, partner.getId(), maid.distanceTo(partner)
        ));
        lines.add("- Partner health: %s".formatted(MaidContexts.formatHealth(partner.getHealth(), partner.getMaxHealth())));
        lines.add("- Partner task: %s".formatted(partner.getTask().getUid().getPath()));

        List<String> states = Lists.newArrayList();
        if (partner.isMaidInSittingPose()) {
            states.add("sitting");
        }
        if (partner.isSleeping()) {
            states.add("sleeping");
        }
        Entity vehicle = partner.getVehicle();
        if (vehicle != null) {
            ResourceLocation vehicleType = BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType());
            if (vehicleType != null) {
                states.add("riding " + ("minecraft".equals(vehicleType.getNamespace())
                        ? vehicleType.getPath()
                        : vehicleType.toString()));
            }
        }
        if (!states.isEmpty()) {
            lines.add("- Partner state: %s".formatted(StringUtils.join(states, ", ")));
        }

        EquipmentMaidContexts.appendBriefEquipmentLines(lines, partner, "Partner");

        for (String line : lines) {
            builder.append(sanitizeContextLine(line)).append("\n");
        }
    }

    private static String sanitizeContextLine(String line) {
        return INNER_CONTEXT_TAG.matcher(line).replaceAll(match ->
                match.group().startsWith("</") ? "[/context]" : "[context]");
    }
}
