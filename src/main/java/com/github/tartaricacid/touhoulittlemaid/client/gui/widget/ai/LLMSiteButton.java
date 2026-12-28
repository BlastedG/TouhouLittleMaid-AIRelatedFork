package com.github.tartaricacid.touhoulittlemaid.client.gui.widget.ai;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.settings.AIChatSettingsLLMSiteScreen;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.SaveLLMSitePacket;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

public class LLMSiteButton extends Button {
    private static final ResourceLocation MISC = ResourceLocation.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "textures/gui/ai_chat/misc.png");

    private final LLMSite site;
    private final AIChatSettingsLLMSiteScreen parent;

    /**
     * 该站点当前是否可被这名玩家编辑。
     * <p>
     * 客户端侧站点（例如 Player2）由玩家本机执行请求，配置属于玩家自己，因此始终可改；
     * 服务端站点只有具备 OP 权限的玩家能改。
     */
    private final boolean canEdit;
    private final boolean canDelete;

    public LLMSiteButton(LLMSite site, AIChatSettingsLLMSiteScreen parent, int x, int y, int width) {
        super(x, y, width, 24, Component.empty(), b -> {
        }, DEFAULT_NARRATION);
        this.site = site;
        this.parent = parent;
        this.canEdit = site.clientSide() || !parent.hasInsufficientPermissions();
        this.canDelete = !parent.hasInsufficientPermissions();

        // 语言文件
        String nameKey = this.site.getNameKey();
        if (I18n.exists(nameKey)) {
            this.setMessage(Component.literal(I18n.get(nameKey)));
        } else {
            this.setMessage(Component.literal(this.site.id()));
        }
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xbf_090909, 0xbf_090909);
        if (this.isHoveredOrFocused()) {
            graphics.fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0x2f_F3EFE0, 0x2f_F3EFE0);
        }

        this.renderString(graphics, Minecraft.getInstance().font, 0xF3EFE0);

        RenderSystem.enableBlend();
        // 站点图标（左侧）
        graphics.blit(this.site.icon(), this.getX() + 6, this.getY() + 4, 0, 0, 16, 16, 16, 16);
        if (this.canEdit) {
            // 启用按钮（右侧）
            graphics.blit(MISC, this.getX() + this.width - 68, this.getY() + 4, this.site.enabled() ? 16 : 0, 0, 16, 16);
            // 编辑按钮（右侧）
            graphics.blit(MISC, this.getX() + this.width - 46, this.getY() + 4, 16, 16, 16, 16);
            if (this.canDelete) {
                // 删除按钮（最右侧）
                graphics.blit(MISC, this.getX() + this.width - 24, this.getY() + 4, 0, 16, 16, 16);
            }
        }
        RenderSystem.disableBlend();
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        // 服务端站点对无权限玩家只读：操作会被服务端静默忽略，不如直接不响应
        if (!this.canEdit) {
            return;
        }
        int right = this.getX() + this.width;

        // 启用按钮
        if (right - 72 <= mouseX && mouseX <= right - 48) {
            if (this.site.clientSide()) {
                // 客户端站点由玩家本机执行请求，开关属于本机配置，直接本地保存
                this.site.setEnabled(!this.site.enabled());
                this.parent.saveLocalLLMSite(this.site);
                this.parent.refreshList();
            } else {
                PacketDistributor.sendToServer(SaveLLMSitePacket.toggle(site.id(), !site.enabled()));
            }
            return;
        }

        // 编辑按钮
        if (right - 50 <= mouseX && mouseX <= right - 26) {
            parent.openLLMSiteEditor(site.id());
            return;
        }

        // 删除按钮（二次确认）
        if (this.canDelete && right - 28 <= mouseX && mouseX <= right - 4) {
            Minecraft mc = Minecraft.getInstance();
            Component title = Component.translatable("ai.touhou_little_maid.chat.settings.hub.delete_confirm", this.getMessage());
            mc.setScreen(new ConfirmScreen(yes -> {
                if (yes) {
                    PacketDistributor.sendToServer(SaveLLMSitePacket.delete(site.id()));
                }
                mc.setScreen(parent);
            }, title, Component.empty()));
        }
    }

    @Override
    public void renderString(GuiGraphics graphics, Font font, int color) {
        graphics.drawString(font, this.getMessage(), this.getX() + 28, this.getY() + (this.height - 8) / 2,
                this.site.enabled() ? 0xFF999999 : 0xFF444444, false);
    }
}
