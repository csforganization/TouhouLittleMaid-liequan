package com.github.tartaricacid.touhoulittlemaid.data;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

public class MaidNumAttachment {
    public static final Codec<MaidNumAttachment> CODEC = RecordCodecBuilder.create(ins -> ins.group(
            Codec.INT.fieldOf("num")
                    .forGetter(o -> o.num)
    ).apply(ins, MaidNumAttachment::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, MaidNumAttachment> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.INT, MaidNumAttachment::get,
            MaidNumAttachment::new
    );

    public static final AttachmentType<MaidNumAttachment> TYPE = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "maid_num"),
            builder -> builder
                    .initializer(() -> new MaidNumAttachment(0))
                    .copyOnDeath()
                    .persistent(CODEC)
                    .syncWith(STREAM_CODEC, AttachmentSyncPredicate.all()));

    private int num;

    public MaidNumAttachment(int num) {
        this.num = Math.max(0, num);
    }

    public boolean canAdd() {
        return this.num < getMaxNum();
    }

    public void add() {
        this.add(1);
    }

    public void add(int num) {
        // 默认上限就是 Integer.MAX_VALUE，先提升精度再做边界检查。
        this.num = Math.clamp((long) this.num + num, 0, getMaxNum());
    }

    public void min(int num) {
        if (num <= this.num) {
            this.num -= num;
        } else {
            this.num = 0;
        }
    }

    public void set(int num) {
        this.num = Mth.clamp(num, 0, getMaxNum());
    }

    public int getMaxNum() {
        return MaidConfig.OWNER_MAX_MAID_NUM.get();
    }

    public int get() {
        return this.num;
    }
}
