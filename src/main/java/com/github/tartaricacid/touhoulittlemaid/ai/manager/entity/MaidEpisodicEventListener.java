package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDamageEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDeathEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidFavorabilityLevelChangeEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import java.util.Comparator;
import java.util.List;

/**
 * Listens for notable gameplay events involving a maid and records them in her episodic buffer.
 */
@EventBusSubscriber(modid = TouhouLittleMaid.MOD_ID)
public final class MaidEpisodicEventListener {
    private MaidEpisodicEventListener() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        DamageSource source = event.getSource();
        if (source != null && source.getEntity() instanceof EntityMaid maid) {
            maid.getAiChatManager().getEpisodicEventManager().onTargetDeath(event.getEntity());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMaidDamage(MaidDamageEvent event) {
        if (!event.isCanceled()) {
            event.getMaid().getAiChatManager().getEpisodicEventManager().onHurt(event.getSource(), event.getAmount());
            event.getMaid().getAiChatManager().getSelfTalkManager().onMaidDamaged(event.getSource(), event.getAmount());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMaidDeath(MaidDeathEvent event) {
        if (!event.isCanceled()) {
            event.getMaid().getAiChatManager().getEpisodicEventManager().onDeath(event.getSource());
        }
    }

    @SubscribeEvent
    public static void onFavorabilityLevelChange(MaidFavorabilityLevelChangeEvent event) {
        event.getMaid().getAiChatManager().getEpisodicEventManager()
                .onFavorabilityLevelChange(event.getOldLevel(), event.getNewLevel());
        event.getMaid().getAiChatManager().getSelfTalkManager()
                .onFavorabilityLevelUp(event.getOldLevel(), event.getNewLevel());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerDamagePost(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level.isClientSide || !player.isAlive()) {
            return;
        }
        DamageSource source = event.getSource();
        if (source == null || source.is(DamageTypeTags.IS_FALL)
            || source.getEntity() == player || source.getDirectEntity() == player) {
            return;
        }
        float damage = event.getNewDamage();
        boolean underHalf = player.getMaxHealth() > 0.0F && (player.getHealth() / player.getMaxHealth()) < 0.50F;
        if (damage <= 0.0F || (damage <= 2.0F && !underHalf)) {
            return;
        }

        List<EntityMaid> nearbyMaids = player.level.getEntitiesOfClass(
                EntityMaid.class,
                player.getBoundingBox().inflate(MaidSelfTalkManager.getMaxOwnerDistance()),
                maid -> maid.isOwnedBy(player) && maid.isAlive()
        );
        if (nearbyMaids.isEmpty()) {
            return;
        }
        nearbyMaids.sort(Comparator.comparingDouble(maid -> maid.distanceToSqr(player)));
        for (EntityMaid maid : nearbyMaids) {
            if (maid.getAiChatManager().getSelfTalkManager().onOwnerDamaged(player, source, damage, underHalf)) {
                break;
            }
        }
    }
}

