package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.SwitchWorkTaskTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.MaidItemManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.JsonOps;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.UUID;

/** Exercise the registered tool on a fixture only, without a provider or a chat request. */
public final class TaskEquipProbe implements DedicatedServerModInitializer {
    private static void append(ServerLevel level, JsonArray stacks, ItemStack stack) {
        var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        stacks.add(stack.isEmpty() ? new JsonObject() : ItemStack.CODEC.encodeStart(ops, stack).getOrThrow());
    }

    private static JsonObject state(ServerLevel level, EntityMaid maid) {
        var result = new JsonObject();
        result.addProperty("maid", maid.getUUID().toString());
        result.addProperty("owner", maid.getOwnerReference().getUUID().toString());
        result.addProperty("task", maid.getTask().getUid().getPath());
        result.addProperty("shift", maid.getSchedule().name());
        result.addProperty("activity", maid.getScheduleDetail().getName());
        result.addProperty("slots", maid.getAvailableBackpackInv().size());
        result.addProperty("allowed", MaidItemManager.canInsertItem(maid.getMainHandItem()));
        var stacks = new JsonArray();
        append(level, stacks, maid.getMainHandItem());
        append(level, stacks, maid.getOffhandItem());
        var bag = maid.getMaidInv();
        for (int i = 0; i < bag.size(); ++i) append(level, stacks, ItemUtil.getStack(bag, i));
        result.add("stacks", stacks);
        return result;
    }

    private static int run(ServerLevel level, int id, String task) {
        if (!(level.getEntity(new UUID(0, id)) instanceof EntityMaid maid) || !maid.entityTags().contains("equip_test")) {
            throw new AssertionError("Missing fixture " + id);
        }
        var report = new JsonObject();
        report.addProperty("request", task);
        report.add("before", state(level, maid));
        if (!task.equals("inspect")) {
            var tool = (SwitchWorkTaskTool) ToolRegister.getTool(SwitchWorkTaskTool.TOOL_ID);
            var args = new JsonObject();
            args.addProperty("task_id", "touhou_little_maid:" + task);
            var input = tool.codec().parse(JsonOps.INSTANCE, args).getOrThrow();
            var messages = new ArrayList<LLMMessage>();
            var callback = new LLMCallback(new MaidAIChatManager(maid), messages, true);
            String key = "fixture-" + id;
            if (tool.onCall(key, input, callback) != callback || messages.size() != 1 ||
                    !key.equals(messages.getFirst().toolCallId())) throw new AssertionError("Unmatched tool reply");
            report.addProperty("reply", messages.getFirst().message());
        }
        report.add("after", state(level, maid));
        System.out.println("TLM_EQUIP " + report);
        return 1;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_equip").requires(src -> src.getEntity() == null)
                        .then(Commands.argument("id", IntegerArgumentType.integer(9101, 9120))
                                .then(Commands.argument("task", StringArgumentType.word()).executes(ctx ->
                                        run(ctx.getSource().getLevel(), IntegerArgumentType.getInteger(ctx, "id"),
                                                StringArgumentType.getString(ctx, "task")))))));
    }
}
