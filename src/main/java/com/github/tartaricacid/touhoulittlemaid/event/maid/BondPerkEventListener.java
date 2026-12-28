package com.github.tartaricacid.touhoulittlemaid.event.maid;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDamageEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.BondPerk;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

@EventBusSubscriber(modid = TouhouLittleMaid.MOD_ID)
public final class BondPerkEventListener {
    private BondPerkEventListener() {
    }

    @SubscribeEvent
    public static void onLivingIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.isCanceled()) {
            return;
        }
        DamageSource source = event.getSource();
        if (source == null || !source.is(DamageTypeTags.IS_PROJECTILE)) {
            return;
        }
        if (source.getEntity() instanceof EntityMaid maid
            && !maid.level.isClientSide
            && maid.getFavorabilityManager().hasPerk(BondPerk.SHARPSHOOTER)) {
            event.setAmount(event.getAmount() * 1.20F);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMaidDamage(MaidDamageEvent event) {
        if (event.isCanceled()) {
            return;
        }
        EntityMaid maid = event.getMaid();
        float amount = event.getAmount();
        if (maid.level.isClientSide || amount <= 0.0F) {
            return;
        }
        float maxHealth = maid.getMaxHealth();
        float postHealth = maid.getHealth() - amount;
        if (postHealth <= maxHealth * 0.25F) {
            maid.getFavorabilityManager().adjustMood(-8);
        } else if (amount >= maxHealth * 0.25F || amount >= 8.0F) {
            maid.getFavorabilityManager().adjustMood(-4);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return;
        }
        DamageSource source = event.getSource();
        LivingEntity target = event.getEntity();
        if (source == null || target == null || target.level.isClientSide) {
            return;
        }
        if (source.getEntity() instanceof EntityMaid maid
            && (target instanceof WitherBoss || target instanceof EnderDragon || target.getMaxHealth() >= 100.0F)) {
            maid.getFavorabilityManager().apply(Type.BOSS_VICTORY);
        }
    }
}
