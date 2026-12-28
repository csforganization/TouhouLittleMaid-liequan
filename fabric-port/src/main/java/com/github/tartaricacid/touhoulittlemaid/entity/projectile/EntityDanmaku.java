package com.github.tartaricacid.touhoulittlemaid.entity.projectile;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.event.EntityHurtEvent;
import com.github.tartaricacid.touhoulittlemaid.init.InitDamage;
import com.github.tartaricacid.touhoulittlemaid.util.AirSpace;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;

import java.util.List;

public class EntityDanmaku extends ThrowableProjectile {
    public static final EntityType<EntityDanmaku> TYPE = EntityType.Builder.<EntityDanmaku>of(EntityDanmaku::new, MobCategory.MISC)
            .sized(0.25F, 0.25F).clientTrackingRange(6).updateInterval(10).noSave().build(ResourceKey.create(Registries.ENTITY_TYPE, IdentifierUtil.modLoc("danmaku")));

    static final int MAX_TICKS_EXISTED = 200;
    private static final EntityDataAccessor<Integer> DANMAKU_TYPE = SynchedEntityData.defineId(EntityDanmaku.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> COLOR = SynchedEntityData.defineId(EntityDanmaku.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DAMAGE = SynchedEntityData.defineId(EntityDanmaku.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> GRAVITY = SynchedEntityData.defineId(EntityDanmaku.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> CORRECTION = SynchedEntityData.defineId(EntityDanmaku.class, EntityDataSerializers.INT);

    // 发射时在服务端确定，不参与同步和逐刻更新。
    private float magicDamage;
    private double clientRemaining;
    private PlayerDanmaku playerShot;
    private MaidCorrection.Shot maidShot;
    private int impedingDuration;
    private short impedingLevel;
    private short expireAt = MAX_TICKS_EXISTED + 1;
    private boolean hurtEnderman = false;
    private boolean guidedByMaid;

    public EntityDanmaku(EntityType<? extends ThrowableProjectile> type, Level worldIn) {
        super(type, worldIn);
    }

    public EntityDanmaku(Level worldIn, LivingEntity throwerIn) {
        super(TYPE, throwerIn.getX(), throwerIn.getEyeY() - 0.1, throwerIn.getZ(), worldIn);
        this.setOwner(throwerIn);
    }

    public EntityDanmaku(Level worldIn, double x, double y, double z) {
        super(TYPE, x, y, z, worldIn);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DANMAKU_TYPE, DanmakuType.PELLET.ordinal());
        builder.define(COLOR, DanmakuColor.RED.ordinal());
        builder.define(DAMAGE, 1.0f);
        builder.define(GRAVITY, 0.01f);
        builder.define(CORRECTION, 0);
    }

    @Override
    protected void onHitBlock(BlockHitResult result) {
        // 如果碰撞体积为 null
        BlockPos pos = result.getBlockPos();
        BlockState blockState = level.getBlockState(pos);
        if (!blockState.getCollisionShape(level, pos).isEmpty()) {
            this.discard();
        }
    }

    public EntityDanmaku playerShot(PlayerDanmaku shot) {
        this.playerShot = shot;
        shot.updateCorrection(this);
        return this;
    }

    void maidShot(MaidCorrection volley) {
        guidedByMaid = true;
        maidShot = volley.new Shot();
        setCorrection(volley.cone, Double.POSITIVE_INFINITY);
    }

    void setCorrection(CorrectionCone cone, double remaining) {
        entityData.set(CORRECTION, cone.encode(remaining));
    }

    public CorrectionCone correctionCone() {
        return CorrectionCone.decode(entityData.get(CORRECTION));
    }

    public double clientRemaining() {
        return clientRemaining;
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (CORRECTION.equals(key) && level().isClientSide()) {
            clientRemaining = CorrectionCone.distance(entityData.get(CORRECTION));
        }
    }

    @Override
    protected void checkInsideBlocks(List<Entity.Movement> moves, InsideBlockEffectApplier.StepBasedCollector effects) {
        if (moves.size() == 1 && level() instanceof ServerLevel server) {
            var move = moves.getFirst();
            if (AirSpace.swept(server, move, makeBoundingBox(move.to()))) return;
        }
        super.checkInsideBlocks(moves, effects);
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        // 大量齐射时同一片区域里多数是别的子弹。保留末影龙部件和原版的同乘判定。
        if (playerShot != null && PlayerDanmaku.living(entity) == null) return false;
        return super.canHitEntity(entity) && (playerShot == null || playerShot.canHit(getOwner(), entity));
    }

    @Override
    protected void onHitEntity(EntityHitResult result) {
        if (playerShot != null) {
            playerShot.impact(this, result);
            this.discard();
            return;
        }
        Entity thrower = getOwner();
        Entity hit = result.getEntity();
        if (thrower instanceof TamableAnimal tameable) {
            if (tameable instanceof EntityMaid maid) {
                // 女仆弹幕不伤害玩家。修正弹即使已耗完转角，也不能绕过女仆的禁攻名单。
                var target = guidedByMaid ? PlayerDanmaku.living(hit) : null;
                if (hit instanceof Player || target != null && !MaidCorrection.allowed(maid, target)) {
                    this.discard();
                    return;
                }
            }
            if (EntityHurtEvent.ignoresImpact(tameable, hit)) {
                this.discard();
                return;
            }
        }

        if (thrower != null && !hit.is(thrower)) {
            float amount = getTotalDamage();
            if (amount <= 0) {
                discard();
                return;
            }
            DamageSource source = InitDamage.danmakuDamage(thrower, this);
            hit.hurt(source, amount);
            if (impedingDuration > 0 && hit instanceof LivingEntity livingEntity) {
                livingEntity.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, impedingDuration, impedingLevel));
            }
            this.discard();
        }
    }

    @Override
    public void tick() {
        if (playerShot != null && !playerShot.beforeTick(this)) {
            discard();
            return;
        }
        if (maidShot != null && !maidShot.beforeTick(this)) {
            maidShot = null;
            setCorrection(CorrectionCone.OFF, 0);
        }
        var start = clientRemaining > 0 && Double.isFinite(clientRemaining) ? position() : null;
        super.tick();
        if (start != null) clientRemaining -= start.distanceTo(position());
        if (playerShot != null && !isRemoved()) playerShot.afterTick(this);
        if (this.tickCount >= expireAt) {
            this.discard();
        }
    }

    @Override
    public double getGravity() {
        return this.entityData.get(GRAVITY);
    }

    public EntityDanmaku setGravityVelocity(float gravity) {
        this.entityData.set(GRAVITY, gravity);
        return this;
    }

    public DanmakuType getDanmakuType() {
        return DanmakuType.getType(this.entityData.get(DANMAKU_TYPE));
    }

    public EntityDanmaku setDanmakuType(DanmakuType type) {
        this.entityData.set(DANMAKU_TYPE, type.ordinal());
        return this;
    }

    public DanmakuColor getColor() {
        return DanmakuColor.getColor(this.entityData.get(COLOR));
    }

    public EntityDanmaku setColor(DanmakuColor color) {
        this.entityData.set(COLOR, color.ordinal());
        return this;
    }

    public float getDamage() {
        return this.entityData.get(DAMAGE);
    }

    public EntityDanmaku setDamage(float damage) {
        this.entityData.set(DAMAGE, damage);
        return this;
    }

    public float getMagicDamage() {
        return magicDamage;
    }

    public EntityDanmaku setMagicDamage(float magicDamage) {
        this.magicDamage = magicDamage;
        return this;
    }

    public float getTotalDamage() {
        return getDamage() + magicDamage;
    }

    public EntityDanmaku setImpedingLevel(int impedingLevel) {
        return setImpeding(impedingLevel, impedingLevel > 0 ? (20 + impedingLevel * 10) * 20 : 0);
    }

    /** 在生成时固定本轮的时长和减速，不为每颗弹幕逐刻读取配置。 */
    EntityDanmaku setFlight(int lifetime, int amplifier, int duration) {
        // 默认沿用原来的 tickCount > 200。缩短寿命时从首次移动计数，1 刻只移动一次。
        if (lifetime < MAX_TICKS_EXISTED) expireAt = (short) lifetime;
        return setImpeding(amplifier, duration);
    }

    private EntityDanmaku setImpeding(int amplifier, int duration) {
        this.impedingLevel = (short) Math.clamp(amplifier, 0, 255);
        this.impedingDuration = duration;
        return this;
    }

    public EntityDanmaku setHurtEnderman(boolean hurtEnderman) {
        this.hurtEnderman = hurtEnderman;
        return this;
    }

    public boolean isHurtEnderman() {
        return hurtEnderman;
    }
}
