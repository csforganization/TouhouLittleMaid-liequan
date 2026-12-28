package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Statue;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGomoku;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidGomokuAI;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;

import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record GomokuServerPackage(BlockPos pos, Point point, UUID requestId) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<GomokuServerPackage> TYPE = new CustomPacketPayload.Type<>(modLoc("gomoku_to_server"));
    public static final StreamCodec<ByteBuf, GomokuServerPackage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC,
            GomokuServerPackage::pos,
            Point.POINT_STREAM_CODEC,
            GomokuServerPackage::point,
            UUIDUtil.STREAM_CODEC, GomokuServerPackage::requestId,
            GomokuServerPackage::new
    );

    public static void handle(GomokuServerPackage message, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer sender = context.player();
            Level level = sender.level;
            if (!level.isLoaded(message.pos)) {
                return;
            }
            if (level.getBlockEntity(message.pos) instanceof BlockEntityGomoku gomoku) {
                EntityMaid maid = gomoku.replyMaid(sender, message.requestId);
                Point aiPoint = message.point;
                if (maid == null || gomoku.getStatue() != Statue.IN_PROGRESS || gomoku.isPlayerTurn()
                        || gomoku.getChessCounter() <= 0 || aiPoint.type != Point.WHITE
                        || aiPoint.x < 0 || aiPoint.x >= 15 || aiPoint.y < 0 || aiPoint.y >= 15
                        || gomoku.getChessData()[aiPoint.x][aiPoint.y] != Point.EMPTY) return;
                gomoku.setChessData(aiPoint.x, aiPoint.y, aiPoint.type);
                Statue statue = MaidGomokuAI.getStatue(gomoku.getChessData(), aiPoint);
                gomoku.setStatue(statue);
                maid.swing(InteractionHand.MAIN_HAND);
                if (statue == Statue.WIN) {
                    maid.getGameManager().markStatue(true);
                }
                level.playSound(null, message.pos, InitSounds.GOMOKU, SoundSource.BLOCKS, 1.0f, 0.8F + level.getRandom().nextFloat() * 0.4F);
                if (statue == Statue.IN_PROGRESS) {
                    gomoku.setPlayerTurn(true);
                }
                gomoku.match().moved(sender, maid, maid, statue == Statue.WIN, statue != Statue.IN_PROGRESS);
                gomoku.refresh();
            }
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
