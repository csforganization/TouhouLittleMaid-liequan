package com.github.tartaricacid.touhoulittlemaid.entity.projectile;

import net.minecraft.core.Holder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import org.apache.commons.lang3.mutable.MutableFloat;

/**
 * 弹幕含有法伤时才在命中时创建，每次受击独立。外层保留原弹幕类型、盾牌、无敌帧和归属。
 * 两段分别经过原版减伤，再交回原来的吸收、事件和扣血流程。
 */
public final class GoheiDamageSource extends DamageSource {
    private final float magicShare;
    private float pendingMagic;
    private float remainingNormal;
    private float remainingMagic;

    public GoheiDamageSource(Holder<DamageType> type, EntityDanmaku bullet, Entity owner) {
        super(type, bullet, owner);
        magicShare = bullet.getMagicDamage() / bullet.getTotalDamage();
    }

    public float beforeArmor(float incoming) {
        // 挡格、受击冷却补差值和其他模组对总伤害的修改同时作用于两部分。
        pendingMagic = incoming * magicShare;
        return incoming - pendingMagic;
    }

    public float takeMagic() {
        float magic = pendingMagic;
        pendingMagic = 0;
        return magic;
    }

    public float combine(float normal, float magic) {
        remainingNormal = normal;
        remainingMagic = magic;
        return normal + magic;
    }

    /** 女仆饰品在吸收之后结算，按剩余比例抵挡一类伤害。相同饰品只消耗一次。 */
    public boolean protect(MutableFloat damage, boolean magic) {
        float blocked = magic ? remainingMagic : remainingNormal;
        if (blocked <= 0) return false;
        float other = magic ? remainingNormal : remainingMagic;
        damage.setValue(damage.floatValue() * (other / (blocked + other)));
        if (magic) remainingMagic = 0;
        else remainingNormal = 0;
        return true;
    }
}
