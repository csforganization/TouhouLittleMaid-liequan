package com.github.tartaricacid.touhoulittlemaid.admin;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.item.ItemRecallBell;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserAction;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.Detail;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.Row;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNameFilterPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNamesPackage;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;
import static com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserAction.*;
import static com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.*;

/** 每位玩家最多保留一页会话。OP 权限和归影铃的持有、归属均由服务端独立校验。 */
public final class MaidBrowser {
    private static final Map<ServerPlayer, MaidBrowser> OPEN_PAGES = new WeakHashMap<>();

    private record Matches(MaidDirectory directory, List<Row> rows, int selected, Set<String> aliases) {}

    @Nullable private final ItemRecallBell.Use bell;
    private boolean loading;
    private UUID token = OPEN;
    private long expires, lastRequest;
    private int budget = 10;
    private MaidDirectory directory;
    private int mode, offset;
    private UUID family;
    private String query = "";
    private Set<String> names = Set.of();
    private MaidDirectory.Names labels;
    private List<Row> results;
    private int selected = NONE;
    private MaidArchive.Entry target;
    private List<MaidSlots.Slot> slots = List.of();
    private Detail detail;
    private int pending = NONE;
    private ItemStack carrier = ItemStack.EMPTY;

    private MaidBrowser(ServerPlayer player, @Nullable ItemRecallBell.Use bell) {
        this.bell = bell;
        if (bell != null) {
            mode = BELL;
            family = player.getUUID();
        }
        lastRequest = player.level().getGameTime();
        expires = lastRequest + 12000;
        results = List.of();
    }

    public static void init() {
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> OPEN_PAGES.clear());
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 200 != 0 || OPEN_PAGES.isEmpty()) return;
            var iterator = OPEN_PAGES.entrySet().iterator();
            while (iterator.hasNext()) {
                var e = iterator.next();
                var player = e.getKey();
                if (player.hasDisconnected() || player.level().getGameTime() > e.getValue().expires) {
                    iterator.remove();
                    if (!player.hasDisconnected()) e.getValue().notifyExpired(player);
                }
            }
        });
    }

    static boolean open(ServerPlayer player) {
        if (!ServerPlayNetworking.canSend(player, MaidBrowserPackage.TYPE)) return false;
        if (!AdminPanel.allowed(player)) return true;
        var page = new MaidBrowser(player, null);
        OPEN_PAGES.put(player, page);
        page.load(player, true, true, "");
        return true;
    }

    public static void openBell(ServerPlayer player, ItemRecallBell.Use bell) {
        if (!bell.heldBy(player) || !ServerPlayNetworking.canSend(player, MaidBrowserPackage.TYPE)) {
            player.sendSystemMessage(text("bell.expired"));
            return;
        }
        var previous = OPEN_PAGES.get(player);
        if (previous != null && previous.bell != null && previous.loading && previous.allowed(player)) return;
        var page = new MaidBrowser(player, bell);
        OPEN_PAGES.put(player, page);
        page.load(player, true, true, "");
    }

    static void close(ServerPlayer player) {
        OPEN_PAGES.remove(player);
    }

    private void notifyExpired(ServerPlayer player) {
        finish(player, bell == null ? "expired" : "bell.expired");
    }

    private void finish(ServerPlayer player, String notice) {
        player.sendSystemMessage(text(notice));
        ServerPlayNetworking.send(player, new MaidBrowserPackage(token, OPEN, mode, "", 0, 0,
                List.of(), NONE, Optional.empty(), NONE, notice));
    }

    private boolean allowed(ServerPlayer player) {
        if (player.level().getGameTime() > expires || player.containerMenu != player.inventoryMenu) return false;
        if (bell != null) return mode == BELL && player.getUUID().equals(family) && bell.heldBy(player);
        return AdminPanel.allowed(player);
    }

    private static MaidBrowser authorize(ServerPlayer player, UUID token, int action) {
        var page = OPEN_PAGES.get(player);
        if (page == null || page.token.equals(OPEN) || !page.token.equals(token)) return null;
        if (action == CLOSE || action == BACK && page.bell != null) {
            close(player);
            return null;
        }
        long now = player.level().getGameTime();
        if (!page.allowed(player)) {
            close(player);
            page.notifyExpired(player);
            return null;
        }
        if (action == BACK) {
            AdminPanel.open(player);
            return null;
        }
        if (page.loading) return null;
        // 允许短时连点。持续翻页、搜索或读取快照的上限是每两刻一次。
        page.budget = (int) Math.clamp(page.budget + now - page.lastRequest, 0L, 10L);
        page.lastRequest = now;
        if (page.budget < 2) {
            page.send(player, "browser.slow");
            return null;
        }
        page.budget -= 2;
        return page;
    }

    public static void search(ServerPlayer player, MaidNameFilterPackage request) {
        var page = authorize(player, request.token(), SEARCH);
        if (page == null) return;
        if (page.pending != NONE || !ServerPlayNetworking.canSend(player, MaidNamesPackage.TYPE)) {
            page.send(player, "expired");
            return;
        }
        if (request.query().isEmpty()) {
            if (page.labels == null && request.matches().length == 0) page.sendNames(player);
            else page.send(player, "expired");
            return;
        }
        BitSet matches = BitSet.valueOf(request.matches());
        if (page.labels == null || page.labels.limited() || matches.length() > page.labels.labels().size()) {
            page.send(player, "expired");
            return;
        }
        if (!page.query.equals(request.query())) {
            page.query = request.query();
            page.offset = 0;
            page.clearSelection();
        }
        page.load(player, false, false, "", matches);
    }

    private void sendNames(ServerPlayer player) {
        loading = true;
        directory.names(mode == OWNERS, family).whenCompleteAsync((value, error) -> {
            if (OPEN_PAGES.get(player) != this || player.hasDisconnected()) return;
            loading = false;
            if (!allowed(player)) {
                close(player);
                notifyExpired(player);
                return;
            }
            if (error != null) {
                TouhouLittleMaid.LOGGER.warn("Maid name lookup unavailable ({})", error.getClass().getSimpleName());
                value = new MaidDirectory.Names(List.of(), true);
            }
            labels = value;
            ServerPlayNetworking.send(player, new MaidNamesPackage(token, value.labels(), value.limited()));
        }, player.level().getServer());
    }

    public static void handle(ServerPlayer player, MaidBrowserAction request) {
        var page = authorize(player, request.token(), request.action());
        if (page == null) return;
        if (page.pending == NONE && request.action() == SEARCH) {
            page.query = request.query();
            page.names = page.mode == OWNERS || page.query.isBlank() ? Set.of() : Set.copyOf(request.names());
            page.offset = 0;
            page.clearSelection();
            page.load(player, false, false, "");
        } else if (page.pending == NONE && request.action() == REFRESH) {
            page.load(player, true, false, "");
        } else if (page.pending != NONE && request.action() == CONFIRM) {
            if (page.bell != null) {
                close(player);
                var result = page.pending == RECALL ? MaidArchive.get(player.level()).recall(player, page.target, page.bell)
                        : MaidArchive.Result.CHANGED;
                page.finish(player, result == MaidArchive.Result.SUCCESS ? "bell.received"
                        : "result." + result.name().toLowerCase(Locale.ROOT));
                if (result == MaidArchive.Result.SUCCESS) ItemRecallBell.notifyNearby(player);
                return;
            }
            String notice = page.confirm(player);
            page.load(player, true, false, notice);
        } else {
            page.send(player, page.apply(player, request));
        }
    }

    private String apply(ServerPlayer player, MaidBrowserAction request) {
        int index = request.index();
        if (pending != NONE) {
            if (request.action() == CANCEL) {
                pending = NONE;
                carrier = ItemStack.EMPTY;
                return "";
            }
            return "expired";
        }
        // 归影铃只能在自己的目录内选人和召回。客户端不能切换范围、登记、删物或操作外观。
        if (bell != null && request.action() != PAGE && request.action() != SELECT && request.action() != STEP
                && !(request.action() == REQUEST && index == RECALL)) return "expired";
        switch (request.action()) {
            case MODE -> {
                if (index != ALL && index != OWNERS) return "expired";
                if (index == mode) return "";
                mode = index;
                family = null;
                resetFilter();
            }
            case PAGE -> {
                if (index != 1 && index != -1) return "expired";
                int start = offset + index * PAGE_SIZE;
                if (start < 0 || start >= results.size()) return "expired";
                offset = start;
                clearSelection();
            }
            case SELECT -> {
                if (index < 0 || index >= visible().size()) return "expired";
                if (mode == OWNERS) {
                    family = visible().get(index).owner();
                    mode = FAMILY;
                    resetFilter();
                    if (!results.isEmpty()) select(player, 0);
                } else {
                    select(player, offset + index);
                }
            }
            case STEP -> {
                if (selected == NONE || index != 1 && index != -1) return "expired";
                select(player, Math.floorMod(selected + index, results.size()));
            }
            case REQUEST -> {
                if (index == REGISTER) {
                    carrier = player.getMainHandItem().copy();
                } else if (index == REVOKE_YSM) {
                    if (target == null || detail == null || detail.ysm().filter(YsmLook::canRevoke).isEmpty()) return "expired";
                } else if (index == PURGE) {
                    if (target == null || detail == null && !target.state().equals("legacy")) return "expired";
                } else if (target == null || detail == null || index != RECALL && (index < 0 || index >= slots.size())) {
                    return "expired";
                }
                pending = index;
            }
            default -> { return "expired"; }
        }
        return "";
    }

    private void resetFilter() {
        labels = null;
        query = "";
        names = Set.of();
        results = directory.filter(mode == OWNERS, family, query, names);
        offset = 0;
        clearSelection();
    }

    private void clearSelection() {
        selected = NONE;
        detail = null;
        target = null;
        slots = List.of();
    }

    // 后台任务只读取一次性捕获的名字、UUID 和目录。权限、实体、物品和发包留在主线程。
    private void load(ServerPlayer player, boolean refresh, boolean first, String notice) {
        load(player, refresh, first, notice, null);
    }

    private void load(ServerPlayer player, boolean refresh, boolean first, String notice, BitSet matches) {
        if (refresh) labels = null;
        loading = true;
        var snapshot = labels;
        UUID keep = selected == NONE ? null : results.get(selected).id();
        String keyword = query;
        var aliases = names;
        boolean owners = mode == OWNERS;
        UUID owner = family;
        var level = player.level();
        CompletableFuture<MaidDirectory> source;
        if (refresh) {
            var archive = MaidArchive.get(level);
            source = bell == null ? archive.directory(level) : archive.ownerDirectory(level, owner, player.getGameProfile().name());
        } else {
            source = CompletableFuture.completedFuture(directory);
        }
        source.thenApplyAsync(index -> {
            Set<String> matched = aliases;
            if (matches != null) {
                matched = HashSet.newHashSet(matches.cardinality());
                for (int i = matches.nextSetBit(0); i >= 0; i = matches.nextSetBit(i + 1)) {
                    matched.add(snapshot.labels().get(i));
                }
            }
            var rows = index.filter(owners, owner, keyword, matched);
            int pos = first && !rows.isEmpty() ? 0 : NONE;
            if (keep != null) {
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).id().equals(keep)) {
                        pos = i;
                        break;
                    }
                }
            }
            return new Matches(index, rows, pos, matched);
        }, Util.backgroundExecutor()).whenCompleteAsync((match, error) -> {
            if (OPEN_PAGES.get(player) != this || player.hasDisconnected()) return;
            loading = false;
            if (error != null || !allowed(player)) {
                if (error != null) TouhouLittleMaid.LOGGER.warn("Maid directory unavailable", error);
                close(player);
                notifyExpired(player);
                return;
            }
            names = match.aliases;
            directory = match.directory;
            results = match.rows;
            offset = Math.min(offset, Math.max(0, results.size() - 1) / PAGE_SIZE * PAGE_SIZE);
            clearSelection();
            if (match.selected != NONE) select(player, match.selected);
            send(player, notice);
        }, level.getServer());
    }

    private void select(ServerPlayer player, int pos) {
        clearSelection();
        selected = pos;
        offset = pos / PAGE_SIZE * PAGE_SIZE;
        var row = results.get(pos);
        if (bell != null && !player.getUUID().equals(row.owner())) return;
        var archive = MaidArchive.get(player.level());
        var entry = archive.find(row.id());
        if (entry == null && row.state().equals("legacy")) {
            var old = archive.legacyEntry(player.level(), row.owner(), row.id());
            if (old != null && MaidDirectory.plain(old.name(), 96).equals(row.name())) target = old;
            return;
        }
        if (entry == null || !entry.owner().equals(row.owner()) || !entry.state().equals(row.state())
                || !MaidDirectory.plain(entry.name(), 96).equals(row.name())) return;
        try {
            var maid = archive.view(player.level(), entry);
            if (maid == null) return;
            var inventory = MaidSlots.items(maid);
            if (inventory.size() > 128) return;
            var icons = inventory.stream().map(MaidSlots.Slot::preview).toList();
            detail = new Detail(MaidDirectory.plain(maid.getModelId(), 256),
                    MaidDirectory.plain(maid.getTask().getUid().toString(), 256), maid.getFavorability(), maid.getExperience(), icons,
                    bell == null ? YsmMaidLooks.describe(player, entry.id()) : Optional.empty());
            target = entry;
            // 归影铃只预览物品，不需要保留管理操作所用的完整物品栈和组件。
            if (bell == null) slots = inventory;
        } catch (RuntimeException error) {
            // 单个旧档或联动物品异常时保留可翻页的列表，不给出任何可提交的槽位。
            TouhouLittleMaid.LOGGER.warn("Unable to preview archived maid {} ({})", row.id(), error.getClass().getSimpleName());
        }
    }

    // YSM 已核验自己的 OP 权限。只在选中窗口有效期内借用相同版本的已发布包。
    static long inspectionRevision(ServerPlayer player, UUID id) {
        var page = OPEN_PAGES.get(player);
        if (page == null || page.bell != null || page.target == null || page.detail == null || !page.target.id().equals(id)
                || player.level().getGameTime() > page.expires || player.containerMenu != player.inventoryMenu
                || !MaidArchive.get(player.level()).currentForAppearance(page.target)) return 0;
        var saved = page.detail.ysm().orElse(null);
        return saved != null && saved.uploaded() && saved.canRevoke() ? saved.revision() : 0;
    }

    private String confirm(ServerPlayer player) {
        var archive = MaidArchive.get(player.level());
        int choice = pending;
        pending = NONE;
        MaidArchive.Result result;
        if (choice == REGISTER) {
            result = ItemStack.matches(carrier, player.getMainHandItem()) ? archive.register(player) : MaidArchive.Result.CHANGED;
            carrier = ItemStack.EMPTY;
        } else if (choice == REVOKE_YSM) {
            String notice = YsmMaidLooks.revoke(player, target, detail.ysm().orElse(null));
            player.sendSystemMessage(text(notice));
            return notice;
        } else if (choice == PURGE) {
            result = archive.purge(player, target, slots);
        } else if (choice == RECALL) {
            result = archive.recall(player, target);
        } else {
            result = archive.delete(player.level(), target, slots.get(choice));
        }
        player.sendSystemMessage(text("result." + result.name().toLowerCase(Locale.ROOT)));
        return "result." + result.name().toLowerCase(Locale.ROOT);
    }

    private List<Row> visible() {
        return results.subList(offset, Math.min(offset + PAGE_SIZE, results.size()));
    }

    private void send(ServerPlayer player, String notice) {
        var previous = token;
        token = UUID.randomUUID();
        expires = player.level().getGameTime() + 12000;
        ServerPlayNetworking.send(player, new MaidBrowserPackage(previous, token, mode, query, offset, results.size(),
                List.copyOf(visible()), selected == NONE ? NONE : selected - offset, Optional.ofNullable(detail), pending, notice));
    }
}
