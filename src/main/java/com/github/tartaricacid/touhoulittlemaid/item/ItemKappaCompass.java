package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.client.gui.item.KappaCompassScreen;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.SchedulePos;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.*;

public class ItemKappaCompass extends Item {
    public ItemKappaCompass() {
        super((new Item.Properties()).stacksTo(1));
    }

    public static void addPoint(Activity activity, BlockPos pos, ItemStack compass) {
        Map<String, BlockPos> existing = compass.get(KAPPA_COMPASS_ACTIVITY_POS);
        Map<String, BlockPos> activityPos = existing != null ? new HashMap<>(existing) : new HashMap<>();
        activityPos.put(activity.getName(), pos.immutable());
        compass.set(KAPPA_COMPASS_ACTIVITY_POS, activityPos);
    }

    public static void addDimension(ResourceLocation dimension, ItemStack compass) {
        compass.set(KAPPA_COMPASS_DIMENSION, dimension.toString());
    }

    public static boolean isWaypointMode(ItemStack compass) {
        return Objects.requireNonNullElse(compass.get(KAPPA_COMPASS_WAYPOINT_MODE), false);
    }

    public static void setWaypointMode(ItemStack compass, boolean waypointMode) {
        compass.set(KAPPA_COMPASS_WAYPOINT_MODE, waypointMode);
    }

    public static boolean isWaypointRandom(ItemStack compass) {
        return Objects.requireNonNullElse(compass.get(KAPPA_COMPASS_WAYPOINT_RANDOM), false);
    }

    public static void setWaypointRandom(ItemStack compass, boolean random) {
        compass.set(KAPPA_COMPASS_WAYPOINT_RANDOM, random);
    }

    public static int getWaypointDwellSeconds(ItemStack compass) {
        Integer dwell = compass.get(KAPPA_COMPASS_WAYPOINT_DWELL);
        return dwell != null ? SchedulePos.clampDwellSeconds(dwell) : SchedulePos.DEFAULT_DWELL_SECONDS;
    }

    public static void setWaypointDwellSeconds(ItemStack compass, int dwellSeconds) {
        compass.set(KAPPA_COMPASS_WAYPOINT_DWELL, SchedulePos.clampDwellSeconds(dwellSeconds));
    }

    public static List<BlockPos> getWaypoints(ItemStack compass) {
        List<BlockPos> list = compass.get(KAPPA_COMPASS_WAYPOINTS);
        return list != null ? new ArrayList<>(list) : new ArrayList<>();
    }

    public static void setWaypoints(ItemStack compass, List<BlockPos> waypoints) {
        List<BlockPos> cleaned = new ArrayList<>();
        for (BlockPos pos : waypoints) {
            if (pos != null && cleaned.size() < SchedulePos.MAX_WAYPOINTS) {
                cleaned.add(pos.immutable());
            }
        }
        if (cleaned.isEmpty()) {
            compass.remove(KAPPA_COMPASS_WAYPOINTS);
        } else {
            compass.set(KAPPA_COMPASS_WAYPOINTS, cleaned);
        }
    }

    public static boolean hasWaypointData(ItemStack compass) {
        return !getWaypoints(compass).isEmpty() && compass.has(KAPPA_COMPASS_DIMENSION);
    }

    public static boolean hasScheduleData(ItemStack compass) {
        return compass.has(KAPPA_COMPASS_ACTIVITY_POS) && compass.has(KAPPA_COMPASS_DIMENSION);
    }

    @Nullable
    public static BlockPos getPoint(Activity activity, ItemStack compass) {
        Map<String, BlockPos> activityPos = compass.get(KAPPA_COMPASS_ACTIVITY_POS);
        if (activityPos != null) {
            String name = activity.getName();
            if (activityPos.containsKey(name)) {
                return activityPos.get(name);
            }
            name = Activity.IDLE.getName();
            if (activityPos.containsKey(name)) {
                return activityPos.get(name);
            }
            name = Activity.WORK.getName();
            if (activityPos.containsKey(name)) {
                return activityPos.get(name);
            }
        }
        return null;
    }

    @Nullable
    public static ResourceLocation getDimension(ItemStack compass) {
        String dim = compass.get(KAPPA_COMPASS_DIMENSION);
        if (dim != null) {
            return ResourceLocation.parse(dim);
        }
        return null;
    }

    public static int getRecordCount(ItemStack compass) {
        Map<String, BlockPos> activityPos = compass.get(KAPPA_COMPASS_ACTIVITY_POS);
        if (activityPos != null) {
            return activityPos.size();
        }
        return 0;
    }

    public static boolean hasKappaCompassData(ItemStack compass) {
        return hasScheduleData(compass) || hasWaypointData(compass);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level worldIn, Player playerIn, InteractionHand handIn) {
        ItemStack compass = playerIn.getItemInHand(handIn);
        if (worldIn.isClientSide) {
            openConfigScreen(compass, handIn);
        }
        return InteractionResultHolder.sidedSuccess(compass, worldIn.isClientSide);
    }

    @OnlyIn(Dist.CLIENT)
    private static void openConfigScreen(ItemStack compass, InteractionHand hand) {
        Minecraft.getInstance().setScreen(new KappaCompassScreen(compass, hand == InteractionHand.MAIN_HAND));
    }

    @Override
    public InteractionResult interactLivingEntity(ItemStack compass, Player player, LivingEntity livingEntity, InteractionHand hand) {
        if (livingEntity instanceof EntityMaid maid && maid.isOwnedBy(player)) {
            if (maid.level.isClientSide) {
                return InteractionResult.SUCCESS;
            }
            if (player.isDiscrete()) {
                maid.getSchedulePos().clear(maid);
                player.sendSystemMessage(Component.translatable("message.touhou_little_maid.kappa_compass.maid_clear"));
                player.level.playSound(null, player.blockPosition(), InitSounds.COMPASS_POINT.get(), SoundSource.PLAYERS, 0.8f, 1.5f);
                return InteractionResult.SUCCESS;
            }
            ResourceLocation dimension = getDimension(compass);

            if (isWaypointMode(compass)) {
                List<BlockPos> waypoints = getWaypoints(compass);
                if (waypoints.isEmpty() || dimension == null) {
                    player.sendSystemMessage(Component.translatable("message.touhou_little_maid.kappa_compass.no_data"));
                    return InteractionResult.CONSUME;
                }
                if (!maid.level.dimension().location().equals(dimension)) {
                    player.sendSystemMessage(Component.translatable("message.touhou_little_maid.kappa_compass.maid_dimension_check"));
                    return InteractionResult.CONSUME;
                }
                boolean random = isWaypointRandom(compass);
                int dwell = getWaypointDwellSeconds(compass);
                maid.setHomeModeEnable(true);
                maid.getSchedulePos().applyWaypoints(maid, waypoints, random, dwell, dimension);
                Component orderText = Component.translatable(random
                        ? "gui.touhou_little_maid.kappa_compass.order.random"
                        : "gui.touhou_little_maid.kappa_compass.order.sequential");
                player.sendSystemMessage(Component.translatable(
                        "message.touhou_little_maid.kappa_compass.maid_write_waypoints",
                        waypoints.size(), orderText, dwell));
                player.level.playSound(null, player.blockPosition(), InitSounds.COMPASS_POINT.get(), SoundSource.PLAYERS, 0.8f, 1.5f);
                return InteractionResult.SUCCESS;
            }

            if (compass.has(KAPPA_COMPASS_ACTIVITY_POS) && dimension != null) {
                if (!maid.level.dimension().location().equals(dimension)) {
                    player.sendSystemMessage(Component.translatable("message.touhou_little_maid.kappa_compass.maid_dimension_check"));
                    return InteractionResult.CONSUME;
                }
                maid.getSchedulePos().clearWaypoints();
                maid.getSchedulePos().setDimension(dimension);
                BlockPos point = getPoint(Activity.WORK, compass);
                if (point != null) {
                    maid.getSchedulePos().setWorkPos(point);
                }
                point = getPoint(Activity.IDLE, compass);
                if (point != null) {
                    maid.getSchedulePos().setIdlePos(point);
                }
                point = getPoint(Activity.REST, compass);
                if (point != null) {
                    maid.getSchedulePos().setSleepPos(point);
                }
                maid.getSchedulePos().setConfigured(true);
                maid.getSchedulePos().restrictTo(maid);
                player.sendSystemMessage(Component.translatable("message.touhou_little_maid.kappa_compass.maid_write"));
                player.level.playSound(null, player.blockPosition(), InitSounds.COMPASS_POINT.get(), SoundSource.PLAYERS, 0.8f, 1.5f);
                return InteractionResult.SUCCESS;
            }
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.kappa_compass.no_data"));
            return InteractionResult.CONSUME;
        }
        return super.interactLivingEntity(compass, player, livingEntity, hand);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        ItemStack compass = context.getItemInHand();
        BlockPos clickedPos = context.getClickedPos();
        if (player == null) {
            return super.useOn(context);
        }

        if (isWaypointMode(compass)) {
            return useOnWaypointMode(player, compass, clickedPos, context);
        }

        if (player.isDiscrete()) {
            compass.remove(KAPPA_COMPASS_ACTIVITY_POS);
            if (getWaypoints(compass).isEmpty()) {
                compass.remove(KAPPA_COMPASS_DIMENSION);
            }
            sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.clear"));
        } else {
            ResourceLocation dimension = getDimension(compass);
            int recordCount = getRecordCount(compass);
            if (recordCount >= 3) {
                sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.full"));
            } else if (recordCount == 2) {
                BlockPos idlePos = getPoint(Activity.IDLE, compass);
                if (idlePos != null && idlePos.distSqr(clickedPos) > 64 * 64) {
                    sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.far_away"));
                    return InteractionResult.CONSUME;
                }
                if (dimension != null && !player.level.dimension().location().equals(dimension)) {
                    sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.diff_dimension"));
                    return InteractionResult.CONSUME;
                }
                addPoint(Activity.REST, clickedPos, compass);
                sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.sleep", clickedPos.getX(), clickedPos.getY(), clickedPos.getZ()));
            } else if (recordCount == 1) {
                BlockPos workPos = getPoint(Activity.WORK, compass);
                if (workPos != null && workPos.distSqr(clickedPos) > 64 * 64) {
                    sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.far_away"));
                    return InteractionResult.CONSUME;
                }
                if (dimension != null && !player.level.dimension().location().equals(dimension)) {
                    sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.diff_dimension"));
                    return InteractionResult.CONSUME;
                }
                addPoint(Activity.IDLE, clickedPos, compass);
                sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.idle", clickedPos.getX(), clickedPos.getY(), clickedPos.getZ()));
            } else {
                addPoint(Activity.WORK, clickedPos, compass);
                sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.work", clickedPos.getX(), clickedPos.getY(), clickedPos.getZ()));
            }
            addDimension(player.level.dimension().location(), compass);
        }

        player.level.playSound(null, player.blockPosition(), InitSounds.COMPASS_POINT.get(), SoundSource.PLAYERS, 0.8f, 1.5f);
        return InteractionResult.SUCCESS;
    }

    private InteractionResult useOnWaypointMode(Player player, ItemStack compass, BlockPos clickedPos, UseOnContext context) {
        if (player.isDiscrete()) {
            compass.remove(KAPPA_COMPASS_WAYPOINTS);
            if (!compass.has(KAPPA_COMPASS_ACTIVITY_POS)) {
                compass.remove(KAPPA_COMPASS_DIMENSION);
            }
            sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.waypoints_clear"));
            player.level.playSound(null, player.blockPosition(), InitSounds.COMPASS_POINT.get(), SoundSource.PLAYERS, 0.8f, 1.5f);
            return InteractionResult.SUCCESS;
        }

        List<BlockPos> waypoints = getWaypoints(compass);
        if (waypoints.size() >= SchedulePos.MAX_WAYPOINTS) {
            sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.waypoints_full", SchedulePos.MAX_WAYPOINTS));
            return InteractionResult.CONSUME;
        }

        ResourceLocation currentDim = player.level.dimension().location();
        ResourceLocation recordedDim = getDimension(compass);
        if (!waypoints.isEmpty()) {
            if (recordedDim != null && !currentDim.equals(recordedDim)) {
                sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.diff_dimension"));
                return InteractionResult.CONSUME;
            }
            BlockPos last = waypoints.get(waypoints.size() - 1);
            if (last.equals(clickedPos)) {
                return InteractionResult.SUCCESS;
            }
            if (last.distSqr(clickedPos) > 64 * 64) {
                sendMessage(player, Component.translatable("message.touhou_little_maid.kappa_compass.far_away"));
                return InteractionResult.CONSUME;
            }
        } else if (recordedDim != null && !currentDim.equals(recordedDim) && compass.has(KAPPA_COMPASS_ACTIVITY_POS)) {
            compass.remove(KAPPA_COMPASS_ACTIVITY_POS);
        }

        waypoints.add(clickedPos.immutable());
        setWaypoints(compass, waypoints);
        addDimension(currentDim, compass);
        sendMessage(player, Component.translatable(
                "message.touhou_little_maid.kappa_compass.waypoint_added",
                waypoints.size(), clickedPos.getX(), clickedPos.getY(), clickedPos.getZ(),
                waypoints.size(), SchedulePos.MAX_WAYPOINTS));
        player.level.playSound(null, player.blockPosition(), InitSounds.COMPASS_POINT.get(), SoundSource.PLAYERS, 0.8f, 1.5f);
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Item.TooltipContext worldIn, List<Component> components, TooltipFlag flagIn) {
        boolean waypointMode = isWaypointMode(stack);
        if (waypointMode) {
            boolean random = isWaypointRandom(stack);
            int dwell = getWaypointDwellSeconds(stack);
            Component orderText = Component.translatable(random
                    ? "gui.touhou_little_maid.kappa_compass.order.random"
                    : "gui.touhou_little_maid.kappa_compass.order.sequential");
            components.add(Component.translatable("tooltips.touhou_little_maid.kappa_compass.mode_waypoints", orderText, dwell)
                    .withStyle(ChatFormatting.AQUA));
            ResourceLocation dimension = getDimension(stack);
            List<BlockPos> waypoints = getWaypoints(stack);
            if (!waypoints.isEmpty()) {
                if (dimension != null) {
                    components.add(Component.translatable("tooltips.touhou_little_maid.fox_scroll.dimension", dimension.toString()).withStyle(ChatFormatting.GOLD));
                }
                for (int i = 0; i < waypoints.size(); i++) {
                    BlockPos wp = waypoints.get(i);
                    components.add(Component.translatable("message.touhou_little_maid.kappa_compass.waypoint_entry",
                            i + 1, wp.getX(), wp.getY(), wp.getZ()).withStyle(random ? ChatFormatting.YELLOW : ChatFormatting.AQUA));
                }
            }
            components.add(Component.empty());
        } else {
            components.add(Component.translatable("tooltips.touhou_little_maid.kappa_compass.mode_schedule")
                    .withStyle(ChatFormatting.GREEN));
            if (hasScheduleData(stack)) {
                ResourceLocation dimension = getDimension(stack);
                BlockPos workPos = getPoint(Activity.WORK, stack);
                BlockPos idlePos = getPoint(Activity.IDLE, stack);
                BlockPos sleepPos = getPoint(Activity.REST, stack);
                if (dimension != null) {
                    components.add(Component.translatable("tooltips.touhou_little_maid.fox_scroll.dimension", dimension.toString()).withStyle(ChatFormatting.GOLD));
                }
                if (workPos != null) {
                    components.add(Component.translatable("message.touhou_little_maid.kappa_compass.work", workPos.getX(), workPos.getY(), workPos.getZ()).withStyle(ChatFormatting.RED));
                }
                if (idlePos != null) {
                    components.add(Component.translatable("message.touhou_little_maid.kappa_compass.idle", idlePos.getX(), idlePos.getY(), idlePos.getZ()).withStyle(ChatFormatting.GREEN));
                }
                if (sleepPos != null) {
                    components.add(Component.translatable("message.touhou_little_maid.kappa_compass.sleep", sleepPos.getX(), sleepPos.getY(), sleepPos.getZ()).withStyle(ChatFormatting.BLUE));
                }
            }
            components.add(Component.empty());
        }
        components.add(Component.translatable("message.touhou_little_maid.kappa_compass.usage.open_config"));
        components.add(Component.translatable("message.touhou_little_maid.kappa_compass.usage.set_pos"));
        components.add(Component.translatable("message.touhou_little_maid.kappa_compass.usage.clear_pos"));
        components.add(Component.translatable("message.touhou_little_maid.kappa_compass.usage.write_pos_to_maid"));
        components.add(Component.translatable("message.touhou_little_maid.kappa_compass.usage.clear_maid_pos"));
    }

    private void sendMessage(Player player, Component component) {
        if (!player.level.isClientSide) {
            player.sendSystemMessage(component);
        }
    }
}
