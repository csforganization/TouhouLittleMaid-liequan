package com.github.tartaricacid.touhoulittlemaid.client.gui.admin;

import com.github.tartaricacid.touhoulittlemaid.client.gui.SearchQuery;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNamesPackage;
import net.minecraft.network.chat.Component;

import java.util.BitSet;
import java.util.List;

/** 当前目录的一份名称表。按需翻译，跨帧分批匹配，输入改变就丢弃未完成的结果。 */
final class MaidNameSearch {
    private final List<String> labels;
    private final boolean limited;
    private final BitSet hits = new BitSet();
    private SearchQuery current;
    private int cursor;

    MaidNameSearch(MaidNamesPackage names) {
        labels = names.names();
        limited = names.limited();
    }

    boolean limited() {
        return limited;
    }

    byte[] filter(SearchQuery query) {
        if (current != query) {
            current = query;
            hits.clear();
            cursor = 0;
        }
        long start = System.nanoTime();
        while (cursor < labels.size()) {
            if (query.matches(displayName(labels.get(cursor)))) hits.set(cursor);
            cursor++;
            if ((cursor & 63) == 0 && System.nanoTime() - start >= 1_500_000L && cursor < labels.size()) return null;
        }
        return hits.toByteArray();
    }

    static String displayName(String raw) {
        if (raw.length() > 11 && raw.startsWith("model.") && raw.endsWith(".name")) {
            String local = Component.translatable(raw).getString();
            if (!raw.equals(local)) return local;
            return raw.substring(6, raw.length() - 5).replace('_', ' ');
        }
        return raw;
    }
}
