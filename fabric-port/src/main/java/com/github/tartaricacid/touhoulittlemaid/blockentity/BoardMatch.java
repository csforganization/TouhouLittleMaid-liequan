package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel;
import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import com.github.tartaricacid.touhoulittlemaid.api.game.chess.Position;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig.Match;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.game.MatchReward;
import com.github.tartaricacid.touhoulittlemaid.util.CChessUtil;
import com.github.tartaricacid.touhoulittlemaid.util.WChessUtil;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

/** 真人席位只在双方在线且靠近棋盘时有效。棋局可以续下，奖励资格不能从棋谱或存档复制。 */
public final class BoardMatch {
    private record Seat(UUID uuid, int entity) {
        Seat(LivingEntity person) {
            this(person.getUUID(), person.getId());
        }

        boolean is(LivingEntity person) {
            return person != null && person.getId() == entity && person.getUUID().equals(uuid);
        }
    }

    private static final Set<BoardMatch> ACTIVE = Collections.newSetFromMap(new WeakHashMap<>());
    private static final String CHESS_OPENING = opening();

    private static String opening() {
        Position position = new Position();
        position.fromFen(WChessUtil.INIT);
        return position.toFen();
    }

    private final BlockEntityBoard board;
    private Seat first;
    private Seat second;
    private boolean human;
    private boolean award;
    private boolean setup;
    private long expires;
    private String winner = "";

    BoardMatch(BlockEntityBoard board) {
        this.board = board;
    }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 10 != 0) return;
            for (var match : List.copyOf(ACTIVE)) {
                if (match.board.getLevel() instanceof ServerLevel level && level.getServer() == server) match.validate(level);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> ACTIVE.clear());
    }

    public String winner() {
        return winner;
    }

    public Match rules(boolean players) {
        if (board instanceof BlockEntityGomoku) return players ? Match.GOMOKU_PLAYER : Match.GOMOKU_MAID;
        if (board instanceof BlockEntityCChess) return players ? Match.XIANGQI_PLAYER : Match.XIANGQI_MAID;
        return players ? Match.CHESS_PLAYER : Match.CHESS_MAID;
    }

    public boolean canSeatMaid() {
        return !human && rules(false).enabled.get();
    }

    private boolean initialPosition() {
        if (setup || !board.isPlayerTurn() || board.getChessCounter() != 0 || board.isGameOver()) return false;
        if (board instanceof BlockEntityGomoku gomoku) {
            for (var row : gomoku.getChessData()) for (byte piece : row) if (piece != Point.EMPTY) return false;
            return true;
        }
        if (board instanceof BlockEntityCChess chess) {
            return chess.getChessData().toFen().equals(CChessUtil.INIT + " w");
        }
        return board instanceof BlockEntityWChess chess && chess.getChessData().toFen().equals(CHESS_OPENING);
    }

    private ServerPlayer online(ServerLevel level, Seat seat) {
        if (seat == null) return null;
        var player = level.getServer().getPlayerList().getPlayer(seat.uuid);
        return seat.is(player) && player.level() == level && player.isAlive() && !player.isSpectator()
                && board.getBlockPos().closerToCenterThan(player.position(), 8) ? player : null;
    }

    private boolean validate(ServerLevel level) {
        if (first == null) return false;
        if (!board.isRemoved() && level.isLoaded(board.getBlockPos()) && level.getBlockEntity(board.getBlockPos()) == board
                && rules(human).enabled.get() && online(level, first) != null && expires >= level.getGameTime()
                && (human ? board.seatedMaid() == null && (second == null || online(level, second) != null)
                          : second != null && second.is(board.seatedMaid()))) return true;
        if (human) announce(level, text("match.interrupted"));
        end();
        return false;
    }

    private void announce(ServerLevel level, Component message) {
        var player = online(level, first);
        if (player != null) player.sendSystemMessage(message);
        var other = human ? online(level, second) : null;
        if (other != null) other.sendSystemMessage(message);
    }

    private void end() {
        first = second = null;
        award = human = false;
        ACTIVE.remove(this);
    }

    public void clear(boolean custom) {
        end();
        winner = "";
        setup = custom;
    }

    void save(ValueOutput output) {
        if (!winner.isBlank()) output.putString("MatchWinner", winner);
        if (setup) output.putBoolean("MatchSetup", true);
    }

    void load(ValueInput input) {
        clear(input.getBooleanOr("MatchSetup", false));
        var name = input.getStringOr("MatchWinner", "");
        if (name.matches("[a-zA-Z0-9_]{1,16}")) winner = name;
    }

    private void begin(ServerPlayer player, EntityMaid maid) {
        human = maid == null;
        first = new Seat(player);
        second = human ? null : new Seat(maid);
        award = initialPosition();
        expires = player.level().getGameTime() + (human ? 1200 : 12000);
        ACTIVE.add(this);
    }

    private void prompt(ServerLevel level) {
        var current = online(level, board.isPlayerTurn() ? first : second);
        if (current != null) announce(level, text("match.turn", current.getName()));
    }

    /** 非空返回值表示这次操作已处理，不能继续落子、改盘或重置。 */
    public InteractionResult interact(ServerPlayer player, EntityMaid maid, boolean empty, boolean reset) {
        var level = player.level();
        if (player.isSpectator() || !player.isAlive() || !board.getBlockPos().closerToCenterThan(player.position(), 8)) {
            return InteractionResult.FAIL;
        }
        validate(level);
        if (maid != null) {
            if (!rules(false).enabled.get() && !reset) {
                player.sendSystemMessage(text("match.disabled"));
                return InteractionResult.FAIL;
            }
            if (empty && !reset && !board.isGameOver()) {
                if (first == null && board.isPlayerTurn()) begin(player, maid);
                if (first != null && !first.is(player)) award = false;
            }
            return null;
        }
        if (empty && player.isShiftKeyDown()) {
            if (!rules(true).enabled.get()) {
                player.sendSystemMessage(text("match.disabled"));
                return InteractionResult.FAIL;
            }
            if (!human) {
                if (board.isGameOver()) {
                    player.sendSystemMessage(Component.translatable("message.touhou_little_maid.gomoku.reset"));
                    return InteractionResult.FAIL;
                }
                begin(player, null);
                player.sendSystemMessage(text("match.waiting"));
            } else if (first.is(player) && second == null) {
                end();
                player.sendSystemMessage(text("match.left"));
            } else if (second == null) {
                second = new Seat(player);
                expires = level.getGameTime() + 12000;
                announce(level, text(award ? "match.paired" : "match.casual", online(level, first).getName(), player.getName()));
                prompt(level);
            } else if (first.is(player) || second.is(player)) {
                resign(player);
            } else {
                player.sendSystemMessage(text("match.taken"));
            }
            return InteractionResult.SUCCESS_SERVER;
        }
        if (!human) {
            if (!empty || reset) return null;
            if (board.isGameOver()) {
                player.sendSystemMessage(Component.translatable("message.touhou_little_maid.gomoku.reset"));
                return InteractionResult.FAIL;
            }
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.gomoku.no_maid"));
            if (rules(true).enabled.get()) player.sendSystemMessage(text("match.hint"));
            return InteractionResult.FAIL;
        }
        if (!first.is(player) && (second == null || !second.is(player))) {
            player.sendSystemMessage(text(second == null ? "match.hint" : "match.taken"));
        } else if (second == null) {
            player.sendSystemMessage(text("match.waiting"));
        } else if (reset) {
            resign(player);
        } else if (empty && (board.isPlayerTurn() ? first : second).is(player)) {
            return null;
        } else {
            player.sendSystemMessage(text("match.not_turn"));
        }
        return InteractionResult.FAIL;
    }

    private void resign(ServerPlayer player) {
        var original = first;
        var opponent = second;
        new MaidPanel(text("match.resign"), false).message(text("match.no_reward"))
                .button(text("match.resign"), sender -> {
                    if (!human || sender.level() != board.getLevel() || first != original || second != opponent || !validate(sender.level())
                            || !original.is(sender) && !opponent.is(sender)) return;
                    announce(sender.level(), text("match.resigned", sender.getName()));
                    board.restart(null);
                }).show(player);
    }

    public void moved(ServerPlayer player, EntityMaid maid, LivingEntity mover, boolean won, boolean ended) {
        var level = player.level();
        // 三种棋都已验证请求和着法。残局与读档续局也可以正常落子，但没有完整对局的胜负奖励资格。
        if (maid != null && mover == maid && canSeatMaid() && board.seatedMaid() == maid) {
            MaidActivityRewards.onPlay(maid);
        }
        if (!validate(level) || (maid == null) != human || second == null) return;
        expires = level.getGameTime() + 12000;
        if (!ended) {
            if (human) prompt(level);
            return;
        }
        boolean pay = won && award && (first.is(mover) || second.is(mover));
        var rules = rules(human);
        if (human) {
            if (won) winner = mover.getName().getString();
            announce(level, won ? text("match.winner", mover.getName()) : Component.translatable("message.touhou_little_maid.gomoku.draw"));
        }
        end();
        if (pay) MatchReward.give(rules, mover);
    }
}
