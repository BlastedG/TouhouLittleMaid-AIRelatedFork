package com.github.tartaricacid.touhoulittlemaid.client.input;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidSelfTalkManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.STTCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.stt.STTConfig;
import com.github.tartaricacid.touhoulittlemaid.ai.service.stt.STTSite;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.util.MaidRayTraceHelper;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.apache.commons.lang3.StringUtils;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(value = Dist.CLIENT)
public class STTChatKey {
    public static final KeyMapping STT_CHAT_KEY = new KeyMapping("key.touhou_little_maid.stt_chat.desc",
            KeyConflictContext.IN_GAME,
            KeyModifier.NONE,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_X,
            "key.category.touhou_little_maid");

    private static boolean recording = false;
    private static int lockedMaidId = -1;
    private static String lockedMaidName = StringUtils.EMPTY;
    private static long recordingStartedAtMs = 0L;

    public static boolean isRecording() {
        return recording;
    }

    public static String getLockedMaidName() {
        return lockedMaidName;
    }

    public static long getRecordingStartedAtMs() {
        return recordingStartedAtMs;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!recording) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            clearRecordingState();
        }
    }

    @SubscribeEvent
    public static void onSttChatPress(InputEvent.Key event) {
        if (keyIsMatch(event)) {
            if (!AIConfig.LLM_ENABLED.get()) {
                return;
            }
            if (!AIConfig.STT_ENABLED.get()) {
                return;
            }
            LocalPlayer player = Minecraft.getInstance().player;
            if (player == null || player.isSpectator()) {
                clearRecordingState();
                return;
            }
            if (event.getAction() == GLFW.GLFW_RELEASE && recording) {
                STT_CHAT_KEY.consumeClick();
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(InitSounds.RECORDING_END.get(), 1f));
                EntityMaid target = resolveLockedOrNearestMaid(player);
                clearRecordingState();
                if (target != null) {
                    sttStop(target, player);
                }
                return;
            }
            if (!isInGame()) {
                return;
            }
            STT_CHAT_KEY.consumeClick();
            if (event.getAction() == GLFW.GLFW_PRESS && !recording) {
                EntityMaid target = findTargetMaid(player);
                if (target == null) {
                    int range = AIConfig.MAID_CAN_CHAT_DISTANCE.get();
                    player.sendSystemMessage(Component.translatable("ai.touhou_little_maid.chat.stt.no_maid_found", range));
                    return;
                }
                if (sttStart(target, player)) {
                    recording = true;
                    lockedMaidId = target.getId();
                    lockedMaidName = MaidSelfTalkManager.resolveMaidName(target);
                    recordingStartedAtMs = System.currentTimeMillis();
                    Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(InitSounds.RECORDING_START.get(), 1f));
                }
            }
        }
    }

    @SuppressWarnings("removal")
    private static boolean keyIsMatch(InputEvent.Key event) {
        return STT_CHAT_KEY.matches(event.getKey(), event.getScanCode())
               && STT_CHAT_KEY.getKeyModifier().equals(KeyModifier.getActiveModifier());
    }

    @Nullable
    private static EntityMaid resolveLockedOrNearestMaid(LocalPlayer player) {
        if (lockedMaidId >= 0) {
            Entity entity = player.level.getEntity(lockedMaidId);
            if (entity instanceof EntityMaid maid && maid.isAlive() && maid.isOwnedBy(player)) {
                return maid;
            }
        }
        return findTargetMaid(player);
    }

    @Nullable
    private static EntityMaid findTargetMaid(LocalPlayer player) {
        int range = AIConfig.MAID_CAN_CHAT_DISTANCE.get();
        // Prefer an owned maid the player is actively looking at within chat range
        Optional<EntityMaid> lookedAt = MaidRayTraceHelper.rayTraceMaid(player, range);
        if (lookedAt.isPresent()) {
            return lookedAt.get();
        }
        Level level = player.level;
        AABB aabb = player.getBoundingBox().inflate(range);
        List<EntityMaid> maids = level.getEntitiesOfClass(EntityMaid.class, aabb, maid -> maid.isOwnedBy(player) && maid.isAlive());
        maids.sort(Comparator.comparingDouble(maid -> maid.distanceToSqr(player)));
        return maids.isEmpty() ? null : maids.get(0);
    }

    private static void clearRecordingState() {
        recording = false;
        lockedMaidId = -1;
        lockedMaidName = StringUtils.EMPTY;
        recordingStartedAtMs = 0L;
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

    private static boolean sttStart(EntityMaid maid, LocalPlayer player) {
        STTSite sttSite = AvailableSites.getSTTSite(AIConfig.STT_TYPE.get().getName());
        if (sttSite == null || !sttSite.enabled()) {
            player.sendSystemMessage(Component.translatable("ai.touhou_little_maid.chat.stt.empty"));
            return false;
        }
        tryToStart(maid, player, sttSite);
        return true;
    }

    private static void tryToStart(EntityMaid maid, LocalPlayer player, STTSite sttSite) {
        STTConfig config = new STTConfig();
        STTCallback callback = new STTCallback(player, maid);
        sttSite.client().startRecord(config, callback);
    }

    private static void sttStop(EntityMaid maid, LocalPlayer player) {
        STTSite sttSite = AvailableSites.getSTTSite(AIConfig.STT_TYPE.get().getName());
        if (sttSite != null && sttSite.enabled()) {
            STTConfig config = new STTConfig();
            STTCallback callback = new STTCallback(player, maid);
            sttSite.client().stopRecord(config, callback);
        }
    }
}
