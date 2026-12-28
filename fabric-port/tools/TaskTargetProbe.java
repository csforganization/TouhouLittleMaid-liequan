package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.SwitchWorkTaskTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.JsonOps;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Call the registered tool on a tagged fixture. No writes to combat state by this probe. */
public final class TaskTargetProbe implements DedicatedServerModInitializer {
    private static String uid(Entity e) {
        return e == null ? "-" : e.getUUID().toString();
    }

    private static JsonObject state(EntityMaid maid, Entity target) {
        var s = new JsonObject();
        s.addProperty("maid", uid(maid));
        s.addProperty("owner", maid.getOwnerReference().getUUID().toString());
        s.addProperty("task", maid.getTask().getUid().getPath());
        s.addProperty("tick", maid.tickCount);
        s.addProperty("hurt", uid(maid.getLastHurtByMob()));
        s.addProperty("stamp", maid.getLastHurtByMobTimestamp());
        s.addProperty("lock", uid(maid.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null)));
        s.addProperty("wear", maid.getMainHandItem().getDamageValue());
        s.addProperty("subject", uid(target));
        if (target instanceof LivingEntity living) {
            s.addProperty("alive", living.isAlive());
            s.addProperty("hp", living.getHealth());
        }
        return s;
    }

    private static int run(ServerLevel level, int id, String task, String name) {
        if (!(level.getEntity(new UUID(0, id)) instanceof EntityMaid maid) || !maid.entityTags().contains("target_test")) {
            throw new AssertionError("Missing test maid " + id);
        }
        Entity target = switch (name) {
            case "none", "missing" -> null;
            case "TlmTest", "TlmGuest" -> level.getServer().getPlayerList().getPlayerByName(name);
            default -> level.getEntity(new UUID(0, Integer.parseInt(name)));
        };
        if (target == null && !name.equals("none") && !name.equals("missing")) throw new AssertionError(name);
        var record = new JsonObject();
        record.addProperty("task", task);
        record.addProperty("name", name);
        record.add("before", state(maid, target));
        if (!task.equals("inspect")) {
            var tool = (SwitchWorkTaskTool) ToolRegister.getTool(SwitchWorkTaskTool.TOOL_ID);
            var args = new JsonObject();
            args.addProperty("task_id", "touhou_little_maid:" + task);
            if (!name.equals("none")) args.addProperty("entity_id", target == null ? Integer.MAX_VALUE : target.getId());
            var messages = new ArrayList<LLMMessage>();
            var callback = new LLMCallback(new MaidAIChatManager(maid), messages, true);
            var input = tool.codec().parse(JsonOps.INSTANCE, args).getOrThrow();
            if (tool.onCall("target", input, callback) != callback || messages.size() != 1 ||
                    !"target".equals(messages.getFirst().toolCallId())) throw new AssertionError("Unmatched callback");
            record.addProperty("reply", messages.getFirst().message());
        }
        record.add("after", state(maid, target));
        System.out.println("TLM_TARGET " + record);
        return 1;
    }

    private static int pasture(ServerLevel level, String change) {
        if (!(level.getEntity(new UUID(0, 9305)) instanceof EntityMaid maid) || !maid.entityTags().contains("target_test")
                || !(level.getEntity(new UUID(0, 9501)) instanceof Animal cow)) throw new AssertionError("Missing pasture");
        switch (change) {
            case "box" -> {
                var wheat = maid.getMaidInv().copyToList().getFirst();
                if (!wheat.is(Items.WHEAT) || wheat.getCount() != 12) throw new AssertionError("Expected untouched wheat");
                var box = new ItemStack(Items.SHULKER_BOX);
                box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(wheat.copy())));
                ItemsUtil.setStackInSlot(maid.getMaidInv(), 0, box);
            }
            case "star" -> ItemsUtil.setStackInSlot(maid.getMaidBauble(), 0, new ItemStack(InitItems.INVENTORY_ASTROLABE));
            case "more" -> MaidConfig.FEED_ANIMAL_MAX_NUMBER.set(50);
            case "reset" -> MaidConfig.FEED_ANIMAL_MAX_NUMBER.set(6);
            default -> throw new AssertionError(change);
        }
        int supply = WorkInventory.peek(maid, maid.getAvailableInv(false), s -> s.is(Items.WHEAT)).getCount();
        if ("reset".equals(change)) {
            int fed = 0;
            for (int i = 9501; i <= 9506; i++) {
                if (level.getEntity(new UUID(0, i)) instanceof Animal animal && animal.isInLove()
                        && animal.isFood(new ItemStack(Items.WHEAT))) fed++;
            }
            if (fed == 0 || supply + fed != 12) throw new AssertionError("Fed " + fed + " with " + supply + " left");
            System.out.println("TLM_METRIC fed_wheat=" + fed + " left=" + supply);
        }
        System.out.println("TLM_METRIC pasture " + change + " wheat=" + supply + " love=" + cow.isInLove());
        return 1;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_pasture").requires(src -> src.getEntity() == null)
                        .then(Commands.argument("change", StringArgumentType.word()).executes(ctx ->
                                pasture(ctx.getSource().getLevel(), StringArgumentType.getString(ctx, "change"))))));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_target").requires(src -> src.getEntity() == null)
                        .then(Commands.argument("maid", IntegerArgumentType.integer(9301, 9310))
                                .then(Commands.argument("task", StringArgumentType.word())
                                        .then(Commands.argument("subject", StringArgumentType.word()).executes(ctx ->
                                                run(ctx.getSource().getLevel(), IntegerArgumentType.getInteger(ctx, "maid"),
                                                        StringArgumentType.getString(ctx, "task"),
                                                        StringArgumentType.getString(ctx, "subject"))))))));
    }
}
