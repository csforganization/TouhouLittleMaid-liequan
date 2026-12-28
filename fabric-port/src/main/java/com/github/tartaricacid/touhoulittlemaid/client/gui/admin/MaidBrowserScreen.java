package com.github.tartaricacid.touhoulittlemaid.client.gui.admin;

import com.github.tartaricacid.touhoulittlemaid.api.client.render.MaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.gui.SearchQuery;
import com.github.tartaricacid.touhoulittlemaid.client.particle.RecallBellParticle;
import com.github.tartaricacid.touhoulittlemaid.client.resource.loader.CustomPackLoader;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserAction;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.Detail;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.Row;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.Slot;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNameFilterPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidNamesPackage;
import com.github.tartaricacid.touhoulittlemaid.util.EntityCacheUtil;
import com.github.tartaricacid.touhoulittlemaid.util.ParseI18n;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.ScreenUtil;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;
import static com.github.tartaricacid.touhoulittlemaid.client.gui.admin.AdminUi.*;
import static com.github.tartaricacid.touhoulittlemaid.client.resource.models.SpecialMaidModelResolver.EASTER_EGG_MODEL;
import static com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserAction.*;
import static com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.*;

public final class MaidBrowserScreen extends Screen {
    private static final String[] TABS = {"all", "bag", "baubles", "gear", "other"};
    private static final int[] COLORS = {WINE, 0xFF966431, 0xFF8F5688, 0xFF446883, JADE};
    private static final ItemStack CREST = InitItems.SERVANT_BELL.getDefaultInstance();
    private static final ItemStack RECALL_BELL = InitItems.RECALL_BELL.getDefaultInstance();
    private static final ItemStack PHOTO = InitItems.PHOTO.getDefaultInstance();
    private static final ItemStack[] STATUS_ICONS = {CREST, Items.MAP.getDefaultInstance(), InitItems.PHOTO.getDefaultInstance(),
            InitItems.SMART_SLAB_HAS_MAID.getDefaultInstance(), InitItems.FILM.getDefaultInstance(), Items.CHEST.getDefaultInstance(),
            Items.PAPER.getDefaultInstance(), Items.BOOK.getDefaultInstance()};
    private final List<Integer> grid = new ArrayList<>();
    private final List<Key> cells = new ArrayList<>();
    private final List<Key> ownerRows = new ArrayList<>();
    private MaidBrowserPackage page;
    private int left, top, w, h, split, detailX, detailW, profileH, gridY, gridX, step, bottom;
    private int tab, gridPage, ownerPreview, copied, chosen = NONE;
    private int searchDelay, waiting;
    private boolean requestingNames, refreshing, recheck;
    private MaidNameSearch directory;
    private SearchQuery filter;
    private String query = "";
    private EditBox search;
    private Key delete, bellConfirm;
    private int noticeTicks;
    private boolean appearance;
    private YsmMaidPreview preview;
    private String displayModel = "", displayDefault = "";
    private float shownPower = Float.NaN, shownLimit;
    private String chargeLabel = "";
    private final Screen origin;

    private MaidBrowserScreen(MaidBrowserPackage page, Screen origin) {
        super(page.mode() == BELL ? RECALL_BELL.getHoverName() : text("owners"));
        this.origin = origin;
        this.page = page;
        this.query = page.query();
    }

    public Screen origin() {
        return origin;
    }

    public static void receive(MaidBrowserPackage next) {
        if (Minecraft.getInstance().player == null) return;
        var current = ScreenUtil.getScreen();
        if (next.previous().equals(OPEN)) {
            if (!next.token().equals(OPEN)) ScreenUtil.setScreen(new MaidBrowserScreen(next, current));
        } else if (current instanceof MaidBrowserScreen screen && next.previous().equals(screen.page.token())) {
            if (next.token().equals(OPEN)) {
                ScreenUtil.setScreen(null);
                if (screen.bell() && next.notice().equals("bell.received")) {
                    RecallBellParticle.play(Minecraft.getInstance().player);
                }
            } else {
                screen.update(next);
            }
        }
    }

    public static void receiveNames(MaidNamesPackage names) {
        if (ScreenUtil.getScreen() instanceof MaidBrowserScreen screen && screen.requestingNames
                && screen.page.token().equals(names.token())) {
            screen.directory = new MaidNameSearch(names);
            screen.requestingNames = false;
            screen.waiting = 0;
            if (names.limited() && screen.search != null) {
                screen.search.setTooltip(Tooltip.create(text("browser.name_limit")));
                if (screen.minecraft.player != null) screen.minecraft.player.sendSystemMessage(text("browser.name_limit"));
            }
        }
    }

    private void update(MaidBrowserPackage next) {
        boolean same = selected() != null && next.selected() >= 0 && next.selected() < next.rows().size()
                && selected().id().equals(next.rows().get(next.selected()).id());
        boolean slow = next.notice().equals("browser.slow");
        if (page.mode() != next.mode()) {
            query = next.query();
            filter = null;
            directory = null;
            recheck = false;
        } else if (refreshing && !slow) {
            recheck = directory != null && !query.isBlank();
            directory = null;
        }
        refreshing = requestingNames = false;
        if (!same) tab = gridPage = 0;
        if (next.offset() != page.offset() || !next.query().equals(page.query()) || !next.rows().equals(page.rows())) {
            ownerPreview = copied = 0;
        }
        if (!same || page.pending() == NONE && next.pending() == NONE || next.notice().startsWith("result.")) chosen = NONE;
        if (!same || next.notice().startsWith("result.")) appearance = false;
        boolean typing = search != null && search.isFocused();
        int cursor = typing ? search.getCursorPosition() : 0;
        page = next;
        waiting = 0;
        noticeTicks = next.notice().isEmpty() ? 0 : 80;
        if (slow) searchDelay = 6;
        rebuildWidgets();
        if (typing && search != null) {
            setFocused(search);
            search.moveCursorTo(Math.min(cursor, query.length()), false);
        }
    }

    private boolean bell() {
        return page.mode() == BELL;
    }

    private Row selected() {
        return page.selected() >= 0 && page.selected() < page.rows().size() ? page.rows().get(page.selected()) : null;
    }

    private List<Slot> slots() {
        return page.detail().map(Detail::slots).orElse(List.of());
    }

    private boolean needsSearch() {
        return recheck || !query.equals(page.query());
    }

    private void send(int action, int index) {
        if (waiting > 0 || !ClientPlayNetworking.canSend(MaidBrowserAction.TYPE)) return;
        if (action != CLOSE && action != BACK && needsSearch()) return;
        if (action == MODE && page.mode() == index) return;
        waiting = 1;
        refreshing = action == REFRESH || action == CONFIRM;
        ClientPlayNetworking.send(new MaidBrowserAction(page.token(), action, index, "", List.of()));
    }

    private void search() {
        if (filter == null) filter = new SearchQuery(query);
        if (filter.usesPinyin() && ClientPlayNetworking.canSend(MaidNameFilterPackage.TYPE)) {
            if (directory == null) {
                requestingNames = true;
                waiting = 1;
                ClientPlayNetworking.send(new MaidNameFilterPackage(page.token(), "", new byte[0]));
                return;
            }
            if (!directory.limited()) {
                byte[] hits = directory.filter(filter);
                if (hits == null) return;
                waiting = 1;
                recheck = false;
                ClientPlayNetworking.send(new MaidNameFilterPackage(page.token(), query, hits));
                return;
            }
        }
        if (ClientPlayNetworking.canSend(MaidBrowserAction.TYPE)) {
            waiting = 1;
            recheck = false;
            ClientPlayNetworking.send(new MaidBrowserAction(page.token(), SEARCH, 0, query,
                    page.mode() == OWNERS ? List.of() : modelNames(filter)));
        }
    }

    // 未命名女仆在专服只存翻译键。按当前客户端显示名找少量对应键，不传模型或语言文件。
    private List<String> modelNames(SearchQuery matcher) {
        if (matcher.isEmpty()) return List.of();
        var models = CustomPackLoader.MAID_MODELS;
        var names = new ArrayList<String>();
        for (String id : models.getModelIdSet()) {
            var info = models.getInfo(id).orElse(null);
            if (info == null) continue;
            String key = ParseI18n.getI18nKey(info.getName());
            if (key.length() > 96 || !key.startsWith("model.") || !key.endsWith(".name")) continue;
            if (matcher.matches(Component.translatable(key).getString())) names.add(key);
            if (names.size() == MAX_ALIASES) break;
        }
        return names;
    }

    @Override
    public void tick() {
        if (preview != null) preview.tick();
        if (bellConfirm != null) updateBellCharge();
        if (noticeTicks > 0) noticeTicks--;
        if (copied > 0) copied--;
        if (waiting > 0) {
            if (++waiting > 160) {
                if (minecraft.player != null) minecraft.player.sendSystemMessage(text("expired"));
                ScreenUtil.setScreen(null);
            }
        } else if (search != null && needsSearch() && --searchDelay <= 0) {
            search();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (page.pending() != NONE) send(CANCEL, 0);
        else if (bell() && waiting == 0) {
            send(CLOSE, 0);
            ScreenUtil.setScreen(null);
        } else if (appearance && waiting == 0) {
            appearance = false;
            rebuildWidgets();
        } else if (waiting == 0) send(BACK, 0);
    }

    @Override
    public void removed() {
        clearPreview();
        super.removed();
    }

    private void clearPreview() {
        if (preview != null) preview.close();
        preview = null;
    }

    private YsmLook look() {
        return page.detail().flatMap(Detail::ysm).orElse(null);
    }

    private Key key(int x, int y, int width, int height, Component label, Runnable action) {
        var key = addRenderableWidget(new Key(x, y, width, height, label, action));
        if (font.width(label) > width - 4) key.tip(label);
        return key;
    }

    private Key arrow(int x, int y, int sign, Component hint, Runnable action) {
        return key(x, y, 18, 18, Component.literal(sign < 0 ? "<" : ">"), action).tip(hint);
    }

    @Override
    protected void init() {
        w = Math.min(454, width - 10);
        h = Math.min(306, height - 10);
        left = (width - w) / 2;
        top = (height - h) / 2;
        split = left + Math.max(108, w / 3);
        bottom = top + h - 24;
        detailX = split + 8;
        detailW = left + w - 9 - detailX;
        profileH = h < 260 ? 49 : 65;
        gridY = top + 36 + profileH + 26;
        search = null;
        bellConfirm = null;
        cells.clear();
        ownerRows.clear();
        var look = look();
        if (look == null || selected() == null) appearance = false;
        if (preview != null && (page.pending() != NONE || selected() == null || !preview.matches(selected().id(), look, appearance))) {
            clearPreview();
        }
        if (look != null) {
            displayModel = YsmMaidPreview.display(look.model());
            displayDefault = YsmMaidPreview.display(look.defaultModel());
        }
        if (page.pending() == REVOKE_YSM) {
            int x = width / 2, y = height / 2 + 58;
            key(x - 134, y, 129, 19, Component.translatable("gui.cancel"), () -> send(CANCEL, 0));
            key(x + 5, y, 129, 19, text("ysm.confirm"), () -> send(CONFIRM, 0)).tone(Tone.WARNING);
            return;
        }
        if (page.pending() != NONE) {
            int center = width / 2;
            key(center - 112, height / 2 + 42, 108, 19, Component.translatable("gui.cancel"), () -> send(CANCEL, 0));
            boolean purge = page.pending() == PURGE;
            String action = bell() ? "bell.confirm" : purge ? "purge_action" : "confirm";
            var confirm = key(center + 4, height / 2 + 42, 108, 19, text(action), () -> send(CONFIRM, 0))
                    .tone(bell() ? Tone.GOOD : purge ? Tone.WARNING : Tone.PRIMARY);
            if (bell()) {
                bellConfirm = confirm;
                shownPower = Float.NaN;
                updateBellCharge();
            }
            return;
        }
        if (look != null && selected() != null) {
            if (preview == null) preview = YsmMaidPreview.create(selected().id(), look, appearance);
            if (appearance) {
                initAppearance(look);
                return;
            }
            if (preview != null) {
                placePreview(detailX + 3, top + 39, profileH - 9, profileH - 9);
            }
            key(detailX + detailW - 40, top + 58, 40, 15, Component.literal("YSM"), () -> {
                if (waiting != 0 || needsSearch()) return;
                appearance = true;
                rebuildWidgets();
            }).tone(Tone.GOOD).tip(text("ysm.open", displayModel));
        }
        int right = left + w - 8;
        key(right - 19, top + 7, 19, 17, Component.literal("×"), () -> {
            if (waiting == 0) {
                send(CLOSE, 0);
                ScreenUtil.setScreen(null);
            }
        }).tip(Component.translatable("gui.close"));
        if (bell()) {
            key(right - 77, top + 7, 54, 17, text("browser.refresh"), () -> send(REFRESH, 0));
        } else {
            key(right - 74, top + 7, 51, 17, text("browser.back"), this::onClose);
            key(right - 116, top + 7, 38, 17, text("browser.refresh"), () -> send(REFRESH, 0));
            var register = key(right - 188, top + 7, 68, 17, text("browser.register"), () -> send(REQUEST, REGISTER))
                    .tip(text("browser.register_tip"));
            var hand = minecraft.player.getMainHandItem();
            register.active = hand.is(InitItems.PHOTO) || hand.is(InitItems.FILM) || hand.is(InitItems.SMART_SLAB_HAS_MAID);
        }
        initList();
        if (page.mode() == OWNERS && !page.rows().isEmpty()) {
            int half = (detailW - 4) / 2;
            key(detailX, bottom, half, 18, text("browser.copy"), () -> {
                minecraft.keyboardHandler.setClipboard(page.rows().get(ownerPreview).id().toString());
                copied = 50;
            });
            key(detailX + half + 4, bottom, detailW - half - 4, 18, text("browser.open_owner"),
                    () -> send(SELECT, ownerPreview)).tone(Tone.PRIMARY);
            return;
        }
        if (selected() == null) return;
        int x = detailX + detailW;
        arrow(x - 40, top + 38, -1, text("prev_maid"), () -> send(STEP, -1)).active = page.total() > 1;
        arrow(x - 19, top + 38, 1, text("next_maid"), () -> send(STEP, 1)).active = page.total() > 1;
        if (page.detail().isPresent()) initGrid();
        else if (!bell() && selected().state().equals("legacy")) purgeKey(x - 86, 86);
    }

    private void purgeKey(int x, int width) {
        key(x, bottom, width, 18, text(width < 50 ? "purge_short" : "purge"), () -> send(REQUEST, PURGE))
                .tone(Tone.WARNING).tip(text("confirm_purge"));
    }

    private void initList() {
        int x = left + 8, span = split - x - 7;
        int half = (span - 2) / 2;
        if (page.mode() == FAMILY) {
            String owner = page.rows().isEmpty() ? text("browser.owners").getString() : page.rows().getFirst().ownerName();
            key(x, top + 36, span, 18, Component.literal("< " + owner), () -> send(MODE, OWNERS)).tone(Tone.PRIMARY);
        } else if (!bell()) {
            key(x, top + 36, half, 18, text("browser.maids"), () -> send(MODE, ALL)).selected(() -> page.mode() == ALL);
            key(x + half + 2, top + 36, span - half - 2, 18, text("browser.owners"), () -> send(MODE, OWNERS))
                    .selected(() -> page.mode() == OWNERS);
        }
        search = addRenderableWidget(input(font, x, top + 58, span - 19, text("browser.search")));
        search.setValue(query);
        if (directory != null && directory.limited()) search.setTooltip(Tooltip.create(text("browser.name_limit")));
        else SearchQuery.hint(search);
        search.setResponder(value -> {
            query = value;
            filter = null;
            searchDelay = 6;
        });
        key(x + span - 17, top + 58, 17, 18, Component.literal("×"), () -> {
            search.setValue("");
            setFocused(search);
        }).tip(text("chef.clear_search"));
        int rowH = (bottom - top - 88) / PAGE_SIZE;
        for (int i = 0; i < page.rows().size(); i++) {
            int index = i;
            var row = page.rows().get(i);
            int y = top + 80 + i * rowH;
            var button = addRenderableWidget(new Key(x, y, span, rowH - 1, Component.literal(name(row)), () -> send(SELECT, index)) {
                @Override
                public void extractContents(GuiGraphicsExtractor g, int mx, int my, float delta) {
                    boolean owner = page.mode() == OWNERS;
                    boolean active = owner ? ownerPreview == index : page.selected() == index;
                    boolean compact = rowH < 24;
                    int band = stateColor(row);
                    int bg = active ? WINE : isHoveredOrFocused() ? 0xFFFFE2A3 : index % 2 == 0 ? 0xFFEADAC2 : 0xFFF6ECD9;
                    g.fill(x, y, x + span, y + rowH - 1, bg);
                    g.fill(x, y + 1, x + 2, y + rowH - 2, active ? GOLD : band);
                    if (isHoveredOrFocused()) g.outline(x, y, span, rowH - 1, 0xFFBE8553);
                    String count = owner ? "× " + row.count() : "";
                    int line = y + (rowH - (compact ? 9 : 20)) / 2;
                    label(g, name(row), x + 6, line, span - 11 - font.width(count), active ? LIGHT : INK);
                    if (owner) g.text(font, count, x + span - 5 - font.width(count), line, active ? GOLD : WINE, false);
                    if (!compact) {
                        String state = state(row).getString();
                        int sw = Math.min(span / 2, font.width(state));
                        if (!owner) {
                            String hint = bell() ? row.id().toString().substring(28) : row.ownerName();
                            label(g, hint, x + 6, line + 11, span - sw - 15, active ? GOLD : MUTED);
                        }
                        label(g, state, owner ? x + 6 : x + span - 5 - sw, line + 11, sw, active ? GOLD : band);
                    }
                }
            });
            if (page.mode() == OWNERS) {
                ownerRows.add(button);
            } else {
                button.tip(Component.literal(name(row)).append("\n").append(state(row))
                        .append("\n").append(text("browser.owner", row.ownerName()))
                        .append("\n").append(text("maid_id", row.id()))
                        .append("\n").append(text("owner_id", row.owner())));
            }
        }
        arrow(x, bottom, -1, text("previous"), () -> send(PAGE, -1)).active = page.offset() > 0;
        arrow(x + span - 18, bottom, 1, text("next"), () -> send(PAGE, 1)).active = page.offset() + PAGE_SIZE < page.total();
    }

    private static String name(Row row) {
        return row.name().isBlank() ? row.id().toString().substring(28) : MaidNameSearch.displayName(row.name());
    }

    private static Component state(Row row) {
        return text(switch (row.state()) {
            case "online", "offline", "legacy" -> "browser." + row.state();
            default -> "state." + row.state();
        });
    }

    private static int stateColor(Row row) {
        return switch (row.state()) {
            case "active", "online" -> JADE;
            case "film", "legacy" -> RED;
            case "photo", "slab", "stored" -> 0xFF775184;
            default -> MUTED;
        };
    }

    private static int group(Slot slot) {
        return switch (slot.group()) {
            case "bag" -> 1;
            case "baubles" -> 2;
            case "armor", "hands" -> 3;
            default -> 4;
        };
    }

    private static Component slotName(Slot slot) {
        return text("slot." + slot.group()).append(" " + (slot.index() + 1));
    }

    private static Component itemName(Slot slot) {
        var name = slot.name().isBlank() ? slot.item().getDefaultInstance().getHoverName().copy() : Component.literal(slot.name());
        return name.append(" × " + slot.count());
    }

    private static ItemStack icon(Slot slot) {
        var icon = new ItemStack(slot.item(), slot.count());
        if (slot.enchanted()) icon.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        if (slot.maxDamage() > 0 && icon.isDamageableItem()) {
            icon.setDamageValue((int) ((long) slot.damage() * icon.getMaxDamage() / slot.maxDamage()));
        }
        return icon;
    }

    private static Component slotTip(Slot slot) {
        var title = itemName(slot).copy();
        if (!slot.name().isBlank()) title.append("\n").append(slot.item().getDefaultInstance().getHoverName());
        title.append("\n").append(slotName(slot));
        if (slot.maxDamage() > 0) title.append("\n").append(text("browser.durability", slot.maxDamage() - slot.damage(), slot.maxDamage()));
        if (slot.enchanted()) title.append("\n").append(text("browser.enchanted").withStyle(ChatFormatting.LIGHT_PURPLE));
        return title.append("\n").append(Component.literal(BuiltInRegistries.ITEM.getKey(slot.item()).toString()).withStyle(ChatFormatting.GRAY));
    }

    private void initGrid() {
        grid.clear();
        int[] counts = new int[TABS.length];
        counts[0] = slots().size();
        for (int i = 0; i < slots().size(); i++) {
            var slot = slots().get(i);
            counts[group(slot)]++;
            if (tab != 0 && group(slot) != tab) continue;
            if (tab == 1 || tab == 2) {
                while (grid.size() < slot.index() && grid.size() < 128) grid.add(NONE);
            }
            grid.add(i);
        }
        if (tab == 1 || tab == 2) {
            while (grid.size() < (tab == 1 ? 36 : 30)) grid.add(NONE);
        }
        for (int i = 0; i < TABS.length; i++) {
            int target = i;
            int x = detailX + i * (detailW + 2) / TABS.length;
            int next = detailX + (i + 1) * (detailW + 2) / TABS.length;
            String name = text("browser." + TABS[i]).getString();
            String withCount = name + " " + counts[i];
            key(x, gridY - 22, next - x - 2, 18, Component.literal(detailW >= 220 && font.width(withCount) <= next - x - 7 ? withCount : name), () -> {
                tab = target;
                gridPage = 0;
                chosen = NONE;
                rebuildWidgets();
            }).selected(() -> tab == target).tip(Component.literal(withCount));
        }

        step = detailW < 203 ? 20 : 22;
        int cols = Math.min(12, detailW / step);
        int rows = Math.max(1, (bottom - 33 - gridY) / step);
        if (tab == 1 || tab == 2) cols = Math.min(cols, 9);
        gridX = detailX + (detailW - cols * step) / 2;
        int capacity = cols * rows;
        int pages = Math.max(1, Math.ceilDiv(grid.size(), capacity));
        if (chosen != NONE) {
            int position = grid.indexOf(chosen);
            if (position < 0) chosen = NONE;
            else gridPage = position / capacity;
        }
        gridPage = Math.clamp(gridPage, 0, pages - 1);
        for (int i = 0; i < capacity; i++) {
            int pos = gridPage * capacity + i;
            int id = pos < grid.size() ? grid.get(pos) : NONE;
            int x = gridX + (i % cols) * step, y = gridY + (i / cols) * step;
            var slot = id >= 0 ? slots().get(id) : null;
            var stack = slot == null ? ItemStack.EMPTY : icon(slot);
            var cell = addRenderableWidget(new Key(x, y, step - 1, step - 1, slot == null ? Component.empty() : itemName(slot), () -> {
                chosen = chosen == id ? NONE : id;
                if (!bell()) delete.active = chosen != NONE;
            }) {
                @Override
                public void extractContents(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
                    boolean hot = slot != null && isHoveredOrFocused();
                    boolean marked = slot != null && id == chosen;
                    int fill = marked ? 0xFFFFD68E : hot ? LIGHT : slot != null ? 0xFFE0C9AC : 0xFFE8DAC4;
                    bevel(g, x, y, step - 1, step - 1, fill, slot == null ? 0xFFCAB69C : TRIM, 0xFFFFF8E9);
                    if (slot != null) {
                        int pad = (step - 16) / 2;
                        g.item(stack, x + pad, y + pad);
                        g.itemDecorations(font, stack, x + pad, y + pad);
                        g.fill(x + 1, y + 1, x + 6, y + 3, COLORS[group(slot)]);
                        if (marked || hot) g.outline(x, y, step - 1, step - 1, marked ? RED : WINE);
                    }
                }
            });
            cell.active = slot != null;
            if (slot != null) {
                cell.tip(slotTip(slot));
            } else if ((tab == 1 || tab == 2) && pos < grid.size()) {
                cell.tip(text("slot." + TABS[tab]).append(" " + (pos + 1)));
            }
            cells.add(cell);
        }
        arrow(detailX, bottom, -1, text("previous"), () -> moveGrid(-1)).active = gridPage > 0;
        arrow(detailX + 43, bottom, 1, text("next"), () -> moveGrid(1)).active = gridPage + 1 < pages;
        int span = detailW - 66, x = detailX + 66;
        if (bell()) {
            key(x, bottom, span, 18, text("recall"), () -> send(REQUEST, RECALL))
                    .icon(PHOTO).tone(Tone.GOOD).tip(text("bell.explain"));
            return;
        }
        int side = (span - 10) / 3;
        int middle = span - side * 2 - 10;
        delete = key(x, bottom, side, 18, text(side < 50 ? "delete_short" : "delete"), () -> {
            if (chosen != NONE) send(REQUEST, chosen);
        }).tone(Tone.WARNING).tip(text("browser.delete_tip"));
        delete.active = chosen != NONE;
        key(x + side + 3, bottom, middle, 18, text(middle < 56 ? "recall_short" : "recall"), () -> send(REQUEST, RECALL))
                .tone(Tone.PRIMARY).tip(text("confirm_recall"));
        purgeKey(x + span - side, side);
    }

    private void moveGrid(int delta) {
        int target = gridPage + delta;
        if (target < 0 || cells.isEmpty() || target * cells.size() >= grid.size()) return;
        gridPage = target;
        chosen = NONE;
        rebuildWidgets();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (appearance && page.pending() == NONE) return super.mouseScrolled(x, y, horizontal, vertical);
        if (page.pending() != NONE || vertical == 0 || x < left || x > left + w || y < top + 32 || y >= bottom) return false;
        int sign = vertical < 0 ? 1 : -1;
        if (x < split) {
            if ((sign > 0 && page.offset() + PAGE_SIZE < page.total()) || (sign < 0 && page.offset() > 0)) send(PAGE, sign);
        } else if (y >= gridY) moveGrid(sign);
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        if (page.pending() == REVOKE_YSM && look() != null) {
            drawRevoke(g, look(), mx, my);
        } else if (page.pending() != NONE) {
            confirmation(g, mx, my);
        } else if (appearance && look() != null) {
            drawAppearance(g, look(), mx, my);
        } else {
            frame(g, left, top, w, h, bell() ? RECALL_BELL : CREST);
            int header = w - (bell() ? 224 : 232);
            if (bell()) {
                int right = left + w - 8;
                label(g, text("bell.single").getString(), right - 178, top + 12, 76, GOLD);
                g.item(PHOTO, right - 100, top + 7);
                center(g, text("bell.mine").getString(), left + 7, top + 41, split - left - 14, WINE);
            }
            label(g, title.getString(), left + 35, top + 6, header, LIGHT);
            String count = text(page.mode() == OWNERS ? "browser.owner_count" : "browser.count", page.total()).getString();
            label(g, waiting > 0 || needsSearch() && searchDelay <= 0 ? text("browser.loading").getString() : count, left + 35, top + 17, header, GOLD);
            g.fill(split, top + 34, split + 1, top + h - 5, LINE);
            field(g, search, text(page.mode() == OWNERS ? "browser.find_owner" : "browser.search"), false);
            String number = (page.offset() / PAGE_SIZE + 1) + " / " + Math.max(1, Math.ceilDiv(page.total(), PAGE_SIZE));
            center(g, number, left + 27, bottom + 5, split - left - 53, MUTED);
            if (page.mode() == OWNERS && !page.rows().isEmpty()) {
                previewOwner(mx, my);
                drawOwner(g, page.rows().get(ownerPreview), mx, my);
            } else if (selected() == null) {
                int middle = top + h / 2;
                g.item((page.total() == 0 ? Items.SPYGLASS : InitItems.PHOTO).getDefaultInstance(), detailX + detailW / 2 - 8, middle - 23);
                String key = page.total() == 0 ? query.isEmpty() ? (bell() ? "bell.empty" : "no_records") : "browser.no_match"
                        : page.mode() == OWNERS ? "browser.choose_owner" : "browser.choose_maid";
                for (var line : font.split(text(key), detailW - 16)) {
                    g.text(font, line, detailX + (detailW - font.width(line)) / 2, middle, MUTED, false);
                    middle += 11;
                }
            } else {
                drawProfile(g, selected(), mx, my);
            }
            if (noticeTicks > 0 && !page.notice().isEmpty()) {
                int y = bottom - 18;
                g.fill(detailX, y - 2, detailX + detailW, y + 11, PAPER);
                label(g, text(page.notice()).getString(), detailX, y, detailW, page.notice().equals("result.success") || page.notice().equals("result.ysm_revoked") ? JADE : RED);
            }
        }
        super.extractRenderState(g, mx, my, partialTick);
    }

    private void previewOwner(int mx, int my) {
        int next = ownerPreview;
        boolean keyboard = minecraft.getLastInputType().isKeyboard();
        for (int i = 0; i < ownerRows.size(); i++) {
            var row = ownerRows.get(i);
            if (keyboard ? row.isFocused() : row.isMouseOver(mx, my)) {
                next = i;
                break;
            }
        }
        if (next != ownerPreview) {
            ownerPreview = next;
            copied = 0;
        }
    }

    private void drawOwner(GuiGraphicsExtractor g, Row row, int mx, int my) {
        int x = detailX, y = top + 36;
        int size = h < 265 ? 31 : 40;
        bevel(g, x, y, size, size, LIGHT, TRIM, 0xFFFFFBF0);
        g.item(Items.PLAYER_HEAD.getDefaultInstance(), x + (size - 16) / 2, y + (size - 16) / 2);
        int start = x + size + 6, span = detailW - size - 6;
        var state = state(row).getString();
        int sw = Math.min(span / 3, font.width(state));
        label(g, name(row), start, y + 3, span - sw - 5, WINE);
        label(g, state, x + detailW - sw, y + 3, sw, stateColor(row));
        String id = row.id().toString();
        if (font.width(id) > span) id = id.substring(0, 8) + "…" + id.substring(28);
        label(g, copied > 0 ? text("browser.copied").getString() : id, start, y + 17, span, copied > 0 ? JADE : MUTED);
        if (size >= 40) label(g, text("browser.choose_owner").getString(), start, y + 30, span, MUTED);
        if (mx >= x && mx < x + detailW && my >= y && my < y + size) {
            g.setTooltipForNextFrame(font.split(text("owner_id", row.owner()), width - 25), mx, my);
        }
        int y0 = y + size + 6;
        int step = (bottom - 10 - y0) / 4;
        int half = (detailW - 3) / 2;
        for (int i = 0; i < 8; i++) {
            int col = x + (i % 2) * (half + 3), line = y0 + (i / 2) * step;
            int mid = line + (step - 3) / 2;
            boolean total = i == STATES.size();
            String type = total ? "all" : STATES.get(i);
            String value = Integer.toString(total ? row.count() : i < row.totals().size() ? row.totals().get(i) : 0);
            String label = text(switch (type) {
                case "all", "film", "legacy", "unloaded" -> "browser." + type;
                default -> "state." + type;
            }).getString();
            int number = font.width(value);
            int tone = total ? WINE : value.equals("0") ? MUTED : JADE;
            g.fill(col, line, col + half, line + step - 3, total ? TAN : 0xFFF9EED9);
            g.fill(col, line + step - 3, col + half, line + step - 2, LINE);
            g.item(STATUS_ICONS[i], col + 4, mid - 8);
            label(g, label, col + 23, mid - 4, half - 31 - number, tone);
            g.text(font, value, col + half - number - 5, mid - 4, tone, false);
            if (mx >= col && mx < col + half && my >= line && my < line + step - 2) {
                var tip = total ? text("browser.count", row.count()) : text("state." + type).append("  × " + value);
                g.setTooltipForNextFrame(font.split(tip, width - 25), mx, my);
            }
        }
    }

    private void drawProfile(GuiGraphicsExtractor g, Row row, int mx, int my) {
        int x = detailX, y = top + 36, span = detailW, portrait = profileH - 3;
        var info = page.detail().orElse(null);
        bevel(g, x, y, portrait, portrait, 0xFFE5CBA5, TRIM, 0xFFFFFBF0);
        g.fill(x + 3, y + 3, x + portrait - 3, y + portrait - 3, 0xFFFFF4DA);
        var look = look();
        if (look != null && look.published()) {
            if (preview == null || !preview.ready()) g.item(InitItems.PHOTO.getDefaultInstance(), x + portrait / 2 - 8, y + portrait / 2 - 8);
        } else if (info != null) drawModel(g, info.model(), x + 3, y + 3, portrait - 6);
        else g.item(Items.PAPER.getDefaultInstance(), x + portrait / 2 - 8, y + portrait / 2 - 8);
        int start = x + portrait + 6, width = span - portrait - 6;
        label(g, name(row), start, y + 2, width - 42, WINE);
        String owner = text("browser.owner", row.ownerName()).getString();
        label(g, owner, start, y + 14, width - 42, INK);
        String position = (page.offset() + page.selected() + 1) + "/" + page.total();
        int stateW = width - (look == null ? 0 : 45);
        int pw = Math.min(stateW / 2, font.width(position));
        label(g, state(row).getString(), start, y + 26, stateW - pw - 3, stateColor(row));
        label(g, position, start + stateW - pw, y + 26, pw, MUTED);
        if (mx >= x && mx < x + span - 41 && my >= y && my < y + profileH) {
            var lines = new ArrayList<Component>();
            lines.add(Component.literal(name(row)).append(" · ").append(state(row)));
            lines.add(text("browser.owner", row.ownerName()));
            lines.add(text("maid_id", row.id()));
            lines.add(text("owner_id", row.owner()));
            if (info != null) {
                if (look != null) lines.add(text("ysm.open", displayModel));
                lines.add(Component.literal(info.model()));
                lines.add(text("browser.stats", info.favor(), info.experience()));
            }
            g.setTooltipForNextFrame(font, lines, Optional.empty(), mx, my);
        }
        if (info == null) {
            wrap(g, text(row.state().equals("legacy") ? "state.legacy" : "browser.unavailable"), x + 5, gridY, span - 10, RED);
            return;
        }
        var taskId = Identifier.tryParse(info.task());
        String taskName = taskId == null ? info.task() : TaskManager.findTask(taskId).map(t -> t.getName().getString()).orElse(info.task());
        label(g, text("browser.task", taskName).getString(), start, y + 37, width, INK);
        if (profileH >= 60) label(g, look == null ? text("browser.stats", info.favor(), info.experience()).getString()
                : text("ysm.open", displayModel).getString(), start, y + 49, width, look == null ? MUTED : JADE);
        int pages = Math.max(1, Math.ceilDiv(grid.size(), Math.max(1, cells.size())));
        center(g, (gridPage + 1) + "/" + pages, x + 18, bottom + 5, 25, MUTED);
        if (chosen >= 0 && chosen < slots().size()) {
            var slot = slots().get(chosen);
            label(g, slotName(slot).copy().append("  ·  ").append(itemName(slot)).getString(), x, bottom - 18, span, WINE);
        } else {
            boolean empty = grid.stream().noneMatch(i -> i >= 0);
            label(g, text(empty ? "empty" : "browser.pick_slot").getString(), x, bottom - 18, span, MUTED);
        }
    }

    private void drawModel(GuiGraphicsExtractor g, String model, int x, int y, int size) {
        if (minecraft.level == null) return;
        var info = CustomPackLoader.MAID_MODELS.getInfo(model).orElse(null);
        if (info == null) {
            g.item(InitItems.PHOTO.getDefaultInstance(), x + size / 2 - 8, y + size / 2 - 8);
            return;
        }
        var maid = EntityCacheUtil.getMaid(minecraft.level, EntitySpawnReason.COMMAND);
        maid.renderState = MaidRenderState.GUI;
        EntityCacheUtil.clearMaidDataResidue(maid, true);
        maid.setModelId(info.getEasterEgg() == null ? model : EASTER_EGG_MODEL);
        int scale = (int) (size * 0.48 * Math.clamp(info.getRenderItemScale(), 0.5f, 2.0f));
        InventoryScreen.extractEntityInInventoryFollowsMouse(g, x, y, x + size, y + size, scale, 0.08F,
                x + size * 0.95f, y + size * 0.53f, maid);
    }

    private void wrap(GuiGraphicsExtractor g, Component msg, int x, int y, int span, int color) {
        for (var line : font.split(msg, span)) {
            g.text(font, line, x, y, color, false);
            y += 11;
        }
    }

    private void placePreview(int x, int y, int width, int height) {
        var widget = addWidget(preview.position(x, y, width, height));
        // 部分版本的 YSM 用右下角坐标绘制宽高边框，独立裁切以免盖住资料、按钮和背包。
        addRenderableOnly((g, mx, my, delta) -> {
            if (!widget.visible) return;
            g.enableScissor(x, y, x + width, y + height);
            try {
                widget.extractRenderState(g, mx, my, delta);
            } finally {
                g.disableScissor();
            }
            g.outline(x, y, width, height, widget.isFocused() ? JADE : TRIM);
        });
    }

    private boolean needsRevivalConfirmation(YsmLook look) {
        if (!look.awaitingRevival() || bell()) return false;
        String state = selected().state();
        return state.equals("active") || state.equals("unloaded");
    }

    private void initAppearance(YsmLook look) {
        int w = Math.min(388, width - 14), x = (width - w) / 2, y = height / 2 - 108;
        int size = Math.min(152, w * 2 / 5);
        if (preview != null) placePreview(x + 9, y + 37, size, 143);
        key(x + 9, y + 191, size, 18, text("ysm.back"), this::onClose);
        if (needsRevivalConfirmation(look)) {
            // 旧神龛已消耗胶片时，仍由原有召回确认和放出流程向 YSM 交付有效凭据。
            key(x + size + 17, y + 191, w - size - 26, 18, text("recall"), () -> send(REQUEST, RECALL))
                    .icon(PHOTO).tone(Tone.PRIMARY).tip(text("confirm_recall"));
            return;
        }
        var revoke = key(x + size + 17, y + 191, w - size - 26, 18,
                text(look.canRevoke() ? "ysm.revoke" : look.awaitingRevival() ? "ysm.wait" : "ysm.default"),
                () -> send(REQUEST, REVOKE_YSM)).tone(Tone.WARNING);
        revoke.active = look.canRevoke();
        if (revoke.active) revoke.tip(text("ysm.effect"));
    }

    private void drawAppearance(GuiGraphicsExtractor g, YsmLook look, int mx, int my) {
        int w = Math.min(388, width - 14), x = (width - w) / 2, y = height / 2 - 108;
        int size = Math.min(152, w * 2 / 5), start = x + size + 17, span = w - size - 26;
        frame(g, x, y, w, 216, InitItems.PHOTO.getDefaultInstance());
        label(g, text("ysm.title", name(selected())).getString(), x + 35, y + 11, w - 43, LIGHT);
        if (preview == null || !preview.ready()) {
            bevel(g, x + 9, y + 37, size, 143, TAN, TRIM, LIGHT);
            if (needsRevivalConfirmation(look)) {
                g.item(PHOTO, x + size / 2 + 1, y + 48);
                wrap(g, text("ysm.recover"), x + 17, y + 74, size - 16, INK);
            } else {
                wrap(g, text(look.awaitingRevival() ? "ysm.wait" : preview == null ? "ysm.unavailable" : "browser.loading"),
                        x + 15, y + 97, size - 12, MUTED);
            }
        }
        label(g, text("browser.owner", selected().ownerName()).getString(), start, y + 41, span, INK);
        label(g, text(!look.published() ? "ysm.inactive" : look.revision() == 0 ? "ysm.default"
                : look.uploaded() ? "ysm.upload" : "ysm.directory").getString(), start, y + 56, span, JADE);
        g.fill(start, y + 70, start + span, y + 71, LINE);
        label(g, text("ysm.model", displayModel).getString(), start, y + 77, span, WINE);
        label(g, text("ysm.texture", texture(look.texture())).getString(), start, y + 90, span, INK);
        if (look.revision() > 0) label(g, text("ysm.version", look.revision()).getString(), start, y + 103, span, MUTED);
        g.fill(start, y + 118, start + span, y + 119, LINE);
        label(g, text("ysm.target").getString(), start, y + 126, span, MUTED);
        label(g, displayDefault + "  ·  " + texture(look.defaultTexture()), start, y + 139, span, JADE);
        if (preview != null && preview.ready()) wrap(g, text("ysm.controls"), start, y + 156, span, MUTED);
        if (mx >= start && mx < start + span && my >= y + 38 && my < y + 152
                && (my < y + 52 || font.width(text("ysm.model", displayModel)) > span
                || font.width(text("ysm.texture", texture(look.texture()))) > span
                || font.width(displayDefault + "  ·  " + texture(look.defaultTexture())) > span)) {
            lookTip(g, look, mx, my);
        }
    }

    private String texture(String name) {
        return name.isEmpty() ? text("ysm.auto").getString() : name.replace('§', ' ');
    }

    private void lookTip(GuiGraphicsExtractor g, YsmLook look, int mx, int my) {
        var lines = new ArrayList<FormattedCharSequence>();
        for (var line : List.of(text("maid_id", selected().id()), text("ysm.model", displayModel),
                text("ysm.texture", texture(look.texture())), text("ysm.target"),
                Component.literal(displayDefault + "  ·  " + texture(look.defaultTexture())))) {
            lines.addAll(font.split(line, 240));
        }
        g.setTooltipForNextFrame(lines, mx, my);
    }

    private void drawRevoke(GuiGraphicsExtractor g, YsmLook look, int mx, int my) {
        int x = width / 2 - 148, y = height / 2 - 84;
        frame(g, x, y, 296, 168, InitItems.PHOTO.getDefaultInstance());
        label(g, text("ysm.revoke").getString(), x + 35, y + 11, 250, LIGHT);
        label(g, name(selected()) + "    ·    " + text("browser.owner", selected().ownerName()).getString(), x + 12, y + 37, 272, INK);
        label(g, text("maid_id", selected().id()).getString(), x + 12, y + 50, 272, MUTED);
        label(g, text("ysm.version", look.revision()).getString(), x + 12, y + 63, 272, MUTED);
        label(g, text("ysm.model", displayModel).getString() + "  ·  " + texture(look.texture()), x + 12, y + 78, 272, WINE);
        label(g, "→  " + displayDefault + "  ·  " + texture(look.defaultTexture()), x + 12, y + 91, 272, JADE);
        wrap(g, text("ysm.effect"), x + 12, y + 106, 272, RED);
        if (my >= y + 36 && my < y + 103 && mx >= x && mx < x + 296
                && (font.width(text("ysm.model", displayModel).getString() + "  ·  " + texture(look.texture())) > 272
                || font.width("→  " + displayDefault + "  ·  " + texture(look.defaultTexture())) > 272)) {
            lookTip(g, look, mx, my);
        }
    }

    /** 确认页仅查看已有的本地附件。余额或上限变动时原地刷新，提交后仍由服务端复核。 */
    private void updateBellCharge() {
        var player = minecraft.player;
        var balance = player == null ? null : player.getAttached(PowerAttachment.TYPE);
        float limit = player == null ? ServerConfig.playerPowerLimit() : PowerAttachment.maximum(player);
        float current = balance != null && Float.isFinite(balance.get()) ? balance.get() : 0;
        bellConfirm.active = waiting == 0 && current >= limit;
        if (current != shownPower || limit != shownLimit) {
            shownPower = current;
            shownLimit = limit;
            var price = PowerAttachment.format(limit) + " P";
            if (current >= limit) {
                chargeLabel = "100% · " + price;
            } else {
                var amounts = PowerAttachment.format(current) + " / " + price;
                chargeLabel = text("bell.need_full").getString() + " · " + amounts;
                if (font.width(chargeLabel) > 133) chargeLabel = amounts;
            }
        }
    }

    private void confirmation(GuiGraphicsExtractor g, int mx, int my) {
        int cx = width / 2, cy = height / 2, x = cx - 142, y = cy - 77;
        int pending = page.pending();
        boolean register = pending == REGISTER;
        boolean purge = pending == PURGE;
        var row = selected();
        var slot = pending >= 0 && pending < slots().size() ? slots().get(pending) : null;
        if (bell() && row != null) {
            frame(g, x, y, 284, 148, RECALL_BELL);
            label(g, title.getString(), x + 35, y + 11, 99, LIGHT);
            label(g, chargeLabel, x + 272 - Math.min(133, font.width(chargeLabel)), y + 11, 133, GOLD);
            label(g, name(row), x + 12, y + 39, 177, WINE);
            label(g, state(row).getString(), x + 12, y + 52, 177, stateColor(row));
            label(g, row.id().toString(), x + 12, y + 65, 260, MUTED);
            bevel(g, x + 195, y + 35, 77, 26, TAN, TRIM, LIGHT);
            g.item(RECALL_BELL, x + 201, y + 40);
            g.text(font, "→", x + 229, y + 44, JADE, false);
            g.item(PHOTO, x + 250, y + 40);
            wrap(g, text("bell.explain"), x + 12, y + 82, 260, INK);
            return;
        }
        var icon = register ? minecraft.player.getMainHandItem().getItem().getDefaultInstance()
                : purge ? Items.BARRIER.getDefaultInstance() : slot == null ? InitItems.PHOTO.getDefaultInstance() : icon(slot);
        frame(g, x, y, 284, 148, icon);
        if (slot != null) g.itemDecorations(font, icon, x + 10, y + 7);
        label(g, text(register ? "register" : purge ? "purge" : slot == null ? "recall" : "delete").getString(), x + 35, y + 11, 238, LIGHT);
        if (register) {
            label(g, icon.getHoverName().getString(), x + 12, y + 43, 260, INK);
        } else if (row != null) {
            label(g, name(row) + "    ·    " + text("browser.owner", row.ownerName()).getString(), x + 12, y + 38, 260, INK);
            label(g, text("maid_id", row.id()).getString(), x + 12, y + 50, 260, MUTED);
            if (slot != null) {
                label(g, slotName(slot).copy().append("  ·  ").append(itemName(slot)).getString(), x + 12, y + 64, 260, WINE);
                label(g, BuiltInRegistries.ITEM.getKey(slot.item()).toString(), x + 12, y + 76, 260, MUTED);
                if (my >= y + 63 && my < y + 86) g.setTooltipForNextFrame(font.split(slotTip(slot), 222), mx, my);
            }
        }
        if (purge && row != null) {
            label(g, text("owner_id", row.owner()).getString(), x + 12, y + 62, 260, MUTED);
            boolean legacy = row.state().equals("legacy");
            if (legacy) label(g, text("purge_legacy").getString(), x + 12, y + 74, 260, WINE);
            wrap(g, text("confirm_purge"), x + 12, y + (legacy ? 86 : 80), 260, RED);
            return;
        }
        wrap(g, text(register ? "browser.register_tip" : slot == null ? "confirm_recall" : "confirm_delete"),
                x + 12, y + (slot == null ? 70 : 92), 260, register ? MUTED : RED);
    }
}
