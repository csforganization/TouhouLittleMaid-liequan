package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.PlaySoundSourceEvent;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Statue;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityCChess;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGomoku;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityWChess;
import com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidGomokuAI;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.network.client.CChessToClientPackageProxy;
import com.github.tartaricacid.touhoulittlemaid.network.client.WChessToClientPackageProxy;
import com.github.tartaricacid.touhoulittlemaid.network.message.*;
import com.google.gson.Gson;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.dialog.MultiButtonDialogScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Only installed in disposable clients. Normal AI is tested before delaying individual search requests. */
final class BoardProbe implements SessionProbe.Scenario {
    private static boolean observing;
    private final List<CustomPacketPayload> received = new ArrayList<>();
    private String pending;
    private int settle;
    private int denied;
    private int unseated;

    BoardProbe() {
        if (!observing) {
            PlaySoundSourceEvent.CALLBACK.register(event -> {
                if (event.getSound() instanceof MaidSoundInstance sound && !sound.isTestSound()
                        && (event.getName().equals("maid.ai.game_win") || event.getName().equals("maid.ai.game_lost"))) {
                    System.out.println("TLM_BOARD_VOICE " + sound.getMaid().getUUID() + " " + event.getName());
                }
            });
            observing = true;
        }
    }

    private static void collect(ContainerEventHandler widget, java.util.List<Button> buttons) {
        for (var child : widget.children()) {
            if (child instanceof Button button) buttons.add(button);
            if (child instanceof ContainerEventHandler panel) collect(panel, buttons);
        }
    }

    void request(String command) {
        if (pending != null) throw new AssertionError("Unfinished " + pending);
        pending = command;
        settle = command.startsWith("TIP ") || command.startsWith("SHOT ") ? 8 : 3;
    }

    @Override
    public void message(Component message) {
        if (!(message.getContents() instanceof TranslatableContents text)) return;
        switch (text.getKey()) {
            case "message.touhou_little_maid.gomoku.not_owner" -> denied++;
            case "message.touhou_little_maid.gomoku.no_maid" -> unseated++;
            case "commands.list.players" -> System.out.println("TLM_BOARD fence");
        }
    }

    private record View(String data, int moves, boolean player, int selection, boolean ended) {}

    private static View view(Minecraft mc, BlockPos pos) {
        return switch (mc.level.getBlockEntity(pos)) {
            case BlockEntityGomoku b -> {
                StringBuilder cells = new StringBuilder();
                for (byte[] row : b.getChessData()) for (byte cell : row) cells.append(cell);
                Point last = b.getLatestChessPoint();
                yield new View(cells.toString(), b.getChessCounter(), b.isPlayerTurn(),
                        last.type == 0 ? -1 : last.x * 15 + last.y, b.getStatue() != Statue.IN_PROGRESS);
            }
            case BlockEntityCChess b -> new View(b.getChessData().toFen(), b.getChessCounter(), b.isPlayerTurn(),
                    b.getSelectChessPoint(), b.isGameOver());
            case BlockEntityWChess b -> new View(b.getChessData().toFen(), b.getChessCounter(), b.isPlayerTurn(),
                    b.getSelectChessPoint(), b.isGameOver());
            case null, default -> null;
        };
    }

    private <T extends CustomPacketPayload> void hold(CustomPacketPayload.Type<T> type) {
        // Connection-local only; the next login uses the mod's original receivers again.
        if (ClientPlayNetworking.unregisterReceiver(type.id()) == null || !ClientPlayNetworking.registerReceiver(type,
                (message, context) -> context.client().execute(() -> received.add(message)))) {
            throw new AssertionError("Cannot defer " + type.id());
        }
    }

    private void reply(int index, String action) {
        switch (received.get(index)) {
            case GomokuClientPackage p -> {
                Point move = switch (action) {
                    case "COLOR" -> new Point(6, 6, Point.BLACK);
                    case "OCCUPIED" -> new Point(7, 7, Point.WHITE);
                    case "BOUNDS" -> new Point(15, 1, Point.WHITE);
                    case "OK" -> new Point(6, 6, Point.WHITE);
                    default -> throw new AssertionError(action);
                };
                ClientPlayNetworking.send(new GomokuServerPackage(p.pos(), move, p.requestId()));
            }
            case CChessToClientPackage p -> {
                if (action.equals("OK")) CChessToClientPackageProxy.handle(p);
                else ClientPlayNetworking.send(new CChessToServerPackage(p.pos(), Integer.parseInt(action), p.requestId()));
            }
            case WChessToClientPackage p -> {
                if (action.equals("OK")) WChessToClientPackageProxy.handle(p);
                else ClientPlayNetworking.send(new WChessToServerPackage(p.pos(), Integer.parseInt(action), p.requestId()));
            }
            default -> throw new AssertionError("Unexpected search");
        }
    }

    @Override
    public void tick(Minecraft mc) {
        if (pending == null || mc.player == null || mc.level == null || mc.gameMode == null || settle-- > 0) return;
        String[] args = pending.split(" ");
        var hand = mc.player.getMainHandItem();
        switch (args[0]) {
            case "HAND" -> {
                if (!BuiltInRegistries.ITEM.getKey(hand.getItem()).toString().equals(args[1])) return;
                var state = hand.get(InitDataComponent.BOARD_STATE);
                if (!(state == null ? "-" : state.data().replace(' ', '_')).equals(args[2])) return;
            }
            case "RESIGN" -> {
                if (!(mc.gui.screen() instanceof MultiButtonDialogScreen screen)) return;
                var buttons = new ArrayList<Button>();
                collect(screen, buttons);
                var label = Component.translatable("panel.touhou_little_maid.match.resign").getString();
                buttons.stream().filter(b -> b.getMessage().getString().equals(label)).findFirst().orElseThrow()
                        .onPress(new MouseButtonInfo(0, 0));
            }
            case "CLICK", "SEAT" -> {
                if (mc.gui.screen() != null) return;
                boolean shift = args[0].equals("SEAT");
                mc.options.keyShift.setDown(shift);
                if (mc.player.isShiftKeyDown() != shift) return;
                var hit = new Vec3(Double.parseDouble(args[1]), Double.parseDouble(args[2]), Double.parseDouble(args[3]));
                var pos = BlockPos.containing(hit.x, hit.y - 0.001, hit.z);
                if (mc.level.isEmptyBlock(pos)) return;
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, pos, false));
                mc.options.keyShift.setDown(false);
            }
            case "VIEW" -> {
                var now = view(mc, new BlockPos(Integer.parseInt(args[1]), 80, 8));
                if (now == null) return;
                if (args.length > 2 && (now.player != Boolean.parseBoolean(args[2]) || now.moves != Integer.parseInt(args[3]))) return;
                System.out.println("TLM_VIEW " + new Gson().toJson(now));
            }
            case "RECORD" -> {
                if (!(mc.level.getEntity(UUID.fromString(args[1])) instanceof EntityMaid maid)) return;
                var record = maid.getGameManager();
                String state = record.getGomokuWinCount() + ":" + MaidGomokuAI.getRank(maid) + ":" + maid.getFavorability()
                        + ":" + (record.isWin() ? "win" : record.isLost() ? "lost" : "none")
                        + ":" + (maid.getVehicle() instanceof EntitySit ? "seat" : "off");
                if (!args[2].equals(state)) {
                    if (settle < -80) throw new AssertionError(pending + " got " + state);
                    return;
                }
            }
            case "DENIALS" -> {
                if (denied != Integer.parseInt(args[1]) || unseated != Integer.parseInt(args[2])) return;
            }
            case "OUTCOME" -> {
                var board = mc.level.getBlockEntity(new BlockPos(Integer.parseInt(args[1]), 80, 8));
                if (board instanceof BlockEntityGomoku g && args[2].equals("draw")) {
                    if (g.getStatue() != Statue.DRAW) throw new AssertionError("Expected full-board draw");
                } else if (board instanceof BlockEntityWChess b) {
                    if (!b.isGameOver() || b.isStalemate() != args[2].equals("stalemate")
                            || b.isCheckmate() != args[2].equals("mate") || b.isRepeat() || b.isMoveNumberLimit()) {
                        throw new AssertionError("Wrong outcome: " + b.getChessData().toFen());
                    }
                } else throw new AssertionError(pending);
            }
            case "HOLD" -> {
                hold(GomokuClientPackage.TYPE);
                hold(CChessToClientPackage.TYPE);
                hold(WChessToClientPackage.TYPE);
            }
            case "RECEIVED" -> {
                if (received.size() != Integer.parseInt(args[1])) return;
            }
            case "TURN" -> {
                int index = Integer.parseInt(args[1]);
                if (received.size() <= index) return;
                if (received.size() != index + 1) throw new AssertionError("Duplicate request");
                String turn = switch (received.get(index)) {
                    case GomokuClientPackage p -> "gomoku " + p.pos().getX() + " " + p.requestId();
                    case CChessToClientPackage p -> "cchess " + p.pos().getX() + " " + p.requestId();
                    case WChessToClientPackage p -> "wchess " + p.pos().getX() + " " + p.requestId();
                    default -> throw new AssertionError("Unexpected request");
                };
                System.out.println("TLM_TURN " + mc.player.getId() + " " + turn);
            }
            case "PLAY" -> {
                var pos = new BlockPos(Integer.parseInt(args[2]), 80, 8);
                var id = UUID.fromString(args[3]);
                // Use exactly the same legal move on every connection, including rejected replies.
                ClientPlayNetworking.send(switch (args[1]) {
                    case "gomoku" -> new GomokuServerPackage(pos, new Point(6, 6, Point.WHITE), id);
                    case "cchess" -> new CChessToServerPackage(pos, 99 + (115 << 8), id);
                    case "wchess" -> new WChessToServerPackage(pos, 20 + (36 << 7), id);
                    default -> throw new AssertionError(args[1]);
                });
                mc.player.connection.sendCommand("list");
            }
            case "REPLY" -> reply(Integer.parseInt(args[1]), args[2]);
            case "INVENTORY" -> mc.gui.setScreen(new InventoryScreen(mc.player));
            case "CREATIVE" -> {
                if (!mc.player.isCreative()) return;
                BoardPreview.creative(mc);
            }
            case "SHIFT" -> BoardPreview.hover(mc, Boolean.parseBoolean(args[1]));
            case "SHOT" -> {
                if (mc.gui.screen() != null) return;
                BoardPreview.screenshot(mc, args[1], pending);
                pending = null;
                return;
            }
            case "TIP" -> {
                if (!BoardPreview.capture(mc, args, pending)) return;
                pending = null;
                return;
            }
            case "CLOSE" -> mc.gui.setScreen(null);
            default -> throw new AssertionError(pending);
        }
        System.out.println("TLM_BOARD done " + pending);
        pending = null;
    }
}
