package cn.sh1rocu.touhoulittlemaid.mixin.common;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ExperienceOrbAccessor;
import com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.LunchBagFood;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MealItems;
import cn.sh1rocu.touhoulittlemaid.util.neoforge.EventHooks;
import com.github.tartaricacid.touhoulittlemaid.block.BlockAltar;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.GoheiDamageSource;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin extends Entity {
    @Shadow
    public abstract void setLastHurtByPlayer(UUID player, int timeToRemember);

    @Shadow
    public abstract ItemStack getUseItem();

    @Shadow
    public abstract int getUseItemRemainingTicks();

    @Shadow
    @Nullable
    protected EntityReference<Player> lastHurtByPlayer;

    @Shadow
    protected int lastHurtByPlayerMemoryTime;

    @Shadow
    protected abstract float getDamageAfterArmorAbsorb(DamageSource source, float damage);

    @Shadow
    protected abstract float getDamageAfterMagicAbsorb(DamageSource source, float damage);

    public LivingEntityMixin(EntityType<?> entityType, Level level) {
        super(entityType, level);
    }

    // 旧档可合法保存 int 上限的经验。原版逐个拆成经验球，每个球还要搜索邻居。
    // 高额掉落先按原版最大面值分成 40 组合并球。拾取仍一次结算一份，尾数沿用原版。
    @WrapOperation(method = "dropExperience", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/ExperienceOrb;award(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/phys/Vec3;I)V"))
    private void tlm$largeMaidReward(ServerLevel level, Vec3 pos, int total, Operation<Void> original) {
        if ((Object) this instanceof EntityMaid) {
            int value = ExperienceOrb.getExperienceValue(Integer.MAX_VALUE);
            int count = total / value;
            if (count >= 128) {
                for (int i = 0; i < 40; i++) {
                    var orb = new ExperienceOrb(level, pos, Vec3.ZERO, value);
                    ((ExperienceOrbAccessor) orb).tlm$setCount(count / 40 + (i < count % 40 ? 1 : 0));
                    level.addFreshEntity(orb);
                }
                total %= value;
            }
        }
        original.call(level, pos, total);
    }

    @ModifyVariable(method = "getDamageAfterArmorAbsorb", at = @At("HEAD"), argsOnly = true)
    private float tlm$goheiNormal(float amount, DamageSource source, float incoming) {
        return source instanceof GoheiDamageSource gohei ? gohei.beforeArmor(amount) : amount;
    }

    @ModifyReturnValue(method = "getDamageAfterMagicAbsorb", at = @At("RETURN"))
    private float tlm$goheiMagic(float normal, DamageSource source, float afterArmor) {
        if (!(source instanceof GoheiDamageSource gohei)) return normal;
        float magic = gohei.takeMagic();
        if (magic <= 0 || !(level() instanceof ServerLevel level)) return normal;
        // 只复用原版的减伤方法，保留女巫等实体的覆写，不触发第二次 hurtServer。
        var indirect = level.damageSources().indirectMagic(source.getDirectEntity(), source.getEntity());
        if (((LivingEntity) (Object) this).isInvulnerableTo(level, indirect)) return gohei.combine(normal, 0);
        float reduced = getDamageAfterArmorAbsorb(indirect, magic);
        return gohei.combine(normal, getDamageAfterMagicAbsorb(indirect, reduced));
    }

    // Use the exact landing position chosen by vanilla, not the entity's current block position.
    @WrapOperation(method = "playBlockFallSound", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState tlm$altarFallMaterial(Level level, BlockPos pos, Operation<BlockState> original) {
        return BlockAltar.getSoundMaterial(level, pos, original.call(level, pos));
    }

    @WrapOperation(method = "completeUsingItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"))
    public ItemStack tlm$onItemUseFinish(ItemStack instance, Level level, LivingEntity livingEntity, Operation<ItemStack> original) {
        ItemStack before = this.getUseItem().copy();
        int remaining = this.getUseItemRemainingTicks();
        ItemStack result = livingEntity instanceof EntityMaid maid && MealItems.isBag(instance)
                ? LunchBagFood.finish(maid, instance) : original.call(instance, level, livingEntity);
        return EventHooks.onItemUseFinish((LivingEntity) (Object) this, before, remaining, result);
    }

    // 女仆攻击完成后，调用setLastHurtByPlayer，便于经验掉落等计算
    @Inject(
            method = "resolvePlayerResponsibleForDamage",
            at = @At("HEAD")
    )
    private void tlm$hurt(DamageSource source, CallbackInfoReturnable<Player> cir) {
        Entity attacker = source.getEntity();
        if (attacker instanceof EntityMaid maid && maid.isTame()) {
            if (maid.getOwnerReference() != null) {
                this.setLastHurtByPlayer(maid.getOwnerReference().getUUID(), 100);
            } else {
                this.lastHurtByPlayer = null;
                this.lastHurtByPlayerMemoryTime = 0;
            }
        }
    }

}
