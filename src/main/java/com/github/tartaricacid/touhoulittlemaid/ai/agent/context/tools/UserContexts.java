package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.AbstractMaidContext;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.prompts.MaidContexts;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.UserInventoryContextMode;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.*;

public final class UserContexts {
    public static final String CATEGORY = "user";
    private static final String SUMMARY = "User identity, health, equipment, inventory, distance, and status.";
    static final int MAX_USER_INVENTORY_LENGTH = 2000;

    private UserContexts() {
    }

    public static void registerAll(GameContextRegister register) {
        register.registerCategory(CATEGORY, SUMMARY, true);
        register.registerContext(CATEGORY, new UserNameContext());
        register.registerContext(CATEGORY, new UserHealthContext());
        register.registerContext(CATEGORY, new UserMainHandContext());
        register.registerContext(CATEGORY, new UserOffHandContext());
        register.registerContext(CATEGORY, new UserArmorContext());
        register.registerContext(CATEGORY, new UserInventoryContext());
        register.registerContext(CATEGORY, new UserDistanceContext());
        register.registerContext(CATEGORY, new UserStatusContext());
    }

    private static final class UserNameContext extends AbstractMaidContext {
        private UserNameContext() {
            super("user_name", "Owner");
        }

        @Override
        public String getValue(EntityMaid maid) {
            String ownerName = maid.getAiChatManager().ownerName;
            if (StringUtils.isBlank(ownerName)) {
                return DEFAULT_OWNER_NAME;
            }
            return ownerName;
        }
    }

    private static final class UserHealthContext extends AbstractMaidContext {
        private UserHealthContext() {
            super("user_healthy", "Owner health");
        }

        @Override
        public String getValue(EntityMaid maid) {
            LivingEntity owner = maid.getOwner();
            if (owner != null) {
                return MaidContexts.formatHealth(owner.getHealth(), owner.getMaxHealth());
            }
            return StringUtils.EMPTY;
        }
    }

    private static UserInventoryContextMode getInventoryContextMode() {
        UserInventoryContextMode mode = AIConfig.getUserInventoryContextMode();
        return mode == null ? UserInventoryContextMode.BASIC : mode;
    }

    private static String formatCompactItem(ItemStack stack) {
        String name = stack.getDisplayName().getString();
        int count = stack.getCount();
        return count == 1 ? name : ITEM_AND_COUNT_FORMAT.formatted(name, count);
    }

    private static String formatHandItem(EntityMaid maid, EquipmentSlot slot) {
        if (!getInventoryContextMode().includesBasicEquipment()) {
            return StringUtils.EMPTY;
        }
        LivingEntity owner = maid.getOwner();
        if (owner == null) {
            return StringUtils.EMPTY;
        }
        ItemStack stack = owner.getItemBySlot(slot);
        if (stack.isEmpty()) {
            return StringUtils.EMPTY;
        }
        return formatCompactItem(stack);
    }

    private static final class UserMainHandContext extends AbstractMaidContext {
        private UserMainHandContext() {
            super("user_mainhand", "Owner hand");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return formatHandItem(maid, EquipmentSlot.MAINHAND);
        }
    }

    private static final class UserOffHandContext extends AbstractMaidContext {
        private UserOffHandContext() {
            super("user_offhand", "Owner off-hand");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return formatHandItem(maid, EquipmentSlot.OFFHAND);
        }
    }

    private static final class UserArmorContext extends AbstractMaidContext {
        private UserArmorContext() {
            super("user_armor", "Owner armor");
        }

        @Override
        public String getValue(EntityMaid maid) {
            if (!getInventoryContextMode().includesBasicEquipment()) {
                return StringUtils.EMPTY;
            }
            LivingEntity owner = maid.getOwner();
            if (owner == null) {
                return StringUtils.EMPTY;
            }
            List<String> names = Lists.newArrayList();
            owner.getArmorSlots().forEach(stack -> {
                if (!stack.isEmpty()) {
                    names.add(formatCompactItem(stack));
                }
            });
            if (names.isEmpty()) {
                return StringUtils.EMPTY;
            }
            return StringUtils.join(names, LIST_SEPARATORS);
        }
    }

    private static final class UserInventoryContext extends AbstractMaidContext {
        private UserInventoryContext() {
            super("user_inventory", "Owner inventory");
        }

        @Override
        public String getValue(EntityMaid maid) {
            if (!getInventoryContextMode().includesFullInventory()) {
                return StringUtils.EMPTY;
            }
            LivingEntity owner = maid.getOwner();
            if (!(owner instanceof Player player)) {
                return StringUtils.EMPTY;
            }
            return formatPlayerInventory(player.getInventory());
        }
    }

    record InventoryEntry(String name, int count) {
    }

    private static String formatPlayerInventory(Inventory inventory) {
        List<InventoryEntry> slots = Lists.newArrayListWithCapacity(inventory.items.size());
        for (ItemStack stack : inventory.items) {
            if (stack.isEmpty()) {
                slots.add(null);
            } else {
                slots.add(new InventoryEntry(stack.getDisplayName().getString(), stack.getCount()));
            }
        }
        return formatInventorySummary(slots, inventory.selected);
    }

    static String formatInventorySummary(List<InventoryEntry> slots, int selectedSlot) {
        Map<String, Integer> counts = Maps.newLinkedHashMap();
        for (int i = 0; i < slots.size(); i++) {
            // 跳过主手选中的快捷栏槽位，避免与 User main-hand item 重复计数
            if (i == selectedSlot) {
                continue;
            }
            InventoryEntry entry = slots.get(i);
            if (entry == null || entry.count() <= 0 || StringUtils.isBlank(entry.name())) {
                continue;
            }
            counts.merge(entry.name(), entry.count(), Integer::sum);
        }
        if (counts.isEmpty()) {
            return EMPTY;
        }
        List<String> formatted = Lists.newArrayListWithCapacity(counts.size());
        counts.forEach((name, count) -> formatted.add(ITEM_AND_COUNT_FORMAT.formatted(name, count)));
        return StringUtils.abbreviate(StringUtils.join(formatted, LIST_SEPARATORS), MAX_USER_INVENTORY_LENGTH);
    }

    private static final class UserDistanceContext extends AbstractMaidContext {
        private UserDistanceContext() {
            super("user_distance", "Owner distance");
        }

        @Override
        public String getValue(EntityMaid maid) {
            LivingEntity owner = maid.getOwner();
            if (owner == null) {
                return "offline";
            }
            if (owner.level != maid.level) {
                return "in another dimension";
            }
            return "%.1fm".formatted(maid.distanceTo(owner));
        }
    }

    private static final class UserStatusContext extends AbstractMaidContext {
        private UserStatusContext() {
            super("user_status", "Owner status");
        }

        @Override
        public String getValue(EntityMaid maid) {
            LivingEntity owner = maid.getOwner();
            if (owner == null) {
                return StringUtils.EMPTY;
            }
            List<String> statuses = Lists.newArrayList();
            if (owner.isOnFire()) {
                statuses.add("on fire");
            }
            if (owner.isInLava()) {
                statuses.add("in lava");
            } else if (owner.isUnderWater()) {
                statuses.add("underwater");
            } else if (owner.isInWater()) {
                statuses.add("in water");
            }
            if (owner.isSleeping()) {
                statuses.add("sleeping");
            }
            if (owner.isShiftKeyDown()) {
                statuses.add("sneaking");
            }
            if (owner.getVehicle() != null) {
                statuses.add("riding " + owner.getVehicle().getDisplayName().getString());
            }
            if (owner instanceof Player player && player.getFoodData().getFoodLevel() <= 6) {
                statuses.add("hungry (food " + player.getFoodData().getFoodLevel() + "/20)");
            }
            String effects = EffectsMaidContexts.formatEffects(owner);
            if (StringUtils.isNotBlank(effects)) {
                statuses.add("effects: " + effects);
            }
            return statuses.isEmpty() ? StringUtils.EMPTY : StringUtils.join(statuses, LIST_SEPARATORS);
        }
    }
}
