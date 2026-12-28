package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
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
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class NavigateToTool implements ITool<NavigateToTool.Result> {
    public static final String TOOL_ID = "navigate_to";
    public static final double MAX_GO_TO_DISTANCE = 24.0;
    public static final double MAX_LEAD_DISTANCE = 256.0;

    private static final String TOOL_DESC = "Walk to coordinates ('go_to', max 24 blocks), guide your owner toward a landmark/saved waypoint ('lead_owner', max 256 blocks, waits if owner lags behind), or 'cancel' current guidance.";
    private static final String MODE_PARAM = "mode";
    private static final String X_PARAM = "x";
    private static final String Y_PARAM = "y";
    private static final String Z_PARAM = "z";
    private static final String LABEL_PARAM = "label";
    private static final List<String> VALID_MODES = List.of("go_to", "lead_owner", "cancel");

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.optionalFieldOf(MODE_PARAM, "go_to").forGetter(Result::mode),
            Codec.INT.optionalFieldOf(X_PARAM).forGetter(Result::x),
            Codec.INT.optionalFieldOf(Y_PARAM).forGetter(Result::y),
            Codec.INT.optionalFieldOf(Z_PARAM).forGetter(Result::z),
            Codec.STRING.optionalFieldOf(LABEL_PARAM, StringUtils.EMPTY).forGetter(Result::label)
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
        StringParameter mode = StringParameter.create()
                .setDescription("'go_to' (walk to spot), 'lead_owner' (guide owner there step-by-step), or 'cancel'.")
                .addEnumValues("go_to", "lead_owner", "cancel");
        IntegerParameter x = IntegerParameter.create().setDescription("Target X coordinate (required for go_to / lead_owner).");
        IntegerParameter y = IntegerParameter.create().setDescription("Target Y coordinate (required for go_to / lead_owner).");
        IntegerParameter z = IntegerParameter.create().setDescription("Target Z coordinate (required for go_to / lead_owner).");
        StringParameter label = StringParameter.create().setDescription("Optional short destination name (e.g. 'enchanting room', 'portal').");

        root.addProperties(MODE_PARAM, mode, false);
        root.addProperties(X_PARAM, x, false);
        root.addProperties(Y_PARAM, y, false);
        root.addProperties(Z_PARAM, z, false);
        root.addProperties(LABEL_PARAM, label, false);
        return root;
    }

    @Override
    public Codec<Result> codec() {
        return CODEC;
    }

    @Override
    public LLMCallback onCall(String toolCallId, Result result, LLMCallback callback) {
        EntityMaid maid = callback.getMaid();
        String mode = result.mode() == null ? "go_to" : result.mode().trim().toLowerCase(Locale.ROOT);
        if (!VALID_MODES.contains(mode)) {
            return callback.addToolResult(
                    ITool.invalidParam(MODE_PARAM, VALID_MODES, "Unknown mode '%s'".formatted(result.mode())),
                    toolCallId
            );
        }

        if ("cancel".equals(mode)) {
            if (callback.getChatManager().hasPendingMovement()) {
                callback.getChatManager().cancelPendingMovement();
                return callback.addToolResult("Stopped navigating / leading the way.", toolCallId);
            }
            return callback.addToolResult("You are not currently navigating anywhere.", toolCallId);
        }

        if (result.x().isEmpty() || result.y().isEmpty() || result.z().isEmpty()) {
            return callback.addToolResult("Please provide exact `x`, `y`, and `z` coordinates (check `surroundings`, `position`, or Pinned Memories).", toolCallId);
        }

        BlockPos targetPos = new BlockPos(result.x().get(), result.y().get(), result.z().get());
        String destLabel = StringUtils.isNotBlank(result.label())
                ? result.label().trim()
                : "(%d, %d, %d)".formatted(targetPos.getX(), targetPos.getY(), targetPos.getZ());

        if (maid.isMaidInSittingPose() || maid.isSleeping() || maid.isPassenger()) {
            return callback.addToolResult(
                    "You cannot walk toward %s while sitting, sleeping, or riding.".formatted(destLabel),
                    toolCallId
            );
        }

        double dist = Math.sqrt(maid.distanceToSqr(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5));

        if ("go_to".equals(mode)) {
            if (dist <= 2.5) {
                return callback.addToolResult("You are already right at %s.".formatted(destLabel), toolCallId);
            }
            if (dist > MAX_GO_TO_DISTANCE) {
                return callback.addToolResult(
                        "%s is %.1f blocks away (go_to is limited to 24 blocks; use lead_owner if guiding your owner farther)."
                                .formatted(destLabel, dist),
                        toolCallId
                );
            }
            if (maid.isHomeModeEnable() && !maid.isWithinRestriction(targetPos)) {
                return callback.addToolResult(
                        "%s is outside your home work area; stay within your home area or switch to follow mode first."
                                .formatted(destLabel),
                        toolCallId
                );
            }
            callback.getChatManager().schedulePendingWorkstationAction(targetPos, () -> {
            });
            return callback.addToolResult("Walking over to %s (%.1f blocks away).".formatted(destLabel, dist), toolCallId);
        }

        // lead_owner mode
        if (!(maid.getOwner() instanceof ServerPlayer owner) || !owner.isAlive() || owner.level != maid.level) {
            return callback.addToolResult("Your owner is not nearby to lead.", toolCallId);
        }
        if (maid.distanceToSqr(owner) > 16.0 * 16.0) {
            return callback.addToolResult("Your owner is %.1f blocks away; ask them to step closer before you lead the way."
                    .formatted(maid.distanceTo(owner)), toolCallId);
        }
        if (dist <= 4.0) {
            return callback.addToolResult("You and your owner are already at %s.".formatted(destLabel), toolCallId);
        }
        if (dist > MAX_LEAD_DISTANCE) {
            return callback.addToolResult(
                    "%s is %.0f blocks away (lead_owner works up to 256 blocks at a time).".formatted(destLabel, dist),
                    toolCallId
            );
        }
        if (maid.isHomeModeEnable() && !maid.isWithinRestriction(targetPos)) {
            return callback.addToolResult(
                    "%s is outside your home work area; switch out of home mode first if your owner wants you to guide them there."
                            .formatted(destLabel),
                    toolCallId
            );
        }

        callback.getChatManager().schedulePendingLeadOwner(owner.getUUID(), targetPos);
        return callback.addToolResult(
                "Leading your owner toward %s (%.1f blocks away); you will pause and wait if they fall behind."
                        .formatted(destLabel, dist),
                toolCallId
        );
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String mode = result.mode() == null ? "go_to" : result.mode().trim().toLowerCase(Locale.ROOT);
        if ("cancel".equals(mode)) {
            return Component.translatable("ai.touhou_little_maid.chat.tool_call.navigate_to.cancel")
                    .withStyle(ChatFormatting.GRAY);
        }
        String label = StringUtils.isNotBlank(result.label())
                ? result.label().trim()
                : (result.x().isPresent() && result.y().isPresent() && result.z().isPresent()
                        ? "(%d, %d, %d)".formatted(result.x().get(), result.y().get(), result.z().get())
                        : "...");
        if ("lead_owner".equals(mode)) {
            return Component.translatable("ai.touhou_little_maid.chat.tool_call.navigate_to.lead", label)
                    .withStyle(ChatFormatting.GRAY);
        }
        return Component.translatable("ai.touhou_little_maid.chat.tool_call.navigate_to.go_to", label)
                .withStyle(ChatFormatting.GRAY);
    }

    public record Result(
            String mode,
            Optional<Integer> x,
            Optional<Integer> y,
            Optional<Integer> z,
            String label
    ) {
    }
}
