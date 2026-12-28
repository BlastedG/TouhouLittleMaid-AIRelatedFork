package com.github.tartaricacid.touhoulittlemaid.item.bauble;

import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.bauble.IChestType;
import com.github.tartaricacid.touhoulittlemaid.api.bauble.IMaidBauble;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidWirelessIOEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.BondPerk;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import com.github.tartaricacid.touhoulittlemaid.inventory.chest.ChestManager;
import com.github.tartaricacid.touhoulittlemaid.item.ItemWirelessIO;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class WirelessIOBauble implements IMaidBauble {
    private static final int SLOT_NUM = 38;

    @Nonnull
    public static ItemStack insertItemStacked(IItemHandler inventory, @Nonnull ItemStack stack, boolean simulate, @Nullable List<Boolean> slotConfig) {
        if (stack.isEmpty()) {
            return stack;
        }
        if (!stack.isStackable()) {
            return insertItem(inventory, stack, simulate, slotConfig);
        }
        int sizeInventory = inventory.getSlots();
        for (int i = 0; i < sizeInventory; i++) {
            ItemStack slot = inventory.getStackInSlot(i);
            if (slotConfig != null && i < slotConfig.size() && slotConfig.get(i)) {
                continue;
            }
            if (ItemStack.isSameItemSameComponents(slot, stack) && !slot.isEmpty() && slot.isStackable()) {
                stack = inventory.insertItem(i, stack, simulate);
                if (stack.isEmpty()) {
                    break;
                }
            }
        }

        if (!stack.isEmpty()) {
            for (int i = 0; i < sizeInventory; i++) {
                if (slotConfig != null && i < slotConfig.size() && slotConfig.get(i)) {
                    continue;
                }
                if (inventory.getStackInSlot(i).isEmpty()) {
                    stack = inventory.insertItem(i, stack, simulate);
                    if (stack.isEmpty()) {
                        break;
                    }
                }
            }
        }

        return stack;
    }

    public static ItemStack insertItem(IItemHandler dest, @Nonnull ItemStack stack, boolean simulate, @Nullable List<Boolean> slotConfig) {
        if (stack.isEmpty()) {
            return stack;
        }
        for (int i = 0; i < dest.getSlots(); i++) {
            if (slotConfig != null && i < slotConfig.size() && slotConfig.get(i)) {
                continue;
            }
            stack = dest.insertItem(i, stack, simulate);
            if (stack.isEmpty()) {
                return ItemStack.EMPTY;
            }
        }
        return stack;
    }

    @Override
    public void onTick(EntityMaid maid, ItemStack baubleItem) {
        boolean quartermaster = maid.getFavorabilityManager().hasPerk(BondPerk.QUARTERMASTER);
        int tickInterval = quartermaster ? 50 : 100;
        if (maid.tickCount % tickInterval != 0 || maid.guiOpening) {
            return;
        }

        float maxDistance = maid.getRestrictRadius() * (quartermaster ? 1.5F : 1.0F);
        double maxDistSqr = maxDistance * maxDistance;

        IItemHandler maidInv = null;
        List<Boolean> slotConfigData = null;
        boolean processedAny = false;

        for (int ch = 0; ch < ItemWirelessIO.MAX_CHANNELS; ch++) {
            BlockPos bindingPos = ItemWirelessIO.getBindingPos(baubleItem, ch);
            if (bindingPos == null) {
                continue;
            }
            if (maid.distanceToSqr(bindingPos.getX() + 0.5, bindingPos.getY() + 0.5, bindingPos.getZ() + 0.5) > maxDistSqr) {
                continue;
            }
            if (!maid.level.isLoaded(bindingPos)) {
                continue;
            }
            BlockEntity te = maid.level.getBlockEntity(bindingPos);
            if (te == null) {
                continue;
            }

            IItemHandler chestInv = resolveContainerHandler(maid, bindingPos, te);
            if (chestInv == null) {
                continue;
            }

            if (maidInv == null) {
                maidInv = maid.getAvailableInv(false);
                List<Boolean> slotConfig = ItemWirelessIO.getSlotConfig(baubleItem);
                if (slotConfig != null) {
                    slotConfigData = new ArrayList<>(slotConfig);
                    if (slotConfig.size() >= SLOT_NUM && maidInv.getSlots() >= 2) {
                        slotConfigData.set(maidInv.getSlots() - 2, slotConfig.get(SLOT_NUM - 2));
                        slotConfigData.set(maidInv.getSlots() - 1, slotConfig.get(SLOT_NUM - 1));
                    }
                } else {
                    slotConfigData = new ArrayList<>(Collections.nCopies(SLOT_NUM, false));
                }
            }

            boolean isMaidToChest = ItemWirelessIO.isMaidToChest(baubleItem, ch);
            boolean isBlacklist = ItemWirelessIO.isBlacklist(baubleItem, ch);
            IItemHandler filterList = ItemWirelessIO.getFilterList(maid.registryAccess(), baubleItem, ch);

            if (isMaidToChest) {
                var event = new MaidWirelessIOEvent.MaidToChest(maid, maidInv, chestInv, filterList, isBlacklist, slotConfigData);
                if (!NeoForge.EVENT_BUS.post(event).isCanceled()) {
                    maidToChest(maidInv, chestInv, isBlacklist, filterList, slotConfigData);
                }
            } else {
                var event = new MaidWirelessIOEvent.ChestToMaid(maid, maidInv, chestInv, filterList, isBlacklist, slotConfigData);
                if (!NeoForge.EVENT_BUS.post(event).isCanceled()) {
                    chestToMaid(chestInv, maidInv, isBlacklist, filterList, slotConfigData);
                }
            }
            processedAny = true;
        }

        if (processedAny && maid.getOwner() instanceof ServerPlayer serverPlayer) {
            InitTrigger.MAID_EVENT.get().trigger(serverPlayer, TriggerType.USE_WIRELESS_IO);
        }
    }

    @Nullable
    private IItemHandler resolveContainerHandler(EntityMaid maid, BlockPos bindingPos, BlockEntity te) {
        for (IChestType type : ChestManager.getAllChestTypes()) {
            if (!type.isChest(te)) {
                continue;
            }
            int openCount = type.getOpenCount(maid.level, bindingPos, te);
            if (openCount > 0) {
                return null;
            }
            return maid.level.getCapability(Capabilities.ItemHandler.BLOCK, te.getBlockPos(), null);
        }
        IItemHandler fallback = maid.level.getCapability(Capabilities.ItemHandler.BLOCK, te.getBlockPos(), null);
        return fallback != null && fallback.getSlots() > 0 ? fallback : null;
    }

    private void maidToChest(IItemHandler maid, IItemHandler chest, boolean isBlacklist, IItemHandler filterList, List<Boolean> slotConfig) {
        for (int i = 0; i < maid.getSlots(); i++) {
            if (i < slotConfig.size() && slotConfig.get(i)) {
                continue;
            }
            ItemStack maidInvItem = maid.getStackInSlot(i);
            if (maidInvItem.isEmpty()) {
                continue;
            }
            boolean allowMove = isBlacklist;
            for (int j = 0; j < filterList.getSlots(); j++) {
                ItemStack filterItem = filterList.getStackInSlot(j);
                boolean isEqual = ItemStack.isSameItem(maidInvItem, filterItem);
                if (isEqual) {
                    allowMove = !isBlacklist;
                    break;
                }
            }
            if (allowMove) {
                int beforeCount = maidInvItem.getCount();
                ItemStack after = ItemHandlerHelper.insertItemStacked(chest, maidInvItem.copy(), false);
                int afterCount = after.getCount();
                // Sync Client & Server
                if (beforeCount != afterCount) {
                    maid.extractItem(i, beforeCount - afterCount, false);
                }
            }
        }
    }

    private void chestToMaid(IItemHandler chest, IItemHandler maid, boolean isBlacklist, IItemHandler filterList, List<Boolean> slotConfig) {
        for (int i = 0; i < chest.getSlots(); i++) {
            ItemStack chestInvStack = chest.getStackInSlot(i);
            if (chestInvStack.isEmpty()) {
                continue;
            }
            boolean allowMove = isBlacklist;
            for (int j = 0; j < filterList.getSlots(); j++) {
                ItemStack filterItem = filterList.getStackInSlot(j);
                boolean isEqual = ItemStack.isSameItem(chestInvStack, filterItem);
                if (isEqual) {
                    allowMove = !isBlacklist;
                    break;
                }
            }
            if (allowMove) {
                int beforeCount = chestInvStack.getCount();
                ItemStack after = insertItemStacked(maid, chestInvStack.copy(), false, slotConfig);
                int afterCount = after.getCount();
                // Sync Client & Server
                if (beforeCount != afterCount) {
                    chest.extractItem(i, beforeCount - afterCount, false);
                }
            }
        }
    }
}
