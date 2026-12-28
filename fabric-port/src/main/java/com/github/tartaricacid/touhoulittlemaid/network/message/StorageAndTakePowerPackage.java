package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEditorAccess;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.data.MaidNumAttachment;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record StorageAndTakePowerPackage(BlockPos pos, float powerNum,
                                         boolean isStorage) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<StorageAndTakePowerPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("save_and_take_power"));
    public static final StreamCodec<ByteBuf, StorageAndTakePowerPackage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC,
            StorageAndTakePowerPackage::pos,
            ByteBufCodecs.FLOAT,
            StorageAndTakePowerPackage::powerNum,
            ByteBufCodecs.BOOL,
            StorageAndTakePowerPackage::isStorage,
            StorageAndTakePowerPackage::new
    );

    public static void handle(StorageAndTakePowerPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            if (message.powerNum != 1
                    || !(BlockEditorAccess.current(sender, message.pos) instanceof BlockEntityMaidBeacon beacon)) {
                return;
            }
            PowerAttachment power = sender.getAttachedOrCreate(InitDataAttachment.POWER_NUM);
            MaidNumAttachment maidNum = sender.getAttachedOrCreate(InitDataAttachment.MAID_NUM);
            if (message.isStorage) {
                storageLogic(message.powerNum, power, beacon);
            } else {
                takeLogic(message.powerNum, power, beacon, PowerAttachment.maximum(sender));
            }
            ServerPlayNetworking.send(sender, new SyncDataPackage(power.get(), maidNum.get()));
        });
    }

    private static void storageLogic(float powerNum, PowerAttachment playerPower, BlockEntityMaidBeacon beacon) {
        float stored = beacon.getStoragePower();
        float amount = Math.min(powerNum, beacon.getMaxStorage() - stored);
        // 降容后不能反向转账；余额相差太大、其中一端无法表示这笔变化时也不转。
        if (playerPower.get() >= powerNum && amount >= Math.ulp(stored)
                && playerPower.get() - amount < playerPower.get()) {
            playerPower.min(amount);
            beacon.setStoragePower(stored + amount);
        }
    }

    private static void takeLogic(float powerNum, PowerAttachment playerPower, BlockEntityMaidBeacon beacon, float limit) {
        float stored = beacon.getStoragePower();
        float amount = Math.min(powerNum, limit - playerPower.get());
        if (stored >= powerNum && amount >= stored - Math.nextDown(stored)) {
            beacon.setStoragePower(stored - amount);
            playerPower.add(amount, limit);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
