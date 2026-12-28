package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemWirelessIO;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record WirelessIOChannelPackage(int action, int channel) implements CustomPacketPayload {
    public static final int ACTION_SELECT = 0;
    public static final int ACTION_CLEAR_BINDING = 1;

    public static final CustomPacketPayload.Type<WirelessIOChannelPackage> TYPE =
            new CustomPacketPayload.Type<>(getResourceLocation("wireless_io_channel"));
    public static final StreamCodec<ByteBuf, WirelessIOChannelPackage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT,
            WirelessIOChannelPackage::action,
            ByteBufCodecs.VAR_INT,
            WirelessIOChannelPackage::channel,
            WirelessIOChannelPackage::new
    );

    public static void handle(WirelessIOChannelPackage message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer sender)) {
                    return;
                }
                ItemStack handItem = sender.getMainHandItem();
                if (handItem.getItem() != InitItems.WIRELESS_IO.get()) {
                    return;
                }
                int targetChannel = ItemWirelessIO.clampChannel(message.channel());
                if (message.action() == ACTION_SELECT) {
                    ItemWirelessIO.setActiveChannel(handItem, targetChannel);
                } else if (message.action() == ACTION_CLEAR_BINDING) {
                    ItemWirelessIO.clearBindingPos(handItem, targetChannel);
                } else {
                    return;
                }
                sender.openMenu((ItemWirelessIO) handItem.getItem(), buffer -> ItemStack.STREAM_CODEC.encode(buffer, handItem));
            });
        }
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
