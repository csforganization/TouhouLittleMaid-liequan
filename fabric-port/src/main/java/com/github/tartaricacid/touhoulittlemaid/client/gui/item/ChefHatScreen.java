package com.github.tartaricacid.touhoulittlemaid.client.gui.item;

import com.github.tartaricacid.touhoulittlemaid.client.gui.SearchQuery;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.Kind;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Entry;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Need;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefChoicePackage;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.ScreenUtil;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;
import static com.github.tartaricacid.touhoulittlemaid.network.message.ChefChoicePackage.*;

public final class ChefHatScreen extends Screen {
    private static final int INK = 0xFF392D29, MUTED = 0xFF6A5751, GREEN = 0xFF296249, RED = 0xFFA12C32;
    private static final int STEP = 22;
    private static final Kind[] KINDS = Kind.values();
    private static final String[] ROLES = {"ingredient", "utensil", "liquid", "vessel", "fuel"};
    private static UUID receiving;
    private static final List<Entry> BATCH = new ArrayList<>();

    private record View(int selected, int filter, boolean ready, int firstNeed, int firstLine, Collection<Item> products) {}
    private record Alternatives(Set<Item> products, int recipes, BitSet rows) {}
    private record ItemText(String name, String key, String id) {}
    private record Details(List<Need> lines, int y, int visible, boolean missing) {
        int limit() {
            return visible > 0 ? Math.max(0, lines.size() - visible) : 0;
        }
    }

    private final ArrayDeque<View> history = new ArrayDeque<>();
    private final Map<Item, Integer> recipesPerItem = new IdentityHashMap<>();
    private final Map<TagKey<Item>, Alternatives> alternatives = new HashMap<>();
    private final List<BitSet> tagRows = new ArrayList<>();
    private Collection<Item> products = List.of();
    private final ChefCatalogPackage menu;
    private final List<Entry> entries;
    private final List<Integer> filtered = new ArrayList<>();
    private final List<Integer> kinds = new ArrayList<>();
    private final Map<String, IntArrayList> searchIndex = new HashMap<>();
    private final Map<Item, ItemText> itemText = new IdentityHashMap<>();
    private final Set<String> matchedTerms = new HashSet<>();
    private final Map<Collection<Item>, Item> matchesForQuery = new IdentityHashMap<>();
    private final BitSet searchHits = new BitSet();
    private String lastQuery = "";
    private final List<Icon> cells = new ArrayList<>();
    private final List<Icon> tabs = new ArrayList<>();
    private int left, top, panelWidth, panelHeight, cols, rows, split, tabStart;
    private int selected, filter, page, firstNeed, firstLine;
    private EditBox search;
    private Button previous, next, apply, ready, tabsLeft, tabsRight, back, clearSearch;
    private Button quality;
    private int brewLevel;
    private boolean availableOnly;
    private String query = "";
    private boolean refreshing;
    private int recipeRefreshDelay;
    private int refreshTicks;

    public static void clear() {
        BATCH.clear();
        receiving = null;
    }

    public static void receive(ChefCatalogPackage part) {
        if (part.part() == 0) {
            BATCH.clear();
            receiving = part.token();
        }
        if (!part.token().equals(receiving) || part.part() < 0 || part.part() * (long) ChefCatalogPackage.PART_SIZE != BATCH.size()) return;
        for (var entry : part.entries()) {
            if (entry.kind() < 0 || entry.kind() >= KINDS.length || entry.count() <= 0
                    || entry.needs().stream().anyMatch(n -> n.role() < 0 || n.role() >= ROLES.length || n.required() <= 0)) {
                clear();
                return;
            }
        }
        BATCH.addAll(part.entries());
        if (!part.last()) return;
        var mc = Minecraft.getInstance();
        // 等待刷新时可能已关掉界面或换了另一顶帽子。迟到的整本配方不能抢回焦点。
        if (part.refreshOf().isPresent() && (!(mc.gui.screen() instanceof ChefHatScreen current)
                || !current.refreshing || !current.menu.token().equals(part.refreshOf().get()))) {
            if (ClientPlayNetworking.canSend(ChefChoicePackage.TYPE))
                ClientPlayNetworking.send(new ChefChoicePackage(part.token(), CLOSE));
            clear();
            return;
        }
        if (mc.player != null && part.selected() >= -3 && part.selected() < BATCH.size() && part.stationKind() < KINDS.length) {
            var screen = new ChefHatScreen(part, List.copyOf(BATCH));
            if (part.refreshOf().isPresent() && mc.gui.screen() instanceof ChefHatScreen old && old.menu.hat() == part.hat()) {
                screen.query = old.query;
                screen.brewLevel = old.brewLevel;
                screen.availableOnly = old.availableOnly;
                screen.recipeRefreshDelay = old.recipeRefreshDelay;
                screen.restorePath(old);
            }
            ScreenUtil.setScreen(screen);
        }
        clear();
    }

    // 每页的下标在重载后可能完全不同。只找用户实际浏览过的几道菜，按 ID 重新定位，
    // 校验成品和点开的原料仍有关联。补充库存或其他配方增减不应让“返回”失效。
    private void restorePath(ChefHatScreen old) {
        var views = old.history.descendingIterator();
        var current = new View(old.selected, old.filter, old.availableOnly, old.firstNeed, old.firstLine, old.products);
        var view = views.hasNext() ? views.next() : current;
        while (true) {
            filter = kinds.contains(view.filter()) ? view.filter() : -1;
            availableOnly = view.ready();
            products = view.products();
            if (view.selected() < 0) return;
            var source = old.entries.get(view.selected());
            int index = locate(source);
            if (index < 0) {
                if (!products.isEmpty()) filter = -1;
                return;
            }
            var entry = entries.get(index);
            selected = index;
            if (entry.item() != source.item() || entry.kind() != source.kind() || entry.count() != source.count()) {
                if (!products.isEmpty()) filter = -1;
                return;
            }
            if (view == current) return;
            var next = views.hasNext() ? views.next() : current;
            boolean linked = false;
            for (var need : entry.needs()) {
                if (products(need).equals(next.products()) && recipeCount(need) > 0) {
                    linked = true;
                    break;
                }
            }
            // 某道中间菜已被移除时，停在最后一层仍可浏览的配方。
            if (!linked) return;
            history.push(new View(index, filter, availableOnly, view.firstNeed(), view.firstLine(), products));
            view = next;
        }
    }

    private int locate(Entry old) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id().equals(old.id())) return i;
        }
        return -1;
    }

    private ChefHatScreen(ChefCatalogPackage menu, List<Entry> entries) {
        super(text("chef.book"));
        this.menu = menu;
        this.brewLevel = Math.clamp(menu.brewLevel(), 1, 6);
        this.entries = entries;
        this.selected = menu.selected();
        this.filter = menu.stationKind() < 0 ? -1 : menu.stationKind();
        var types = new LinkedHashSet<Integer>();
        types.add(-1);
        Map<Integer, String> stations = new HashMap<>();
        for (var entry : entries) recipesPerItem.merge(entry.item(), 1, Integer::sum);
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            types.add(entry.kind());
            index(i, entry.id().toString());
            index(i, stations.computeIfAbsent(entry.kind(), kind -> kindName(kind).getString().toLowerCase(Locale.ROOT)));
            indexItem(i, entry.item());
            for (var need : entry.needs()) {
                if (need.tag() != null) {
                    var group = alternatives.computeIfAbsent(need.tag(), this::indexTag);
                    if (!group.products().isEmpty()) {
                        group.rows().set(i);
                        continue;
                    }
                }
                for (var item : need.examples()) indexItem(i, item);
            }
        }
        kinds.addAll(types);
    }

    // 同一个大标签可能出现在数百道菜中。成员名和物品 ID 只索引一次，匹配后再展开到配方行。
    private Alternatives indexTag(TagKey<Item> tag) {
        int row = entries.size() + tagRows.size();
        var rows = new BitSet();
        tagRows.add(rows);
        index(row, "#" + tag.location());
        var items = new LinkedHashSet<Item>();
        int count = 0;
        for (var holder : BuiltInRegistries.ITEM.getTagOrEmpty(tag)) {
            var item = holder.value();
            if (item == Items.AIR || !items.add(item)) continue;
            indexItem(row, item);
            count += recipesPerItem.getOrDefault(item, 0);
        }
        return new Alternatives(items, count, rows);
    }

    private void indexItem(int row, Item item) {
        var label = itemText.computeIfAbsent(item, it -> {
            String name = it.getDefaultInstance().getHoverName().getString();
            return new ItemText(name, name.toLowerCase(Locale.ROOT), BuiltInRegistries.ITEM.getKey(it).toString());
        });
        index(row, label.key());
        index(row, label.id());
    }

    private void index(int row, String key) {
        var rows = searchIndex.computeIfAbsent(key, ignored -> new IntArrayList(1));
        if (rows.isEmpty() || rows.getInt(rows.size() - 1) != row) rows.add(row);
    }

    // 同一种食材可能用于几百道菜。每个词只匹配一次，翻页和切换厨具直接复用结果。
    private void search(String value) {
        if (value.isEmpty() || value.equals(lastQuery)) return;
        lastQuery = value;
        searchHits.clear();
        matchedTerms.clear();
        matchesForQuery.clear();
        if (value.indexOf(' ') == -1 && value.indexOf('　') == -1) {
            match(value, searchHits);
            return;
        }
        // 允许跨菜名、食材和厨具组合搜索。空格分词，所有词都要命中同一道菜。
        var hits = new BitSet(entries.size());
        searchHits.set(0, entries.size());
        for (String word : value.split("[\\s　]+")) {
            if (word.isEmpty()) continue;
            hits.clear();
            match(word, hits);
            searchHits.and(hits);
            if (searchHits.isEmpty()) break;
        }
    }

    private void match(String word, BitSet hits) {
        var matcher = new SearchQuery(word);
        for (var term : searchIndex.entrySet()) {
            if (!matcher.matchesLowercase(term.getKey())) continue;
            matchedTerms.add(term.getKey());
            var rows = term.getValue();
            for (int i = 0; i < rows.size(); i++) hits.set(rows.getInt(i));
        }
        for (int i = hits.nextSetBit(entries.size()); i >= 0; i = hits.nextSetBit(i + 1)) {
            hits.clear(i);
            hits.or(tagRows.get(i - entries.size()));
        }
    }

    private static String name(Entry entry) {
        return entry.item().getDefaultInstance().getHoverName().getString();
    }

    private static Component kindName(int kind) {
        return text("chef." + (kind < 0 ? "all" : KINDS[kind].name().toLowerCase(Locale.ROOT)));
    }

    private Button action(int x, int y, int w, Component title, Runnable onClick) {
        return addRenderableWidget(new Button(x, y, w, 18, title, b -> onClick.run(), narration -> narration.get()) {
            @Override
            public void extractContents(GuiGraphicsExtractor graphics, int mx, int my, float delta) {
                int x = getX(), y = getY(), w = getWidth();
                boolean hover = active && isHoveredOrFocused();
                boolean primary = active && (this == apply || this == ready && availableOnly);
                int outline = hover ? RED : primary ? 0xFF62232C : active ? 0xFF826956 : 0xFFB6A68E;
                int fill = primary ? hover ? 0xFFA24243 : 0xFF83323A : hover ? 0xFFFFEAB5 : active ? 0xFFF3E6CC : 0xFFDCCFB8;
                graphics.fill(x, y, x + w, y + 18, outline);
                bevel(graphics, x + 1, y + 1, w - 2, 16, fill, primary ? 0xFFBF6C57 : 0xFFFFF8E3,
                        primary ? 0xFF591E27 : 0xFFC5AF92);
                var label = getMessage().getString();
                int color = primary ? 0xFFFFF8E3 : active ? INK : 0xFF887A6B;
                int center = x + w / 2;
                if (label.equals("↻")) {
                    graphics.outline(center - 4, y + 5, 8, 8, color);
                    graphics.fill(center + 1, y + 4, center + 5, y + 9, fill);
                    graphics.fill(center, y + 4, center + 1, y + 7, color);
                    graphics.fill(center + 1, y + 5, center + 2, y + 6, color);
                } else {
                    int width = Math.min(w - 5, font.width(label));
                    label(graphics, label, center - width / 2, y + 5, w - 5, color);
                }
            }
        });
    }

    @Override
    protected void init() {
        panelWidth = Math.min(430, width - 8);
        panelHeight = Math.min(290, height - 8);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        cols = Math.max(5, (panelWidth - 161) / STEP);
        rows = Math.max(3, (panelHeight - 114) / STEP);
        split = left + 16 + cols * STEP;
        int right = left + panelWidth - 9;
        int bottom = top + panelHeight - 26;
        int detail = split + 8;
        cells.clear();
        tabs.clear();

        if (menu.hats() > 1) {
            action(right - 119, top + 7, 17, Component.literal("<"), () -> send(PREVIOUS_HAT));
            action(right - 70, top + 7, 17, Component.literal(">"), () -> send(NEXT_HAT));
        }
        var refresh = action(right - 48, top + 7, 23, Component.literal("↻"), () -> send(REFRESH));
        refresh.setTooltip(Tooltip.create(text("chef.refresh")));
        action(right - 21, top + 7, 21, Component.literal("×"), this::onClose);
        int capacity = (panelWidth - 18) / STEP;
        if (kinds.size() > capacity) capacity = (panelWidth - 58) / STEP;
        tabsLeft = action(left + 8, top + 35, 16, Component.literal("<"), () -> scrollTabs(-1));
        tabsRight = action(right - 16, top + 35, 16, Component.literal(">"), () -> scrollTabs(1));
        tabsLeft.visible = tabsRight.visible = kinds.size() > capacity;
        int start = tabsLeft.visible ? 29 : Math.max(10, (panelWidth - kinds.size() * STEP) / 2);
        for (int i = 0; i < Math.min(capacity, kinds.size()); i++) {
            int index = i;
            tabs.add(addRenderableWidget(new Icon(left + start + i * STEP, top + 34,
                    () -> filter == kinds.get(tabStart + index), () -> {
                filter = kinds.get(tabStart + index);
                refilter(false);
            })));
        }
        tabStart = Math.clamp(kinds.indexOf(filter) - tabs.size() + 1, 0, kinds.size() - tabs.size());
        scrollTabs(0);

        search = new EditBox(font, left + 14, top + 66, split - left - 99, 12, text("chef.search"));
        search.setMaxLength(96);
        search.setBordered(false);
        search.setTextShadow(false);
        search.setTextColor(INK);
        search.setValue(query);
        var tip = text("chef.search_tip");
        if (SearchQuery.available()) tip.append("\n").append(Component.translatable("gui.touhou_little_maid.search.pinyin"));
        search.setTooltip(Tooltip.create(tip));
        addRenderableWidget(search);
        clearSearch = action(split - 84, top + 61, 16, Component.literal("×"), () -> {
            search.setValue("");
            setFocused(search);
        });
        clearSearch.setTooltip(Tooltip.create(text("chef.clear_search")));
        back = action(left + 10, top + 61, split - left - 78, Component.empty(), this::goBack);
        ready = action(split - 64, top + 61, 57, text(availableOnly ? "chef.show_all" : "chef.ready"), () -> {
            availableOnly = !availableOnly;
            refilter(false);
        });
        ready.setTooltip(Tooltip.create(text("chef.ready_hint")));
        for (int i = 0; i < rows * cols; i++) {
            int cell = i;
            cells.add(addRenderableWidget(new Icon(left + 10 + i % cols * STEP, top + 85 + i / cols * STEP,
                    () -> cellIndex(cell) == selected, () -> {
                selected = cellIndex(cell);
                firstNeed = firstLine = 0;
                update();
            })));
        }
        previous = action(left + 9, bottom, 25, Component.literal("<"), () -> move(-1));
        next = action(split - 32, bottom, 25, Component.literal(">"), () -> move(1));
        int span = right - detail;
        int half = (span - 3) / 2;
        var unselect = action(detail, bottom - 21, half, text("chef.clear_recipe"), () -> send(CLEAR_RECIPE));
        unselect.active = menu.selected() != -1;
        var unbind = action(detail + half + 3, bottom - 21, span - half - 3, text("chef.clear_station"), () -> send(CLEAR_STATION));
        unbind.active = menu.stationKind() != -1;
        quality = action(detail, bottom, half, Component.empty(), () -> {
            brewLevel = brewLevel % 6 + 1;
            updateQuality();
        });
        apply = action(detail, bottom, span, text("chef.choose"), () -> send(selected));
        search.setResponder(value -> {
            if (query.equals(value)) return;
            // 删除长 ID 后重新露出能放下的整行，保留插入点和选区。
            if (query.length() > value.length() && font.width(value) <= search.getInnerWidth()) {
                int cursor = search.getCursorPosition();
                search.setCursorPosition(0);
                search.setCursorPosition(cursor);
            }
            query = value;
            clearSearch.visible = history.isEmpty() && !value.isEmpty();
            refilter(false);
        });
        refilter(true);
    }

    private boolean brewing(int index) {
        return index >= 0 && index < entries.size() && KINDS[entries.get(index).kind()] == Kind.TAVERN_BARREL;
    }

    private void updateQuality() {
        var name = text("chef.grade." + brewLevel);
        var full = text("chef.quality", brewLevel).append(" · ").append(name);
        quality.setMessage(font.width(full) <= quality.getWidth() - 5 ? full : text("chef.quality", brewLevel));
        quality.setTooltip(Tooltip.create(full.copy().append("\n").append(text("chef.quality_hint"))));
    }

    private void send(int index) {
        if (refreshing) return;
        if (ClientPlayNetworking.canSend(ChefChoicePackage.TYPE)) {
            refreshing = index == REFRESH;
            ClientPlayNetworking.send(new ChefChoicePackage(menu.token(), index, brewing(index) ? brewLevel : 0));
        }
        if (!refreshing) super.onClose();
    }

    public void recipesChanged() {
        // 合并短时间内的增删通知。连续改动也不会把刷新一直推迟。
        if (recipeRefreshDelay == 0) recipeRefreshDelay = 3;
    }

    @Override
    public void onClose() {
        if (!refreshing && ClientPlayNetworking.canSend(ChefChoicePackage.TYPE))
            ClientPlayNetworking.send(new ChefChoicePackage(menu.token(), CLOSE));
        super.onClose();
    }

    @Override
    public void tick() {
        super.tick();
        if (!refreshing && recipeRefreshDelay > 0 && --recipeRefreshDelay == 0) send(REFRESH);
        if (refreshing && ++refreshTicks >= 160) {
            if (minecraft.player != null) minecraft.player.sendSystemMessage(text("expired"));
            onClose();
        }
    }

    private void scrollTabs(int offset) {
        tabStart = Math.clamp(tabStart + offset, 0, kinds.size() - tabs.size());
        tabsLeft.active = tabStart > 0;
        tabsRight.active = tabStart + tabs.size() < kinds.size();
        for (int i = 0; i < tabs.size(); i++) {
            int kind = kinds.get(tabStart + i);
            var item = kind < 0 ? Items.BOOK : BuiltInRegistries.ITEM.getOptional(KINDS[kind].block).orElse(Items.BOWL);
            tabs.get(i).set(item, 1, kindName(kind), false, false);
        }
    }

    private void refilter(boolean keepSelection) {
        filtered.clear();
        String needle = history.isEmpty() ? query.strip() : "";
        search(needle);
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            if ((filter < 0 || filter == entry.kind()) && (!availableOnly || entry.ready())
                    && (products.isEmpty() || products.contains(entry.item()))
                    && (needle.isEmpty() || searchHits.get(i))) filtered.add(i);
        }
        if (!keepSelection || !filtered.contains(selected)) selected = filtered.isEmpty() ? -1 : filtered.getFirst();
        page = Math.max(0, filtered.indexOf(selected)) / cells.size();
        firstNeed = firstLine = 0;
        update();
    }

    private Collection<Item> products(Need need) {
        var group = alternatives.get(need.tag());
        return group == null || group.products().isEmpty() ? need.examples() : group.products();
    }

    // 命中的替代品可能不在轮播的 12 个样品中。仅在查询变化时从已匹配的词中挑选一次。
    private Item matchedItem(Need need) {
        if (!history.isEmpty() || query.isBlank() || matchedTerms.isEmpty()) return null;
        var items = products(need);
        if (matchesForQuery.containsKey(items)) return matchesForQuery.get(items);
        for (var item : items) {
            var label = itemText.get(item);
            if (label != null && (matchedTerms.contains(label.key()) || matchedTerms.contains(label.id()))) {
                matchesForQuery.put(items, item);
                return item;
            }
        }
        matchesForQuery.put(items, null);
        return null;
    }

    private Item preview(Need need, int age) {
        var match = matchedItem(need);
        if (match != null) return match;
        return need.examples().isEmpty() ? Items.BARRIER : need.examples().get(Math.floorMod(age / 50, need.examples().size()));
    }

    private String ingredientName(Need need, int age) {
        var label = itemText.get(preview(need, age));
        if (label == null) return "?";
        int extra = products(need).size() - 1;
        return extra > 0 ? label.name() + " +" + extra : label.name();
    }

    private int recipeCount(Need need) {
        var group = alternatives.get(need.tag());
        if (group != null && !group.products().isEmpty()) return group.recipes();
        int count = 0;
        for (var sample : need.examples()) count += recipesPerItem.getOrDefault(sample, 0);
        return count;
    }

    private void showRecipes(Need need) {
        if (history.size() >= 12 || recipeCount(need) == 0) return;
        history.push(new View(selected, filter, availableOnly, firstNeed, firstLine, products));
        products = products(need);
        filter = -1;
        availableOnly = false;
        setFocused(null);
        scrollTabs(-tabStart);
        refilter(false);
    }

    private void goBack() {
        if (history.isEmpty()) return;
        var view = history.pop();
        selected = view.selected();
        filter = view.filter();
        availableOnly = view.ready();
        products = view.products();
        setFocused(null);
        scrollTabs(kinds.indexOf(filter) - tabStart);
        refilter(true);
        if (selected == view.selected()) {
            var entry = entries.get(selected);
            firstNeed = Math.min(view.firstNeed() / needCols() * needCols(), lastNeed(entry));
            firstLine = Math.min(view.firstLine(), details(entry).limit());
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 1 && !history.isEmpty()) {
            goBack();
            return true;
        }
        if (event.button() == 0 && selected >= 0) {
            double x = event.x() - split - 8, y = event.y() - top - 114;
            if (x >= 0 && x < STEP * needCols() && y >= 0 && y < STEP * needRows() && x % STEP < 20 && y % STEP < 20) {
                int index = firstNeed + (int) y / STEP * needCols() + (int) x / STEP;
                var needs = entries.get(selected).needs();
                if (index < needs.size()) {
                    showRecipes(needs.get(index));
                    return true;
                }
            }
            var info = details(entries.get(selected));
            int row = (int) Math.floor((event.y() - info.y()) / 11);
            if (x >= 0 && event.x() < left + panelWidth - 9 && row >= 0 && row < info.visible()
                    && firstLine + row < info.lines().size()) {
                showRecipes(info.lines().get(firstLine + row));
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private int cellIndex(int index) {
        int pos = page * cells.size() + index;
        return pos < filtered.size() ? filtered.get(pos) : -1;
    }

    private int pages() {
        return Math.max(1, Math.ceilDiv(filtered.size(), cells.size()));
    }

    private void move(int delta) {
        int target = Math.clamp(page + delta, 0, pages() - 1);
        if (target == page) return;
        page = target;
        selected = cellIndex(0);
        firstNeed = firstLine = 0;
        update();
    }

    private void update() {
        back.visible = !history.isEmpty();
        if (back.visible) {
            var message = text("chef.back", name(entries.get(history.peek().selected())));
            back.setMessage(message);
            back.setTooltip(Tooltip.create(message));
        }
        search.visible = !back.visible;
        clearSearch.visible = search.visible && !query.isEmpty();
        ready.setMessage(text(availableOnly ? "chef.show_all" : "chef.ready"));
        previous.active = page > 0;
        next.active = page + 1 < pages();
        apply.active = selected >= 0 && menu.hat() != 0 && (menu.stationKind() == -1
                || entries.get(selected).kind() == menu.stationKind());
        quality.visible = quality.active = apply.active && brewing(selected);
        if (quality.visible) updateQuality();
        int start = quality.getX() + (quality.visible ? quality.getWidth() + 3 : 0);
        apply.setX(start);
        apply.setWidth(left + panelWidth - 9 - start);
        apply.setMessage(text(menu.hat() == 0 ? "chef.no_hat" : selected >= 0 && !apply.active ? "chef.mismatch" : "chef.choose"));
        for (int i = 0; i < cells.size(); i++) {
            var cell = cells.get(i);
            int index = cellIndex(i);
            cell.visible = cell.active = index >= 0;
            if (index < 0) continue;
            var entry = entries.get(index);
            var ingredients = entry.needs().stream().filter(n -> n.role() == Need.FOOD && !n.examples().isEmpty())
                    .map(n -> ingredientName(n, 0)
                            + (n.required() == 1 ? "" : " × " + n.required())).limit(3).toList();
            var preview = String.join(" · ", ingredients);
            if (entry.needs().stream().filter(n -> n.role() == Need.FOOD).count() > 3) preview += " …";
            cell.set(entry.item(), entry.count(), entry.item().getDefaultInstance().getHoverName().copy()
                    .append(" × " + entry.count()).append("\n").append(kindName(entry.kind()))
                    .append(preview.isEmpty() ? "" : "\n" + preview)
                    .append("\n").append(text(entry.ready() ? "chef.enough" : "chef.missing"))
                    .append("\n").append(Component.literal(entry.id().toString()).withStyle(ChatFormatting.GRAY)),
                    entry.ready(), index == menu.selected());
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (vertical == 0) return false;
        int offset = vertical > 0 ? -1 : 1;
        if (y >= top + 32 && y < top + 57) scrollTabs(offset);
        else if (x >= split && selected >= 0) {
            var entry = entries.get(selected);
            var info = details(entry);
            if (info.limit() > 0 && (lastNeed(entry) == 0 || y >= info.y())) {
                firstLine = Math.clamp(firstLine + offset, 0, info.limit());
            } else {
                firstNeed = Math.clamp(firstNeed + offset * needCols(), 0, lastNeed(entry));
            }
        } else move(offset);
        return true;
    }

    private int lastNeed(Entry entry) {
        return Math.max(0, (Math.ceilDiv(entry.needs().size(), needCols()) - needRows()) * needCols());
    }

    private Details details(Entry entry) {
        int rows = Math.min(needRows(), Math.ceilDiv(entry.needs().size(), needCols()));
        int y = top + 115 + rows * STEP;
        int lines = Math.max(0, (top + panelHeight - 62 - y) / 11);
        var missing = entry.needs().stream().filter(n -> n.available() < n.required()).toList();
        return new Details(missing.isEmpty() ? entry.needs() : missing, y, lines, !missing.isEmpty());
    }

    private int needCols() {
        return Math.max(1, (left + panelWidth - split - 14) / STEP);
    }

    private int needRows() {
        return Math.max(1, (panelHeight - 174) / STEP);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void label(GuiGraphicsExtractor graphics, String message, int x, int y, int max, int color) {
        String shown = font.width(message) <= max ? message : font.plainSubstrByWidth(message, max - font.width("…")) + "…";
        graphics.text(font, shown, x, y, color, false);
    }

    private static void bevel(GuiGraphicsExtractor g, int x, int y, int w, int h, int inside, int light, int shade) {
        g.fill(x, y, x + w, y + h, shade);
        g.fill(x, y, x + w - 1, y + h - 1, light);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, inside);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int right = left + panelWidth;
        int bottom = top + panelHeight;
        graphics.fill(left - 2, top - 2, right + 2, bottom + 2, 0xFF30212B);
        bevel(graphics, left, top, panelWidth, panelHeight, 0xFFE8DDC7, 0xFFFFF7DF, 0xFF927D6D);
        graphics.fill(left + 2, top + 2, right - 2, top + 30, 0xFF773239);
        graphics.fill(left + 2, top + 29, right - 2, top + 30, 0xFFD0A45F);
        graphics.item(InitItems.SCARLET_CHEF_HAT.getDefaultInstance(), left + 9, top + 8);
        int reserved = menu.hats() > 1 ? 134 : 62;
        String current = switch (menu.selected()) {
            case -3 -> text("chef.status.changed_result").getString();
            case -2 -> text("chef.status.unknown_recipe").getString();
            case -1 -> text("chef.automatic").getString();
            default -> name(entries.get(menu.selected()));
        };
        label(graphics, title.getString() + "  ·  " + current, left + 30, top + 6, panelWidth - reserved - 30, 0xFFFFF6E1);
        String source = text(menu.hat() < 0 ? "chef.player" : "chef.maid").getString();
        if (!menu.status().isBlank() && menu.selected() >= -1) source += " · " + text("chef.status." + menu.status()).getString();
        label(graphics, source, left + 30, top + 17, panelWidth - reserved - 30, 0xFFFFD4AC);
        if (menu.hats() > 1) graphics.centeredText(font, menu.hat() + "/" + menu.hats(), right - 95, top + 12, 0xFFFFFFFF);
        if (mouseY >= top + 4 && mouseY <= top + 26 && mouseX >= left + 6 && mouseX < right - reserved) {
            graphics.setTooltipForNextFrame(font, List.of(Component.literal(current), Component.literal(source)), Optional.empty(), mouseX, mouseY);
        }
        graphics.fill(left + 6, top + 57, right - 6, top + 58, 0xFFB4A085);
        graphics.fill(split, top + 60, split + 1, bottom - 6, 0xFFB4A085);
        bevel(graphics, left + 10, top + 61, split - left - 78, 18, 0xFFFFF6E2,
                search.isFocused() ? RED : 0xFFA28A72, 0xFFFFFAEC);
        if (search.visible && query.isEmpty() && !search.isFocused()) {
            label(graphics, text("chef.search").getString(), left + 14, top + 66, split - left - 85, 0xFF846F5D);
        }
        int used = Math.min(cells.size(), filtered.size() - page * cells.size());
        int end = Math.ceilDiv(used, cols) * cols;
        for (int i = used; i < end; i++) {
            var cell = cells.get(i);
            bevel(graphics, cell.getX(), cell.getY(), 20, 20, 0xFFD7C8B0, 0xFFC4B59E, 0xFFFAF1DE);
        }
        if (filtered.isEmpty()) graphics.textWithWordWrap(font, text(entries.isEmpty() ? "chef.empty" : "chef.none"),
                left + 15, top + 91, split - left - 25, INK);
        String number = (page + 1) + " / " + pages() + " · " + filtered.size();
        label(graphics, number, (left + split - font.width(number)) / 2, bottom - 21, split - left - 63, MUTED);
        if (selected >= 0) drawDetail(graphics, entries.get(selected), mouseX, mouseY);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void drawDetail(GuiGraphicsExtractor g, Entry entry, int mouseX, int mouseY) {
        int x = split + 8;
        int span = left + panelWidth - x - 9;
        var result = new ItemStack(entry.item(), entry.count());
        bevel(g, x, top + 61, 22, 22, 0xFFFFF7E4, 0xFFAA8662, 0xFFFFFFFF);
        g.item(result, x + 3, top + 64);
        g.itemDecorations(font, result, x + 3, top + 64);
        label(g, name(entry), x + 26, top + 62, span - 26, INK);
        label(g, kindName(entry.kind()).getString(), x + 26, top + 74, span - 26, MUTED);
        if (mouseX >= x && mouseX < x + span && mouseY >= top + 61 && mouseY < top + 84)
            g.setTooltipForNextFrame(font, List.of(result.getHoverName(), Component.literal(entry.id().toString())), Optional.empty(), mouseX, mouseY);
        String station = menu.stationKind() == -1 ? text("chef.free").getString()
                : menu.stationKind() == -2 ? text("chef.offline").getString() : text("chef.bound", menu.station()).getString();
        if (mouseX >= x && mouseX < x + span && mouseY >= top + 87 && mouseY < top + 98)
            g.setTooltipForNextFrame(Component.literal(station + (menu.stationKind() == -2 ? " " + menu.station() : "")), mouseX, mouseY);
        label(g, station, x, top + 88, span, menu.stationKind() == -2 ? RED : MUTED);
        String condition = switch (KINDS[entry.kind()]) {
            case WOK, SOUP, COOKING_POT, STEAMER, TEAPOT -> "heat";
            case STOVE, CAMPFIRE -> "lit";
            case SMOKER, FURNACE -> "smoker_hint";
            case MILL -> "mill_hint";
            case STONE_MILL -> entry.wet() ? "soy_hint" : "materials";
            case BEER_BARREL -> "beer_hint";
            case PRESS -> "press_hint";
            case TAVERN_BARREL -> "tavern_hint";
            case TRAY -> entry.wet() ? "wet" : "dry";
            default -> "materials";
        };
        var hint = text("chef." + condition);
        label(g, hint.getString(), x, top + 100, span, MUTED);
        if (mouseX >= x && mouseX < x + span && mouseY >= top + 99 && mouseY < top + 111)
            g.setTooltipForNextFrame(hint, mouseX, mouseY);
        int capacity = needCols() * needRows();
        int age = minecraft.player == null ? 0 : minecraft.player.tickCount;
        for (int i = firstNeed; i < Math.min(firstNeed + capacity, entry.needs().size()); i++) {
            var need = entry.needs().get(i);
            int nx = x + (i - firstNeed) % needCols() * STEP;
            int ny = top + 114 + (i - firstNeed) / needCols() * STEP;
            boolean enough = need.available() >= need.required();
            bevel(g, nx, ny, 20, 20, enough ? 0xFFB5D1BC : 0xFFE4B3A5, enough ? 0xFF688875 : 0xFFB86F5D, 0xFFFFF1D9);
            Item item = preview(need, age);
            var stack = new ItemStack(item, need.required());
            g.item(stack, nx + 2, ny + 2);
            g.itemDecorations(font, stack, nx + 2, ny + 2);
            int count = history.size() >= 12 ? 0 : recipeCount(need);
            if (count > 0) {
                g.fill(nx + 1, ny + 1, nx + 6, ny + 3, 0xFF86432B);
                g.fill(nx + 1, ny + 3, nx + 4, ny + 5, 0xFF86432B);
            }
            if (mouseX >= nx && mouseX < nx + 20 && mouseY >= ny && mouseY < ny + 20) {
                if (count > 0) g.outline(nx - 1, ny - 1, 22, 22, 0xFFFFF1CE);
                needTooltip(g, need, count, mouseX, mouseY);
            }
        }
        var info = details(entry);
        int lineSpan = span - (info.limit() > 0 ? 5 : 0);
        for (int row = 0; row < Math.min(info.visible(), info.lines().size() - firstLine); row++) {
            var need = info.lines().get(firstLine + row);
            String item = ingredientName(need, age);
            String count = need.available() + "/" + need.required();
            int ny = info.y() + row * 11;
            int roleWidth = Math.min(lineSpan / 3, font.width(text("chef." + ROLES[need.role()])) + 2);
            boolean hovered = mouseX >= x && mouseX < x + lineSpan && mouseY >= ny && mouseY < ny + 11;
            if (hovered) {
                g.fill(x - 1, ny - 1, x + lineSpan + 1, ny + 10, 0xFFFFEBC2);
                needTooltip(g, need, history.size() >= 12 ? 0 : recipeCount(need), mouseX, mouseY);
            }
            label(g, text("chef." + ROLES[need.role()]).getString(), x, ny, roleWidth, MUTED);
            label(g, item, x + roleWidth + 3, ny, lineSpan - roleWidth - font.width(count) - 6, INK);
            g.text(font, count, x + lineSpan - font.width(count), ny, info.missing() ? RED : GREEN, false);
        }
        int y = top + panelHeight - 60;
        if (info.limit() > 0) {
            int h = info.visible() * 11 - 1;
            int thumb = Math.max(3, h * info.visible() / info.lines().size());
            int start = info.y() + firstLine * (h - thumb) / info.limit();
            g.fill(x + span - 2, info.y(), x + span, info.y() + h, 0xFFC4AE91);
            g.fill(x + span - 2, start, x + span, start + thumb, 0xFF876441);
            String position = (firstLine + 1) + (info.visible() > 1 ? "–" + (firstLine + info.visible()) : "")
                    + "/" + info.lines().size();
            int width = font.width(position);
            g.text(font, position, x + span - width, y, MUTED, false);
            span -= width + 4;
        }
        String status = entry.ready() ? text("chef.enough").getString() : text("chef.short", info.lines().size()).getString();
        if (entry.flexible()) status = "✦ " + status;
        if (entry.needs().size() > capacity) status += " ↕";
        label(g, status, x, y, span, entry.ready() ? GREEN : RED);
        if (mouseX >= x && mouseX < x + span && mouseY >= y && mouseY < y + 11)
            g.setTooltipForNextFrame(text(entry.flexible() ? "chef.flex" : "chef.ready_hint"), mouseX, mouseY);
    }

    private void needTooltip(GuiGraphicsExtractor g, Need need, int recipes, int mouseX, int mouseY) {
        var tip = new ArrayList<Component>();
        tip.add(text("chef." + ROLES[need.role()]).append(" · " + need.available() + "/" + need.required())
                .withStyle(need.available() >= need.required() ? ChatFormatting.GREEN : ChatFormatting.RED));
        if (need.examples().isEmpty()) tip.add(text("chef.no_sample"));
        var match = matchedItem(need);
        if (match != null) tip.add(match.getDefaultInstance().getHoverName().copy().withStyle(ChatFormatting.YELLOW));
        for (Item sample : need.examples()) {
            if (sample != match && tip.size() <= Need.MAX_EXAMPLES) tip.add(sample.getDefaultInstance().getHoverName());
        }
        int total = products(need).size();
        if (total > need.examples().size()) tip.add(text("chef.alternatives", total).withStyle(ChatFormatting.GRAY));
        if (recipes > 0) tip.add(text("chef.sources", recipes).withStyle(ChatFormatting.GOLD));
        g.setTooltipForNextFrame(font, tip, Optional.empty(), mouseX, mouseY);
    }

    private static final class Icon extends Button {
        private final BooleanSupplier selected;
        private ItemStack stack = ItemStack.EMPTY;
        private boolean ready;
        private boolean bound;

        Icon(int x, int y, BooleanSupplier selected, Runnable action) {
            super(x, y, 20, 20, Component.empty(), b -> action.run(), DEFAULT_NARRATION);
            this.selected = selected;
        }

        void set(Item item, int count, Component title, boolean ready, boolean bound) {
            stack = new ItemStack(item, count);
            setMessage(title);
            String message = title.getString();
            var brief = message.lastIndexOf('\n');
            setTooltip(Tooltip.create(brief < 0 || Minecraft.getInstance().options.advancedItemTooltips
                    ? title : Component.literal(message.substring(0, brief))));
            this.ready = ready;
            this.bound = bound;
        }

        @Override
        public void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
            int x = getX(), y = getY();
            boolean current = selected.getAsBoolean();
            bevel(g, x, y, 20, 20, current ? 0xFFFFD991 : isHoveredOrFocused() ? 0xFFFFF5D7 : 0xFFC4B59F,
                    0xFF887765, 0xFFFFF3DB);
            if (current || isHoveredOrFocused()) g.outline(x - 1, y - 1, 22, 22, current ? RED : 0xFFFFFFFF);
            g.item(stack, x + 2, y + 2);
            g.itemDecorations(net.minecraft.client.Minecraft.getInstance().font, stack, x + 2, y + 2);
            if (ready) g.fill(x + 1, y + 16, x + 4, y + 19, 0xFF248856);
            if (bound) g.fill(x + 1, y + 1, x + 6, y + 4, RED);
        }
    }
}
