package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.SwitchScheduleTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.JsonOps;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

import java.util.ArrayList;
import java.util.UUID;

/** Only the registered tool may change the maid. Sample its brain before the next game tick. */
public final class ShiftToolProbe implements DedicatedServerModInitializer {
    private static String pos(BlockPos p) {
        return p.getX() + "," + p.getY() + "," + p.getZ();
    }

    private static int run(ServerLevel level, int id, String action) {
        if (!(level.getEntity(new UUID(0, id)) instanceof EntityMaid maid) || !maid.entityTags().contains("shift_test")) {
            throw new AssertionError("Missing shift fixture " + id);
        }
        var previous = maid.getBrain();
        String reply = "-";
        if (!action.equals("inspect")) {
            var tool = (SwitchScheduleTool) ToolRegister.getTool(SwitchScheduleTool.TOOL_ID);
            var args = new JsonObject();
            args.addProperty("schedule", action);
            var messages = new ArrayList<LLMMessage>();
            var callback = new LLMCallback(new MaidAIChatManager(maid), messages, true);
            String input = tool.codec().parse(JsonOps.INSTANCE, args).getOrThrow();
            // The callback requests a summary *before* dispatch. Record any failure independently.
            String label;
            try {
                var summary = tool.invocationSummaryComponent(input);
                label = summary.getContents() instanceof TranslatableContents text ? text.getKey() : tool.invocationSummary(input);
            } catch (IllegalArgumentException e) {
                label = "EXCEPTION:" + e.getClass().getSimpleName();
            }
            System.out.println("TLM_SUMMARY " + id + " " + input + " " + label);
            if (tool.onCallAsync("shift", input, callback, null).join() != callback || messages.size() != 1
                    || !"shift".equals(messages.getFirst().toolCallId())) throw new AssertionError("Tool reply mismatch");
            reply = messages.getFirst().message();
        }
        var brain = maid.getBrain();
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).map(w -> pos(w.getTarget().currentBlockPosition()));
        var look = brain.getMemory(MemoryModuleType.LOOK_TARGET).map(l -> pos(l.currentBlockPosition()));
        System.out.println("TLM_SWAP " + id + " " + action + " " + maid.tickCount + " " + maid.getSchedule()
                + " " + maid.getScheduleDetail().getName() + " " + brain.getActiveNonCoreActivity().map(a -> a.getName()).orElse("-")
                + " " + maid.isHomeModeEnable() + " " + pos(maid.getHomePosition()) + " " + maid.getHomeRadius()
                + " " + pos(maid.getBrainSearchPos()) + " " + walk.orElse("-") + " " + look.orElse("-")
                + " " + pos(maid.blockPosition()) + " " + (previous != brain) + " " + reply);
        return 1;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_shift").requires(src -> src.getEntity() == null)
                        .then(Commands.argument("maid", IntegerArgumentType.integer(9701, 9703))
                                .then(Commands.argument("action", StringArgumentType.word()).executes(ctx ->
                                        run(ctx.getSource().getLevel(), IntegerArgumentType.getInteger(ctx, "maid"),
                                                StringArgumentType.getString(ctx, "action")))))));
    }
}
