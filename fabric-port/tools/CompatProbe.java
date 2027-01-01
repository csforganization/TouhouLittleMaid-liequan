package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.client.AddClothConfigEvent;
import com.github.tartaricacid.touhoulittlemaid.client.event.ClientRecipeEvent;
import com.github.tartaricacid.touhoulittlemaid.compat.jei.category.AltarRecipeCategory;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitCreativeTabs;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitRecipes;
import com.terraformersmc.modmenu.ModMenu;
import me.shedaniel.clothconfig2.api.AbstractConfigEntry;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.common.Internal;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.creativetab.v1.FabricCreativeModeInventoryScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.recipe.v1.sync.ClientRecipeSynchronizedEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.RecipeHolder;
import snownee.jade.api.EntityAccessor;
import snownee.jade.impl.WailaClientRegistration;

import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Runs only in a temporary client containing the selected local integrations. */
public final class CompatProbe implements ClientModInitializer {
    private enum Step { LOOK, JADE, CREATIVE, JEI, ENTITY, CLOTH, RELOAD, FALLBACK, REPLACE, RESTORE, DONE }
    private static final String CAMERA = "touhou_little_maid:altar_recipe/camera";
    private static final String RELOAD_ONLY = "tlm_test:reload_only";
    private static final List<String> ENTITIES = List.of("reborn_maid", "spawn_box", "spawn_lightning_bolt");
    private int entityPage;

    private Step step = Step.LOOK;
    private String jade;
    private final String[] jadeFrames = {"jade", "jade-flipped", "jade-restored"};
    private int jadeFrame;
    private EntityMaid farmer;
    private boolean initialInvulnerable;
    private boolean localControls;
    private int syncs;
    private int delay;
    private volatile boolean saved;

    @Override
    public void onInitializeClient() {
        ClientRecipeSynchronizedEvent.EVENT.register((mc, recipes) -> {
            System.out.println("TLM_COMPAT synchronized altar=" + recipes.getAllOfType(InitRecipes.ALTAR_RECIPE).size());
            syncs++;
        });
        AddClothConfigEvent.CALLBACK.register(event -> {
            var category = Component.translatable("entity.touhou_little_maid.maid");
            var range = Component.translatable("config.touhou_little_maid.maid.maid_work_range");
            var sound = Component.translatable("config.touhou_little_maid.maid.global_maid_sound_frequency");
            var bubble = Component.translatable("config.touhou_little_maid.maid.global_maid_show_chat_bubble");
            if (event.getRoot().hasCategory(category)) {
                var entries = event.getRoot().getOrCreateCategory(category).getEntries();
                var curios = Component.translatable("config.touhou_little_maid.maid.enable_maid_curios");
                if (entries.stream().anyMatch(e -> e instanceof AbstractConfigEntry<?> entry && entry.getFieldName().equals(curios))) {
                    throw new AssertionError("Settings offer unavailable Curios integration");
                }
                var names = entries.stream().filter(AbstractConfigEntry.class::isInstance).map(AbstractConfigEntry.class::cast)
                        .map(AbstractConfigEntry::getFieldName).toList();
                localControls = names.contains(sound) && names.contains(bubble) && !names.contains(range);
                System.out.println("TLM_COMPAT Cloth maid entries=" + entries.size() + " remote local controls=" + localControls);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        System.out.println("TLM_TEST ready");
    }

    private void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null || delay-- > 0) return;
        switch (step) {
            case LOOK -> {
                if (mc.gui.screen() != null) return;
                WailaClientRegistration.instance().addTooltipCollectedCallback((box, accessor) -> {
                    if (step != Step.JADE || !(accessor instanceof EntityAccessor view)
                            || !(view.getEntity() instanceof EntityMaid maid) || !maid.isTame()) return;
                    String text = box.getTooltip().getNarration();
                    if (!text.contains("模式：农场") || !text.contains("日程表：工作") || !text.contains("好感度")) return;
                    if (farmer == null) {
                        farmer = maid;
                        initialInvulnerable = maid.getSyncInvulnerable();
                    }
                    if (farmer != maid) throw new AssertionError("Changed Jade target");
                    boolean expected = initialInvulnerable ^ (jadeFrame == 1);
                    if (maid.getSyncInvulnerable() != expected || text.contains("无敌") != expected) return;
                    if (jade == null) delay = jadeFrame == 0 ? 115 : 12;
                    jade = text;
                });
                step = Step.JADE;
            }
            case JADE -> {
                if (jade == null || syncs < 1 || Internal.getOptionalJeiRuntime().isEmpty()) return;
                String frame = jadeFrames[jadeFrame];
                if (!capture(mc, frame)) return;
                if (jade.contains("entity.touhou_little_maid.") || jade.contains("model.touhou_little_maid.")
                        || !jade.contains("农场") || !jade.contains("车万女仆：洌泉")) throw new AssertionError("Untranslated Jade tooltip: " + jade);
                System.out.println("TLM_COMPAT frame=" + frame + " immune=" + farmer.getSyncInvulnerable()
                        + " Jade " + jade.replace('\n', ' '));
                if (++jadeFrame < jadeFrames.length) {
                    jade = null;
                    return;
                }
                farmer = null;
                mc.gui.toastManager().clear();
                openCreative(mc);
                step = Step.CREATIVE;
                delay = 12;
            }
            case CREATIVE -> {
                if (!capture(mc, "creative")) return;
                checkRecipes(Internal.getJeiRuntime(), Set.of(Items.QUARTZ_BLOCK));
                mc.gui.setScreen(null);
                Internal.getJeiRuntime().getRecipesGui().showTypes(List.of(AltarRecipeCategory.TYPE));
                step = Step.JEI;
                delay = 12;
            }
            case JEI -> {
                if (mc.gui.screen() == null || !capture(mc, "jei")) return;
                System.out.println("TLM_COMPAT JEI screen=" + mc.gui.screen().getClass().getName());
                mc.gui.setScreen(null);
                showEntity(Internal.getJeiRuntime(), "touhou_little_maid:" + ENTITIES.getFirst());
                step = Step.ENTITY;
                delay = 12;
            }
            case ENTITY -> {
                if (mc.gui.screen() == null || !capture(mc, ENTITIES.get(entityPage))) return;
                mc.gui.setScreen(null);
                if (++entityPage < ENTITIES.size()) {
                    showEntity(Internal.getJeiRuntime(), "touhou_little_maid:" + ENTITIES.get(entityPage));
                    delay = 12;
                    return;
                }
                var screen = ModMenu.getConfigScreen("touhoulittlemaid-liequan", null);
                String name = ModMenu.MODS.get("touhoulittlemaid-liequan").getTranslatedName();
                if (screen == null || !localControls || !name.equals("车万女仆：洌泉") || !screen.getTitle().getString().equals(name)) {
                    throw new AssertionError("Mod Menu did not return the maid Cloth settings");
                }
                System.out.println("TLM_COMPAT Cloth screen=" + screen.getClass().getName() + " title=" + name);
                mc.gui.setScreen(screen);
                step = Step.CLOTH;
                delay = 12;
            }
            case CLOTH -> {
                if (!capture(mc, "cloth")) return;
                mc.gui.setScreen(null);
                step = Step.RELOAD;
                syncs = 0;
                System.out.println("TLM_TEST overlays verified");
            }
            case RELOAD -> {
                if (syncs < 1 || Internal.getOptionalJeiRuntime().isEmpty()) return;
                openCreative(mc);
                checkRecipes(Internal.getJeiRuntime(), Set.of(Items.QUARTZ_BLOCK, Items.SMOOTH_QUARTZ));
                mc.gui.setScreen(null);
                showEntity(Internal.getJeiRuntime(), "tlm_test:a/spawn_box");
                step = Step.FALLBACK;
                delay = 12;
            }
            case FALLBACK -> {
                if (mc.gui.screen() == null || !capture(mc, "fallback")) return;
                mc.gui.setScreen(null);
                syncs = 0;
                step = Step.REPLACE;
                System.out.println("TLM_TEST recipes reloaded");
            }
            case REPLACE, RESTORE -> {
                if (syncs < 1 || Internal.getOptionalJeiRuntime().isEmpty()) return;
                boolean replacing = step == Step.REPLACE;
                openCreative(mc);
                checkRecipes(Internal.getJeiRuntime(), Set.of(replacing ? Items.SMOOTH_QUARTZ : Items.QUARTZ_BLOCK));
                mc.gui.setScreen(null);
                syncs = 0;
                step = replacing ? Step.RESTORE : Step.DONE;
                System.out.println(replacing ? "TLM_TEST quartz replaced" : "TLM_TEST recipes restored");
            }
            case DONE -> {
                if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) mc.stop();
            }
        }
    }

    private static void openCreative(Minecraft mc) {
        if (!mc.player.isCreative()) throw new AssertionError("Expected a creative player");
        var screen = new CreativeModeInventoryScreen(mc.player, mc.getConnection().enabledFeatures(), false);
        mc.gui.setScreen(screen);
        var tabs = (FabricCreativeModeInventoryScreen) screen;
        tabs.switchToPage(tabs.getPage(InitCreativeTabs.MAIN_TAB));
        tabs.setSelectedTab(InitCreativeTabs.MAIN_TAB);
        if (tabs.getSelectedTab() != InitCreativeTabs.MAIN_TAB) throw new AssertionError("Missing main tab");
        screen.getMenu().scrollTo(1);
    }

    private static void showEntity(IJeiRuntime runtime, String id) {
        var manager = runtime.getRecipeManager();
        var type = AltarRecipeCategory.TYPE;
        var recipe = manager.createRecipeLookup(type).get()
                .filter(h -> h.id().identifier().toString().equals(id)).findFirst().orElseThrow();
        runtime.getRecipesGui().showRecipes(manager.getRecipeCategory(type), List.of(recipe), List.of());
    }

    private static void inspectEntity(IJeiRuntime runtime, RecipeHolder<AltarRecipe> holder, ItemStack stack) {
        var mc = Minecraft.getInstance();
        var id = holder.id().identifier();
        String expected = switch (id.toString()) {
            case "touhou_little_maid:reborn_maid" -> "从胶片中复活女仆";
            case "touhou_little_maid:spawn_box" -> "生成新的女仆";
            case "touhou_little_maid:spawn_lightning_bolt" -> "生成闪电";
            case "tlm_test:a/spawn_box", "tlm_test:b/spawn_box" -> "牛";
            default -> throw new AssertionError("Unexpected entity recipe: " + id);
        };
        var model = stack.get(DataComponents.ITEM_MODEL);
        String expectedModel = id.getNamespace().equals("tlm_test") ? "touhou_little_maid:entity_placeholder" : id.toString();
        var focus = runtime.getJeiHelpers().getFocusFactory().createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, stack);
        var matches = runtime.getRecipeManager().createRecipeLookup(AltarRecipeCategory.TYPE).limitFocus(List.of(focus))
                .get().map(h -> h.id().identifier()).toList();
        var lines = stack.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL).stream()
                .map(Component::getString).toList();
        System.out.println("TLM_DISPLAY " + id + " -> " + stack.getHoverName().getString() + " model=" + model + " focus=" + matches);
        if (!stack.is(InitItems.ENTITY_PLACEHOLDER) || stack.getMaxStackSize() != 1 || stack.getCount() != 1
                || !List.of(holder.id()).equals(stack.get(DataComponents.RECIPES)) || !expected.equals(stack.getHoverName().getString())
                || !expectedModel.equals(String.valueOf(model)) || mc.getModelManager().getItemModel(model) instanceof MissingItemModel
                || !matches.equals(List.of(id)) || lines.stream().noneMatch(s -> s.contains("创造模式管理员"))
                || InitCreativeTabs.MAIN_TAB.getDisplayItems().stream().noneMatch(s -> ItemStack.matches(s, stack))
                || mc.getConnection().searchTrees().creativeNameSearch().search(expected).stream().noneMatch(s -> ItemStack.matches(s, stack))
                || runtime.getIngredientManager().getAllItemStacks().stream().noneMatch(s -> ItemStack.matches(s, stack))) {
            throw new AssertionError("Wrong entity output, search or focus: " + id + " " + lines);
        }
        var template = runtime.getJeiHelpers().getFocusFactory().createFocus(RecipeIngredientRole.OUTPUT,
                VanillaTypes.ITEM_STACK, holder.value().getResult().create());
        if (runtime.getRecipeManager().createRecipeLookup(AltarRecipeCategory.TYPE).limitFocus(List.of(template)).get()
                .anyMatch(h -> h.id().equals(holder.id()))) throw new AssertionError("Template still indexed: " + id);
    }

    private static void checkCameraIndex(IJeiRuntime runtime, Set<Item> quartz) {
        var inputs = ClientRecipeEvent.ALTAR_RECIPES.stream().filter(h -> h.id().identifier().toString().equals(CAMERA))
                .findFirst().orElseThrow().value().getIngredients();
        for (Item item : List.of(Items.QUARTZ_BLOCK, Items.SMOOTH_QUARTZ)) {
            var stack = item.getDefaultInstance();
            long slots = inputs.stream().filter(i -> i.test(stack)).count();
            var focus = runtime.getJeiHelpers().getFocusFactory().createFocus(RecipeIngredientRole.INPUT, VanillaTypes.ITEM_STACK, stack);
            long matches = runtime.getRecipeManager().createRecipeLookup(AltarRecipeCategory.TYPE).limitFocus(List.of(focus))
                    .get().filter(h -> h.id().identifier().toString().equals(CAMERA)).count();
            if (slots != (quartz.contains(item) ? 4 : 0) || matches != (quartz.contains(item) ? 1 : 0)) {
                throw new AssertionError("Wrong camera input for " + item + ": synced slots=" + slots + " JEI matches=" + matches);
            }
        }
    }

    private static boolean isReloadRecipe(RecipeHolder<AltarRecipe> holder) {
        return holder.id().identifier().toString().equals(RELOAD_ONLY);
    }

    private static void checkFocus(IJeiRuntime runtime, RecipeIngredientRole role, Item item, boolean expected) {
        var focus = runtime.getJeiHelpers().getFocusFactory().createFocus(role, VanillaTypes.ITEM_STACK, item.getDefaultInstance());
        long count = runtime.getRecipeManager().createRecipeLookup(AltarRecipeCategory.TYPE).limitFocus(List.of(focus))
                .get().filter(CompatProbe::isReloadRecipe).count();
        if (count != (expected ? 1 : 0)) {
            throw new AssertionError(RELOAD_ONLY + " JEI " + role + " " + item + " count=" + count);
        }
    }

    private static void checkReplacement(IJeiRuntime runtime, List<RecipeHolder<AltarRecipe>> recipes,
                                         boolean present, boolean replaced) {
        Item input = replaced ? Items.COMPASS : Items.CLOCK;
        Item output = replaced ? InitItems.TANK_BACKPACK : InitItems.FURNACE_BACKPACK;
        for (var source : List.of(ClientRecipeEvent.ALTAR_RECIPES, recipes)) {
            var found = source.stream().filter(CompatProbe::isReloadRecipe).toList();
            if (found.size() != (present ? 1 : 0)) throw new AssertionError("Stale key: " + RELOAD_ONLY);
            if (!present) continue;
            var recipe = found.getFirst().value();
            var inputs = recipe.getIngredients();
            if (inputs.size() != 2 || !inputs.getFirst().test(Items.SPONGE.getDefaultInstance())
                    || !inputs.get(1).test(input.getDefaultInstance()) || !recipe.getResult().create().is(output)) {
                throw new AssertionError("Stale recipe body: " + RELOAD_ONLY);
            }
        }
        for (Item item : List.of(Items.CLOCK, Items.COMPASS)) {
            checkFocus(runtime, RecipeIngredientRole.INPUT, item, present && input == item);
        }
        for (Item item : List.of(InitItems.FURNACE_BACKPACK, InitItems.TANK_BACKPACK)) {
            checkFocus(runtime, RecipeIngredientRole.OUTPUT, item, present && output == item);
        }
        System.out.println("TLM_COMPAT same ID sync/list/input/output=" + (present ? input + " -> " + output : "absent"));
    }

    private static void checkRecipes(IJeiRuntime runtime, Set<Item> quartz) {
        boolean reloaded = quartz.contains(Items.SMOOTH_QUARTZ);
        var manager = runtime.getRecipeManager();
        var type = AltarRecipeCategory.TYPE;
        var recipes = manager.createRecipeLookup(type).get().toList();
        var ids = recipes.stream().map(h -> h.id().identifier().toString()).collect(Collectors.toSet());
        var stations = manager.createCraftingStationLookup(type).getItemStack().map(s -> s.getItem()).collect(Collectors.toSet());
        System.out.println("TLM_COMPAT JEI visible=" + ids.size() + " sync=" + ClientRecipeEvent.ALTAR_RECIPES.size()
                + " stations=" + stations);
        var synced = ClientRecipeEvent.ALTAR_RECIPES.stream().map(h -> h.id().identifier().toString()).collect(Collectors.toSet());
        if (recipes.size() != (reloaded ? 58 : 55) || !ids.equals(synced) || ids.contains(RELOAD_ONLY) != reloaded
                || !ids.containsAll(Set.of("touhou_little_maid:reborn_maid", "touhou_little_maid:spawn_box",
                "touhou_little_maid:altar_recipe/furnace_backpack", "touhou_little_maid:altar_recipe/tank_backpack",
                CAMERA))
                || !stations.containsAll(Set.of(InitItems.HAKUREI_GOHEI, InitItems.SANAE_GOHEI))) {
            throw new AssertionError("Missing altar recipes or gohei: " + ids);
        }
        var category = manager.getRecipeCategory(type);
        var focus = runtime.getJeiHelpers().getFocusFactory().createFocusGroup(List.of());
        long tab = InitCreativeTabs.MAIN_TAB.getDisplayItems().stream().filter(s -> s.is(InitItems.ENTITY_PLACEHOLDER)).count();
        long indexed = runtime.getIngredientManager().getAllItemStacks().stream().filter(s -> s.is(InitItems.ENTITY_PLACEHOLDER)).count();
        long cows = Minecraft.getInstance().getConnection().searchTrees().creativeNameSearch().search("牛").stream()
                .filter(s -> s.is(InitItems.ENTITY_PLACEHOLDER)).count();
        System.out.println("TLM_DISPLAY creative=" + tab + " indexed=" + indexed + " cows=" + cows);
        if (tab != (reloaded ? 5 : 3) || indexed != tab || cows != (reloaded ? 2 : 0)) throw new AssertionError("Stale entity variants");
        for (var holder : recipes) {
            var slots = manager.createRecipeLayoutDrawable(category, holder, focus).orElseThrow().getRecipeSlotsView();
            var inputs = slots.getSlotViews(RecipeIngredientRole.INPUT);
            var output = slots.getSlotViews(RecipeIngredientRole.OUTPUT);
            var expected = holder.value().getIngredients();
            if (inputs.size() != 6 || output.size() != 1) {
                throw new AssertionError("Wrong JEI altar layout: " + holder.id());
            }
            var displayed = output.getFirst().getDisplayedItemStack().orElseThrow();
            if (!holder.value().getEntityType().toString().equals("minecraft:item")) {
                inspectEntity(runtime, holder, displayed);
            } else if (!ItemStack.matches(holder.value().getResult().create(), displayed)) {
                throw new AssertionError("Wrong JEI item output: " + holder.id());
            }
            for (int i = 0; i < inputs.size(); i++) {
                var stacks = inputs.get(i).getItemStacks().filter(s -> !s.isEmpty()).toList();
                if (i >= expected.size() ? !stacks.isEmpty() : stacks.isEmpty() || !stacks.stream().allMatch(expected.get(i))) {
                    throw new AssertionError("Wrong JEI inputs: " + holder.id() + " slot " + i);
                }
                if (holder.id().identifier().toString().equals(CAMERA) && i < 4
                        && (stacks.size() != quartz.size() || !stacks.stream().map(ItemStack::getItem).collect(Collectors.toSet()).equals(quartz))) {
                    throw new AssertionError("Stale quartz alternatives in JEI slot " + i + ": " + stacks);
                }
            }
        }
        checkReplacement(runtime, recipes, reloaded, !quartz.contains(Items.QUARTZ_BLOCK));
        checkCameraIndex(runtime, quartz);
        System.out.println("TLM_COMPAT verified JEI layouts=" + recipes.size() + " previews=" + tab
                + " camera slots and input search=" + quartz);
    }

    private boolean pending;

    private boolean capture(Minecraft mc, String name) {
        if (saved) {
            saved = pending = false;
            return true;
        }
        if (!pending) {
            pending = true;
            Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1, result -> saved = true);
        }
        return false;
    }
}
