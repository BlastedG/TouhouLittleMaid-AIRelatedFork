package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.api.bauble.IChestType;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.chest.ChestManager;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.other.WirelessIOContainer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.*;

public class ItemWirelessIO extends Item implements MenuProvider {
    public static final int MAX_CHANNELS = 4;
    private static final int FILTER_LIST_SIZE = 9;
    private static final String TOOLTIPS_PREFIX = "§a▍ §7";
    private static final String KEY_BINDING_POS = "BindingPos";
    private static final String KEY_IO_MODE = "IoMode";
    private static final String KEY_FILTER_MODE = "FilterMode";
    private static final String KEY_FILTER_LIST = "FilterList";

    public ItemWirelessIO() {
        super((new Properties()).stacksTo(1));
    }

    public static int clampChannel(int channel) {
        return Math.max(0, Math.min(MAX_CHANNELS - 1, channel));
    }

    public static int getActiveChannel(ItemStack stack) {
        if (stack.getItem() == InitItems.WIRELESS_IO.get()) {
            return clampChannel(Objects.requireNonNullElse(stack.get(WIRELESS_IO_ACTIVE_CHANNEL), 0));
        }
        return 0;
    }

    public static void setActiveChannel(ItemStack stack, int channel) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return;
        }
        int target = clampChannel(channel);
        // Ensure legacy channel 0 state is persisted into the multi-channel map before switching away
        CompoundTag channels = getOrInitChannelsCopy(stack);
        stack.set(WIRELESS_IO_CHANNELS, channels);
        stack.set(WIRELESS_IO_ACTIVE_CHANNEL, target);
        mirrorChannelToLegacy(stack, channels, target);
    }

    public static void setMode(ItemStack stack, boolean maidToChest) {
        setMode(stack, getActiveChannel(stack), maidToChest);
    }

    public static void setMode(ItemStack stack, int channel, boolean maidToChest) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return;
        }
        int ch = clampChannel(channel);
        CompoundTag channels = getOrInitChannelsCopy(stack);
        CompoundTag entry = getOrCreateChannelEntry(channels, ch);
        entry.putBoolean(KEY_IO_MODE, maidToChest);
        channels.put(String.valueOf(ch), entry);
        stack.set(WIRELESS_IO_CHANNELS, channels);
        if (ch == getActiveChannel(stack)) {
            stack.set(IO_MODE, maidToChest);
        }
    }

    public static boolean isMaidToChest(ItemStack stack) {
        return isMaidToChest(stack, getActiveChannel(stack));
    }

    public static boolean isMaidToChest(ItemStack stack, int channel) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return false;
        }
        int ch = clampChannel(channel);
        CompoundTag entry = getChannelEntry(stack, ch);
        if (entry != null) {
            return entry.getBoolean(KEY_IO_MODE);
        }
        if (ch == 0) {
            return Objects.requireNonNullElse(stack.get(IO_MODE), false);
        }
        return false;
    }

    public static void setFilterMode(ItemStack stack, boolean isBlacklist) {
        setFilterMode(stack, getActiveChannel(stack), isBlacklist);
    }

    public static void setFilterMode(ItemStack stack, int channel, boolean isBlacklist) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return;
        }
        int ch = clampChannel(channel);
        CompoundTag channels = getOrInitChannelsCopy(stack);
        CompoundTag entry = getOrCreateChannelEntry(channels, ch);
        entry.putBoolean(KEY_FILTER_MODE, isBlacklist);
        channels.put(String.valueOf(ch), entry);
        stack.set(WIRELESS_IO_CHANNELS, channels);
        if (ch == getActiveChannel(stack)) {
            stack.set(FILTER_MODE, isBlacklist);
        }
    }

    public static boolean isBlacklist(ItemStack stack) {
        return isBlacklist(stack, getActiveChannel(stack));
    }

    public static boolean isBlacklist(ItemStack stack, int channel) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return false;
        }
        int ch = clampChannel(channel);
        CompoundTag entry = getChannelEntry(stack, ch);
        if (entry != null) {
            return entry.getBoolean(KEY_FILTER_MODE);
        }
        if (ch == 0) {
            return Objects.requireNonNullElse(stack.get(FILTER_MODE), false);
        }
        return false;
    }

    public static ItemStackHandler getFilterList(HolderLookup.Provider provider, ItemStack stack) {
        return getFilterList(provider, stack, getActiveChannel(stack));
    }

    public static ItemStackHandler getFilterList(HolderLookup.Provider provider, ItemStack stack, int channel) {
        WirelessIOHandler handler = new WirelessIOHandler(FILTER_LIST_SIZE);
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return handler;
        }
        int ch = clampChannel(channel);
        CompoundTag entry = getChannelEntry(stack, ch);
        CompoundTag filterTag = null;
        if (entry != null) {
            if (entry.contains(KEY_FILTER_LIST, Tag.TAG_COMPOUND)) {
                filterTag = entry.getCompound(KEY_FILTER_LIST);
            }
        } else if (ch == 0) {
            filterTag = stack.get(FILTER_LIST_TAG);
        }
        if (filterTag != null) {
            handler.deserializeNBT(provider, filterTag);
        }
        return handler;
    }

    public static void setFilterList(HolderLookup.Provider provider, ItemStack stack, ItemStackHandler itemStackHandler) {
        setFilterList(provider, stack, getActiveChannel(stack), itemStackHandler);
    }

    public static void setFilterList(HolderLookup.Provider provider, ItemStack stack, int channel, ItemStackHandler itemStackHandler) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return;
        }
        int ch = clampChannel(channel);
        CompoundTag serialized = itemStackHandler.serializeNBT(provider);
        CompoundTag channels = getOrInitChannelsCopy(stack);
        CompoundTag entry = getOrCreateChannelEntry(channels, ch);
        entry.put(KEY_FILTER_LIST, serialized.copy());
        channels.put(String.valueOf(ch), entry);
        stack.set(WIRELESS_IO_CHANNELS, channels);
        if (ch == getActiveChannel(stack)) {
            stack.set(FILTER_LIST_TAG, serialized);
        }
    }

    @Nullable
    public static BlockPos getBindingPos(ItemStack stack) {
        return getBindingPos(stack, getActiveChannel(stack));
    }

    @Nullable
    public static BlockPos getBindingPos(ItemStack stack, int channel) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return null;
        }
        int ch = clampChannel(channel);
        CompoundTag entry = getChannelEntry(stack, ch);
        if (entry != null) {
            return NbtUtils.readBlockPos(entry, KEY_BINDING_POS).orElse(null);
        }
        if (ch == 0) {
            return stack.get(BINDING_POS);
        }
        return null;
    }

    public static void setBindingPos(ItemStack stack, BlockPos pos) {
        setBindingPos(stack, getActiveChannel(stack), pos);
    }

    public static void setBindingPos(ItemStack stack, int channel, BlockPos pos) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return;
        }
        int ch = clampChannel(channel);
        CompoundTag channels = getOrInitChannelsCopy(stack);
        CompoundTag entry = getOrCreateChannelEntry(channels, ch);
        entry.put(KEY_BINDING_POS, NbtUtils.writeBlockPos(pos));
        channels.put(String.valueOf(ch), entry);
        stack.set(WIRELESS_IO_CHANNELS, channels);
        if (ch == getActiveChannel(stack)) {
            stack.set(BINDING_POS, pos);
        }
    }

    public static void clearBindingPos(ItemStack stack, int channel) {
        if (stack.getItem() != InitItems.WIRELESS_IO.get()) {
            return;
        }
        int ch = clampChannel(channel);
        CompoundTag channels = getOrInitChannelsCopy(stack);
        CompoundTag entry = getOrCreateChannelEntry(channels, ch);
        entry.remove(KEY_BINDING_POS);
        channels.put(String.valueOf(ch), entry);
        stack.set(WIRELESS_IO_CHANNELS, channels);
        if (ch == getActiveChannel(stack)) {
            stack.remove(BINDING_POS);
        }
    }

    public static int getBoundChannelCount(ItemStack stack) {
        int count = 0;
        for (int i = 0; i < MAX_CHANNELS; i++) {
            if (getBindingPos(stack, i) != null) {
                count++;
            }
        }
        return count;
    }

    public static void setSlotConfig(ItemStack stack, List<Boolean> config) {
        if (stack.getItem() == InitItems.WIRELESS_IO.get()) {
            stack.set(SLOT_CONFIG_TAG, config);
        }
    }

    @Nullable
    public static List<Boolean> getSlotConfig(ItemStack stack) {
        if (stack.getItem() == InitItems.WIRELESS_IO.get()) {
            return stack.get(SLOT_CONFIG_TAG);
        }
        return null;
    }

    @Nullable
    private static CompoundTag getChannelEntry(ItemStack stack, int ch) {
        CompoundTag channels = stack.get(WIRELESS_IO_CHANNELS);
        String key = String.valueOf(ch);
        if (channels != null && channels.contains(key, Tag.TAG_COMPOUND)) {
            return channels.getCompound(key);
        }
        return null;
    }

    private static CompoundTag getOrInitChannelsCopy(ItemStack stack) {
        CompoundTag existing = stack.get(WIRELESS_IO_CHANNELS);
        CompoundTag copy = existing != null ? existing.copy() : new CompoundTag();
        if (!copy.contains("0", Tag.TAG_COMPOUND)) {
            CompoundTag legacy = new CompoundTag();
            BlockPos legacyPos = stack.get(BINDING_POS);
            if (legacyPos != null) {
                legacy.put(KEY_BINDING_POS, NbtUtils.writeBlockPos(legacyPos));
            }
            Boolean legacyIo = stack.get(IO_MODE);
            if (legacyIo != null) {
                legacy.putBoolean(KEY_IO_MODE, legacyIo);
            }
            Boolean legacyFilter = stack.get(FILTER_MODE);
            if (legacyFilter != null) {
                legacy.putBoolean(KEY_FILTER_MODE, legacyFilter);
            }
            CompoundTag legacyList = stack.get(FILTER_LIST_TAG);
            if (legacyList != null) {
                legacy.put(KEY_FILTER_LIST, legacyList.copy());
            }
            copy.put("0", legacy);
        }
        return copy;
    }

    private static CompoundTag getOrCreateChannelEntry(CompoundTag channels, int ch) {
        String key = String.valueOf(ch);
        if (channels.contains(key, Tag.TAG_COMPOUND)) {
            return channels.getCompound(key).copy();
        }
        return new CompoundTag();
    }

    private static void mirrorChannelToLegacy(ItemStack stack, CompoundTag channels, int ch) {
        CompoundTag entry = channels.contains(String.valueOf(ch), Tag.TAG_COMPOUND)
                ? channels.getCompound(String.valueOf(ch))
                : new CompoundTag();
        BlockPos pos = NbtUtils.readBlockPos(entry, KEY_BINDING_POS).orElse(null);
        if (pos != null) {
            stack.set(BINDING_POS, pos);
        } else {
            stack.remove(BINDING_POS);
        }
        stack.set(IO_MODE, entry.getBoolean(KEY_IO_MODE));
        stack.set(FILTER_MODE, entry.getBoolean(KEY_FILTER_MODE));
        if (entry.contains(KEY_FILTER_LIST, Tag.TAG_COMPOUND)) {
            stack.set(FILTER_LIST_TAG, entry.getCompound(KEY_FILTER_LIST).copy());
        } else {
            stack.remove(FILTER_LIST_TAG);
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level worldIn = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        InteractionHand hand = context.getHand();
        BlockEntity te = worldIn.getBlockEntity(pos);

        if (hand != InteractionHand.MAIN_HAND || player == null || te == null) {
            return super.useOn(context);
        }

        boolean canBind = false;
        boolean matchedChestType = false;
        for (IChestType type : ChestManager.getAllChestTypes()) {
            if (!type.isChest(te)) {
                continue;
            }
            matchedChestType = true;
            if (type.canOpenByPlayer(te, player)) {
                canBind = true;
            }
            break;
        }
        if (!matchedChestType) {
            IItemHandler handler = worldIn.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
            if (handler != null && handler.getSlots() > 0) {
                canBind = !(te instanceof BaseContainerBlockEntity base) || base.canOpen(player);
            }
        }

        if (canBind) {
            ItemStack stack = player.getMainHandItem();
            int activeChannel = getActiveChannel(stack);
            setBindingPos(stack, activeChannel, pos);
            if (!worldIn.isClientSide) {
                String modeKey = isMaidToChest(stack, activeChannel)
                        ? "tooltips.touhou_little_maid.wireless_io.io_mode.input"
                        : "tooltips.touhou_little_maid.wireless_io.io_mode.output";
                player.displayClientMessage(Component.translatable(
                        "message.touhou_little_maid.wireless_io.bound_channel",
                        activeChannel + 1, pos.getX(), pos.getY(), pos.getZ(),
                        Component.translatable(modeKey)
                ), true);
            }
            return InteractionResult.sidedSuccess(worldIn.isClientSide);
        }
        return super.useOn(context);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level worldIn, Player playerIn, InteractionHand handIn) {
        if (handIn == InteractionHand.MAIN_HAND && playerIn instanceof ServerPlayer) {
            playerIn.openMenu(this, buffer -> ItemStack.STREAM_CODEC.encode(buffer, playerIn.getMainHandItem()));
            return InteractionResultHolder.success(playerIn.getMainHandItem());
        }
        return super.use(worldIn, playerIn, handIn);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Item.TooltipContext worldIn, List<Component> tooltip, TooltipFlag flagIn) {
        int active = getActiveChannel(stack);
        boolean maidToChest = isMaidToChest(stack, active);
        boolean isBlacklist = isBlacklist(stack, active);
        BlockPos activePos = getBindingPos(stack, active);

        String ioModeText = maidToChest ?
                I18n.get("tooltips.touhou_little_maid.wireless_io.io_mode.input") :
                I18n.get("tooltips.touhou_little_maid.wireless_io.io_mode.output");
        String filterModeText = isBlacklist ?
                I18n.get("tooltips.touhou_little_maid.wireless_io.filter_mode.blacklist") :
                I18n.get("tooltips.touhou_little_maid.wireless_io.filter_mode.whitelist");
        String hasPos = (activePos != null) ?
                I18n.get("tooltips.touhou_little_maid.wireless_io.binding_pos.has",
                        activePos.getX(), activePos.getY(), activePos.getZ()) :
                I18n.get("tooltips.touhou_little_maid.wireless_io.binding_pos.none");

        int boundCount = getBoundChannelCount(stack);
        tooltip.add(Component.literal(TOOLTIPS_PREFIX + I18n.get("tooltips.touhou_little_maid.wireless_io.active_channel", active + 1, boundCount, MAX_CHANNELS)));
        tooltip.add(Component.literal(TOOLTIPS_PREFIX + ioModeText + " | " + filterModeText));
        tooltip.add(Component.literal(TOOLTIPS_PREFIX + hasPos));

        if (boundCount > 1 || (boundCount == 1 && activePos == null)) {
            for (int ch = 0; ch < MAX_CHANNELS; ch++) {
                BlockPos chPos = getBindingPos(stack, ch);
                if (chPos == null) {
                    continue;
                }
                String dir = isMaidToChest(stack, ch)
                        ? I18n.get("tooltips.touhou_little_maid.wireless_io.io_mode.input")
                        : I18n.get("tooltips.touhou_little_maid.wireless_io.io_mode.output");
                ChatFormatting color = ch == active ? ChatFormatting.YELLOW : ChatFormatting.GRAY;
                tooltip.add(Component.translatable(
                        "tooltips.touhou_little_maid.wireless_io.channel_entry",
                        ch + 1, chPos.getX(), chPos.getY(), chPos.getZ(), dir
                ).withStyle(color));
            }
        }

        tooltip.add(Component.literal(" "));
        tooltip.add(Component.translatable("tooltips.touhou_little_maid.wireless_io.usage.1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltips.touhou_little_maid.wireless_io.usage.2").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltips.touhou_little_maid.wireless_io.usage.3").withStyle(ChatFormatting.DARK_AQUA));
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("item.touhou_little_maid.wireless_io");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new WirelessIOContainer(id, inventory, player.getMainHandItem());
    }

    private static class WirelessIOHandler extends ItemStackHandler {
        private WirelessIOHandler(int size) {
            super(size);
        }

        @Override
        public int getSlotLimit(int slot) {
            return 1;
        }
    }
}
