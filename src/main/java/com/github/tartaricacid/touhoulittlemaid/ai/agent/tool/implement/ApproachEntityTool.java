package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.BanterCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import org.apache.commons.lang3.StringUtils;

public class ApproachEntityTool implements ITool<ApproachEntityTool.Result> {
    public static final String TOOL_ID = "approach_entity";
    public static final double MAX_TRIGGER_DISTANCE = 24.0;
    public static final double ARRIVAL_DISTANCE = 2.8;
    public static final int APPROACH_TIMEOUT_TICKS = 200;

    private static final String TOOL_DESC = "Walk over to your owner or a nearby allied maid (max 24 blocks) without changing follow/home mode or work task.";
    private static final String TARGET_PARAM = "target";

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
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
        StringParameter target = StringParameter.create()
                .setDescription("Who to walk over to: 'owner' (default in player chat) or a nearby allied maid's name or entity id from `<context>`.");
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
        GiveItemTool.TargetResolution resolution = GiveItemTool.resolveRecipient(
                maid, result.target(), callback, MAX_TRIGGER_DISTANCE
        );
        if (resolution.recipient() == null) {
            return callback.addToolResult(resolution.error(), toolCallId);
        }

        LivingEntity recipient = resolution.recipient();
        boolean recipientIsMaid = recipient instanceof EntityMaid;
        String recipientLabel = recipientIsMaid
                ? MaidSelfTalkManager.resolveMaidName((EntityMaid) recipient)
                : "your owner";

        double distSqr = maid.distanceToSqr(recipient);
        if (distSqr > MAX_TRIGGER_DISTANCE * MAX_TRIGGER_DISTANCE) {
            return callback.addToolResult("%s is too far away (%.1f blocks; must be within 24 blocks)."
                    .formatted(capitalizeFirst(recipientLabel), Math.sqrt(distSqr)), toolCallId);
        }

        if (distSqr <= (ARRIVAL_DISTANCE + 0.3) * (ARRIVAL_DISTANCE + 0.3)) {
            maid.getLookControl().setLookAt(recipient, 30.0F, 30.0F);
            return callback.addToolResult("You are already right next to %s.".formatted(recipientLabel), toolCallId);
        }

        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "You cannot walk over to %s while sitting, sleeping, or riding.".formatted(recipientLabel),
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

        callback.getChatManager().schedulePendingApproach(recipient.getUUID(), recipientIsMaid);
        if (callback instanceof BanterCallback banterCallback) {
            if (recipient.equals(banterCallback.getPartner())) {
                banterCallback.recordPerformedAction("walked over to you");
            } else {
                banterCallback.recordPerformedAction("walked over to " + recipientLabel);
            }
        }
        return callback.addToolResult(
                "Walking over to %s (%.1f blocks away).".formatted(recipientLabel, Math.sqrt(distSqr)),
                toolCallId
        );
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String rawTarget = result.target() == null ? StringUtils.EMPTY : result.target().trim();
        if (rawTarget.isEmpty() || "owner".equalsIgnoreCase(rawTarget)) {
            return Component.translatable("ai.touhou_little_maid.chat.tool_call.approach_entity.owner")
                    .withStyle(ChatFormatting.GRAY);
        }
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.approach_entity.target", rawTarget)
                .withStyle(ChatFormatting.GRAY);
    }

    private static String capitalizeFirst(String text) {
        if (StringUtils.isEmpty(text)) {
            return text;
        }
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    public record Result(String target) {
    }
}
