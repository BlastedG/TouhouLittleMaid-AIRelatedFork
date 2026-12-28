package com.github.tartaricacid.touhoulittlemaid.client.event;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemKappaCompass;
import com.github.tartaricacid.touhoulittlemaid.util.RenderHelper;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.List;

@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = TouhouLittleMaid.MOD_ID, value = Dist.CLIENT)
public class CompassRenderEvent {
    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) {
                return;
            }
            ItemStack stack = mc.player.getMainHandItem();
            if (stack.getItem() != InitItems.KAPPA_COMPASS.get()) {
                stack = mc.player.getOffhandItem();
                if (stack.getItem() != InitItems.KAPPA_COMPASS.get()) {
                    return;
                }
            }
            if (!ItemKappaCompass.hasKappaCompassData(stack)) {
                return;
            }
            ResourceLocation dimension = ItemKappaCompass.getDimension(stack);
            if (dimension != null && !mc.player.level.dimension().location().equals(dimension)) {
                return;
            }

            Vec3 camera = event.getCamera().getPosition().reverse();
            PoseStack poseStack = event.getPoseStack();
            poseStack.pushPose();
            poseStack.translate(0, 1, 0);

            if (ItemKappaCompass.isWaypointMode(stack)) {
                renderWaypoints(poseStack, mc, camera, ItemKappaCompass.getWaypoints(stack), ItemKappaCompass.isWaypointRandom(stack));
                poseStack.popPose();
                return;
            }

            BlockPos workPos = ItemKappaCompass.getPoint(Activity.WORK, stack);
            if (workPos != null) {
                Vec3 centerPos = camera.add(workPos.getX() + 0.5, workPos.getY() + 0.5, workPos.getZ() + 0.5);
                double radius = MaidConfig.MAID_WORK_RANGE.get() + 0.1;
                VertexConsumer buffer = mc.renderBuffers().bufferSource().getBuffer(RenderType.LINES);
                RenderHelper.renderCylinder(poseStack, buffer, centerPos, radius, 16, 1.0F, 0, 0);
                Vec3 textPos = new Vec3(workPos.getX() + 0.5, workPos.getY() + 2, workPos.getZ() + 0.5);
                String text = I18n.get("message.touhou_little_maid.kappa_compass.work_area");
                RenderHelper.renderFloatingText(poseStack, text, textPos.x, textPos.y, textPos.z, 0xff1111, 0.15f, true, -5, false);
                RenderHelper.renderFloatingText(poseStack, "▼", textPos.x, textPos.y, textPos.z, 0xff1111, 0.15f, true, 5, false);
            }

            BlockPos idlePos = ItemKappaCompass.getPoint(Activity.IDLE, stack);
            if (idlePos != null) {
                Vec3 centerPos = camera.add(idlePos.getX() + 0.5, idlePos.getY() + 0.5, idlePos.getZ() + 0.5);
                double radius = MaidConfig.MAID_IDLE_RANGE.get();
                VertexConsumer buffer = mc.renderBuffers().bufferSource().getBuffer(RenderType.LINES);
                RenderHelper.renderCylinder(poseStack, buffer, centerPos, radius, 16, 0, 1.0F, 0);
                Vec3 textPos = new Vec3(idlePos.getX() + 0.5, idlePos.getY() + 2, idlePos.getZ() + 0.5);
                if (idlePos.equals(workPos)) {
                    textPos = textPos.add(0, 1, 0);
                } else if (workPos != null) {
                    Vec3 prePos = camera.add(workPos.getX() + 0.5, workPos.getY() + 0.5, workPos.getZ() + 0.5);
                    RenderHelper.renderLine(poseStack, buffer, centerPos, prePos, 1.0f, 1.0f, 1.0f);
                }
                String text = I18n.get("message.touhou_little_maid.kappa_compass.idle_area");
                RenderHelper.renderFloatingText(poseStack, text, textPos.x, textPos.y, textPos.z, 0x11ff11, 0.15f, true, -5, false);
                RenderHelper.renderFloatingText(poseStack, "▼", textPos.x, textPos.y, textPos.z, 0x11ff11, 0.15f, true, 5, false);
            }

            BlockPos resetPos = ItemKappaCompass.getPoint(Activity.REST, stack);
            if (resetPos != null) {
                Vec3 centerPos = camera.add(resetPos.getX() + 0.5, resetPos.getY() + 0.5, resetPos.getZ() + 0.5);
                double radius = MaidConfig.MAID_SLEEP_RANGE.get() - 0.1;
                VertexConsumer buffer = mc.renderBuffers().bufferSource().getBuffer(RenderType.LINES);
                RenderHelper.renderCylinder(poseStack, buffer, centerPos, radius, 16, 0, 0, 1.0F);
                Vec3 textPos = new Vec3(resetPos.getX() + 0.5, resetPos.getY() + 2, resetPos.getZ() + 0.5);
                if (resetPos.equals(idlePos)) {
                    textPos = textPos.add(0, 2, 0);
                } else if (idlePos != null && workPos != null) {
                    Vec3 prePos = camera.add(idlePos.getX() + 0.5, idlePos.getY() + 0.5, idlePos.getZ() + 0.5);
                    RenderHelper.renderLine(poseStack, buffer, centerPos, prePos, 1.0f, 1.0f, 1.0f);
                    prePos = camera.add(workPos.getX() + 0.5, workPos.getY() + 0.5, workPos.getZ() + 0.5);
                    RenderHelper.renderLine(poseStack, buffer, centerPos, prePos, 1.0f, 1.0f, 1.0f);
                }
                String text = I18n.get("message.touhou_little_maid.kappa_compass.sleep_area");
                RenderHelper.renderFloatingText(poseStack, text, textPos.x, textPos.y, textPos.z, 0x1111ff, 0.15f, true, -5, false);
                RenderHelper.renderFloatingText(poseStack, "▼", textPos.x, textPos.y, textPos.z, 0x1111ff, 0.15f, true, 5, false);
            }
            poseStack.popPose();
        }
    }

    private static void renderWaypoints(PoseStack poseStack, Minecraft mc, Vec3 camera, List<BlockPos> waypoints, boolean random) {
        if (waypoints.isEmpty()) {
            return;
        }
        double radius = MaidConfig.MAID_WORK_RANGE.get() + 0.1;
        float r = random ? 1.0F : 0.15F;
        float g = random ? 0.78F : 0.92F;
        float b = random ? 0.18F : 1.0F;
        int textColor = random ? 0xFFCC33 : 0x33EEFF;

        VertexConsumer buffer = mc.renderBuffers().bufferSource().getBuffer(RenderType.LINES);
        for (int i = 0; i < waypoints.size(); i++) {
            BlockPos wp = waypoints.get(i);
            Vec3 center = camera.add(wp.getX() + 0.5, wp.getY() + 0.5, wp.getZ() + 0.5);
            RenderHelper.renderCylinder(poseStack, buffer, center, radius, 16, r, g, b);

            if (random) {
                for (int j = i + 1; j < waypoints.size(); j++) {
                    BlockPos other = waypoints.get(j);
                    Vec3 otherCenter = camera.add(other.getX() + 0.5, other.getY() + 0.5, other.getZ() + 0.5);
                    RenderHelper.renderLine(poseStack, buffer, center, otherCenter, 1.0F, 0.85F, 0.4F);
                }
            } else if (i > 0) {
                BlockPos prev = waypoints.get(i - 1);
                Vec3 prevCenter = camera.add(prev.getX() + 0.5, prev.getY() + 0.5, prev.getZ() + 0.5);
                RenderHelper.renderLine(poseStack, buffer, prevCenter, center, 0.6F, 1.0F, 1.0F);
            }
        }
        if (!random && waypoints.size() >= 3) {
            BlockPos first = waypoints.get(0);
            BlockPos last = waypoints.get(waypoints.size() - 1);
            Vec3 firstCenter = camera.add(first.getX() + 0.5, first.getY() + 0.5, first.getZ() + 0.5);
            Vec3 lastCenter = camera.add(last.getX() + 0.5, last.getY() + 0.5, last.getZ() + 0.5);
            RenderHelper.renderLine(poseStack, buffer, lastCenter, firstCenter, 0.6F, 1.0F, 1.0F);
        }

        for (int i = 0; i < waypoints.size(); i++) {
            BlockPos wp = waypoints.get(i);
            String label = I18n.get("message.touhou_little_maid.kappa_compass.waypoint_label", i + 1);
            Vec3 textPos = new Vec3(wp.getX() + 0.5, wp.getY() + 2.0, wp.getZ() + 0.5);
            RenderHelper.renderFloatingText(poseStack, label, textPos.x, textPos.y, textPos.z, textColor, 0.15f, true, -5, false);
            RenderHelper.renderFloatingText(poseStack, "▼", textPos.x, textPos.y, textPos.z, textColor, 0.15f, true, 5, false);
        }
    }
}
