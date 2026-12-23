package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.SwitchFollowStateTool;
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
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.UUID;

/** Console-only real tool dispatch. Do not tick or write the home/attachment in the probe. */
public final class HomeToolProbe implements DedicatedServerModInitializer {
    private static int run(ServerLevel level, int id, String action) {
        if (!(level.getEntity(new UUID(0, id)) instanceof EntityMaid maid) || !maid.entityTags().contains("home_test")) {
            throw new AssertionError("Missing test maid " + id);
        }
        String reply = "-";
        if (!action.equals("inspect")) {
            var tool = (SwitchFollowStateTool) ToolRegister.getTool(SwitchFollowStateTool.TOOL_ID);
            var args = new JsonObject();
            args.addProperty("follow", action.equals("follow"));
            var messages = new ArrayList<LLMMessage>();
            var callback = new LLMCallback(new MaidAIChatManager(maid), messages, true);
            var input = tool.codec().parse(JsonOps.INSTANCE, args).getOrThrow();
            if (tool.onCall("home", input, callback) != callback || messages.size() != 1
                    || !"home".equals(messages.getFirst().toolCallId())) throw new AssertionError("Tool reply mismatch");
            reply = messages.getFirst().message();
        }
        var pos = maid.getHomePosition();
        var search = maid.getBrainSearchPos();
        System.out.println("TLM_FOLLOW " + id + " " + action + " " + maid.tickCount + " " + maid.isHomeModeEnable()
                + " " + pos.getX() + "," + pos.getY() + "," + pos.getZ() + " " + maid.getHomeRadius()
                + " " + search.getX() + "," + search.getY() + "," + search.getZ() + " " + reply);
        return 1;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_follow").requires(src -> src.getEntity() == null)
                        .then(Commands.argument("maid", IntegerArgumentType.integer(9601, 9607))
                                .then(Commands.argument("action", StringArgumentType.word()).executes(ctx ->
                                        run(ctx.getSource().getLevel(), IntegerArgumentType.getInteger(ctx, "maid"),
                                                StringArgumentType.getString(ctx, "action")))))));
    }
}
