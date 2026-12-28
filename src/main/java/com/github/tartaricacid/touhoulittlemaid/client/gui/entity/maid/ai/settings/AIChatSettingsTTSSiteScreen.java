package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.settings;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSSite;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.editor.TTSSiteEditorScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.ai.TTSSiteButton;
import com.github.tartaricacid.touhoulittlemaid.util.Rectangle;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * TTS 站点列表标签页，支持编辑站点配置
 */
public class AIChatSettingsTTSSiteScreen extends AIChatSettingsHubScreen {
    private static final int ROW_HEIGHT = 26;

    public AIChatSettingsTTSSiteScreen(@Nullable Screen parent, SharedState state, boolean insufficientPermissions) {
        super(parent, state, insufficientPermissions);
        this.listScrollOffset = state.ttsListScrollOffset;
    }

    @Override
    protected Type getType() {
        return Type.TTS_SITE;
    }

    /**
     * 保存一个 {@code client_side} 站点到玩家本机配置。
     * <p>
     * 与 LLM 站点同理：这类站点由玩家本机合成语音，配置属于本机，
     * 因此不走服务端数据包、不需要 OP 权限。
     * <p>
     * 只更新单个条目，不能整体覆盖：客户端的 TTS 站点表里还含有服务端同步来的站点。
     */
    public void saveLocalTTSSite(TTSSite site) {
        this.state.ttsSites.put(site.id(), site);
        AvailableSites.TTS_SITES.put(site.id(), site);
        AvailableSites.saveTTSSitesOnly();
    }

    /**
     * 重新构建列表控件。用于本机改动后立即刷新显示（{@code init} 为 protected，同包外无法调用）。
     */
    public void refreshList() {
        this.init();
    }

    @Override
    protected void initContent() {
        int contentX = this.getContentX();
        int contentWidth = this.getContentWidth();
        this.listArea = new Rectangle(contentX, this.getContentY(), contentWidth, this.getFooterTop() - this.getContentY() - 8);

        List<TTSSite> sites = new ArrayList<>(this.state.ttsSites.values());
        int visibleCount = this.getVisibleListCount(ROW_HEIGHT);
        int maxOffset = Math.max(0, sites.size() - visibleCount);
        if (this.listScrollOffset > maxOffset) {
            this.listScrollOffset = maxOffset;
        }

        int endIndex = Math.min(sites.size(), this.listScrollOffset + visibleCount);
        for (int i = this.listScrollOffset; i < endIndex; i++) {
            int rowY = (int) this.listArea.y + (i - this.listScrollOffset) * ROW_HEIGHT;
            this.addRenderableWidget(new TTSSiteButton(sites.get(i), this, contentX, rowY, contentWidth));
        }
    }

    @Override
    protected void persistTransientState() {
        this.state.ttsListScrollOffset = this.listScrollOffset;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        this.renderListScrollbar(graphics, this.state.ttsSites.size(), this.getVisibleListCount(ROW_HEIGHT));
        this.renderInsufficientPermissions(graphics);
    }

    public void openTTSSiteEditor(String siteId) {
        TTSSite site = this.state.ttsSites.get(siteId);
        if (site == null || this.minecraft == null) {
            return;
        }
        this.minecraft.setScreen(new TTSSiteEditorScreen(this, site));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalDelta, double verticalDelta) {
        if (this.handleListScroll(mouseX, mouseY, verticalDelta, this.state.ttsSites.size(), this.getVisibleListCount(ROW_HEIGHT))) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalDelta, verticalDelta);
    }
}
