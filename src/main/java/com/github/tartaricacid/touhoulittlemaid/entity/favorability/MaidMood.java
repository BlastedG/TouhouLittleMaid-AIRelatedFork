package com.github.tartaricacid.touhoulittlemaid.entity.favorability;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public enum MaidMood {
    RADIANT("radiant", 85, ChatFormatting.LIGHT_PURPLE, "radiant (bright, energetic, joyful)"),
    CHEERFUL("cheerful", 65, ChatFormatting.GREEN, "cheerful (upbeat, happy)"),
    CONTENT("content", 40, ChatFormatting.AQUA, "content (calm, steady)"),
    TIRED("tired", 20, ChatFormatting.YELLOW, "tired (low energy, weary)"),
    LOW("low", 0, ChatFormatting.RED, "low (shaken, downbeat)");

    private final String id;
    private final int minThreshold;
    private final ChatFormatting color;
    private final String promptDescription;

    MaidMood(String id, int minThreshold, ChatFormatting color, String promptDescription) {
        this.id = id;
        this.minThreshold = minThreshold;
        this.color = color;
        this.promptDescription = promptDescription;
    }

    public static MaidMood fromValue(int moodValue) {
        for (MaidMood mood : values()) {
            if (moodValue >= mood.minThreshold) {
                return mood;
            }
        }
        return LOW;
    }

    public String id() {
        return this.id;
    }

    public ChatFormatting color() {
        return this.color;
    }

    public String promptDescription() {
        return this.promptDescription;
    }

    public String translationKey() {
        return "gui.touhou_little_maid.bond.mood." + this.id;
    }

    public MutableComponent displayName() {
        return Component.translatable(this.translationKey()).withStyle(this.color);
    }
}
