package com.github.tartaricacid.touhoulittlemaid.entity.favorability;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import javax.annotation.Nullable;
import java.util.Locale;

public enum BondPerk {
    GREEN_THUMB("green_thumb", Items.WHEAT),
    MASTER_ANGLER("master_angler", Items.FISHING_ROD),
    QUARTERMASTER("quartermaster", Items.ENDER_PEARL),
    SHARPSHOOTER("sharpshooter", Items.TRIDENT),
    VANGUARD("vanguard", Items.SHIELD),
    SWIFT_STRIDE("swift_stride", Items.FEATHER);

    private final String id;
    private final Item iconItem;

    BondPerk(String id, Item iconItem) {
        this.id = id;
        this.iconItem = iconItem;
    }

    public String id() {
        return this.id;
    }

    public ItemStack icon() {
        return this.iconItem.getDefaultInstance();
    }

    public MutableComponent displayName() {
        return Component.translatable("gui.touhou_little_maid.bond.perk." + this.id + ".name");
    }

    public MutableComponent description() {
        return Component.translatable("gui.touhou_little_maid.bond.perk." + this.id + ".desc");
    }

    @Nullable
    public static BondPerk fromId(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (BondPerk perk : values()) {
            if (perk.id.equals(normalized)) {
                return perk;
            }
        }
        return null;
    }
}
