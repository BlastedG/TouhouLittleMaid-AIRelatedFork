package com.github.tartaricacid.touhoulittlemaid.client.gui.item;

import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.FlatColorButton;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.SchedulePos;
import com.github.tartaricacid.touhoulittlemaid.item.ItemKappaCompass;
import com.github.tartaricacid.touhoulittlemaid.network.message.SaveKappaCompassPackage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.KAPPA_COMPASS_ACTIVITY_POS;
import static com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.KAPPA_COMPASS_DIMENSION;

public class KappaCompassScreen extends Screen {
    private static final int PANEL_WIDTH = 300;
    private static final int PANEL_HEIGHT = 228;
    private static final int[] DWELL_PRESETS = {20, 45, 90, 180};

    private final ItemStack compass;
    private final boolean mainHand;
    private boolean waypointMode;
    private boolean randomOrder;
    private int dwellSeconds;
    private final List<BlockPos> waypoints;

    private int panelLeft;
    private int panelTop;

    public KappaCompassScreen(ItemStack compass, boolean mainHand) {
        super(Component.translatable("gui.touhou_little_maid.kappa_compass.title"));
        this.compass = compass;
        this.mainHand = mainHand;
        this.waypointMode = ItemKappaCompass.isWaypointMode(compass);
        this.randomOrder = ItemKappaCompass.isWaypointRandom(compass);
        this.dwellSeconds = ItemKappaCompass.getWaypointDwellSeconds(compass);
        this.waypoints = new ArrayList<>(ItemKappaCompass.getWaypoints(compass));
    }

    @Override
    protected void init() {
        this.clearWidgets();
        this.panelLeft = (this.width - PANEL_WIDTH) / 2;
        this.panelTop = Math.max(12, (this.height - PANEL_HEIGHT) / 2);

        int contentLeft = this.panelLeft + 12;
        int contentWidth = PANEL_WIDTH - 24;
        int halfWidth = (contentWidth - 6) / 2;

        // Mode switcher
        int modeY = this.panelTop + 26;
        FlatColorButton scheduleModeBtn = new FlatColorButton(
                contentLeft, modeY, halfWidth, 18,
                Component.translatable("gui.touhou_little_maid.kappa_compass.mode.schedule"),
                b -> {
                    this.waypointMode = false;
                    this.syncToServer(false);
                    this.init();
                });
        scheduleModeBtn.setSelect(!this.waypointMode);
        scheduleModeBtn.setTooltips("gui.touhou_little_maid.kappa_compass.mode.schedule.tip");
        this.addRenderableWidget(scheduleModeBtn);

        FlatColorButton waypointModeBtn = new FlatColorButton(
                contentLeft + halfWidth + 6, modeY, halfWidth, 18,
                Component.translatable("gui.touhou_little_maid.kappa_compass.mode.waypoints"),
                b -> {
                    this.waypointMode = true;
                    this.syncToServer(false);
                    this.init();
                });
        waypointModeBtn.setSelect(this.waypointMode);
        waypointModeBtn.setTooltips("gui.touhou_little_maid.kappa_compass.mode.waypoints.tip");
        this.addRenderableWidget(waypointModeBtn);

        int footerY = this.panelTop + PANEL_HEIGHT - 24;

        if (this.waypointMode) {
            // Sequential vs Random order
            int orderY = this.panelTop + 56;
            FlatColorButton seqBtn = new FlatColorButton(
                    contentLeft, orderY, halfWidth, 16,
                    Component.translatable("gui.touhou_little_maid.kappa_compass.order.sequential"),
                    b -> {
                        this.randomOrder = false;
                        this.syncToServer(false);
                        this.init();
                    });
            seqBtn.setSelect(!this.randomOrder);
            seqBtn.setTooltips("gui.touhou_little_maid.kappa_compass.order.sequential.tip");
            this.addRenderableWidget(seqBtn);

            FlatColorButton rndBtn = new FlatColorButton(
                    contentLeft + halfWidth + 6, orderY, halfWidth, 16,
                    Component.translatable("gui.touhou_little_maid.kappa_compass.order.random"),
                    b -> {
                        this.randomOrder = true;
                        this.syncToServer(false);
                        this.init();
                    });
            rndBtn.setSelect(this.randomOrder);
            rndBtn.setTooltips("gui.touhou_little_maid.kappa_compass.order.random.tip");
            this.addRenderableWidget(rndBtn);

            // Dwell time presets
            int dwellY = this.panelTop + 82;
            int presetStartX = contentLeft + 92;
            int presetW = 42;
            for (int i = 0; i < DWELL_PRESETS.length; i++) {
                final int preset = DWELL_PRESETS[i];
                FlatColorButton presetBtn = new FlatColorButton(
                        presetStartX + i * (presetW + 4), dwellY, presetW, 15,
                        Component.literal(preset + "s"),
                        b -> {
                            this.dwellSeconds = preset;
                            this.syncToServer(false);
                            this.init();
                        });
                presetBtn.setSelect(this.dwellSeconds == preset);
                presetBtn.setTooltips("gui.touhou_little_maid.kappa_compass.dwell.tip");
                this.addRenderableWidget(presetBtn);
            }

            // Per-waypoint remove buttons
            int listTop = this.panelTop + 114;
            for (int i = 0; i < this.waypoints.size(); i++) {
                final int index = i;
                int rowY = listTop + i * 14;
                FlatColorButton removeBtn = new FlatColorButton(
                        contentLeft + contentWidth - 18, rowY, 18, 12,
                        Component.literal("×").withStyle(ChatFormatting.RED),
                        b -> {
                            if (index >= 0 && index < this.waypoints.size()) {
                                this.waypoints.remove(index);
                                this.syncToServer(false);
                                this.init();
                            }
                        });
                this.addRenderableWidget(removeBtn);
            }

            // Clear waypoints button
            FlatColorButton clearBtn = new FlatColorButton(
                    contentLeft, footerY, 96, 18,
                    Component.translatable("gui.touhou_little_maid.kappa_compass.clear_waypoints")
                            .withStyle(this.waypoints.isEmpty() ? ChatFormatting.DARK_GRAY : ChatFormatting.RED),
                    b -> {
                        if (!this.waypoints.isEmpty()) {
                            this.waypoints.clear();
                            this.syncToServer(false);
                            this.init();
                        }
                    });
            clearBtn.active = !this.waypoints.isEmpty();
            this.addRenderableWidget(clearBtn);
        } else {
            boolean hasSchedule = ItemKappaCompass.hasScheduleData(this.compass);
            FlatColorButton clearScheduleBtn = new FlatColorButton(
                    contentLeft, footerY, 96, 18,
                    Component.translatable("gui.touhou_little_maid.kappa_compass.clear_schedule")
                            .withStyle(hasSchedule ? ChatFormatting.RED : ChatFormatting.DARK_GRAY),
                    b -> {
                        if (ItemKappaCompass.hasScheduleData(this.compass)) {
                            this.compass.remove(KAPPA_COMPASS_ACTIVITY_POS);
                            this.syncToServer(true);
                            this.init();
                        }
                    });
            clearScheduleBtn.active = hasSchedule;
            this.addRenderableWidget(clearScheduleBtn);
        }

        // Done button
        this.addRenderableWidget(new FlatColorButton(
                this.panelLeft + PANEL_WIDTH - 72, footerY, 60, 18,
                CommonComponents.GUI_DONE,
                b -> this.onClose()));
    }

    private void syncToServer(boolean clearSchedule) {
        ItemKappaCompass.setWaypointMode(this.compass, this.waypointMode);
        ItemKappaCompass.setWaypointRandom(this.compass, this.randomOrder);
        ItemKappaCompass.setWaypointDwellSeconds(this.compass, this.dwellSeconds);
        ItemKappaCompass.setWaypoints(this.compass, this.waypoints);
        if (clearSchedule) {
            this.compass.remove(KAPPA_COMPASS_ACTIVITY_POS);
        }
        if (!this.compass.has(KAPPA_COMPASS_ACTIVITY_POS) && this.waypoints.isEmpty()) {
            this.compass.remove(KAPPA_COMPASS_DIMENSION);
        }
        PacketDistributor.sendToServer(new SaveKappaCompassPackage(
                this.mainHand,
                this.waypointMode,
                this.randomOrder,
                this.dwellSeconds,
                List.copyOf(this.waypoints),
                clearSchedule
        ));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics, mouseX, mouseY, partialTick);

        int right = this.panelLeft + PANEL_WIDTH;
        int bottom = this.panelTop + PANEL_HEIGHT;
        graphics.fill(this.panelLeft, this.panelTop, right, bottom, 0xEE181820);
        graphics.renderOutline(this.panelLeft, this.panelTop, PANEL_WIDTH, PANEL_HEIGHT, 0xFF5A5A6E);

        int contentLeft = this.panelLeft + 12;
        int contentWidth = PANEL_WIDTH - 24;

        graphics.drawString(this.font, this.title, contentLeft, this.panelTop + 10, 0xFFFFFF, true);

        if (this.waypointMode) {
            graphics.drawString(this.font, Component.translatable("gui.touhou_little_maid.kappa_compass.dwell_label"),
                    contentLeft, this.panelTop + 86, 0xD8D8E6, false);

            Component listHeader = Component.translatable("gui.touhou_little_maid.kappa_compass.waypoints_header",
                    this.waypoints.size(), SchedulePos.MAX_WAYPOINTS);
            graphics.drawString(this.font, listHeader, contentLeft, this.panelTop + 103, 0x99EEFF, false);

            int listTop = this.panelTop + 114;
            int listHeight = SchedulePos.MAX_WAYPOINTS * 14 + 4;
            graphics.fill(contentLeft - 2, listTop - 2, contentLeft + contentWidth + 2, listTop + listHeight - 2, 0xAA111118);
            graphics.renderOutline(contentLeft - 2, listTop - 2, contentWidth + 4, listHeight, 0xFF3A3A4C);

            if (this.waypoints.isEmpty()) {
                graphics.drawWordWrap(this.font,
                        Component.translatable("gui.touhou_little_maid.kappa_compass.waypoints_empty"),
                        contentLeft + 4, listTop + 10, contentWidth - 8, 0x9A9AAA);
            } else {
                for (int i = 0; i < this.waypoints.size(); i++) {
                    BlockPos wp = this.waypoints.get(i);
                    int rowY = listTop + i * 14 + 2;
                    Component rowText = Component.translatable("gui.touhou_little_maid.kappa_compass.waypoint_row",
                            i + 1, wp.getX(), wp.getY(), wp.getZ());
                    graphics.drawString(this.font, rowText, contentLeft + 4, rowY,
                            this.randomOrder ? 0xFFDD77 : 0x77EEFF, false);
                }
            }
        } else {
            int boxTop = this.panelTop + 56;
            int boxHeight = 128;
            graphics.fill(contentLeft - 2, boxTop, contentLeft + contentWidth + 2, boxTop + boxHeight, 0xAA111118);
            graphics.renderOutline(contentLeft - 2, boxTop, contentWidth + 4, boxHeight, 0xFF3A3A4C);

            graphics.drawWordWrap(this.font,
                    Component.translatable("gui.touhou_little_maid.kappa_compass.schedule_desc"),
                    contentLeft + 4, boxTop + 8, contentWidth - 8, 0xC8C8D8);

            BlockPos workPos = ItemKappaCompass.getPoint(Activity.WORK, this.compass);
            BlockPos idlePos = ItemKappaCompass.getPoint(Activity.IDLE, this.compass);
            BlockPos sleepPos = ItemKappaCompass.getPoint(Activity.REST, this.compass);
            int y = boxTop + 52;
            drawScheduleRow(graphics, contentLeft + 4, y, "message.touhou_little_maid.kappa_compass.work_area", workPos, 0xFF6666);
            drawScheduleRow(graphics, contentLeft + 4, y + 18, "message.touhou_little_maid.kappa_compass.idle_area", idlePos, 0x66FF88);
            drawScheduleRow(graphics, contentLeft + 4, y + 36, "message.touhou_little_maid.kappa_compass.sleep_area", sleepPos, 0x77AAFF);
        }

        for (Renderable renderable : this.renderables) {
            renderable.render(graphics, mouseX, mouseY, partialTick);
        }
        for (var widget : this.renderables) {
            if (widget instanceof FlatColorButton button) {
                button.renderToolTip(graphics, this, mouseX, mouseY);
            }
        }
    }

    private void drawScheduleRow(GuiGraphics graphics, int x, int y, String labelKey, BlockPos pos, int color) {
        String coord = pos != null
                ? String.format("[%d, %d, %d]", pos.getX(), pos.getY(), pos.getZ())
                : Component.translatable("gui.touhou_little_maid.kappa_compass.not_set").getString();
        Component line = Component.translatable(labelKey).append(": " + coord);
        graphics.drawString(this.font, line, x, y, pos != null ? color : 0x777788, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
