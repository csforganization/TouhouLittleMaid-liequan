package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.ChefMenu;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingItems;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Entry;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Need;
import com.sun.management.ThreadMXBean;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.recipe.v1.ingredient.FabricIngredient;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

import java.io.DataOutputStream;
import java.io.OutputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.Predicate;

/** The measured region is the complete ingredients preview of a hat, without serialization or rendering. */
public final class ChefCatalogProbe implements DedicatedServerModInitializer {
    private static final ThreadMXBean THREAD = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private MethodHandle create, needs;
    private volatile Object sink;
    private Cookbook previous;

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_catalog").requires(s -> s.getEntity() == null).executes(ctx -> {
                    try {
                        run(ctx.getSource().getLevel());
                        System.out.println("TLM_PROBE PASS complete cookbook");
                    } catch (Throwable ex) {
                        ex.printStackTrace();
                        System.out.println("TLM_PROBE FAIL " + ex);
                    }
                    return 1;
                })));
    }

    private void bind() throws Exception {
        try {
            Class<?> preview = Class.forName(ChefMenu.class.getPackageName() + ".ChefCatalog");
            var access = MethodHandles.privateLookupIn(preview, MethodHandles.lookup());
            create = access.findConstructor(preview, MethodType.methodType(void.class, Cookbook.class, List.class))
                    .asType(MethodType.methodType(Object.class, Cookbook.class, List.class));
            needs = access.findVirtual(preview, "needs", MethodType.methodType(List.class, Kitchen.Dish.class))
                    .asType(MethodType.methodType(List.class, Object.class, Kitchen.Dish.class));
        } catch (ClassNotFoundException legacy) {
            needs = MethodHandles.privateLookupIn(ChefMenu.class, MethodHandles.lookup()).findStatic(ChefMenu.class, "needs",
                    MethodType.methodType(List.class, Cookbook.class, Kitchen.Dish.class, List.class));
        }
    }

    @SuppressWarnings("unchecked")
    private List<List<Need>> preview(Cookbook book, List<Kitchen.Dish> dishes, List<ItemStack> inventory) throws Throwable {
        var result = new ArrayList<List<Need>>(dishes.size());
        Object catalog = create == null ? null : create.invokeExact(book, inventory);
        for (var dish : dishes) {
            result.add(create == null ? (List<Need>) needs.invokeExact(book, dish, inventory)
                    : (List<Need>) needs.invokeExact(catalog, dish));
        }
        return result;
    }

    private static String digest(List<Kitchen.Dish> dishes, List<List<Need>> result) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), sha))) {
            for (int i = 0; i < dishes.size(); i++) {
                out.writeUTF(dishes.get(i).id().toString());
                out.writeInt(result.get(i).size());
                for (var need : result.get(i)) {
                    out.writeInt(need.role());
                    out.writeInt(need.required());
                    out.writeInt(need.available());
                    out.writeInt(need.examples().size());
                    if (need.available() < 0 || need.required() < 1 || need.examples().size() > 12)
                        throw new AssertionError("Illegal counts at " + dishes.get(i).id());
                    for (var item : need.examples()) out.writeUTF(BuiltInRegistries.ITEM.getKey(item).toString());
                }
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static void verifyCandidates(Cookbook book, List<ItemStack> stock) throws Throwable {
        MethodHandle relevant;
        try {
            relevant = MethodHandles.privateLookupIn(Cookbook.class, MethodHandles.lookup()).findVirtual(Cookbook.class, "related",
                    MethodType.methodType(BitSet.class, Kitchen.Kind.class, List.class));
        } catch (NoSuchMethodException oldVersion) {
            return;
        }
        var random = new Random(172);
        int tested = 0, hits = 0;
        for (int n = 0; n < 80; n++) {
            List<ItemStack> inventory = new ArrayList<>();
            int size = n < 4 ? new int[]{0, 12, 96, 256}[n] : 1 + random.nextInt(32);
            for (int i = 0; i < size; i++) inventory.add(stock.get(random.nextInt(stock.size())));
            for (var kind : Kitchen.Kind.values()) {
                var recipes = book.dishes(kind);
                BitSet actual = (BitSet) relevant.invokeExact(book, kind, inventory);
                if (actual.length() > recipes.size()) throw new AssertionError("Out of range " + kind);
                for (int i = 0; i < recipes.size(); i++) {
                    var dish = recipes.get(i);
                    boolean match = false;
                    for (var ingredient : dish.ingredients()) {
                        // Plain item-set extensions have an exact index. Component-sensitive or opaque
                        // ingredients must remain candidates until the full recipe check.
                        var extension = (FabricIngredient) (Object) ingredient;
                        boolean conservative = ingredient.getClass() != Ingredient.class
                                && (extension.getCustomIngredient() == null || extension.requiresTesting());
                        if (conservative || inventory.stream().anyMatch(ingredient)) {
                            match = true;
                            break;
                        }
                    }
                    if (actual.get(i) != match) throw new AssertionError("Candidate mismatch " + dish.id() + " case " + n);
                    tested++;
                    if (match) hits++;
                }
                actual.flip(0, recipes.size()); // A caller must not be able to corrupt the shared index.
            }
        }
        if (hits == 0 || hits == tested) throw new AssertionError("No candidate coverage");
        System.out.printf("TLM_PROBE cookbook candidates=%d hits=%d%n", tested, hits);
    }

    private void verifyGroups(Cookbook book) throws Throwable {
        // Last bit of the 32-slot mask, broad/narrow ingredients and a separate bowl.
        var broad = Ingredient.of(Items.POTATO, Items.CARROT);
        var narrow = Ingredient.of(Items.CARROT);
        for (int size : new int[]{2, 3, 8, 31, 32}) {
            var inputs = new ArrayList<>(Collections.nCopies(size - 1, broad));
            inputs.add(narrow);
            var recipe = new Kitchen.Dish(Identifier.parse("summer_market:shared"), Kitchen.Kind.COOKING_POT,
                    inputs, new ItemStack(Items.BREAD), null, Ingredient.of(Items.BOWL), null, false);
            for (int spare : new int[]{0, 1}) {
                var stock = List.of(new ItemStack(Items.CARROT), new ItemStack(Items.POTATO, size - 2 + spare),
                        new ItemStack(Items.BOWL));
                var groups = preview(book, List.of(recipe), stock).getFirst();
                if (groups.size() != 3 || groups.getFirst().required() != size - 1
                        || groups.getFirst().available() != size - 1 || groups.get(1).available() != spare
                        || groups.get(1).required() != 1 || groups.get(2).available() != 1)
                    throw new AssertionError("Ingredient counts " + size + " " + spare + " " + groups);
            }
        }
    }

    // Reference matching deliberately expands every unit. Check exact slot priority, not just totals.
    private static boolean assign(List<Predicate<ItemStack>> rules, List<ItemStack> units, int[] owners, BitSet seen, int i) {
        for (int u = 0; u < units.size(); u++) {
            if (seen.get(u) || !rules.get(i).test(units.get(u))) continue;
            seen.set(u);
            if (owners[u] == -1 || assign(rules, units, owners, seen, owners[u])) {
                owners[u] = i;
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private void verifyAssignments() throws Throwable {
        var method = MethodHandles.privateLookupIn(CookingItems.class, MethodHandles.lookup()).findStatic(CookingItems.class,
                "allocate", MethodType.methodType(List.class, List.class, List.class, boolean.class));
        var random = new Random(134827L);
        Item[] items = {Items.POTATO, Items.CARROT, Items.BOWL, Items.BREAD};
        List<Predicate<ItemStack>> cases = List.of(Ingredient.of(Items.POTATO, Items.CARROT), Ingredient.of(Items.CARROT),
                Ingredient.of(Items.BOWL), stack -> stack.is(Items.POTATO) && stack.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE),
                stack -> stack.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE), stack -> true);
        for (int n = 0; n < 2048; n++) {
            var rules = new ArrayList<Predicate<ItemStack>>();
            int size = n % 128 == 0 ? 97 : 1 + random.nextInt(15);
            for (int i = 0; i < size; i++) rules.add(cases.get(random.nextInt(cases.size())));
            var stock = new ArrayList<ItemStack>();
            var units = new ArrayList<ItemStack>();
            for (int j = random.nextInt(13); j > 0; j--) {
                var sample = new ItemStack(items[random.nextInt(items.length)], random.nextInt(6));
                if (random.nextBoolean()) sample.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                stock.add(sample);
                units.addAll(Collections.nCopies(sample.getCount(), sample));
            }
            int[] owners = new int[units.size()];
            Arrays.fill(owners, -1);
            boolean complete = true;
            for (int i = 0; i < size; i++) complete &= assign(rules, units, owners, new BitSet(), i);
            var expected = new ArrayList<>(Collections.nCopies(size, ItemStack.EMPTY));
            for (int i = 0; i < owners.length; i++) if (owners[i] >= 0) expected.set(owners[i], units.get(i).copyWithCount(1));
            var backup = stock.stream().map(ItemStack::copy).toList();
            for (boolean partial : new boolean[]{false, true}) {
                var result = (List<ItemStack>) method.invoke(stock, rules, partial);
                if (result.size() != (partial || complete ? size : 0)) throw new AssertionError("Failed allocation " + n);
                for (int i = 0; i < result.size(); i++) {
                    if (!ItemStack.matches(result.get(i), expected.get(i))) throw new AssertionError("Changed priority " + n + "/" + i);
                }
            }
            for (int j = 0; j < stock.size(); j++) {
                if (!ItemStack.matches(backup.get(j), stock.get(j))) throw new AssertionError("Changed stock " + n);
            }
        }
        System.out.println("TLM_PROBE 4096 full/partial plans, components, 31/32 food slots and vessels");
        for (int size : new int[]{1, 6, 32}) {
            var rules = new ArrayList<>(Collections.nCopies(size, cases.getFirst()));
            if (size > 1) rules.set(size - 1, cases.get(1));
            var stock = new ArrayList<ItemStack>();
            stock.add(new ItemStack(Items.CARROT));
            for (int n = 1; n < 108; n++) {
                var stack = new ItemStack(Items.POTATO, 64);
                stack.set(DataComponents.CUSTOM_MODEL_DATA, new net.minecraft.world.item.component.CustomModelData(
                        List.of((float) n), List.of(), List.of(), List.of()));
                stock.add(stack);
            }
            int repeats = 256;
            for (int n = 0; n < 50; n++) sink = method.invoke(stock, rules, false);
            long bytes = THREAD.getCurrentThreadAllocatedBytes();
            long cpu = THREAD.getCurrentThreadCpuTime();
            for (int n = 0; n < repeats; n++) sink = method.invoke(stock, rules, false);
            cpu = THREAD.getCurrentThreadCpuTime() - cpu;
            bytes = THREAD.getCurrentThreadAllocatedBytes() - bytes;
            if (((List<?>) sink).size() != size) throw new AssertionError("No full assignment");
            System.out.printf(Locale.ROOT, "TLM_METRIC grouped inputs=%d stock=108 n=%d cpuUs=%.3f bytes=%d%n",
                    size, repeats, cpu / (1000.0 * repeats), bytes / repeats);
        }
    }

    private static void wire(ServerLevel level, List<Kitchen.Dish> all, List<List<Need>> needs, int size) throws Exception {
        var ctor = ChefCatalogPackage.class.getConstructors()[0];
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        int total = 0, largest = 0, parts = 0;
        var token = new UUID(1, 2);
        try {
            for (int start = 0; start < all.size(); start += ChefCatalogPackage.PART_SIZE) {
                int end = Math.min(all.size(), start + ChefCatalogPackage.PART_SIZE);
                var entries = new ArrayList<Entry>();
                for (int i = start; i < end; i++) {
                    var dish = all.get(i);
                    entries.add(new Entry(dish.id(), dish.kind().ordinal(), dish.result().getItem(), dish.result().getCount(),
                            dish.flexible(), dish.wet(), needs.get(i)));
                }
                boolean last = end == all.size();
                // The controls predate either the refresh token or the per-hat grade.
                var packet = switch (ctor.getParameterCount()) {
                    case 10 -> ctor.newInstance(token, parts, last, -1, 0, -1, -1, "", "", entries);
                    case 11 -> ctor.newInstance(token, Optional.empty(), parts, last, -1, 0, -1, -1, "", "", entries);
                    case 12 -> ctor.newInstance(token, Optional.empty(), parts, last, -1, 0, -1, -1, "", "", 6, entries);
                    default -> throw new AssertionError("Unknown catalog record");
                };
                buf.clear();
                ChefCatalogPackage.STREAM_CODEC.encode(buf, (ChefCatalogPackage) packet);
                total += buf.readableBytes();
                largest = Math.max(largest, buf.readableBytes());
                if (!packet.equals(ChefCatalogPackage.STREAM_CODEC.decode(buf)) || buf.isReadable())
                    throw new AssertionError("Catalog round trip failed at part " + parts);
                parts++;
            }
            System.out.printf(Locale.ROOT, "TLM_METRIC menu size=%d parts=%d max=%d bytes=%d%n", size, parts, largest, total);
        } finally {
            buf.release();
        }
    }

    private void run(ServerLevel level) throws Throwable {
        bind();
        int chunks = level.getChunkSource().getLoadedChunksCount();
        long bookBytes = THREAD.getCurrentThreadAllocatedBytes();
        long bookTime = THREAD.getCurrentThreadCpuTime();
        var book = Cookbook.get(level);
        bookTime = THREAD.getCurrentThreadCpuTime() - bookTime;
        bookBytes = THREAD.getCurrentThreadAllocatedBytes() - bookBytes;
        System.out.printf(Locale.ROOT, "TLM_METRIC cookbook cold=%b cpuMs=%.3f bytes=%d%n",
                previous == null, bookTime / 1e6, bookBytes);
        if (book == previous) throw new AssertionError("Stale book after reload");
        boolean reload = previous != null;
        previous = book;
        var all = new ArrayList<Kitchen.Dish>();
        for (var kind : Kitchen.Kind.values()) all.addAll(book.dishes(kind));
        all.sort(Comparator.comparing(Kitchen.Dish::id));
        if (all.size() < 1200) throw new AssertionError("Insufficient pack recipes " + all.size());
        var items = new LinkedHashSet<>(List.of(Items.POTATO, Items.CARROT, Items.WHEAT, Items.WATER_BUCKET, Items.HONEY_BOTTLE,
                Items.PORKCHOP, Items.EGG, Items.MILK_BUCKET, Items.BOWL, Items.GLASS_BOTTLE, Items.BUCKET, Items.SUGAR));
        for (var dish : all) {
            for (var ingredient : dish.ingredients()) ingredient.items().limit(2).forEach(holder -> items.add(holder.value()));
        }
        var stock = new ArrayList<ItemStack>();
        for (Item item : items) {
            var stack = item.getDefaultInstance();
            if (!stack.isEmpty()) stock.add(stack.copyWithCount(1 + stock.size() % Math.min(8, stack.getMaxStackSize())));
        }
        if (stock.size() < 256) throw new AssertionError("Insufficient stock");
        for (int size : new int[]{0, 12, 96, 256}) {
            List<ItemStack> inventory = List.copyOf(stock.subList(0, size));
            var copy = inventory.stream().map(ItemStack::copy).toList();
            long start = THREAD.getCurrentThreadCpuTime();
            var first = preview(book, all, inventory);
            double cold = (THREAD.getCurrentThreadCpuTime() - start) / 1e6;
            String expected = digest(all, first);
            int ready = 0;
            for (var row : first) if (row.stream().allMatch(need -> need.available() >= need.required())) ready++;
            int rounds = reload ? 3 : 25;
            for (int i = 0; i < (reload ? 1 : 6); i++) sink = preview(book, all, inventory);
            double[] samples = new double[rounds];
            long bytes = THREAD.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < rounds; i++) {
                start = THREAD.getCurrentThreadCpuTime();
                sink = preview(book, all, inventory);
                samples[i] = (THREAD.getCurrentThreadCpuTime() - start) / 1e6;
            }
            bytes = THREAD.getCurrentThreadAllocatedBytes() - bytes;
            Arrays.sort(samples);
            if (!expected.equals(digest(all, preview(book, all, inventory)))) throw new AssertionError("Unstable preview");
            for (int i = 0; i < size; i++) if (!ItemStack.matches(copy.get(i), inventory.get(i))) throw new AssertionError("Inventory changed");
            System.out.printf(Locale.ROOT, "TLM_METRIC catalog reload=%b dishes=%d size=%d ready=%d n=%d firstMs=%.3f p50=%.3fms p95=%.3fms bytes=%d sha256=%s%n",
                    reload, all.size(), size, ready, rounds, cold, samples[rounds / 2], samples[(int) (rounds * 0.95)], bytes / rounds, expected);
            wire(level, all, first, size);
            if (!reload && Files.isDirectory(Path.of("catalog-snapshot"))) {
                var rows = new ArrayList<String>();
                for (int i = 0; i < all.size(); i++) {
                    var dish = all.get(i);
                    rows.add(dish.id() + "\t" + dish.kind() + "\t" + BuiltInRegistries.ITEM.getKey(dish.result().getItem())
                            + "\t" + dish.result().getCount() + "\t" + digest(List.of(dish), List.of(first.get(i))));
                }
                Files.write(Path.of("catalog-snapshot", size + ".tsv"), rows);
            }
        }
        verifyCandidates(book, stock);
        verifyGroups(book);
        if (!reload) verifyAssignments();
        if (level.getChunkSource().getLoadedChunksCount() != chunks) throw new AssertionError("Extra chunks");
    }
}
