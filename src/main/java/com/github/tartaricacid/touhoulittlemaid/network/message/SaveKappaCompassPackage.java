package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.SchedulePos;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemKappaCompass;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.KAPPA_COMPASS_ACTIVITY_POS;
import static com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.KAPPA_COMPASS_DIMENSION;
import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record SaveKappaCompassPackage(
        boolean mainHand,
        boolean waypointMode,
        boolean randomOrder,
        int dwellSeconds,
        List<BlockPos> waypoints,
        boolean clearSchedule
) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SaveKappaCompassPackage> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("save_kappa_compass"));
    public static final StreamCodec<ByteBuf, SaveKappaCompassPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, SaveKappaCompassPackage::mainHand,
            ByteBufCodecs.BOOL, SaveKappaCompassPackage::waypointMode,
            ByteBufCodecs.BOOL, SaveKappaCompassPackage::randomOrder,
            ByteBufCodecs.VAR_INT, SaveKappaCompassPackage::dwellSeconds,
            BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list()), SaveKappaCompassPackage::waypoints,
            ByteBufCodecs.BOOL, SaveKappaCompassPackage::clearSchedule,
            SaveKappaCompassPackage::new
    );

    public static void handle(SaveKappaCompassPackage message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer sender)) {
                    return;
                }
                InteractionHand hand = message.mainHand() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
                ItemStack stack = sender.getItemInHand(hand);
                if (stack.getItem() != InitItems.KAPPA_COMPASS.get()) {
                    return;
                }
                ItemKappaCompass.setWaypointMode(stack, message.waypointMode());
                ItemKappaCompass.setWaypointRandom(stack, message.randomOrder());
                ItemKappaCompass.setWaypointDwellSeconds(stack, SchedulePos.clampDwellSeconds(message.dwellSeconds()));
                ItemKappaCompass.setWaypoints(stack, message.waypoints());
                if (message.clearSchedule()) {
                    stack.remove(KAPPA_COMPASS_ACTIVITY_POS);
                }
                if (!stack.has(KAPPA_COMPASS_ACTIVITY_POS) && ItemKappaCompass.getWaypoints(stack).isEmpty()) {
                    stack.remove(KAPPA_COMPASS_DIMENSION);
                }
            });
        }
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
