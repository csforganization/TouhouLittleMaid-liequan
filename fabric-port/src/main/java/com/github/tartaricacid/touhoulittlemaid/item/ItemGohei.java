package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.datagen.EnchantmentKeys;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityThrowPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuColor;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuType;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.EntityDanmaku;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.PlayerDanmaku;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.minecraft.network.chat.Component;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import com.github.tartaricacid.touhoulittlemaid.advancements.maid.TriggerType;
import com.github.tartaricacid.touhoulittlemaid.api.block.IMultiBlock;
import com.github.tartaricacid.touhoulittlemaid.block.multiblock.MultiBlockManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitTrigger;
import it.unimi.dsi.fastutil.ints.IntArraySet;
import net.fabricmc.fabric.api.item.v1.EnchantingContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;

import static net.minecraft.world.entity.EquipmentSlotGroup.MAINHAND;
import static net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE;
import static net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE;
import static net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED;


@SuppressWarnings("deprecation")
public class ItemGohei extends ProjectileWeaponItem {
    // 原版在方块返回 PASS 后还会询问同一只手的 use。记住本次真实命中，避免重新射线检测时抢走副手放置。
    private static final java.util.Map<Player, Integer> DEFER_TO_OFFHAND =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public ItemGohei(Identifier id) {
        super(new Properties()
                .setId(ResourceKey.create(Registries.ITEM, id))
                .durability(1200)
                .enchantable(1)
                .attributes(createAttributes()));
    }

    @Override
    public boolean canBeEnchantedWith(ItemStack stack, Holder<Enchantment> enchantment, EnchantingContext context) {
        // 弹幕只使用这两项弩附魔，不能把御币整体归入弩标签（会引入穿透）。
        return enchantment.is(Enchantments.QUICK_CHARGE) || enchantment.is(Enchantments.MULTISHOT)
                || super.canBeEnchantedWith(stack, enchantment, context);
    }

    private static ItemAttributeModifiers createAttributes() {
        return ItemAttributeModifiers.builder()
                .add(ATTACK_DAMAGE, new AttributeModifier(BASE_ATTACK_DAMAGE_ID, 4, ADD_VALUE), MAINHAND)
                .add(ATTACK_SPEED, new AttributeModifier(BASE_ATTACK_SPEED_ID, -2, ADD_VALUE), MAINHAND)
                .build();
    }

    public static boolean isGohei(ItemStack stack) {
        return stack.getItem() instanceof ItemGohei;
    }

    @Override
    public Predicate<ItemStack> getAllSupportedProjectiles() {
        return _ -> true;
    }

    @Override
    public int getDefaultProjectileRange() {
        return 15;
    }

    @Override
    protected void shootProjectile(
            LivingEntity shooter, Projectile projectileEntity, int index, float power,
            float uncertainty, float angle, @Nullable LivingEntity targetOverride
    ) {
        // 御币使用 P 点，发射逻辑不经过原版箭矢装填。
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity pEntity) {
        return pEntity instanceof Player ? 0 : 500;
    }

    @Override
    public ItemUseAnimation getUseAnimation(ItemStack stack) {
        return ItemUseAnimation.BOW;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!player.isAlive() || player.isSpectator() || !ServerConfig.canFireGohei(hand)) return InteractionResult.PASS;
        if (hand == InteractionHand.MAIN_HAND && player.getOffhandItem().getItem() instanceof BlockItem
                && (DEFER_TO_OFFHAND.getOrDefault(player, -1) == player.tickCount
                || player.pick(player.blockInteractionRange(), 1, false).getType() == HitResult.Type.BLOCK)) {
            return InteractionResult.PASS;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (!stack.is(this) || player.getCooldowns().isOnCooldown(stack)) return InteractionResult.FAIL;
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer shooter)) return InteractionResult.SUCCESS;

        var payment = Payment.plan(shooter);
        if (payment == null) {
            shooter.sendOverlayMessage(Component.translatable("message.touhou_little_maid.gohei_power", ServerConfig.GOHEI_COST.get()));
            return InteractionResult.FAIL;
        }
        var access = server.registryAccess();
        int quick = EnchantmentKeys.getEnchantmentLevel(access, Enchantments.QUICK_CHARGE, stack);
        if (!shootVolley(server, shooter, stack)) return InteractionResult.FAIL;
        int interval = GoheiCooldown.next(shooter, quick);

        // 两种御币与双手共用同一射击间隔，切换物品不能重置冷却。
        var cooldowns = player.getCooldowns();
        cooldowns.addCooldown(InitItems.HAKUREI_GOHEI.getDefaultInstance(), interval);
        cooldowns.addCooldown(InitItems.SANAE_GOHEI.getDefaultInstance(), interval);
        if (!player.hasInfiniteMaterials()) {
            payment.apply(shooter);
            stack.hurtAndBreak(1, player, hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
        }
        player.awardStat(Stats.ITEM_USED.get(this));
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.SNOWBALL_THROW,
                SoundSource.PLAYERS, 0.85f, 1.25f);
        return InteractionResult.SUCCESS;
    }

    /** 先试算本次用量。余额和背包都不足、或发射失败时不消耗任何物品。 */
    private record Payment(int items, float balance) {
        @Nullable
        static Payment plan(ServerPlayer player) {
            double configured = ServerConfig.GOHEI_COST.get();
            if (player.hasInfiniteMaterials() || configured <= 0) return new Payment(0, -1);
            float current = player.getAttachedOrCreate(InitDataAttachment.POWER_NUM).get();
            float limit = PowerAttachment.maximum(player);
            // 旧存档仍用 float。试算统一用百万分之一 P，恰好够用时不会多取一枚 P 点。
            long cost = Math.max(1L, Math.round(configured * 1_000_000));
            long maximum = PowerAttachment.micros(limit);
            if (cost > maximum) return null;
            long available = Float.isFinite(current) ? PowerAttachment.micros(Math.clamp(current, 0f, limit)) : 0;
            int used = 0;
            if (available < cost && ServerConfig.GOHEI_AUTO_POWER.get()) {
                for (var slot : player.getInventory().getNonEquipmentItems()) {
                    if (!slot.is(InitItems.POWER_POINT)) continue;
                    for (int i = 0; i < slot.getCount() && available < cost; i++) {
                        available = Math.min(maximum,
                                available + EntityThrowPowerPoint.rollHundredths(player.getRandom()) * 10_000L);
                        used++;
                    }
                    if (available >= cost) break;
                }
            }
            if (available < cost) return null;
            float before = (float) (available / 1_000_000.0);
            float after = (float) ((available - cost) / 1_000_000.0);
            // 极小的正费用也至少扣去存档能表示的一个单位，避免大余额时浮点舍入变成免费。
            return new Payment(used, after < before ? after : Math.nextDown(before));
        }

        void apply(ServerPlayer player) {
            if (balance < 0) return;
            if (items > 0) {
                int left = items;
                var inventory = player.getInventory();
                for (var slot : inventory.getNonEquipmentItems()) {
                    if (!slot.is(InitItems.POWER_POINT)) continue;
                    int take = Math.min(left, slot.getCount());
                    slot.shrink(take);
                    left -= take;
                    if (left == 0) break;
                }
                inventory.setChanged();
            }
            player.setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(balance));
        }
    }

    private static boolean shootVolley(ServerLevel server, ServerPlayer player, ItemStack stack) {
        var access = server.registryAccess();
        int speedy = EnchantmentKeys.getEnchantmentLevel(access, EnchantmentKeys.SPEEDY, stack);
        int slowing = EnchantmentKeys.getEnchantmentLevel(access, EnchantmentKeys.IMPEDING, stack);
        int correction = EnchantmentKeys.getEnchantmentLevel(access, EnchantmentKeys.TRAJECTORY_CORRECTION, stack);
        boolean ender = ServerConfig.GOHEI_ENDERS_ENDER.get()
                && EnchantmentKeys.getEnchantmentLevel(access, EnchantmentKeys.ENDERS_ENDER, stack) > 0;
        boolean multi = EnchantmentKeys.getEnchantmentLevel(access, Enchantments.MULTISHOT, stack) > 0;
        int base = ServerConfig.GOHEI_BULLETS.get();
        int count = base + (multi ? ServerConfig.GOHEI_MULTISHOT.get() : 0);
        double spacing = Math.min(10.0, 60.0 / Math.max(1, count - 1));
        float speed = (float) (1.6 * (1 + ServerConfig.GOHEI_SPEEDY.get() * Math.clamp(speedy, 0, 2)));
        var color = stack.is(InitItems.SANAE_GOHEI) ? DanmakuColor.GREEN : DanmakuColor.RED;
        var hits = new IntArraySet(count);
        double range = ServerConfig.GOHEI_RANGE.get();
        double damageBase = ServerConfig.GOHEI_DAMAGE.get();
        double magicBase = ServerConfig.GOHEI_MAGIC_DAMAGE.get();
        double sideMultiplier = ServerConfig.GOHEI_SIDE_DAMAGE.get();
        var forward = player.getLookAngle();
        // 在准星所在平面内展开，垂直仰射或俯射时各发弹幕仍保持间距。
        var lateral = Vec3.directionFromRotation(0, player.getYRot() - 90);
        double spread = 1.0 - Math.cos(Math.toRadians(ServerConfig.GOHEI_SPREAD.get()));
        var normal = spread > 0 ? forward.cross(lateral).normalize() : Vec3.ZERO;
        for (int i = 0; i < count; i++) {
            // 从中央向两侧成对展开。首发失败时不生成其余弹幕，也不扣费。
            double offset = count % 2 == 0 ? i / 2 + 0.5 : (i + 1) / 2;
            double angle = offset * spacing * (i % 2 == 0 ? 1 : -1);
            double scale = i < base ? 1.0 : sideMultiplier;
            var bullet = new EntityDanmaku(server, player)
                    .setDanmakuType(DanmakuType.BALL).setColor(color).setGravityVelocity(0)
                    .setDamage((float) (damageBase * scale)).setMagicDamage((float) (magicBase * scale))
                    .setHurtEnderman(ender)
                    .playerShot(new PlayerDanmaku(hits, correction, slowing, range));
            double radians = Math.toRadians(angle);
            var aim = angle == 0 ? forward : forward.scale(Math.cos(radians)).add(lateral.scale(Math.sin(radians)));
            if (spread > 0) aim = scatter(bullet, aim, normal, spread);
            bullet.shoot(aim.x, aim.y, aim.z, speed, 0);
            if (!server.addFreshEntity(bullet) && i == 0) return false;
        }
        return true;
    }

    // 围绕各发原有方向在球冠内均匀采样。用弹幕自身的随机源，不消耗玩家的补 P 随机数。
    private static Vec3 scatter(EntityDanmaku bullet, Vec3 aim, Vec3 normal, double spread) {
        var axis = aim.normalize();
        var tangent = normal.cross(axis);
        var random = bullet.getRandom();
        double cos = 1.0 - random.nextDouble() * spread;
        double sin = Math.sqrt(1.0 - cos * cos);
        double phi = random.nextDouble() * Math.TAU;
        double x = sin * Math.cos(phi), y = sin * Math.sin(phi);
        return new Vec3(axis.x * cos + tangent.x * x + normal.x * y,
                axis.y * cos + tangent.y * x + normal.y * y,
                axis.z * cos + tangent.z * x + normal.z * y);
    }

    /** 仅在原版方块交互检查冷却时调用。弹幕仍走 use 的冷却和扣费检查。 */
    public static boolean canTryAltar(ItemStack stack, Level level, BlockPos pos) {
        return isGohei(stack) && level.getBlockState(pos).is(TagBlock.ALTAR_TORII);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState blockState = context.getLevel().getBlockState(pos);
        if (context.getHand() == InteractionHand.OFF_HAND) {
            // 副手只响应鸟居，普通右键不额外扫描周围方块。祭坛不依赖射击开关或 P 点。
            if (!blockState.is(TagBlock.ALTAR_TORII) || !ServerConfig.canUseGohei(context.getHand())) {
                return super.useOn(context);
            }
        } else if (context.getPlayer() instanceof Player player && player.getOffhandItem().getItem() instanceof BlockItem) {
            DEFER_TO_OFFHAND.put(player, player.tickCount);
        }
        List<IMultiBlock> multiBlockList = MultiBlockManager.getMultiBlockList();

        // 检查水平四个方向
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            // 有可能玩家点击的是右侧，故需要判断两个位置
            BlockPos leftPos = pos.relative(direction.getClockWise());
            BlockState leftBlockState = context.getLevel().getBlockState(leftPos);

            for (IMultiBlock multiBlock : multiBlockList) {
                boolean core = multiBlock.isCoreBlock(blockState);
                boolean leftCore = multiBlock.isCoreBlock(leftBlockState);
                if ((!core && !leftCore) || !multiBlock.directionIsSuitable(direction)) {
                    continue;
                }
                // 模板只在服务端可用。候选核心先阻止副手放置，成型后再由服务端挥手、计次。
                if (!(context.getLevel() instanceof ServerLevel serverLevel)) {
                    return InteractionResult.CONSUME;
                }
                if ((core && this.checkAndBuild(context, multiBlock, serverLevel, pos, direction))
                        || (leftCore && this.checkAndBuild(context, multiBlock, serverLevel, leftPos, direction))) {
                    return InteractionResult.SUCCESS_SERVER;
                }
            }
        }

        return super.useOn(context);
    }

    private boolean checkAndBuild(UseOnContext context, IMultiBlock multiBlock, ServerLevel world, BlockPos pos, Direction direction) {
        BlockPos posStart = pos.offset(multiBlock.getCenterPos(direction));
        StructureTemplate template = multiBlock.getTemplate(world, direction);
        if (multiBlock.isMatch(world, posStart, direction, template)) {
            multiBlock.build(world, posStart, direction, template);
            world.playSound(null, pos, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.5f, 1);
            if (context.getPlayer() instanceof ServerPlayer serverPlayer) {
                InitTrigger.MAID_EVENT.trigger(serverPlayer, TriggerType.BUILD_ALTAR);
            }
            return true;
        }
        return false;
    }

    @Override
    public void hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        stack.hurtAndBreak(2, attacker, attacker.getEquipmentSlotForItem(stack));
    }
}
