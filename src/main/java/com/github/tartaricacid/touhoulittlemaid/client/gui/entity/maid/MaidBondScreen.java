package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid;

import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.FlatColorButton;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.BondPerk;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.FavorabilityManager;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.MaidMood;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.SaveMaidBondPerksPacket;
import com.google.common.collect.Lists;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public class MaidBondScreen extends Screen {
    private static final int PANEL_WIDTH = 340;
    private static final int PANEL_HEIGHT = 232;
    private static final int CARD_WIDTH = 156;
    private static final int CARD_HEIGHT = 38;
    private static final int CARD_GAP_X = 8;
    private static final int CARD_GAP_Y = 6;

    private final @Nullable Screen parent;
    private final EntityMaid maid;
    private final List<BondPerk> selectedPerks;

    private int panelLeft;
    private int panelTop;
    private int gridLeft;
    private int gridTop;

    public MaidBondScreen(@Nullable Screen parent, EntityMaid maid) {
        super(Component.translatable("gui.touhou_little_maid.bond.title"));
        this.parent = parent;
        this.maid = maid;
        this.selectedPerks = Lists.newArrayList(maid.getFavorabilityManager().getActivePerks());
    }

    @Override
    protected void init() {
        this.clearWidgets();
        this.panelLeft = (this.width - PANEL_WIDTH) / 2;
        this.panelTop = Math.max(12, (this.height - PANEL_HEIGHT) / 2);
        this.gridLeft = this.panelLeft + 10;
        this.gridTop = this.panelTop + 82;

        int footerY = this.panelTop + PANEL_HEIGHT - 24;
        this.addRenderableWidget(new FlatColorButton(
                this.panelLeft + PANEL_WIDTH - 134, footerY, 60, 18,
                Component.translatable("gui.touhou_little_maid.bond.save"),
                b -> this.saveAndClose()
        ));
        this.addRenderableWidget(new FlatColorButton(
                this.panelLeft + PANEL_WIDTH - 68, footerY, 58, 18,
                CommonComponents.GUI_BACK,
                b -> this.onClose()
        ));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics, mouseX, mouseY, partialTick);

        int right = this.panelLeft + PANEL_WIDTH;
        int bottom = this.panelTop + PANEL_HEIGHT;
        graphics.fill(this.panelLeft, this.panelTop, right, bottom, 0xEE181820);
        graphics.renderOutline(this.panelLeft, this.panelTop, PANEL_WIDTH, PANEL_HEIGHT, 0xFF5A5A6E);

        FavorabilityManager manager = this.maid.getFavorabilityManager();
        int level = manager.getLevel();
        int maxSlots = manager.getUnlockedPerkSlots();

        // Title & Bond level
        Component title = Component.translatable("gui.touhou_little_maid.bond.header", this.maid.getDisplayName());
        graphics.drawString(this.font, title, this.panelLeft + 10, this.panelTop + 8, 0xFFFFFF, true);

        Component levelText = Component.translatable("gui.touhou_little_maid.bond.level_progress",
                level, this.maid.getFavorability(), manager.nextLevelPoint());
        if (level >= 3) {
            levelText = Component.translatable("gui.touhou_little_maid.bond.level_max", level, this.maid.getFavorability());
        }
        graphics.drawString(this.font, levelText, this.panelLeft + 10, this.panelTop + 21, 0xFFCCDD, false);

        // Bond progress bar
        int barX = this.panelLeft + 10;
        int barW = PANEL_WIDTH - 20;
        int bondBarY = this.panelTop + 32;
        graphics.fill(barX, bondBarY, barX + barW, bondBarY + 5, 0xFF2D2D3A);
        int bondFill = (int) Math.round(barW * Math.min(1.0, Math.max(0.0, manager.getLevelPercent())));
        graphics.fill(barX, bondBarY, barX + bondFill, bondBarY + 5, 0xFFFF6699);

        // Mood display & baseline bar
        MaidMood mood = manager.getMood();
        int moodValue = manager.getMoodValue();
        int baseline = manager.getMoodBaseline();
        Component moodLabel = Component.translatable("gui.touhou_little_maid.bond.mood_line", mood.displayName(), moodValue, baseline);
        graphics.drawString(this.font, moodLabel, barX, this.panelTop + 42, 0xE8E8F0, false);

        int moodBarY = this.panelTop + 53;
        graphics.fill(barX, moodBarY, barX + barW, moodBarY + 5, 0xFF2D2D3A);
        int moodFill = (int) Math.round(barW * (moodValue / 100.0));
        int moodColor = getMoodBarColor(mood);
        graphics.fill(barX, moodBarY, barX + moodFill, moodBarY + 5, moodColor);
        // Baseline marker tick
        int baseX = barX + (int) Math.round(barW * (baseline / 100.0));
        graphics.fill(baseX, moodBarY - 1, Math.min(barX + barW, baseX + 2), moodBarY + 6, 0xFFFFFFFF);

        // Perks section header
        Component perkHeader = maxSlots > 0
                ? Component.translatable("gui.touhou_little_maid.bond.perks_slots", this.selectedPerks.size(), maxSlots)
                : Component.translatable("gui.touhou_little_maid.bond.perks_locked");
        graphics.drawString(this.font, perkHeader, barX, this.panelTop + 68, maxSlots > 0 ? 0xFFE6A8 : 0xAAAAAA, false);

        // Render 2x3 perk cards
        BondPerk hoveredPerk = null;
        BondPerk[] allPerks = BondPerk.values();
        for (int i = 0; i < allPerks.length; i++) {
            BondPerk perk = allPerks[i];
            int col = i % 2;
            int row = i / 2;
            int cx = this.gridLeft + col * (CARD_WIDTH + CARD_GAP_X);
            int cy = this.gridTop + row * (CARD_HEIGHT + CARD_GAP_Y);

            boolean selected = this.selectedPerks.contains(perk);
            boolean hovered = mouseX >= cx && mouseX < cx + CARD_WIDTH && mouseY >= cy && mouseY < cy + CARD_HEIGHT;
            if (hovered) {
                hoveredPerk = perk;
            }
            boolean canSelect = maxSlots > 0 && (selected || this.selectedPerks.size() < maxSlots);

            int bg = selected ? 0xCC2C3E55 : (hovered && canSelect ? 0xCC2A2A38 : 0xCC20202A);
            int border = selected ? 0xFF66CCFF : (hovered ? 0xFF8888AA : 0xFF3E3E4E);
            graphics.fill(cx, cy, cx + CARD_WIDTH, cy + CARD_HEIGHT, bg);
            graphics.renderOutline(cx, cy, CARD_WIDTH, CARD_HEIGHT, border);

            graphics.renderItem(perk.icon(), cx + 5, cy + 11);

            int titleColor = selected ? 0xFFFFFF : (canSelect ? 0xDDDDDD : 0x777777);
            graphics.drawString(this.font, perk.displayName(), cx + 26, cy + 5, titleColor, false);

            List<FormattedCharSequence> descLines = this.font.split(perk.description(), CARD_WIDTH - 30);
            int lineY = cy + 16;
            for (int lineIdx = 0; lineIdx < Math.min(2, descLines.size()); lineIdx++) {
                graphics.drawString(this.font, descLines.get(lineIdx), cx + 26, lineY, selected ? 0xBFD8FF : 0x9999AA, false);
                lineY += 9;
            }
        }

        // Care hint in footer left
        Component hint = Component.translatable("gui.touhou_little_maid.bond.care_hint").withStyle(ChatFormatting.GRAY);
        graphics.drawString(this.font, hint, this.panelLeft + 10, bottom - 19, 0xAAAAAA, false);

        for (Renderable renderable : this.renderables) {
            renderable.render(graphics, mouseX, mouseY, partialTick);
        }

        if (hoveredPerk != null) {
            List<Component> tip = Lists.newArrayList(
                    hoveredPerk.displayName().withStyle(ChatFormatting.GOLD),
                    hoveredPerk.description().withStyle(ChatFormatting.GRAY)
            );
            if (maxSlots <= 0) {
                tip.add(Component.translatable("gui.touhou_little_maid.bond.perks_locked").withStyle(ChatFormatting.RED));
            }
            graphics.renderComponentTooltip(this.font, tip, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int maxSlots = this.maid.getFavorabilityManager().getUnlockedPerkSlots();
            BondPerk[] allPerks = BondPerk.values();
            for (int i = 0; i < allPerks.length; i++) {
                int col = i % 2;
                int row = i / 2;
                int cx = this.gridLeft + col * (CARD_WIDTH + CARD_GAP_X);
                int cy = this.gridTop + row * (CARD_HEIGHT + CARD_GAP_Y);
                if (mouseX >= cx && mouseX < cx + CARD_WIDTH && mouseY >= cy && mouseY < cy + CARD_HEIGHT) {
                    BondPerk perk = allPerks[i];
                    if (this.selectedPerks.contains(perk)) {
                        this.selectedPerks.remove(perk);
                    } else if (this.selectedPerks.size() < maxSlots) {
                        this.selectedPerks.add(perk);
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void saveAndClose() {
        List<String> perkIds = this.selectedPerks.stream().map(BondPerk::id).toList();
        PacketDistributor.sendToServer(new SaveMaidBondPerksPacket(this.maid.getId(), perkIds));
        this.onClose();
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            if (this.parent instanceof AbstractMaidContainerGui<?>) {
                this.minecraft.setScreen(null);
                PacketDistributor.sendToServer(new OpenMaidGuiPackage(this.maid.getId()));
            } else {
                this.minecraft.setScreen(this.parent);
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static int getMoodBarColor(MaidMood mood) {
        return switch (mood) {
            case RADIANT -> 0xFFEE88FF;
            case CHEERFUL -> 0xFF55DD77;
            case CONTENT -> 0xFF55BBEE;
            case TIRED -> 0xFFEEDD55;
            case LOW -> 0xFFEE5555;
        };
    }
}
