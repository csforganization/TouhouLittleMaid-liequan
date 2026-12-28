package com.github.tartaricacid.touhoulittlemaid.admin;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.YsmLook;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Showcase 没有对外开放女仆管理接口。只在 OP 查询与确认时连接当前服务器的外观库。 */
public final class YsmMaidLooks {
    private static final String PACKAGE = "org.openysm.showcase.publication.";
    private static boolean warned;
    private static final Api API = connect();

    private YsmMaidLooks() {}

    private static Api connect() {
        if (!FabricLoader.getInstance().isModLoaded("openysm_showcase_server")) return null;
        try {
            return new Api();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return null;
        }
    }

    private static void warn(Throwable failure) {
        if (!warned) {
            warned = true;
            TouhouLittleMaid.LOGGER.warn("OpenYSM maid management unavailable ({})", failure.getClass().getSimpleName());
        }
    }

    private static boolean operator(ServerPlayer player) {
        return player.permissions().hasPermission(Permissions.COMMANDS_ADMIN)
                || player.level().getServer().getPlayerList().getOps().get(player.nameAndId()) != null;
    }

    static Optional<YsmLook> describe(ServerPlayer player, UUID id) {
        if (API == null || !operator(player)) return Optional.empty();
        try {
            var state = API.read(player, id);
            return state == null ? Optional.empty() : Optional.ofNullable(API.describe(state));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return Optional.empty();
        }
    }

    /** 只扩展 OP 已打开的查看会话。YSM 仍负责权限、版本、传输限额和读取期间的引用。 */
    public static Object inspection(Object store, UUID id, Object peer) {
        if (API == null) return null;
        try {
            ServerPlayer player = (ServerPlayer) API.player.invoke(peer);
            if (player == null) return null;
            long revision = MaidBrowser.inspectionRevision(player, id);
            if (revision == 0) return null;
            var saved = API.snapshot.invoke(store, id);
            return saved != null && (long) API.revision.invoke(saved) == revision ? saved : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return null;
        }
    }

    static String revoke(ServerPlayer player, MaidArchive.Entry target, YsmLook expected) {
        if (API == null || expected == null || !expected.canRevoke() || !operator(player) || !AdminPanel.allowed(player)) {
            return "result.changed";
        }
        var archive = MaidArchive.get(player.level());
        UUID id = target.id();
        if (!archive.currentForAppearance(target)) return "result.changed";
        var maid = archive.live(id);
        if (maid != null && (maid.getOwnerReference() == null || !target.owner().equals(maid.getOwnerReference().getUUID())
                || !target.name().equals(maid.getName().getString()) || target.generation() != maid.archiveGeneration
                || target.revision() != maid.archiveRevision)) return "result.changed";
        try {
            var s = API.read(player, id);
            if (s == null || s.saved == null || !expected.equals(API.describe(s))) return "result.changed";
            // 仅切换模式会保留旧 blob，直接删记录则可能回到 VANILLA。显式空 PUBLIC 继承 YSM 默认外观。
            if (!(boolean) API.put.invoke(s.store, id, API.blankPublic)) return "result.ysm_failed";
            var current = API.snapshot.invoke(s.store, id);
            // 与 ShowcaseMaidServer.save 相同的提交顺序，取消旧传输和动作，调用 retireSaved 释放旧包。
            API.committed.invoke(s.maids, id, s.saved, current);
            if (maid != null && maid.level().getEntity(id) == maid) {
                var look = API.appearance.invoke(s.maids, maid, current);
                API.broadcast.invoke(s.maids, maid, look, null, false);
            }
            TouhouLittleMaid.LOGGER.info("Operator {} revoked maid {} YSM appearance revision {}",
                    player.getUUID(), id, expected.revision());
            return "result.ysm_revoked";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return "result.ysm_failed";
        }
    }

    /** 完全删除时连模式记录一同移除。这里不操作玩家表、假人、模型目录或任何模型文件。 */
    static boolean retire(ServerPlayer player, UUID id) {
        if (API == null) return true;
        try {
            var s = API.read(player, id);
            if (s == null || s.saved == null) return true;
            if ((boolean) API.bot.invoke(API.entry.invoke(s.saved))) return true;
            if (!operator(player) || !(boolean) API.remove.invoke(s.store, id)) return false;
            API.finishRetirement.invoke(s.maids, player.level().getServer(), id, s.saved);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return false;
        }
    }

    private record State(Object server, Object maids, Object store, Object saved) {}

    /** 先完整解析签名再允许任何写入，不缓存世界、女仆或模型包。 */
    private static final class Api {
        private final Class<?> server = type("server.ShowcaseServer");
        private final Class<?> peer = type("server.ShowcaseServer$Peer");
        private final Class<?> handler = type("server.ShowcaseMaidServer");
        private final Class<?> store = type("server.ShowcaseSavedLooks");
        private final Class<?> snapshotType = type("server.ShowcaseSavedLooks$Snapshot");
        private final Class<?> entryType = type("server.ShowcaseSavedLooks$Entry");
        private final Class<?> mode = type("LookProtocol$Mode");
        private final Object publicMode = mode.getField("PUBLIC").get(null);
        private final Object blankPublic = method(handler, "blank", mode).invoke(null, publicMode);
        private final Field servers = field(server, "SERVERS");
        private final Field maids = field(server, "maids");
        private final Field defaultMode = field(server, "defaultMaidMode");
        private final Field files = field(handler, "files");
        private final Field saved = field(files.getType(), "saved");
        private final Method player = method(peer, "player");
        private final Method snapshot = method(store, "maidSnapshot", UUID.class);
        private final Method revision = method(snapshotType, "revision");
        private final Method entry = method(snapshotType, "entry");
        private final Method waiting = method(snapshotType, "awaitingMaidRevival");
        private final Method bot = method(entryType, "carpetBot");
        private final Method effectiveMode = maidModeAccessor(entryType);
        private final Method model = method(entryType, "model");
        private final Method texture = method(entryType, "texture");
        private final Method body = method(entryType, "body");
        private final Method effective = method(handler, "effectiveEntry", entryType);
        private final Method put = method(store, "putMaid", UUID.class, entryType);
        private final Method committed = method(handler, "committed", UUID.class, snapshotType, snapshotType);
        private final Method appearance = method(handler, "appearance", LivingEntity.class, snapshotType);
        private final Method broadcast = method(handler, "broadcast", LivingEntity.class, type("LookProtocol$Reply"), peer, boolean.class);
        private final Method remove = method(store, "removeMaid", UUID.class);
        private final Method finishRetirement = method(handler, "finishRetirement", MinecraftServer.class, UUID.class, snapshotType);

        private Api() throws ReflectiveOperationException {
            if (put.getReturnType() != boolean.class || remove.getReturnType() != boolean.class
                    || snapshot.getReturnType() != snapshotType || effectiveMode.getReturnType() != mode
                    || !entryType.isInstance(blankPublic)
                    || !"".equals(model.invoke(blankPublic)) || body.invoke(blankPublic) != null
                    || effectiveMode.invoke(blankPublic) != publicMode) throw new NoSuchMethodException();
        }

        private static Method maidModeAccessor(Class<?> entry) throws ReflectiveOperationException {
            // 早期 Showcase 允许缺省模式，使用其回退逻辑。新版在读档时校验模式，仅保留记录访问器。
            try {
                return method(entry, "effectiveMaidMode");
            } catch (NoSuchMethodException absent) {
                return method(entry, "maidMode");
            }
        }

        private State read(ServerPlayer player, UUID id) throws ReflectiveOperationException {
            Object state = ((Map<?, ?>) servers.get(null)).get(player.level().getServer());
            if (state == null) return null;
            Object service = maids.get(state);
            Object records = saved.get(files.get(service));
            return new State(state, service, records, snapshot.invoke(records, id));
        }

        private YsmLook describe(State s) throws ReflectiveOperationException {
            Object stored = s.saved == null ? null : entry.invoke(s.saved);
            if (stored != null && (boolean) bot.invoke(stored)) return null;
            boolean published = (stored == null ? defaultMode.get(s.server) : effectiveMode.invoke(stored)) == publicMode;
            boolean selected = stored != null && !"".equals(model.invoke(stored));
            if (!selected && !published) return null;
            Object defaults = effective.invoke(s.maids, blankPublic);
            Object current = selected ? stored : defaults;
            boolean pending = selected && (boolean) waiting.invoke(s.saved);
            return new YsmLook((String) model.invoke(current), (String) texture.invoke(current),
                    (String) model.invoke(defaults), (String) texture.invoke(defaults),
                    selected ? (long) revision.invoke(s.saved) : 0, selected && body.invoke(stored) != null,
                    published && !pending, pending);
        }

        private static Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName(PACKAGE + name, false, YsmMaidLooks.class.getClassLoader());
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        private static Method method(Class<?> owner, String name, Class<?>... args) throws ReflectiveOperationException {
            Method method = owner.getDeclaredMethod(name, args);
            method.setAccessible(true);
            return method;
        }
    }
}
