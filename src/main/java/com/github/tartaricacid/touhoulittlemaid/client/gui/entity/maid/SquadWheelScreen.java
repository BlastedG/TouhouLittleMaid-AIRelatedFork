package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.FlatColorButton;
import com.github.tartaricacid.touhoulittlemaid.client.input.SquadWheelKey;
import com.github.tartaricacid.touhoulittlemaid.data.MaidSquadAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.SquadCommandPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.SyncMaidSquadPackage;
import com.google.common.collect.Lists;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public class SquadWheelScreen extends Screen {
    private static final float INNER_RADIUS = 38.0F;
    private static final float OUTER_RADIUS = 108.0F;
    private static final int SECTOR_STEPS = 20;
    private static final int CHIP_WIDTH = 92;
    private static final int CHIP_HEIGHT = 24;
    private static final int CHIP_GAP = 6;

    private final @Nullable LivingEntity focusTarget;
    private final @Nullable EntityMaid lookedOwnedMaid;
    private final List<WheelSlice> slices;

    private int centerX;
    private int centerY;
    private int hoveredSliceIndex = -1;

    public SquadWheelScreen(@Nullable LivingEntity focusTarget, @Nullable EntityMaid lookedOwnedMaid) {
        super(Component.translatable("gui.touhou_little_maid.squad_wheel.title"));
        this.focusTarget = focusTarget;
        this.lookedOwnedMaid = lookedOwnedMaid;
        this.slices = List.of(
                new WheelSlice(SquadCommandPackage.ACTION_FOLLOW_ALL, Items.LEAD.getDefaultInstance(),
                        "gui.touhou_little_maid.squad_wheel.follow", 0x33AAFF),
                new WheelSlice(SquadCommandPackage.ACTION_COMBAT_MODE, Items.IRON_SWORD.getDefaultInstance(),
                        "gui.touhou_little_maid.squad_wheel.combat", 0xFFAA33),
                new WheelSlice(SquadCommandPackage.ACTION_FOCUS_TARGET, Items.CROSSBOW.getDefaultInstance(),
                        "gui.touhou_little_maid.squad_wheel.focus", 0xFF5555),
                new WheelSlice(SquadCommandPackage.ACTION_HOLD_POSITION, Items.SHIELD.getDefaultInstance(),
                        "gui.touhou_little_maid.squad_wheel.hold", 0xEEDD55),
                new WheelSlice(SquadCommandPackage.ACTION_RETREAT_PASSIVE, Items.FEATHER.getDefaultInstance(),
                        "gui.touhou_little_maid.squad_wheel.retreat", 0x55DD77),
                new WheelSlice(SquadCommandPackage.ACTION_CALL_ALL_PINNED, Items.BELL.getDefaultInstance(),
                        "gui.touhou_little_maid.squad_wheel.call_all", 0xEE77FF)
        );
    }

    @Override
    protected void init() {
        this.clearWidgets();
        this.centerX = this.width / 2;
        this.centerY = this.height / 2 - 14;

        if (this.lookedOwnedMaid != null && this.lookedOwnedMaid.isAlive()) {
            String maidName = MaidSelfTalkManager.resolveMaidName(this.lookedOwnedMaid);
            boolean pinned = SyncMaidSquadPackage.isClientPinned(this.lookedOwnedMaid.getUUID());
            Component pinText = pinned
                    ? Component.translatable("gui.touhou_little_maid.squad_wheel.unpin_maid", maidName)
                    : Component.translatable("gui.touhou_little_maid.squad_wheel.pin_maid", maidName);
            int btnWidth = Math.max(120, this.font.width(pinText) + 18);
            this.addRenderableWidget(new FlatColorButton(
                    this.centerX - btnWidth / 2,
                    Math.max(8, this.centerY - (int) OUTER_RADIUS - 26),
                    btnWidth,
                    18,
                    pinText,
                    b -> {
                        PacketDistributor.sendToServer(SquadCommandPackage.withEntity(
                                SquadCommandPackage.ACTION_TOGGLE_PIN, this.lookedOwnedMaid.getId()
                        ));
                        this.onClose();
                    }
            ));
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Keep the live world crisp behind the tactical radial wheel (no 1.21 screen blur)
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.hoveredSliceIndex = computeHoveredSlice(mouseX, mouseY);
        int cooldownSec = SyncMaidSquadPackage.getClientCooldownSeconds();

        // Draw 6 radial annular sectors
        double sliceArc = (Math.PI * 2.0) / this.slices.size();
        for (int i = 0; i < this.slices.size(); i++) {
            WheelSlice slice = this.slices.get(i);
            double centerAngle = -Math.PI / 2.0 + i * sliceArc;
            double startAngle = centerAngle - sliceArc / 2.0 + 0.025;
            double endAngle = centerAngle + sliceArc / 2.0 - 0.025;

            boolean hovered = (i == this.hoveredSliceIndex);
            int rgb = slice.accentColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0F;
            float g = ((rgb >> 8) & 0xFF) / 255.0F;
            float b = (rgb & 0xFF) / 255.0F;

            if (hovered) {
                drawAnnularSector(graphics, this.centerX, this.centerY, INNER_RADIUS - 2, OUTER_RADIUS + 5,
                        startAngle, endAngle, r * 0.48F + 0.14F, g * 0.48F + 0.14F, b * 0.48F + 0.14F, 0.86F);
            } else {
                drawAnnularSector(graphics, this.centerX, this.centerY, INNER_RADIUS, OUTER_RADIUS,
                        startAngle, endAngle, 0.10F, 0.10F, 0.15F, 0.78F);
            }

            // Icon and short label along the slice midline
            float midR = (INNER_RADIUS + OUTER_RADIUS) * 0.5F + (hovered ? 2.0F : 0.0F);
            int ix = this.centerX + (int) Math.round(Math.cos(centerAngle) * midR);
            int iy = this.centerY + (int) Math.round(Math.sin(centerAngle) * midR);

            graphics.renderItem(slice.icon(), ix - 8, iy - 12);

            Component label = Component.translatable(slice.translationKey());
            if (slice.actionId() == SquadCommandPackage.ACTION_CALL_ALL_PINNED && cooldownSec > 0) {
                label = Component.translatable("gui.touhou_little_maid.squad_wheel.call_cooldown", cooldownSec);
            }
            int color = hovered ? 0xFFFFFF : 0xD8D8E4;
            graphics.drawCenteredString(this.font, label, ix, iy + 6, color);
        }

        // Center hub
        drawFilledCircle(graphics, this.centerX, this.centerY, INNER_RADIUS - 4, 0.08F, 0.08F, 0.12F, 0.88F);
        if (this.hoveredSliceIndex >= 0) {
            WheelSlice active = this.slices.get(this.hoveredSliceIndex);
            Component title = Component.translatable(active.translationKey());
            graphics.drawCenteredString(this.font, title, this.centerX, this.centerY - 8, 0xFFFFFF);
            if (active.actionId() == SquadCommandPackage.ACTION_FOCUS_TARGET) {
                Component sub = this.focusTarget != null
                        ? this.focusTarget.getDisplayName().copy().withStyle(ChatFormatting.RED)
                        : Component.translatable("gui.touhou_little_maid.squad_wheel.no_target").withStyle(ChatFormatting.GRAY);
                graphics.drawCenteredString(this.font, sub, this.centerX, this.centerY + 4, 0xCCCCCC);
            } else if (active.actionId() == SquadCommandPackage.ACTION_CALL_ALL_PINNED && cooldownSec > 0) {
                graphics.drawCenteredString(this.font,
                        Component.translatable("gui.touhou_little_maid.squad_wheel.cooldown_short", cooldownSec),
                        this.centerX, this.centerY + 4, 0xFFCC55);
            }
        } else {
            graphics.drawCenteredString(this.font,
                    Component.translatable("gui.touhou_little_maid.squad_wheel.center_hint"),
                    this.centerX, this.centerY - 4, 0xAAAAAA);
        }

        // Pinned Squad Bar below the wheel
        MaidSquadAttachment.SyncedSquadEntry hoveredChip = renderPinnedSquadBar(graphics, mouseX, mouseY, cooldownSec);

        super.render(graphics, mouseX, mouseY, partialTick);

        if (hoveredChip != null) {
            List<Component> tip = Lists.newArrayList();
            tip.add(Component.literal(hoveredChip.name()).withStyle(ChatFormatting.GOLD));
            tip.add(Component.translatable("gui.touhou_little_maid.squad_wheel.chip_bond", hoveredChip.bondLevel())
                    .withStyle(hoveredChip.bondLevel() >= MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL
                            ? ChatFormatting.GREEN : ChatFormatting.RED));
            if (hoveredChip.inHomeMode()) {
                tip.add(Component.translatable("gui.touhou_little_maid.squad_wheel.chip_home_note")
                        .withStyle(ChatFormatting.AQUA));
            }
            if (hoveredChip.bondLevel() >= MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL) {
                if (cooldownSec > 0) {
                    tip.add(Component.translatable("message.touhou_little_maid.squad.call.cooldown", cooldownSec)
                            .withStyle(ChatFormatting.YELLOW));
                } else {
                    tip.add(Component.translatable("gui.touhou_little_maid.squad_wheel.chip_call_hint")
                            .withStyle(ChatFormatting.LIGHT_PURPLE));
                }
            } else {
                tip.add(Component.translatable("gui.touhou_little_maid.squad_wheel.chip_bond_needed",
                        MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL).withStyle(ChatFormatting.GRAY));
            }
            tip.add(Component.translatable("gui.touhou_little_maid.squad_wheel.chip_unpin_hint")
                    .withStyle(ChatFormatting.DARK_GRAY));
            graphics.renderComponentTooltip(this.font, tip, mouseX, mouseY);
        }
    }

    @Nullable
    private MaidSquadAttachment.SyncedSquadEntry renderPinnedSquadBar(
            GuiGraphics graphics, int mouseX, int mouseY, int cooldownSec
    ) {
        List<MaidSquadAttachment.SyncedSquadEntry> pinned = SyncMaidSquadPackage.getClientEntries();
        int barTop = this.centerY + (int) OUTER_RADIUS + 14;

        if (pinned.isEmpty()) {
            Component emptyHint = Component.translatable("gui.touhou_little_maid.squad_wheel.empty_squad")
                    .withStyle(ChatFormatting.GRAY);
            graphics.drawCenteredString(this.font, emptyHint, this.centerX, barTop + 4, 0xAAAAAA);
            return null;
        }

        int totalWidth = pinned.size() * CHIP_WIDTH + (pinned.size() - 1) * CHIP_GAP;
        int startX = this.centerX - totalWidth / 2;
        MaidSquadAttachment.SyncedSquadEntry hoveredChip = null;

        for (int i = 0; i < pinned.size(); i++) {
            MaidSquadAttachment.SyncedSquadEntry entry = pinned.get(i);
            int x = startX + i * (CHIP_WIDTH + CHIP_GAP);
            int y = barTop;
            boolean hovered = mouseX >= x && mouseX < x + CHIP_WIDTH && mouseY >= y && mouseY < y + CHIP_HEIGHT;
            if (hovered) {
                hoveredChip = entry;
            }
            boolean canCall = entry.bondLevel() >= MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL && cooldownSec == 0;
            int bg = hovered ? 0xDD2E2E44 : 0xCC181822;
            int border = hovered
                    ? (canCall ? 0xFFEE88FF : 0xFF8888AA)
                    : (entry.nearby() ? 0xFF55BB77 : (entry.loadedInSameDim() ? 0xFF5588CC : 0xFF4A4A5A));

            graphics.fill(x, y, x + CHIP_WIDTH, y + CHIP_HEIGHT, bg);
            graphics.renderOutline(x, y, CHIP_WIDTH, CHIP_HEIGHT, border);

            String shortName = this.font.plainSubstrByWidth(entry.name(), CHIP_WIDTH - 14);
            graphics.drawString(this.font, shortName, x + 5, y + 3, 0xFFFFFF, false);

            String statusTag = "Lv" + entry.bondLevel() + (entry.inHomeMode() ? " [H]" : "");
            int tagColor = entry.bondLevel() >= MaidSquadAttachment.CALL_IN_MIN_BOND_LEVEL ? 0xDDA0FF : 0x9999AA;
            graphics.drawString(this.font, statusTag, x + 5, y + 13, tagColor, false);

            int dotColor = entry.nearby() ? 0xFF55EE77 : (entry.loadedInSameDim() ? 0xFF55AAFF : 0xFF777788);
            graphics.fill(x + CHIP_WIDTH - 8, y + 5, x + CHIP_WIDTH - 4, y + 9, dotColor);
        }
        return hoveredChip;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        // Check pinned squad chips
        List<MaidSquadAttachment.SyncedSquadEntry> pinned = SyncMaidSquadPackage.getClientEntries();
        if (!pinned.isEmpty()) {
            int barTop = this.centerY + (int) OUTER_RADIUS + 14;
            int totalWidth = pinned.size() * CHIP_WIDTH + (pinned.size() - 1) * CHIP_GAP;
            int startX = this.centerX - totalWidth / 2;
            for (int i = 0; i < pinned.size(); i++) {
                int x = startX + i * (CHIP_WIDTH + CHIP_GAP);
                if (mouseX >= x && mouseX < x + CHIP_WIDTH && mouseY >= barTop && mouseY < barTop + CHIP_HEIGHT) {
                    MaidSquadAttachment.SyncedSquadEntry entry = pinned.get(i);
                    if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                        PacketDistributor.sendToServer(SquadCommandPackage.withMaidUuid(
                                SquadCommandPackage.ACTION_CALL_ONE_PINNED, entry.maidUuid()
                        ));
                        this.onClose();
                        return true;
                    } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                        PacketDistributor.sendToServer(SquadCommandPackage.withMaidUuid(
                                SquadCommandPackage.ACTION_UNPIN_UUID, entry.maidUuid()
                        ));
                        return true;
                    }
                }
            }
        }

        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            int idx = computeHoveredSlice((int) mouseX, (int) mouseY);
            if (idx >= 0) {
                executeSlice(this.slices.get(idx));
                this.onClose();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (SquadWheelKey.SQUAD_WHEEL_KEY.matches(keyCode, scanCode)) {
            if (this.hoveredSliceIndex >= 0 && this.hoveredSliceIndex < this.slices.size()) {
                executeSlice(this.slices.get(this.hoveredSliceIndex));
            }
            this.onClose();
            return true;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    private void executeSlice(WheelSlice slice) {
        if (slice.actionId() == SquadCommandPackage.ACTION_FOCUS_TARGET) {
            int targetId = this.focusTarget != null ? this.focusTarget.getId() : -1;
            PacketDistributor.sendToServer(SquadCommandPackage.withEntity(SquadCommandPackage.ACTION_FOCUS_TARGET, targetId));
            return;
        }
        PacketDistributor.sendToServer(SquadCommandPackage.simple(slice.actionId()));
    }

    private int computeHoveredSlice(int mouseX, int mouseY) {
        double dx = mouseX - this.centerX;
        double dy = mouseY - this.centerY;
        double dist = Math.hypot(dx, dy);
        if (dist < INNER_RADIUS || dist > OUTER_RADIUS + 26.0) {
            return -1;
        }
        double angle = Math.atan2(dy, dx);
        double sliceArc = (Math.PI * 2.0) / this.slices.size();
        // Normalize relative to slice 0 starting edge (-PI/2 - sliceArc/2)
        double shifted = angle - (-Math.PI / 2.0 - sliceArc / 2.0);
        shifted = ((shifted % (Math.PI * 2.0)) + Math.PI * 2.0) % (Math.PI * 2.0);
        int idx = (int) Math.floor(shifted / sliceArc);
        return Math.min(this.slices.size() - 1, Math.max(0, idx));
    }

    private static void drawAnnularSector(
            GuiGraphics graphics,
            int cx, int cy,
            float innerR, float outerR,
            double startAngle, double endAngle,
            float r, float g, float b, float a
    ) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        Matrix4f matrix = graphics.pose().last().pose();
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_STRIP, DefaultVertexFormat.POSITION_COLOR);
        for (int step = 0; step <= SECTOR_STEPS; step++) {
            double t = step / (double) SECTOR_STEPS;
            double angle = startAngle + (endAngle - startAngle) * t;
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            buffer.addVertex(matrix, cx + cos * outerR, cy + sin * outerR, 0.0F).setColor(r, g, b, a);
            buffer.addVertex(matrix, cx + cos * innerR, cy + sin * innerR, 0.0F).setColor(r, g, b, a);
        }
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        RenderSystem.disableBlend();
    }

    private static void drawFilledCircle(
            GuiGraphics graphics, int cx, int cy, float radius,
            float r, float g, float b, float a
    ) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        Matrix4f matrix = graphics.pose().last().pose();
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION_COLOR);
        buffer.addVertex(matrix, cx, cy, 0.0F).setColor(r, g, b, a);
        int segments = 32;
        for (int i = 0; i <= segments; i++) {
            double angle = (Math.PI * 2.0) * i / segments;
            buffer.addVertex(matrix, cx + (float) Math.cos(angle) * radius, cy + (float) Math.sin(angle) * radius, 0.0F)
                    .setColor(r, g, b, a);
        }
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        RenderSystem.disableBlend();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private record WheelSlice(int actionId, ItemStack icon, String translationKey, int accentColor) {
    }
}
