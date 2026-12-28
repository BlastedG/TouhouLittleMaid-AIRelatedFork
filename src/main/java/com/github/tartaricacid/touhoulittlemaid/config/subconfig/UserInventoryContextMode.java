package com.github.tartaricacid.touhoulittlemaid.config.subconfig;

/**
 * Controls how much of the player's inventory is included in each AI chat {@code <context>} prompt.
 */
public enum UserInventoryContextMode {
    NONE,
    BASIC,
    FULL;

    public boolean includesBasicEquipment() {
        return this != NONE;
    }

    public boolean includesFullInventory() {
        return this == FULL;
    }
}
