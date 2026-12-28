package com.github.tartaricacid.touhoulittlemaid.data;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

public class PowerAttachment {
    /** 初始默认值。实际结算请使用 maximum(player)。 */
    public static final float MAX_POWER = 5.0f;

    public static final Codec<PowerAttachment> CODEC = RecordCodecBuilder.create(ins -> ins.group(
            Codec.FLOAT.fieldOf("power").forGetter(o -> o.power)
    ).apply(ins, PowerAttachment::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, PowerAttachment> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.FLOAT, PowerAttachment::get,
            PowerAttachment::new
    );

    public static final AttachmentType<PowerAttachment> TYPE = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "power"),
            builder -> builder
                    .initializer(() -> new PowerAttachment(0))
                    .copyOnDeath()
                    .persistent(CODEC)
                    .syncWith(STREAM_CODEC, AttachmentSyncPredicate.all()));

    // 普通玩家不创建或同步额外附件。联动修改上限时只向本人同步，死亡和重连后保留。
    private static final AttachmentType<Float> LIMIT = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "power_limit"),
            builder -> builder.persistent(Codec.floatRange(Float.MIN_NORMAL, Float.MAX_VALUE))
                    .syncWith(ByteBufCodecs.FLOAT, AttachmentSyncPredicate.targetOnly()).copyOnDeath());

    public static float maximum(Player player) {
        var limit = player.getAttached(LIMIT);
        return limit != null && Float.isFinite(limit) && limit > 0 ? limit : ServerConfig.playerPowerLimit();
    }

    /** 不把略低于上限的余额四舍五入为已满。 */
    public static String format(float amount) {
        if (!Float.isFinite(amount) || amount < 0) return "?";
        return amount < Integer.MAX_VALUE && amount == (int) amount ? Integer.toString((int) amount) : Float.toString(amount);
    }

    /** 由服务端联动主动调用。还原默认上限时移除覆盖值，降低上限不额外赠送 P 点。 */
    public static void setMaximum(ServerPlayer player, float limit) {
        if (!Float.isFinite(limit) || limit < Float.MIN_NORMAL) throw new IllegalArgumentException("Invalid P limit");
        if (limit == ServerConfig.playerPowerLimit()) player.removeAttached(LIMIT);
        else player.setAttached(LIMIT, limit);
        enforceMaximum(player);
    }

    /** 加入或降低上限时调用。余额没有变化时不写附件，也不发送同步。 */
    public static void enforceMaximum(ServerPlayer player) {
        var current = player.getAttached(TYPE);
        if (current == null) return;
        float balance = current.get();
        float corrected = Float.isFinite(balance) ? Math.clamp(balance, 0, maximum(player)) : 0;
        if (balance != corrected) player.setAttached(TYPE, new PowerAttachment(corrected));
    }

    /** 试算而不修改附件，供祭坛生成成功、归影铃完成全部检查后一次提交。 */
    public static @Nullable PowerAttachment afterPayment(Player player, float cost) {
        var balance = player.getAttached(TYPE);
        float available = balance == null ? 0 : balance.get();
        if (!Float.isFinite(available) || !Float.isFinite(cost) || cost < 0 || available < cost) return null;
        return new PowerAttachment((float) (decimal(available) - decimal(cost)));
    }

    private float power;

    public PowerAttachment(float power) {
        this.power = power;
    }

    public void add(float points) {
        add(points, ServerConfig.playerPowerLimit());
    }

    public void add(float points, float limit) {
        this.power = Math.min(limit, (float) (decimal(power) + decimal(points)));
    }

    /** 掉落值的单位是百分之一 P。只将超出上限的完整单位交给经验换算。 */
    public int collect(int hundredths, float limit) {
        if (hundredths <= 0) return 0;
        double before = Float.isFinite(power) ? decimal(Math.clamp(power, 0, limit)) : 0;
        double total = before + hundredths / 100.0;
        power = Math.min(limit, (float) total);
        if (power < limit) return 0;
        long overflow = Math.round((total - decimal(limit)) * 1_000_000);
        return (int) (Math.max(overflow, 0) / 10_000);
    }

    // 存档仍是 float。常见的整分值一次命中，只有原值能无损往返时才采用更短的小数。
    // 余额判断仍在换算前严格比较，差一个 float 单位也不能支付满额费用。
    private static double decimal(float amount) {
        for (int scale = 100; scale <= 1_000_000; scale *= 10) {
            double rounded = Math.rint((double) amount * scale) / scale;
            if ((float) rounded == amount) return rounded;
        }
        return amount;
    }

    /** 御币按百万分之一 P 结算。先消除存档 float 的尾差，避免大余额连续扣费时丢失最后一轮。 */
    public static long micros(float amount) {
        return Math.round(decimal(amount) * 1_000_000);
    }

    public void min(float points) {
        if (points <= this.power) {
            this.power = (float) (decimal(power) - decimal(points));
        } else {
            this.power = 0.0f;
        }
    }

    public void set(float points) {
        this.power = Mth.clamp(points, 0, ServerConfig.playerPowerLimit());
    }

    public float get() {
        return this.power;
    }

    public PowerAttachment copy() {
        return new PowerAttachment(this.power);
    }
}
