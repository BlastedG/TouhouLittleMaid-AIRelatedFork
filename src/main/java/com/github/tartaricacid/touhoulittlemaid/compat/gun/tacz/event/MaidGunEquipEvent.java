package com.github.tartaricacid.touhoulittlemaid.compat.gun.tacz.event;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidEquipEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

public class MaidGunEquipEvent {
    @SubscribeEvent
    public void onMaidEquip(MaidEquipEvent event) {
        EntityMaid maid = event.getMaid();
        if (IGun.mainhandHoldGun(maid)) {
            IGunOperator operator = IGunOperator.fromLivingEntity(maid);
            operator.draw(maid::getMainHandItem);
        }
    }

    @SubscribeEvent
    public void onMaidJoinLevel(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof EntityMaid maid && IGun.mainhandHoldGun(maid)) {
            IGunOperator operator = IGunOperator.fromLivingEntity(maid);
            operator.initialData();
        }
    }
}
