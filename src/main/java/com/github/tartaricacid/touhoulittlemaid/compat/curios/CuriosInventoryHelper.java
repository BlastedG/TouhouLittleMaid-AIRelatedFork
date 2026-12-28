package com.github.tartaricacid.touhoulittlemaid.compat.curios;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import top.theillusivec4.curios.api.CuriosApi;

import java.util.List;

/**
 * 读取女仆身上的 Curio 饰品。
 * <p>
 * 本类直接引用 Curios 的类，因此只允许在确认 Curios 已加载后调用
 * （见 {@link CuriosCompat#isLoadedOrEnable()}），否则会在缺少该模组时触发类加载失败。
 */
public final class CuriosInventoryHelper {
    private CuriosInventoryHelper() {
    }

    /**
     * 已装备的 Curio 饰品，按槽位顺序返回，忽略空槽与仅作装饰的槽位。
     */
    public static List<ItemStack> getEquipped(EntityMaid maid) {
        List<ItemStack> stacks = Lists.newArrayList();
        CuriosApi.getCuriosInventory(maid).ifPresent(handler -> {
            IItemHandlerModifiable equipped = handler.getEquippedCurios();
            for (int i = 0; i < equipped.getSlots(); i++) {
                ItemStack stack = equipped.getStackInSlot(i);
                if (!stack.isEmpty()) {
                    stacks.add(stack);
                }
            }
        });
        return stacks;
    }
}