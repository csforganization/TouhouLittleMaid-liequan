package com.github.tartaricacid.touhoulittlemaid.compat.cloth;

import com.github.tartaricacid.touhoulittlemaid.admin.AdminSettings;
import com.github.tartaricacid.touhoulittlemaid.client.gui.SearchQuery;
import com.github.tartaricacid.touhoulittlemaid.client.gui.admin.MaidBrowserScreen;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.GoheiCooldown;
import com.github.tartaricacid.touhoulittlemaid.network.message.AdminEditPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.AdminSettingsPackage;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.ScreenUtil;
import me.shedaniel.clothconfig2.api.AbstractConfigEntry;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.gui.AbstractConfigScreen;
import me.shedaniel.clothconfig2.gui.entries.TooltipListEntry;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;
import static com.github.tartaricacid.touhoulittlemaid.client.gui.admin.AdminUi.*;

/** 保留 Cloth 的分组条目、保存回调和放弃确认，用洌泉的页签和控件布局。 */
public final class AdminConfigScreen extends AbstractConfigScreen {
    private static final List<String> GROUPS = List.of("rules", "global", "player_gohei", "player_enchants", "maid_gohei",
            "maid_enchants", "games", "tasks", "baubles");
    private static final List<String> GENERAL_TABS = List.of("rules", "global", "games", "tasks", "baubles");
    private static final List<String> GOHEI_TABS = List.of("player_gohei", "player_enchants", "maid_gohei", "maid_enchants");
    private static final List<String> MAID_PREVIEW = List.of("maid_group_fire", "maid_bullets", "maid_multishot", "maid_interval",
            "maid_small_at", "maid_small_bullets", "maid_large_at", "maid_large_bullets");
    private static final Item[] ICONS = {InitItems.SCARLET_CHEF_HAT, Items.BOOK, InitItems.HAKUREI_GOHEI, Items.ENCHANTED_BOOK,
            InitItems.SANAE_GOHEI, Items.ENCHANTED_BOOK, InitItems.GOMOKU, Items.IRON_HOE, InitItems.ULTRAMARINE_ORB_ELIXIR};
    private final Map<Component, List<AbstractConfigEntry<?>>> categories = new LinkedHashMap<>();
    private final Map<String, AdminField> fields = new LinkedHashMap<>();
    private final List<AdminField> matches = new ArrayList<>();
    private final List<Row> visible = new ArrayList<>();
    private final ActionButton manage;
    private final Map<String, Double> edits = new HashMap<>();
    private EditBox search, focusNext;
    private Key save, review, issues;
    private static final ItemStack CREST = InitItems.HAKUREI_GOHEI.getDefaultInstance();
    private Component summary = Component.empty();
    private int summaryColor;
    private int changes = -1;
    private String query = "";
    private String enchantPreview;
    private int left, top, w, h, summaryY, bottom, lines, columns, rowHeight, page;
    private boolean reviewOnly, disabledOnly;
    private boolean sent, dirty;

    private record Row(AdminField field, AdminField xp, Key reset, int x, int y, int width, int labelWidth) {}

    static void addShortcut(ConfigCategory category) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        var command = player.connection.getCommands().getRoot().getChild("tlm");
        if (command != null && command.getChild("admin") != null) {
            category.addEntry(new ActionButton(text("admin_shortcut"), () -> player.connection.sendCommand("tlm admin")));
        }
    }

    public static void open(AdminSettingsPackage snapshot) {
        Screen current = ScreenUtil.getScreen();
        if (current instanceof MaidBrowserScreen browser) current = browser.origin();
        Screen parent = current instanceof AdminConfigScreen admin ? admin.parent : current instanceof AbstractConfigScreen ? current : null;
        ScreenUtil.setScreen(new AdminConfigScreen(parent, snapshot));
    }

    private AdminConfigScreen(Screen parent, AdminSettingsPackage snapshot) {
        super(parent, text("admin"), Screen.MENU_BACKGROUND);
        setConfirmSave(true);
        manage = new ActionButton(text("owners"), () -> {
            if (!isEdited()) submit(snapshot, AdminEditPackage.OWNERS, Map.of());
        });
        manage.setScreen(this);
        categories.computeIfAbsent(text("rules"), ignored -> new ArrayList<>()).add(manage);
        for (var field : AdminSettings.fields()) {
            Double initial = snapshot.values().get(field.key());
            if (initial == null || !field.valid(initial)) continue;
            var entry = new AdminField(field, initial, () -> {
                dirty = true;
                if (field.group().equals("maid_enchants")) enchantPreview = field.key();
            }, value -> edits.put(field.key(), value));
            entry.setScreen(this);
            fields.put(field.key(), entry);
            categories.computeIfAbsent(text(field.group()), ignored -> new ArrayList<>()).add(entry);
        }
        setSavingRunnable(() -> {
            if (!edits.isEmpty()) submit(snapshot, AdminEditPackage.SAVE, Map.copyOf(edits));
        });
    }

    private void submit(AdminSettingsPackage snapshot, int action, Map<String, Double> changes) {
        if (sent || !ClientPlayNetworking.canSend(AdminEditPackage.TYPE)) return;
        sent = true;
        dirty = true;
        ClientPlayNetworking.send(new AdminEditPackage(snapshot.token(), action, changes));
    }

    @Override
    public Map<Component, List<AbstractConfigEntry<?>>> getCategorizedEntries() {
        return categories;
    }

    @Override
    public void saveAll(boolean exit) {
        if (sent || invalid() != null || !isEdited()) return;
        edits.clear();
        super.saveAll(exit);
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { quit(); }

    @Override
    public boolean matchesSearch(Iterator<String> tags) {
        var matcher = new SearchQuery(query);
        if (matcher.isEmpty()) return true;
        while (tags.hasNext()) if (matcher.matches(tags.next())) return true;
        return false;
    }

    private AdminField invalid() {
        for (var entry : fields.values()) if (!entry.valid()) return entry;
        return thresholdError();
    }

    private AdminField thresholdError() {
        var error = rangeError("maid_small_at", "maid_large_at", true);
        if (error == null) error = rangeError("mend_min", "mend_max", false);
        if (error == null) error = rangeError("activity_power_min", "activity_power_max", false);
        if (error == null) error = rangeError("activity_favor_min", "activity_favor_max", false);
        return error;
    }

    private AdminField rangeError(String first, String last, boolean strict) {
        var small = fields.get(first);
        var large = fields.get(last);
        if (small == null || large == null || !small.valid() || !large.valid()) return null;
        if (strict ? small.number() < large.number() : small.number() <= large.number()) return null;
        return small.isEdited() && !large.isEdited() ? small : large;
    }

    private String selectedGroup() {
        return GROUPS.get(selectedCategoryIndex);
    }

    private Key key(int x, int y, int width, int height, Component label, Runnable action) {
        var key = addRenderableWidget(new Key(x, y, width, height, label, action));
        if (font.width(label) > width - 5) key.tip(label);
        return key;
    }

    private boolean catalog() {
        return !filtered() && (selectedGroup().equals("tasks") || selectedGroup().equals("baubles"));
    }

    private boolean filtered() {
        return !query.isBlank() || reviewOnly;
    }

    private void group(int index) {
        query = "";
        disabledOnly = reviewOnly = false;
        selectedCategoryIndex = index;
        page = 0;
        rebuildWidgets();
    }

    private AdminField paired(AdminField field) {
        return field.field.group().equals("games") && field.field.toggle() ? fields.get(field.field.key() + "_xp") : null;
    }

    private void filter() {
        matches.clear();
        var matcher = new SearchQuery(query);
        for (var field : fields.values()) {
            if (!filtered() && !field.field.group().equals(selectedGroup())) continue;
            if (field.field.group().equals("games") && field.field.key().endsWith("_xp") && fields.containsKey(field.field.key().replace("_xp", ""))) continue;
            var xp = paired(field);
            if (reviewOnly && !field.isEdited() && (xp == null || !xp.isEdited())) continue;
            if (disabledOnly && !filtered() && field.number() != 0) continue;
            if (matcher.matchesLowercase(field.search) || xp != null && matcher.matchesLowercase(xp.search)) matches.add(field);
        }
    }

    private void locateError() {
        var bad = invalid();
        if (bad == null) return;
        group(GROUPS.indexOf(bad.field.group()));
        var row = fields.getOrDefault(bad.field.key().replace("_xp", ""), bad);
        page = Math.max(0, matches.indexOf(row)) / (columns * lines);
        rebuildWidgets();
        focusNext = bad.input;
    }

    private int tabWidth(List<String> tabs) {
        int width = 0;
        for (String tab : tabs) width += font.width(text("op.tab." + tab)) + 8;
        return width;
    }

    private void tabs(List<String> tabs, int y, int span) {
        // 以当前字体的实际字宽分配按钮。空间不足时优先保留成对的御币和附魔图标。
        int spare = span + 2 - tabWidth(tabs);
        boolean allIcons = spare >= 19 * tabs.size();
        boolean weaponIcons = !allIcons && tabs.size() == GROUPS.size() && spare >= 19 * GOHEI_TABS.size();
        if (allIcons) spare -= 19 * tabs.size();
        if (weaponIcons) spare -= 19 * GOHEI_TABS.size();
        int x = left + 8;
        for (int i = 0; i < tabs.size(); i++) {
            String tab = tabs.get(i);
            int index = GROUPS.indexOf(tab);
            var name = text("op.tab." + tab);
            boolean icon = allIcons || weaponIcons && GOHEI_TABS.contains(tab);
            int extra = spare * (i + 1) / tabs.size() - spare * i / tabs.size();
            int width = font.width(name) + 6 + (icon ? 19 : 0) + extra;
            var btn = key(x, y, width, 19, name, () -> group(index))
                    .tip(text(tab)).selected(() -> !filtered() && selectedCategoryIndex == index);
            if (icon) btn.icon(ICONS[index].getDefaultInstance());
            x += width + 2;
        }
    }

    @Override
    protected void init() {
        w = Math.min(512, width - 10);
        h = Math.min(346, height - 10);
        left = (width - w) / 2;
        top = (height - h) / 2;
        bottom = top + h - 24;
        int right = left + w - 8;
        int span = w - 16;
        filter();
        int sx = right - Math.min(155, w / 3);
        search = addRenderableWidget(input(font, sx, top + 7, right - sx - 20, text("op.search")));
        search.setValue(query);
        SearchQuery.hint(search);
        search.setResponder(value -> {
            if (value.equals(query)) return;
            query = value;
            page = 0;
            int cursor = search.getCursorPosition();
            rebuildWidgets();
            setFocused(search);
            search.moveCursorTo(Math.min(cursor, query.length()), false);
        });
        key(right - 17, top + 7, 17, 18, Component.literal("×"), () -> {
            search.setValue("");
            focusNext = search;
        }).tip(text("chef.clear_search"));
        int mw = Math.min(88, w / 4);
        manage.button.setRectangle(mw, 19, sx - mw - 5, top + 6);
        if (w >= 370) manage.button.icon(InitItems.SERVANT_BELL.getDefaultInstance());
        else manage.button.icon(ItemStack.EMPTY);
        addRenderableWidget(manage.button);
        summaryY = top + 53;
        if (tabWidth(GROUPS) <= span + 2) {
            tabs(GROUPS, top + 32, span);
        } else {
            tabs(GENERAL_TABS, top + 32, span);
            tabs(GOHEI_TABS, top + 53, span);
            summaryY = top + 75;
        }
        columns = catalog() && w >= 388 ? 2 : 1;
        // 底栏的两条分隔线位于按钮上方 6 像素。表格留出这一段，末行不再盖住分隔线。
        int available = bottom - 6 - (summaryY + 22);
        boolean rules = selectedGroup().equals("rules") && !filtered();
        int fit = available / Math.max(1, matches.size());
        // 18 像素高的按钮至少留 2 像素行距。较矮窗口自动分页。
        if (catalog()) rowHeight = 25;
        else rowHeight = Math.clamp(fit, 20, rules ? 42 : 23);
        lines = Math.max(1, available / rowHeight);
        // 常用尺寸下把全部存量修补参数留在同一页，工作与游戏奖励从下一页开始。
        if ((rules || selectedGroup().equals("global") && !filtered()) && lines >= 11) {
            lines = 11;
            rowHeight = available / lines;
        }
        if (!filtered() && !matches.isEmpty() && (selectedGroup().equals("maid_gohei") || selectedGroup().equals("maid_enchants"))) {
            // 基础参数按 8 项分组，附魔页的三个弹道修正项放在一起。
            if (matches.size() <= lines) lines = matches.size();
            else if (lines >= 8) lines = 8;
            else if (lines >= 4) lines = 4;
            rowHeight = Math.clamp(available / lines, 20, 28);
        }
        page = Math.clamp(page, 0, pages() - 1);
        visible.clear();
        enchantPreview = null;
        int capacity = lines * columns;
        for (int n = 0; n < capacity && page * capacity + n < matches.size(); n++) {
            var field = matches.get(page * capacity + n);
            int x = left + 8 + n % columns * ((span + 4) / columns);
            int y = summaryY + 22 + n / columns * rowHeight;
            row(field, x, y, (span + 4) / columns - 4);
        }
        if (catalog()) {
            key(right - 75, summaryY, 75, 17, text("op.disabled"), () -> {
                disabledOnly = !disabledOnly;
                page = 0;
                rebuildWidgets();
            }).selected(() -> disabledOnly);
        }
        key(left + 8, bottom, 18, 18, Component.literal("<"), () -> move(-1)).tip(text("previous")).active = page > 0;
        key(left + 56, bottom, 18, 18, Component.literal(">"), () -> move(1)).tip(text("next")).active = page + 1 < pages();
        int saveWidth = Math.min(94, w / 4), cancelWidth = Math.min(68, w / 6);
        int leftOfSave = right - saveWidth;
        int leftOfCancel = leftOfSave - cancelWidth - 4;
        int reviewWidth = Math.min(92, leftOfCancel - left - 84);
        review = key(left + 80, bottom, reviewWidth, 18, text("op.review", 0), () -> {
            reviewOnly = !reviewOnly;
            disabledOnly = false;
            query = "";
            page = 0;
            rebuildWidgets();
        }).selected(() -> reviewOnly).tip(text("op.review_hint"));
        issues = key(left + 80, bottom, reviewWidth, 18, text("op.errors"), this::locateError).tone(Tone.WARNING);
        key(leftOfCancel, bottom, cancelWidth, 18, Component.translatable("gui.cancel"), this::onClose);
        save = key(leftOfSave, bottom, saveWidth, 18, text("op.save"), () -> saveAll(true)).tone(Tone.PRIMARY);
        changes = -1;
        updateStatus();
    }

    private void row(AdminField field, int x, int y, int width) {
        var xp = paired(field);
        int right = x + width - 3;
        int cy = y + (rowHeight - 19) / 2;
        int resetWidth = Math.min(42, Math.max(27, font.width(Component.translatable("controls.reset")) + 8));
        int resetX = right - resetWidth;
        var reset = key(resetX, cy, resetWidth, 18, Component.translatable("controls.reset"), () -> {
            field.set(field.field.defaultValue());
            if (xp != null) xp.set(xp.field.defaultValue());
        }).tone(Tone.QUIET);
        int end = resetX - 3;
        if (xp != null) {
            int boxWidth = w < 355 ? 42 : 58;
            place(xp, end - boxWidth, cy, boxWidth);
            end -= boxWidth + 21;
        }
        if (field.toggle != null) {
            int buttonWidth = columns == 2 ? 36 : xp != null ? 51 : w < 355 ? 62 : 82;
            end -= buttonWidth;
            field.toggle.setRectangle(buttonWidth, 18, end, cy);
            field.toggle.tip(field.hint());
            field.toggle.setTooltipDelay(Duration.ofMillis(430));
            addRenderableWidget(field.toggle);
        } else {
            int boxWidth = Math.min(110, Math.max(65, w - 270));
            int plusX = end - 17, minusX = plusX - 21 - boxWidth;
            key(plusX, cy, 17, 18, Component.literal("+"), () -> field.adjust(1));
            key(minusX, cy, 17, 18, Component.literal("−"), () -> field.adjust(-1));
            place(field, minusX + 19, cy, boxWidth);
            end = minusX;
        }
        var normal = field.show(field.field.defaultValue()).copy();
        if (xp != null) normal.append("  ·  ").append(xp.show(xp.field.defaultValue())).append(" XP");
        reset.tip(text("op.reset", normal));
        visible.add(new Row(field, xp, reset, x, y, width, end - x - 28));
    }

    private void place(AdminField field, int x, int y, int width) {
        field.input.setRectangle(width - 10, 12, x + 5, y + 5);
        field.input.setTooltip(Tooltip.create(field.hint()));
        field.input.setTooltipDelay(Duration.ofMillis(650));
        addRenderableWidget(field.input);
    }

    private int pages() {
        return Math.max(1, Math.ceilDiv(matches.size(), lines * columns));
    }

    private void move(int delta) {
        int target = page + delta;
        if (target < 0 || target >= pages()) return;
        page = target;
        rebuildWidgets();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (vertical == 0 || x < left || x > left + w || y < summaryY || y > bottom) return false;
        move(vertical > 0 ? -1 : 1);
        return true;
    }

    @Override
    public void tick() {
        super.tick();
        // 鼠标事件结束时游戏会聚焦刚按过的按钮，下一刻再交给输入框。
        if (focusNext != null) {
            if (children().contains(focusNext)) {
                setFocused(focusNext);
                focusNext.moveCursorToEnd(false);
                focusNext.setHighlightPos(0);
            }
            focusNext = null;
        }
        if (disabledOnly && catalog() && visible.stream().anyMatch(row -> row.field.number() != 0)
                || reviewOnly && visible.stream().anyMatch(row -> !edited(row) && (row.field.input == null || getFocused() != row.field.input)
                        && (row.xp == null || getFocused() != row.xp.input))) {
            rebuildWidgets();
            return;
        }
        if (dirty) updateStatus();
    }

    private boolean edited(Row row) {
        return row.field.isEdited() || row.xp != null && row.xp.isEdited();
    }

    private static boolean canReset(AdminField entry) {
        return entry != null && (!entry.valid() || entry.number() != entry.field.defaultValue());
    }

    private void updateStatus() {
        dirty = false;
        int count = 0;
        for (var field : fields.values()) if (field.isEdited()) count++;
        if (changes != count) {
            changes = count;
            review.setMessage(text("op.review", count));
            manage.button.tip(text(count == 0 ? "op.manage_hint" : "save_first"));
        }
        var error = invalid();
        manage.button.active = !sent && count == 0;
        issues.visible = error != null;
        review.visible = !issues.visible;
        review.active = count > 0 || reviewOnly;
        save.active = count > 0 && !sent && error == null;
        for (var row : visible) row.reset.active = canReset(row.field) || canReset(row.xp);
        summaryColor = MUTED;
        var power = fields.get("power_limit");
        if (error != null) {
            summaryColor = RED;
            summary = error == thresholdError() ? text(error.field.group().equals("rules") ? "op.activity_bounds" : "op.maid_thresholds")
                    : error.qualifiedLabel.copy().append("  ·  ").append(error.bounds());
            issues.tip(summary);
        } else if (power != null && power.number() < power.initial) {
            summaryColor = RED;
            summary = text("op.power_reduce", power.show(power.number()));
        } else if (filtered()) {
            summary = reviewOnly ? text("op.edits", count) : text("op.results", matches.size());
        } else if (catalog()) {
            int on = 0, total = 0;
            for (var field : fields.values()) {
                if (!field.field.group().equals(selectedGroup())) continue;
                total++;
                if (field.number() != 0) on++;
            }
            summary = text("op.enabled", on, total - on);
        } else if (selectedGroup().equals("maid_gohei") && fields.keySet().containsAll(MAID_PREVIEW)) {
            int base = value("maid_bullets");
            int multi = MaidGoheiConfig.baseCount(base, value("maid_multishot"));
            int interval = value("maid_interval");
            summaryColor = JADE;
            if (off("maid_group_fire")) {
                summary = text("op.maid_single_preview", base, multi, interval);
            } else {
                summary = text(w < 390 ? "op.maid_compact" : "op.maid_preview", base, multi,
                        value("maid_small_at"), value("maid_small_bullets"),
                        value("maid_large_at"), value("maid_large_bullets"), interval);
            }
        } else if (selectedGroup().equals("maid_enchants")) {
            summaryColor = JADE;
            String selected = enchantPreview;
            if (selected == null && !visible.isEmpty()) selected = visible.getFirst().field.field.key();
            summary = MaidEnchantPreview.describe(fields, selected, font, w - 25);
        } else if (selectedGroup().equals("player_gohei") || selectedGroup().equals("player_enchants")) {
            if (off("gohei")) {
                summary = text("op.inactive");
            } else if (off("attack_hostile") && !off("hostile")) {
                summaryColor = RED;
                summary = text("op.no_targets");
            } else if (selectedGroup().equals("player_gohei") && fields.containsKey("damage")
                    && fields.containsKey("magic_damage") && fields.containsKey("side_damage")) {
                var normal = BigDecimal.valueOf(fields.get("damage").number());
                var magic = BigDecimal.valueOf(fields.get("magic_damage").number());
                var scale = BigDecimal.valueOf(fields.get("side_damage").number());
                var total = normal.add(magic);
                summaryColor = JADE;
                summary = text("op.damage_preview", amount(normal), amount(magic), amount(total),
                        amount(normal.multiply(scale)), amount(magic.multiply(scale)), amount(total.multiply(scale)));
            } else if (fields.containsKey("interval") && fields.containsKey("quick_charge")) {
                int base = (int) fields.get("interval").number();
                double bonus = fields.get("quick_charge").number();
                summaryColor = JADE;
                summary = text(w < 390 ? "op.compact_cadence" : "op.cadence", base, cadence(base, bonus, 1), cadence(base, bonus, 2), cadence(base, bonus, 3));
            } else summary = text("interval_hint");
        } else summary = text(selectedGroup().equals("games") ? "reward_hint" : "op.rules_hint");
    }

    private int value(String key) {
        return (int) fields.get(key).number();
    }

    private boolean off(String key) {
        var entry = fields.get(key);
        return entry != null && entry.number() == 0;
    }

    private static String cadence(int base, double bonus, int level) {
        return amount(GoheiCooldown.interval(base, bonus, level));
    }

    static String amount(BigDecimal number) {
        var value = number.stripTrailingZeros();
        if (value.scale() <= 4) return value.toPlainString();
        return "≈" + value.setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        frame(g, left, top, w, h, CREST);
        int head = manage.button.getX() - left - 39;
        label(g, title.getString(), left + 35, top + 6, head, LIGHT);
        label(g, text("op.server").getString(), left + 35, top + 17, head, GOLD);
        field(g, search, text("op.search"), false);
        int span = w - 16 - (catalog() ? 79 : 0);
        g.fill(left + 8, summaryY, left + 8 + span, summaryY + 17, TAN);
        g.fill(left + 8, summaryY, left + 10, summaryY + 17, summaryColor);
        label(g, summary.getString(), left + 14, summaryY + 5, span - 9, summaryColor);
        if (mx >= left + 8 && mx < left + 8 + span && my >= summaryY && my < summaryY + 17) {
            g.setTooltipForNextFrame(font.split(summary, Math.min(width - 24, 255)), mx, my);
        }
        for (var row : visible) renderRow(g, row, mx, my);
        if (visible.isEmpty()) {
            int middle = (summaryY + 22 + bottom) / 2;
            g.item(Items.SPYGLASS.getDefaultInstance(), left + w / 2 - 8, middle - 20);
            center(g, text(reviewOnly ? "op.no_edits" : catalog() && disabledOnly ? "op.all_on" : "op.empty").getString(),
                    left + 10, middle + 2, w - 20, MUTED);
        }
        center(g, (page + 1) + "/" + pages(), left + 26, bottom + 5, 30, MUTED);
        super.extractRenderState(g, mx, my, delta);
    }

    private void renderRow(GuiGraphicsExtractor g, Row row, int mx, int my) {
        int x = row.x, y = row.y, end = x + row.width;
        var entry = row.field;
        boolean over = mx >= x && mx < end && my >= y && my < y + rowHeight - 2;
        boolean bad = !entry.valid() || entry == thresholdError() || row.xp != null && !row.xp.valid();
        int fill = bad ? 0xFFF8D9CF : over ? 0xFFFFE6B7 : edited(row) ? 0xFFFFE9C4 : 0xFFF9EED9;
        g.fill(x, y, end, y + rowHeight - 2, fill);
        g.fill(x, y + rowHeight - 2, end, y + rowHeight - 1, 0xFFD8C3A6);
        if (edited(row)) g.fill(x, y, x + 2, y + rowHeight - 2, bad ? RED : 0xFFC2852D);
        int cy = y + (rowHeight - 2) / 2;
        boolean expanded = rowHeight >= 34;
        g.item(entry.icon, x + 5, cy - 8);
        var name = filtered() ? entry.qualifiedLabel : entry.field.label();
        label(g, name.getString(), x + 24, cy - (expanded ? 10 : 4), row.labelWidth, bad ? RED : INK);
        if (expanded) label(g, entry.explanation.getString(), x + 24, cy + 3, row.labelWidth, MUTED);
        if (row.xp != null) label(g, "XP", row.xp.input.getX() - 21, cy - 4, 15, MUTED);
        if (over && mx < x + row.labelWidth + 26) {
            g.setTooltipForNextFrame(font.split(entry.hint(), Math.min(width - 24, 235)), mx, my);
        }
        if (entry.input != null) field(g, entry.input, Component.empty(), bad);
        if (row.xp != null) field(g, row.xp.input, Component.empty(), !row.xp.valid());
    }

    private static final class ActionButton extends TooltipListEntry<Boolean> {
        private final Key button;

        ActionButton(Component title, Runnable action) {
            super(title, Optional::empty);
            button = new Key(0, 0, 180, 20, title, action).icon(InitItems.SERVANT_BELL.getDefaultInstance());
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor graphics, int index, int y, int x, int width, int height,
                                       int mouseX, int mouseY, boolean hovered, float partialTick) {
            super.extractRenderState(graphics, index, y, x, width, height, mouseX, mouseY, hovered, partialTick);
            int span = Math.min(240, width);
            button.setRectangle(span, 20, x + (width - span) / 2, y);
            button.extractRenderState(graphics, mouseX, mouseY, partialTick);
        }

        @Override public Boolean getValue() { return false; }
        @Override public boolean isEdited() { return false; }
        @Override public Optional<Boolean> getDefaultValue() { return Optional.empty(); }
        @Override public List<Button> children() { return List.of(button); }
        @Override public List<Button> narratables() { return List.of(button); }
    }
}
