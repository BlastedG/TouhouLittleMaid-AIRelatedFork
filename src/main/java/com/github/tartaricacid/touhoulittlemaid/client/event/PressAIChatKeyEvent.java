package com.github.tartaricacid.touhoulittlemaid.client.event;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.AIChatScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.HistoryAIChatScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.MemoryJournalScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.SettingEditScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.editor.LLMSiteEditorScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.editor.STTSiteEditorScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.editor.TTSSiteEditorScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.ai.settings.AIChatSettingsHubScreen;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.MaidAIChatStatePacket;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.OpenMaidAIChatPacket;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.settings.KeyModifier;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(value = Dist.CLIENT)
public class PressAIChatKeyEvent {
    private static final int HEARTBEAT_INTERVAL_TICKS = 20 * 60;
    private static boolean aiChatFlowOpen = false;
    private static int heartbeatTicks = 0;

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            aiChatFlowOpen = false;
            heartbeatTicks = 0;
            return;
        }

        Screen screen = mc.screen;
        if (screen instanceof AIChatScreen) {
            if (!aiChatFlowOpen) {
                aiChatFlowOpen = true;
                heartbeatTicks = 0;
                PacketDistributor.sendToServer(new MaidAIChatStatePacket(true));
            } else if (++heartbeatTicks >= HEARTBEAT_INTERVAL_TICKS) {
                heartbeatTicks = 0;
                PacketDistributor.sendToServer(new MaidAIChatStatePacket(true));
            }
            return;
        }

        if (!aiChatFlowOpen) {
            return;
        }

        if (isAIChatSubScreen(screen)) {
            if (++heartbeatTicks >= HEARTBEAT_INTERVAL_TICKS) {
                heartbeatTicks = 0;
                PacketDistributor.sendToServer(new MaidAIChatStatePacket(true));
            }
        } else {
            aiChatFlowOpen = false;
            heartbeatTicks = 0;
            PacketDistributor.sendToServer(new MaidAIChatStatePacket(false));
        }
    }

    private static boolean isAIChatSubScreen(@Nullable Screen screen) {
        return screen instanceof HistoryAIChatScreen
                || screen instanceof MemoryJournalScreen
                || screen instanceof SettingEditScreen
                || screen instanceof AIChatSettingsHubScreen
                || screen instanceof LLMSiteEditorScreen
                || screen instanceof TTSSiteEditorScreen
                || screen instanceof STTSiteEditorScreen
                || screen instanceof ConfirmScreen;
    }

    @SubscribeEvent
    public static void onOpenConfig(InputEvent.Key event) {
        if (isInGame() && AIConfig.LLM_ENABLED.get() && keyIsMatch(event)) {
            EntityMaid maid = maidCheck();
            if (maid == null) {
                return;
            }
            Minecraft.getInstance().options.keyChat.consumeClick();
            // 先通过服务端鉴权，然后发送同步信息后再打开客户端界面
            PacketDistributor.sendToServer(new OpenMaidAIChatPacket(maid));
        }
    }

    @SuppressWarnings("removal")
    private static boolean keyIsMatch(InputEvent.Key event) {
        KeyMapping keyChat = Minecraft.getInstance().options.keyChat;
        return event.getAction() == GLFW.GLFW_PRESS
               && keyChat.matches(event.getKey(), event.getScanCode())
               && keyChat.getKeyModifier().equals(KeyModifier.getActiveModifier());
    }

    @Nullable
    private static EntityMaid maidCheck() {
        // 玩家不为空或者观察者模式
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || player.isSpectator()) {
            return null;
        }
        // 当前鼠标指向了特定的女仆
        Minecraft mc = Minecraft.getInstance();
        HitResult hitResult = mc.hitResult;
        if (!(hitResult instanceof EntityHitResult entityHitResult)) {
            return null;
        }
        if (!(entityHitResult.getEntity() instanceof EntityMaid maid)) {
            return null;
        }
        if (!maid.isOwnedBy(player)) {
            return null;
        }
        return maid;
    }

    private static boolean isInGame() {
        Minecraft mc = Minecraft.getInstance();
        // 不能是加载界面
        if (mc.getOverlay() != null) {
            return false;
        }
        // 不能打开任何 GUI
        if (mc.screen != null) {
            return false;
        }
        // 当前窗口捕获鼠标操作
        if (!mc.mouseHandler.isMouseGrabbed()) {
            return false;
        }
        // 选择了当前窗口
        return mc.isWindowActive();
    }
}
