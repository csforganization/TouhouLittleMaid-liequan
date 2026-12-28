package com.github.tartaricacid.touhoulittlemaid.admin;

import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.Row;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive.Entry;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNamesPackage;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.STATES;

/** 所有 OP 共用的只读目录。仅索引名称和 ID，不持有档案、实体、背包或玩家引用。 */
final class MaidDirectory {
    private record Family(int start, int count) {}
    private final List<Row> maids = new ArrayList<>();
    private final List<Row> owners = new ArrayList<>();
    private final Map<UUID, Family> families = new HashMap<>();
    private final List<String> search = new ArrayList<>();
    private final List<String> ownerSearch = new ArrayList<>();
    private CompletableFuture<Names> maidNames, ownerNames;

    record Names(List<String> labels, boolean limited) {
        private static boolean searchable(String label) {
            if (label.startsWith("model.") && label.endsWith(".name")) return true;
            for (int i = 0; i < label.length(); i++) {
                if (label.charAt(i) >= 0x3000 && Character.isIdeographic(label.codePointAt(i))) return true;
            }
            return false;
        }

        // 字符数和条数同时设限。超限时整表回退，避免把不完整的结果当成全部命中。
        static Names collect(List<Row> rows) {
            var unique = new LinkedHashSet<String>();
            int length = 0;
            String previousOwner = "";
            for (var row : rows) {
                if (searchable(row.name()) && unique.add(row.name())) length += row.name().length();
                if (!previousOwner.equals(row.ownerName())) {
                    previousOwner = row.ownerName();
                    if (searchable(previousOwner) && unique.add(previousOwner)) length += previousOwner.length();
                }
                if (length > MaidNamesPackage.MAX_CHARS || unique.size() > MaidNamesPackage.MAX_NAMES) {
                    return new Names(List.of(), true);
                }
            }
            return new Names(List.copyOf(unique), false);
        }
    }

    // 仅服务器主线程发起。只读目录中的同一份名称表由所有 OP 共用，单个家庭不常驻缓存。
    CompletableFuture<Names> names(boolean ownersOnly, UUID family) {
        if (ownersOnly) {
            if (ownerNames == null) ownerNames = CompletableFuture.supplyAsync(() -> Names.collect(owners), Util.backgroundExecutor());
            return ownerNames;
        }
        if (family != null) {
            var rows = filter(false, family, "", Set.of());
            return CompletableFuture.supplyAsync(() -> Names.collect(rows), Util.backgroundExecutor());
        }
        if (maidNames == null) maidNames = CompletableFuture.supplyAsync(() -> Names.collect(maids), Util.backgroundExecutor());
        return maidNames;
    }

    // 仅接收主线程交出的独立列表和不可变名称，后台线程不接触世界或玩家对象。
    MaidDirectory(List<Entry> sorted, Map<UUID, String> online) {
        sort(sorted);
        for (int i = 0; i < sorted.size();) {
            var first = sorted.get(i);
            UUID owner = first.owner();
            int end = i;
            String name = online.getOrDefault(owner, "");
            while (end < sorted.size() && owner.equals(sorted.get(end).owner())) {
                if (name.isBlank()) name = sorted.get(end).ownerName();
                end++;
            }
            String label = name.isBlank() ? owner.toString().substring(28) : plain(name, 48);
            int count = end - i;
            int[] totals = new int[STATES.size()];
            families.put(owner, new Family(i, count));
            String ownerTerms = label.toLowerCase(Locale.ROOT) + " " + owner;
            ownerSearch.add(ownerTerms);
            for (int n = i; n < end; n++) {
                var e = sorted.get(n);
                var row = new Row(e.id(), owner, plain(e.name(), 96), label, plain(e.state(), 16), count, List.of());
                int type = STATES.indexOf(row.state());
                if (type >= 0) totals[type]++;
                maids.add(row);
                search.add(row.name().toLowerCase(Locale.ROOT) + " " + row.id() + " " + ownerTerms);
            }
            owners.add(new Row(owner, owner, label, label, online.containsKey(owner) ? "online" : "offline", count,
                    Arrays.stream(totals).boxed().toList()));
            i = end;
        }
    }

    static void sort(List<Entry> entries) {
        entries.sort(Comparator.comparing(Entry::owner).thenComparing(Entry::id));
    }

    static String plain(String value, int limit) {
        var s = value.substring(0, Math.min(limit, value.length()));
        if (!s.isEmpty() && Character.isHighSurrogate(s.charAt(s.length() - 1))) s = s.substring(0, s.length() - 1);
        return s.replace('\n', ' ').replace('\r', ' ').replace('§', ' ');
    }

    List<Row> filter(boolean ownersOnly, UUID family, String query, Set<String> aliases) {
        List<Row> source = ownersOnly ? owners : maids;
        List<String> terms = ownersOnly ? ownerSearch : search;
        int start = 0, end = source.size();
        if (!ownersOnly && family != null) {
            var range = families.get(family);
            if (range == null) return List.of();
            start = range.start;
            end = start + range.count;
            if (query.isBlank()) return source.subList(start, end);
        }
        String needle = query.strip().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) return source;
        var result = new ArrayList<Row>();
        for (int i = start; i < end; i++) {
            Row row = source.get(i);
            if (terms.get(i).contains(needle) || !aliases.isEmpty()
                    && (aliases.contains(row.name()) || aliases.contains(row.ownerName()))) {
                result.add(row);
            }
        }
        return result;
    }
}
