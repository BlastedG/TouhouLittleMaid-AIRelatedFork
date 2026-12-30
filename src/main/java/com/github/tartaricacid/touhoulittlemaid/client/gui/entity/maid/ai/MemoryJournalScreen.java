package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatData;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.FlatColorButton;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.SaveMaidMemoriesPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Objects;

public class MemoryJournalScreen extends Screen {
    private static final int PANEL_WIDTH = 340;
    private static final int HEADER_HEIGHT = 28;
    private static final int FOOTER_HEIGHT = 60;
    private static final int ROW_HEIGHT = 22;
    private static final int ROW_PADDING = 6;
    private static final int DELETE_BTN_WIDTH = 18;
    private static final int DELETE_BTN_HEIGHT = 16;

    private final @Nullable Screen parent;
    private final EntityMaid maid;
    private final List<String> memories;

    private EditBox inputBox;
    private FlatColorButton submitButton;
    private FlatColorButton clearButton;

    private int scrollOffset = 0;
    private int selectedIndex = -1;

    private int panelLeft;
    private int panelTop;
    private int panelBottom;
    private int listTop;
    private int listBottom;
    private int visibleRows;

    public MemoryJournalScreen(@Nullable Screen parent, EntityMaid maid) {
        super(Component.literal("Maid Memory Journal Screen"));
        this.parent = parent;
        this.maid = maid;
        this.memories = maid.getAiChatManager().getPinnedMemories();
    }

    @Override
    protected void init() {
        String currentInput = this.inputBox != null ? this.inputBox.getValue() : StringUtils.EMPTY;
        boolean inputFocused = this.inputBox != null && this.inputBox.isFocused();
        this.clearWidgets();

        this.panelLeft = (this.width - PANEL_WIDTH) / 2;
        this.panelTop = 18;
        this.panelBottom = this.height - 18;
        this.listTop = this.panelTop + HEADER_HEIGHT;
        this.listBottom = Math.max(this.listTop + ROW_HEIGHT, this.panelBottom - FOOTER_HEIGHT);
        this.visibleRows = Math.max(1, (this.listBottom - this.listTop) / ROW_HEIGHT);

        int maxOffset = Math.max(0, this.memories.size() - this.visibleRows);
        this.scrollOffset = Math.max(0, Math.min(this.scrollOffset, maxOffset));
        if (this.selectedIndex >= this.memories.size()) {
            this.selectedIndex = -1;
        }

        int endIndex = Math.min(this.memories.size(), this.scrollOffset + this.visibleRows);
        for (int i = this.scrollOffset; i < endIndex; i++) {
            int rowIndex = i;
            int rowY = this.listTop + (i - this.scrollOffset) * ROW_HEIGHT;
            int delX = this.panelLeft + PANEL_WIDTH - DELETE_BTN_WIDTH - 10;
            int delY = rowY + (ROW_HEIGHT - DELETE_BTN_HEIGHT) / 2;
            this.addRenderableWidget(new FlatColorButton(delX, delY, DELETE_BTN_WIDTH, DELETE_BTN_HEIGHT,
                    Component.literal("✕"), b -> this.deleteMemory(rowIndex)));
        }

        int inputY = this.listBottom + 6;
        int submitWidth = 56;
        int inputWidth = PANEL_WIDTH - submitWidth - 16;
        this.inputBox = this.addRenderableWidget(new EditBox(this.font, this.panelLeft + 6, inputY,
                inputWidth, 18, Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.input_hint")));
        this.inputBox.setMaxLength(MaidAIChatData.MAX_MEMORY_LENGTH);
        this.inputBox.setValue(currentInput);
        this.inputBox.setHint(Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.input_hint")
                .withStyle(ChatFormatting.DARK_GRAY));

        Component submitLabel = this.selectedIndex >= 0
                ? Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.save")
                : Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.add");
        this.submitButton = this.addRenderableWidget(new FlatColorButton(this.panelLeft + 10 + inputWidth, inputY - 1,
                submitWidth, 20, submitLabel, b -> this.submitInput()));
        this.updateSubmitState();

        int footerBtnY = inputY + 26;
        MutableComponent clearLabel = Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.clear");
        MutableComponent clearConfirm = Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.clear.confirm");
        this.clearButton = this.addRenderableWidget(new FlatColorButton(this.panelLeft + 6, footerBtnY,
                110, 20, clearLabel, b -> this.getMinecraft().setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                this.memories.clear();
                this.selectedIndex = -1;
                this.inputBox.setValue(StringUtils.EMPTY);
                this.syncToServer();
            }
            this.getMinecraft().setScreen(this);
        }, clearLabel, clearConfirm))));
        this.clearButton.active = !this.memories.isEmpty();

        this.addRenderableWidget(new FlatColorButton(this.panelLeft + PANEL_WIDTH - 86, footerBtnY,
                80, 20, CommonComponents.GUI_BACK, b -> this.onClose()));

        if (inputFocused) {
            this.setFocused(this.inputBox);
        }
    }

    private void updateSubmitState() {
        if (this.submitButton == null) {
            return;
        }
        boolean canEdit = this.selectedIndex >= 0 || this.memories.size() < MaidAIChatData.MAX_PINNED_MEMORIES;
        this.submitButton.active = canEdit;
    }

    private void submitInput() {
        String normalized = MaidAIChatData.normalizeMemoryEntry(this.inputBox.getValue());
        if (StringUtils.isBlank(normalized)) {
            return;
        }
        if (this.selectedIndex >= 0 && this.selectedIndex < this.memories.size()) {
            this.memories.set(this.selectedIndex, normalized);
            this.selectedIndex = -1;
        } else if (this.memories.size() < MaidAIChatData.MAX_PINNED_MEMORIES) {
            boolean duplicate = this.memories.stream().anyMatch(m -> m.equalsIgnoreCase(normalized));
            if (duplicate) {
                return;
            }
            this.memories.add(normalized);
            this.scrollOffset = Math.max(0, this.memories.size() - this.visibleRows);
        } else {
            return;
        }
        this.inputBox.setValue(StringUtils.EMPTY);
        this.syncToServer();
        this.init();
    }

    private void deleteMemory(int index) {
        if (index < 0 || index >= this.memories.size()) {
            return;
        }
        this.memories.remove(index);
        if (this.selectedIndex == index) {
            this.selectedIndex = -1;
            this.inputBox.setValue(StringUtils.EMPTY);
        } else if (this.selectedIndex > index) {
            this.selectedIndex--;
        }
        this.syncToServer();
        this.init();
    }

    private void syncToServer() {
        this.maid.getAiChatManager().setPinnedMemories(this.memories);
        PacketDistributor.sendToServer(new SaveMaidMemoriesPacket(this.maid.getId(), this.memories));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        super.renderBackground(graphics, mouseX, mouseY, partialTicks);

        graphics.fill(this.panelLeft, this.panelTop, this.panelLeft + PANEL_WIDTH, this.panelBottom, 0xCC111111);
        graphics.fill(this.panelLeft, this.panelTop, this.panelLeft + PANEL_WIDTH, this.panelTop + 1, 0x66FFFFFF);
        graphics.fill(this.panelLeft, this.panelBottom - 1, this.panelLeft + PANEL_WIDTH, this.panelBottom, 0x66FFFFFF);

        Component title = Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.title",
                this.memories.size(), MaidAIChatData.MAX_PINNED_MEMORIES);
        graphics.drawCenteredString(this.font, title, this.panelLeft + PANEL_WIDTH / 2, this.panelTop + 10, 0xFFFFFF);

        int listLeft = this.panelLeft + 4;
        int listRight = this.panelLeft + PANEL_WIDTH - 4;
        graphics.fill(listLeft, this.listTop, listRight, this.listBottom, 0xAA0A0A0A);

        Component hoveredFullText = null;
        if (this.memories.isEmpty()) {
            Component empty = Component.translatable("gui.touhou_little_maid.button.maid_ai_chat_config.memory_journal.empty");
            graphics.drawCenteredString(this.font, empty, this.panelLeft + PANEL_WIDTH / 2,
                    this.listTop + Math.max(8, (this.listBottom - this.listTop - 8) / 2), 0xAAAAAA);
        } else {
            int endIndex = Math.min(this.memories.size(), this.scrollOffset + this.visibleRows);
            int textMaxWidth = PANEL_WIDTH - DELETE_BTN_WIDTH - 28;
            for (int i = this.scrollOffset; i < endIndex; i++) {
                int rowY = this.listTop + (i - this.scrollOffset) * ROW_HEIGHT;
                boolean hovered = mouseX >= listLeft && mouseX < listRight - DELETE_BTN_WIDTH - 6
                                  && mouseY >= rowY && mouseY < rowY + ROW_HEIGHT;
                boolean selected = i == this.selectedIndex;
                if (selected) {
                    graphics.fill(listLeft + 1, rowY + 1, listRight - 6, rowY + ROW_HEIGHT - 1, 0x4455FF55);
                } else if (hovered) {
                    graphics.fill(listLeft + 1, rowY + 1, listRight - 6, rowY + ROW_HEIGHT - 1, 0x33FFFFFF);
                }
                String full = "[%d] %s".formatted(i + 1, this.memories.get(i));
                String display = this.trimToWidth(full, textMaxWidth);
                int textColor = selected ? 0x55FF55 : 0xEFEFEF;
                graphics.drawString(this.font, display, listLeft + ROW_PADDING, rowY + (ROW_HEIGHT - 8) / 2, textColor, false);

                if (hovered && !display.equals(full)) {
                    hoveredFullText = Component.literal(full);
                }
            }

            if (this.memories.size() > this.visibleRows) {
                int trackHeight = this.listBottom - this.listTop - 4;
                int thumbHeight = Math.max(12, this.visibleRows * trackHeight / this.memories.size());
                int scrollRange = Math.max(1, this.memories.size() - this.visibleRows);
                int thumbOffset = (trackHeight - thumbHeight) * this.scrollOffset / scrollRange;
                int barX = listRight - 4;
                graphics.fill(barX, this.listTop + 2 + thumbOffset, barX + 2, this.listTop + 2 + thumbOffset + thumbHeight, 0xFF55FF55);
            }
        }

        for (Renderable renderable : this.renderables) {
            renderable.render(graphics, mouseX, mouseY, partialTicks);
        }
        if (hoveredFullText != null) {
            graphics.renderTooltip(this.font, this.font.split(hoveredFullText, PANEL_WIDTH - 24), mouseX, mouseY);
        }
    }

    private String trimToWidth(String text, int maxWidth) {
        if (maxWidth <= 0 || this.font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int trimWidth = Math.max(1, maxWidth - this.font.width(ellipsis));
        return this.font.plainSubstrByWidth(text, trimWidth) + ellipsis;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && !this.memories.isEmpty()) {
            int listLeft = this.panelLeft + 4;
            int clickableRight = this.panelLeft + PANEL_WIDTH - DELETE_BTN_WIDTH - 14;
            if (mouseX >= listLeft && mouseX < clickableRight && mouseY >= this.listTop && mouseY < this.listBottom) {
                int clickedIndex = this.scrollOffset + (int) ((mouseY - this.listTop) / ROW_HEIGHT);
                if (clickedIndex >= 0 && clickedIndex < this.memories.size()) {
                    if (this.selectedIndex == clickedIndex) {
                        this.selectedIndex = -1;
                        this.inputBox.setValue(StringUtils.EMPTY);
                    } else {
                        this.selectedIndex = clickedIndex;
                        this.inputBox.setValue(this.memories.get(clickedIndex));
                        this.setFocused(this.inputBox);
                    }
                    this.init();
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (this.memories.size() > this.visibleRows
            && mouseX >= this.panelLeft && mouseX < this.panelLeft + PANEL_WIDTH
            && mouseY >= this.listTop && mouseY < this.listBottom) {
            int maxOffset = Math.max(0, this.memories.size() - this.visibleRows);
            if (scrollY < 0 && this.scrollOffset < maxOffset) {
                this.scrollOffset++;
                this.init();
                return true;
            }
            if (scrollY > 0 && this.scrollOffset > 0) {
                this.scrollOffset--;
                this.init();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER && this.inputBox != null && this.inputBox.isFocused()) {
            this.submitInput();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            Screen screen = Objects.requireNonNullElseGet(this.parent, () -> new AIChatScreen(this.maid));
            this.minecraft.setScreen(screen);
        }
    }
}

