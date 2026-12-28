package com.github.tartaricacid.touhoulittlemaid.client.overlay;

import com.github.tartaricacid.touhoulittlemaid.client.input.STTChatKey;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.network.chat.Component;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;

public class STTListeningOverlay implements LayeredDraw.Layer {
    private static final int PADDING_X = 8;
    private static final int PADDING_Y = 4;
    private static final int DOT_SIZE = 6;
    private static final int DOT_GAP = 5;

    @Override
    public void render(@NotNull GuiGraphics guiGraphics, @NotNull DeltaTracker deltaTracker) {
        if (!STTChatKey.isRecording()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null) {
            return;
        }

        String maidName = STTChatKey.getLockedMaidName();
        Component label = StringUtils.isNotBlank(maidName)
                ? Component.translatable("ai.touhou_little_maid.chat.stt.listening_target", maidName)
                : Component.translatable("ai.touhou_little_maid.chat.stt.listening");

        int textWidth = mc.font.width(label);
        int boxWidth = PADDING_X * 2 + DOT_SIZE + DOT_GAP + textWidth;
        int boxHeight = mc.font.lineHeight + PADDING_Y * 2;
        int x = (guiGraphics.guiWidth() - boxWidth) / 2;
        int y = guiGraphics.guiHeight() - 56 - boxHeight;

        guiGraphics.fill(x, y, x + boxWidth, y + boxHeight, 0xB818181F);
        guiGraphics.renderOutline(x, y, boxWidth, boxHeight, 0xCCFF5555);

        long elapsed = System.currentTimeMillis() - STTChatKey.getRecordingStartedAtMs();
        boolean pulseBright = (elapsed / 400L) % 2L == 0L;
        int dotColor = pulseBright ? 0xFFFF4444 : 0xFFAA2222;
        int dotX = x + PADDING_X;
        int dotY = y + (boxHeight - DOT_SIZE) / 2;
        guiGraphics.fill(dotX, dotY, dotX + DOT_SIZE, dotY + DOT_SIZE, dotColor);

        int textX = dotX + DOT_SIZE + DOT_GAP;
        int textY = y + PADDING_Y + 1;
        guiGraphics.drawString(mc.font, label, textX, textY, 0xFFFFFF, true);
    }
}
