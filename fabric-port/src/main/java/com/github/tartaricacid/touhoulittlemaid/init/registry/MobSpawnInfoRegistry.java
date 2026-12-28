package com.github.tartaricacid.touhoulittlemaid.init.registry;

import cn.sh1rocu.touhoulittlemaid.api.event.PotentialSpawnsEvent;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.EntityTypeUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.random.Weighted;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.biome.MobSpawnSettings.SpawnerData;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig.MAID_FAIRY_BLACKLIST_DIMENSION;

public final class MobSpawnInfoRegistry {
    public static final PotentialSpawnsEvent.Callback ADD_FAIRY = MobSpawnInfoRegistry::addMobSpawnInfo;
    private static final AtomicReferenceArray<SpawnTable> TABLES = new AtomicReferenceArray<>(8);
    private static volatile DimensionName lastDimension;

    public static void addMobSpawnInfo(PotentialSpawnsEvent event) {
        int requested = configuredWeight(event.getLevel(), event.getMobCategory());
        if (requested == 0) return;
        int weight = fairyWeight(event.getSpawnerDataList(), requested);
        if (weight > 0) event.addSpawnerData(fairy(weight));
    }

    /** 仅在没有第三方监听器时使用。缓存不持有世界、区块、实体或查询坐标。 */
    public static WeightedList<SpawnerData> withFairy(LevelAccessor level, MobCategory category, WeightedList<SpawnerData> source) {
        int requested = configuredWeight(level, category);
        if (requested == 0) return source;
        var original = source.unwrap();
        if (original.isEmpty()) return source;
        int slot = System.identityHashCode(source) & (TABLES.length() - 1);
        var previous = TABLES.get(slot);
        if (previous != null && previous.source != source) {
            slot = (slot + 1) & (TABLES.length() - 1);
            previous = TABLES.get(slot);
        }
        if (previous != null && previous.source == source && previous.requested == requested && previous.unchanged()) {
            return previous.result;
        }
        int weight = fairyWeight(original, requested);
        if (weight == 0) return source;
        var entries = new ArrayList<Weighted<SpawnerData>>(original.size() + 1);
        entries.addAll(original);
        entries.add(fairy(weight));
        var result = WeightedList.of(entries);
        if (original.size() <= 64) {
            TABLES.set(slot, new SpawnTable(source, requested, result, List.copyOf(original), List.copyOf(result.unwrap())));
        }
        return result;
    }

    private static int configuredWeight(LevelAccessor level, MobCategory category) {
        if (category != MobCategory.MONSTER || !(level instanceof ServerLevel server)) return 0;
        int configured = MiscConfig.MAID_FAIRY_SPAWN_PROBABILITY.get();
        if (configured <= 0) return 0;
        var id = server.dimension().identifier();
        var dimension = lastDimension;
        if (dimension == null || dimension.id != id) {
            lastDimension = dimension = new DimensionName(id, id.toString());
        }
        return MAID_FAIRY_BLACKLIST_DIMENSION.get().contains(dimension.name) ? 0 : configured;
    }

    private static int fairyWeight(List<Weighted<SpawnerData>> entries, int requested) {
        int room = Integer.MAX_VALUE;
        boolean zombie = false;
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            if (entry.weight() >= room) return 0;
            room -= entry.weight();
            if (entry.value().type() == EntityTypeUtil.zombie()) zombie = true;
        }
        return zombie ? Math.min(requested, room) : 0;
    }

    private static final class FairyGroup {
        // 等注册完成后才引用实体类型。用对象身份区分其他模组的同种妖精。
        private static final SpawnerData DATA = new SpawnerData(InitEntities.FAIRY, 2, 4);
    }

    private static Weighted<SpawnerData> fairy(int weight) {
        return new Weighted<>(FairyGroup.DATA, weight);
    }

    /** 后置监听器可能再加入其他生物。仅在超出原版上限时让出本模组占用的权重。 */
    public static WeightedList<SpawnerData> finish(List<Weighted<SpawnerData>> entries) {
        long total = 0;
        for (int i = 0; i < entries.size(); i++) total += entries.get(i).weight();
        if (total <= Integer.MAX_VALUE) return WeightedList.of(entries);
        var adjusted = new ArrayList<>(entries);
        for (int i = adjusted.size() - 1; i >= 0 && total > Integer.MAX_VALUE; i--) {
            var entry = adjusted.get(i);
            if (entry.value() != FairyGroup.DATA) continue;
            int reduction = (int) Math.min(total - Integer.MAX_VALUE, entry.weight());
            if (reduction == entry.weight()) adjusted.remove(i);
            else adjusted.set(i, fairy(entry.weight() - reduction));
            total -= reduction;
        }
        return WeightedList.of(adjusted);
    }

    private record DimensionName(Identifier id, String name) {}

    private record SpawnTable(WeightedList<SpawnerData> source, int requested, WeightedList<SpawnerData> result,
                              List<Weighted<SpawnerData>> before, List<Weighted<SpawnerData>> after) {
        boolean unchanged() {
            var input = source.unwrap();
            var output = result.unwrap();
            if (before == input && after == output) return true;
            // Lithium 等联动会替换底层容器。两表只相差末尾的一项，一次核对原表和结果。
            int n = before.size();
            if (input.size() != n || output.size() != n + 1 || output.get(n) != after.get(n)) return false;
            for (int i = 0; i < n; i++) {
                var entry = before.get(i);
                if (input.get(i) != entry || output.get(i) != entry) return false;
            }
            return true;
        }
    }
}
