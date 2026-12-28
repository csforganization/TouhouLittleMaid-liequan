package com.github.tartaricacid.touhoulittlemaid.blockentity;

import net.minecraft.world.level.storage.ValueOutput;
import com.github.tartaricacid.touhoulittlemaid.api.block.IBoardGameEntityBlock;
import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.item.ItemBoardState;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** The server owns the board. A search result is only a proposed move for the current turn. */
public abstract class BlockEntityBoard extends BlockEntityJoy implements IBoardGameEntityBlock {
    private record Pending(UUID id, UUID player, int playerEntityId, UUID seat, UUID maid, long expires) {}

    private @Nullable Pending pending;
    private final BoardMatch match = new BoardMatch(this);

    public BoardMatch match() {
        return match;
    }

    public abstract boolean isPlayerTurn();

    public abstract boolean isGameOver();

    public abstract int getChessCounter();

    protected BlockEntityBoard(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public abstract void reset();

    protected abstract boolean applyPosition(BoardPosition position);

    protected abstract CustomPacketPayload searchRequest(UUID id, EntityMaid maid);

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        // Spectators only render the current board; repetition is adjudicated by the server.
        ChessHistory.omitFromUpdate(tag);
        return tag;
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        match.save(output);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        cancelSearch();
        match.load(input);
    }

    protected final void recoverBoard(ValueInput input) {
        var raw = LegacyRecord.source(input);
        if (raw != null) {
            holdFields(raw, "ChessData", "ChessCounter", "SelectChessPoint", "LatestChessPoint", "Statue",
                    "PlayerTurn", "MatchSetup", "MatchWinner", "Checkmate", "MoveNumberLimit", "Repeat",
                    "ReversibleStart", "ReversibleMoves");
        }
        reset();
    }

    @Override
    public void setSitId(UUID sitId) {
        if (!getSitId().equals(sitId)) cancelSearch();
        super.setSitId(sitId);
    }

    public @Nullable EntityMaid seatedMaid() {
        if (level instanceof ServerLevel server && server.getEntity(getSitId()) instanceof EntitySit seat
                && seat.isAlive() && seat.getFirstPassenger() instanceof EntityMaid maid && maid.isAlive()) {
            return maid;
        }
        return null;
    }

    public boolean canUse(ServerPlayer player, @Nullable EntityMaid maid) {
        if (maid == null || !MaidConfig.MAID_GOMOKU_OWNER_LIMIT.get() || maid.isOwnedBy(player)) return true;
        player.sendSystemMessage(Component.translatable("message.touhou_little_maid.gomoku.not_owner"));
        return false;
    }

    public InteractionResult place(ServerPlayer player, @Nullable EntityMaid maid, ItemStack stack) {
        if (!(stack.getItem() instanceof ItemBoardState item)) return InteractionResult.PASS;
        var position = item.position(stack).orElse(null);
        if (position == null) return InteractionResult.FAIL;
        if (!position.playerTurn() && maid == null) {
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.gomoku.no_maid"));
            return InteractionResult.FAIL;
        }
        if (!applyPosition(position)) return InteractionResult.FAIL;
        match.clear(true);
        finishReset(maid);
        if (!position.playerTurn()) requestMove(player, maid);
        return InteractionResult.SUCCESS_SERVER;
    }

    public InteractionResult restart(@Nullable EntityMaid maid) {
        reset();
        finishReset(maid);
        return InteractionResult.SUCCESS_SERVER;
    }

    private void finishReset(@Nullable EntityMaid maid) {
        if (maid != null) maid.getGameManager().resetStatue();
        refresh();
        level.playSound(null, getBlockPos(), InitSounds.GOMOKU_RESET, SoundSource.BLOCKS, 1.0f, 1.0f);
    }

    public void cancelSearch() {
        pending = null;
    }

    public boolean isThinking() {
        if (pending == null || !(level instanceof ServerLevel server)) return false;
        EntityMaid maid = seatedMaid();
        ServerPlayer player = server.getServer().getPlayerList().getPlayer(pending.player);
        if (!match.canSeatMaid() || server.getGameTime() >= pending.expires || !pending.seat.equals(getSitId())
                || maid == null || !pending.maid.equals(maid.getUUID())
                || player == null || player.getId() != pending.playerEntityId || player.level() != server
                || !player.isAlive() || player.isSpectator() || !getBlockPos().closerToCenterThan(player.position(), 8)
                || (MaidConfig.MAID_GOMOKU_OWNER_LIMIT.get() && !maid.isOwnedBy(player))) {
            cancelSearch();
        }
        return pending != null;
    }

    /** An empty-hand click can restart an interrupted search without replaying the player's move. */
    public InteractionResult requestMove(ServerPlayer player, EntityMaid maid) {
        if (!match.canSeatMaid() || isThinking()) return InteractionResult.FAIL;
        UUID id = UUID.randomUUID();
        pending = new Pending(id, player.getUUID(), player.getId(), getSitId(), maid.getUUID(), level.getGameTime() + 400);
        ServerPlayNetworking.send(player, searchRequest(id, maid));
        return InteractionResult.SUCCESS_SERVER;
    }

    public @Nullable EntityMaid replyMaid(ServerPlayer sender, UUID id) {
        if (!isThinking() || !pending.id.equals(id) || !pending.player.equals(sender.getUUID())
                || sender.getId() != pending.playerEntityId || sender.level() != level) return null;
        return seatedMaid();
    }
}
