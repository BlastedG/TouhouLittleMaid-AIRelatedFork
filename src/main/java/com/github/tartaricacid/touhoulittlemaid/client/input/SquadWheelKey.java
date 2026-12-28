package com.github.tartaricacid.touhoulittlemaid.client.input;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.SquadWheelScreen;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.SquadCommandPackage;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;

@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(value = Dist.CLIENT)
public class SquadWheelKey {
    private static final double TARGET_RAYCAST_RANGE = 32.0;

    public static final KeyMapping SQUAD_WHEEL_KEY = new KeyMapping(
            "key.touhou_little_maid.squad_wheel.desc",
            KeyConflictContext.IN_GAME,
            KeyModifier.NONE,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_G,
            "key.category.touhou_little_maid"
    );

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        if (event.getAction() != GLFW.GLFW_PRESS || !keyIsMatch(event)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator() || !isInGame(mc)) {
            return;
        }
        SQUAD_WHEEL_KEY.consumeClick();

        LivingEntity lookedTarget = raycastLivingEntity(player, TARGET_RAYCAST_RANGE);
        EntityMaid lookedOwnedMaid = null;
        LivingEntity focusTarget = null;
        if (lookedTarget instanceof EntityMaid maid && maid.isOwnedBy(player)) {
            lookedOwnedMaid = maid;
        } else if (lookedTarget != null) {
            focusTarget = lookedTarget;
        }

        PacketDistributor.sendToServer(SquadCommandPackage.simple(SquadCommandPackage.ACTION_SYNC));
        mc.setScreen(new SquadWheelScreen(focusTarget, lookedOwnedMaid));
    }

    @SuppressWarnings("removal")
    private static boolean keyIsMatch(InputEvent.Key event) {
        return SQUAD_WHEEL_KEY.matches(event.getKey(), event.getScanCode())
               && SQUAD_WHEEL_KEY.getKeyModifier().equals(KeyModifier.getActiveModifier());
    }

    private static boolean isInGame(Minecraft mc) {
        if (mc.getOverlay() != null) {
            return false;
        }
        if (mc.screen != null) {
            return false;
        }
        if (!mc.mouseHandler.isMouseGrabbed()) {
            return false;
        }
        return mc.isWindowActive();
    }

    @Nullable
    private static LivingEntity raycastLivingEntity(LocalPlayer player, double maxRange) {
        Vec3 eyePos = player.getEyePosition(1.0F);
        Vec3 lookVec = player.getViewVector(1.0F);
        Vec3 endPos = eyePos.add(lookVec.scale(maxRange));
        AABB searchBox = player.getBoundingBox().expandTowards(lookVec.scale(maxRange)).inflate(1.0);
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(
                player,
                eyePos,
                endPos,
                searchBox,
                e -> e instanceof LivingEntity living && living.isAlive() && !living.isSpectator() && e != player,
                maxRange * maxRange
        );
        if (hit != null && hit.getEntity() instanceof LivingEntity living && player.hasLineOfSight(living)) {
            return living;
        }
        return null;
    }
}
