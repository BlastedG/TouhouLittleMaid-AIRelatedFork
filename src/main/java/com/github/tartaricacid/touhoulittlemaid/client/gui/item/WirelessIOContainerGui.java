package com.github.tartaricacid.touhoulittlemaid.client.gui.item;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.FlatColorButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.TouhouImageButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.WirelessIOButton;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.other.WirelessIOContainer;
import com.github.tartaricacid.touhoulittlemaid.item.ItemWirelessIO;
import com.github.tartaricacid.touhoulittlemaid.network.message.WirelessIOChannelPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.WirelessIOGuiPackage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;

import java.util.ArrayList;
import java.util.List;

@IPNIgnore
public class WirelessIOContainerGui extends AbstractContainerScreen<WirelessIOContainer> {
    private static final ResourceLocation MAIN = ResourceLocation.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "textures/gui/wireless_io.png");
    private final int activeChannel;
    private boolean isMaidToChest;
    private boolean isBlacklist;

    public WirelessIOContainerGui(WirelessIOContainer container, Inventory inv, Component titleIn) {
        super(container, inv, titleIn);
        ItemStack stack = container.getWirelessIO();
        this.activeChannel = ItemWirelessIO.getActiveChannel(stack);
        this.isMaidToChest = ItemWirelessIO.isMaidToChest(stack, activeChannel);
        this.isBlacklist = ItemWirelessIO.isBlacklist(stack, activeChannel);
    }

    @Override
    protected void init() {
        super.init();
        this.topPos = Math.min(Math.max(this.topPos, 36), Math.max(0, this.height - this.imageHeight));
        this.clearWidgets();

        ItemStack stack = menu.getWirelessIO();

        // Channel selector bar above the GUI panel
        int barY = topPos - 18;
        for (int ch = 0; ch < ItemWirelessIO.MAX_CHANNELS; ch++) {
            final int channelIndex = ch;
            BlockPos chPos = ItemWirelessIO.getBindingPos(stack, ch);
            boolean isActive = ch == this.activeChannel;
            boolean isBound = chPos != null;

            String labelText = (isBound ? "●" : "") + "#" + (ch + 1);
            Component label = Component.literal(labelText).withStyle(
                    isActive ? ChatFormatting.YELLOW : (isBound ? ChatFormatting.GREEN : ChatFormatting.GRAY)
            );
            FlatColorButton chButton = new FlatColorButton(leftPos + 4 + ch * 29, barY, 27, 16, label, b -> {
                if (channelIndex != this.activeChannel) {
                    PacketDistributor.sendToServer(new WirelessIOChannelPackage(WirelessIOChannelPackage.ACTION_SELECT, channelIndex));
                }
            });
            chButton.setSelect(isActive);
            chButton.setTooltips(buildChannelTooltip(stack, ch, isActive));
            addRenderableWidget(chButton);
        }

        BlockPos activePos = ItemWirelessIO.getBindingPos(stack, this.activeChannel);
        FlatColorButton unbindButton = new FlatColorButton(
                leftPos + 122, barY, 50, 16,
                Component.translatable("gui.touhou_little_maid.wireless_io.unbind")
                        .withStyle(activePos != null ? ChatFormatting.RED : ChatFormatting.DARK_GRAY),
                b -> {
                    if (ItemWirelessIO.getBindingPos(menu.getWirelessIO(), this.activeChannel) != null) {
                        PacketDistributor.sendToServer(new WirelessIOChannelPackage(WirelessIOChannelPackage.ACTION_CLEAR_BINDING, this.activeChannel));
                    }
                }
        );
        unbindButton.active = activePos != null;
        unbindButton.setTooltips("gui.touhou_little_maid.wireless_io.unbind.tip");
        addRenderableWidget(unbindButton);

        WirelessIOButton ioModeToggle = new WirelessIOButton(leftPos + 23, topPos + 34, 18, 18, isMaidToChest,
                (x, y) -> {
                    isMaidToChest = !isMaidToChest;
                    ItemWirelessIO.setMode(menu.getWirelessIO(), this.activeChannel, isMaidToChest);
                    PacketDistributor.sendToServer(new WirelessIOGuiPackage(isMaidToChest, isBlacklist));
                    this.refreshChannelTooltips();
                }, (m, x, y) -> m.renderTooltip(font, Component.translatable("gui.touhou_little_maid.wireless_io.io_mode"), x, y));

        ioModeToggle.initTextureValues(194, 32, -18, 18, MAIN);
        WirelessIOButton filterModeToggle = new WirelessIOButton(leftPos + 136, topPos + 26, 16, 16, isBlacklist,
                (x, y) -> {
                    isBlacklist = !isBlacklist;
                    ItemWirelessIO.setFilterMode(menu.getWirelessIO(), this.activeChannel, isBlacklist);
                    PacketDistributor.sendToServer(new WirelessIOGuiPackage(isMaidToChest, isBlacklist));
                    this.refreshChannelTooltips();
                }, (m, x, y) -> m.renderTooltip(font, Component.translatable("gui.touhou_little_maid.wireless_io.filter_mode"), x, y));
        filterModeToggle.initTextureValues(176, 0, 16, 16, MAIN);

        TouhouImageButton configButton = new TouhouImageButton(leftPos + 136, topPos + 44, 16, 16, 208, 0, 16,
                MAIN, 256, 256, buttons -> getMinecraft().setScreen(new WirelessIOConfigSlotGui(menu.getWirelessIO())));
        configButton.setTooltip(Tooltip.create(Component.translatable("gui.touhou_little_maid.wireless_io.config_slot")));

        addRenderableWidget(filterModeToggle);
        addRenderableWidget(configButton);
        addRenderableWidget(ioModeToggle);
    }

    private List<Component> buildChannelTooltip(ItemStack stack, int ch, boolean isActive) {
        List<Component> lines = new ArrayList<>();
        Component header = isActive
                ? Component.translatable("gui.touhou_little_maid.wireless_io.channel_active", ch + 1).withStyle(ChatFormatting.YELLOW)
                : Component.translatable("gui.touhou_little_maid.wireless_io.channel", ch + 1).withStyle(ChatFormatting.WHITE);
        lines.add(header);

        BlockPos pos = ItemWirelessIO.getBindingPos(stack, ch);
        if (pos != null) {
            lines.add(Component.translatable("tooltips.touhou_little_maid.wireless_io.binding_pos.has",
                    pos.getX(), pos.getY(), pos.getZ()).withStyle(ChatFormatting.GREEN));
        } else {
            lines.add(Component.translatable("tooltips.touhou_little_maid.wireless_io.binding_pos.none").withStyle(ChatFormatting.GRAY));
        }
        Component dir = Component.translatable(ItemWirelessIO.isMaidToChest(stack, ch)
                ? "tooltips.touhou_little_maid.wireless_io.io_mode.input"
                : "tooltips.touhou_little_maid.wireless_io.io_mode.output");
        Component filter = Component.translatable(ItemWirelessIO.isBlacklist(stack, ch)
                ? "tooltips.touhou_little_maid.wireless_io.filter_mode.blacklist"
                : "tooltips.touhou_little_maid.wireless_io.filter_mode.whitelist");
        lines.add(dir.copy().append(" | ").append(filter).withStyle(ChatFormatting.AQUA));
        return lines;
    }

    private void refreshChannelTooltips() {
        ItemStack stack = menu.getWirelessIO();
        int idx = 0;
        for (var widget : this.renderables) {
            if (widget instanceof FlatColorButton button && idx < ItemWirelessIO.MAX_CHANNELS) {
                button.setTooltips(buildChannelTooltip(stack, idx, idx == this.activeChannel));
                idx++;
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        super.render(graphics, mouseX, mouseY, partialTicks);
        this.renderTooltip(graphics, mouseX, mouseY);
        for (var widget : this.renderables) {
            if (widget instanceof FlatColorButton button) {
                button.renderToolTip(graphics, this, mouseX, mouseY);
            }
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTicks, int x, int y) {
        super.renderTransparentBackground(graphics);
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, MAIN);
        graphics.blit(MAIN, leftPos, topPos, 0, 0, imageWidth, imageHeight);
        if (isBlacklist) {
            graphics.blit(MAIN, leftPos + 61, topPos + 15, 0, 166, 54, 55);
        }

        // Highlight active channel tab outline
        int activeX = leftPos + 4 + this.activeChannel * 29;
        int barY = topPos - 18;
        graphics.renderOutline(activeX - 1, barY - 1, 29, 18, 0xFFFFD85A);

        // Status strip showing active channel binding and direction
        int stripY = topPos - 33;
        graphics.fill(leftPos + 4, stripY, leftPos + imageWidth - 4, stripY + 13, 0xCC181822);
        graphics.renderOutline(leftPos + 4, stripY, imageWidth - 8, 13, 0xFF4B4B5E);

        BlockPos pos = ItemWirelessIO.getBindingPos(menu.getWirelessIO(), this.activeChannel);
        Component dir = Component.translatable(this.isMaidToChest
                ? "tooltips.touhou_little_maid.wireless_io.io_mode.input"
                : "tooltips.touhou_little_maid.wireless_io.io_mode.output");
        Component status;
        int color;
        if (pos != null) {
            status = Component.translatable("gui.touhou_little_maid.wireless_io.status_bound",
                    this.activeChannel + 1, pos.getX(), pos.getY(), pos.getZ(), dir);
            color = 0x99FFAA;
        } else {
            status = Component.translatable("gui.touhou_little_maid.wireless_io.status_unbound",
                    this.activeChannel + 1, dir);
            color = 0xCCCCCC;
        }
        graphics.drawCenteredString(this.font, status, leftPos + imageWidth / 2, stripY + 3, color);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int x, int y) {
    }
}
