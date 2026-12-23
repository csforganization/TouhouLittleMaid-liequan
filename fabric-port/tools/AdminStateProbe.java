package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.skill.SkillLoader;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.UseSkillTool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.CharacterSetting;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.SettingReader;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMMessage;
import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugMaidManager;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStealEdibleMoveBlockTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;

import static com.github.tartaricacid.touhoulittlemaid.entity.info.ServerCustomPackLoader.SERVER_MAID_MODELS;

/** Console-only observer in a separate disposable server mod. Never reloads or modifies a registry. */
public final class AdminStateProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_test_state").requires(src -> src.getEntity() == null)
                        .executes(ctx -> {
                            System.out.println("TLM_ADMIN state default=" + SERVER_MAID_MODELS.containsInfo("touhou_little_maid:hakurei_reimu")
                                    + " folder=" + name("testdir") + " zip=" + name("test-zip") + " classic=" + name("classic")
                                    + " implicit=" + name("plain") + " explicit=" + name("with-dash")
                                    + " preset=" + author("test-zip") + " local=" + author("testdir")
                                    + " debug=" + TouhouLittleMaid.DEBUG + " steal=" + MaidStealEdibleMoveBlockTask.DEBUG
                                    + " forward=" + DebugMaidManager.PLAYER_DEBUGGING_MAID.size()
                                    + " reverse=" + DebugMaidManager.MAID_DEBUGGING_PLAYER.size());
                            return 1;
                        })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_test_skill").requires(src -> src.getEntity() == null)
                        .executes(ctx -> observeSkill(ctx.getSource().getLevel()))));
    }

    // Only the synthetic ordinary skill. No service client, world insertion, or player history.
    private static int observeSkill(ServerLevel level) {
        String name = "tlm-lab";
        var listed = SkillLoader.getAllSkills().get(name);
        var selected = SkillLoader.getSkill(name);
        String summary = SkillLoader.getSkillSummary();
        String prefix = "<skill><name>" + name + "</name>";
        boolean matches = listed == null ? !summary.contains(prefix) :
                summary.contains(prefix + "<description>" + listed.description() + "</description></skill>");
        if (selected != null && selected.isKnowledgeType()) throw new AssertionError("Not an offline skill");
        var tool = (UseSkillTool) ToolRegister.getTool(UseSkillTool.TOOL_ID);
        var messages = new ArrayList<LLMMessage>();
        var callback = new LLMCallback(new MaidAIChatManager(new EntityMaid(level)), messages, true);
        var response = tool.onCallAsync("probe", name, callback, null);
        if (!response.isDone() || response.join() != callback || messages.size() != 1 ||
                !"probe".equals(messages.getFirst().toolCallId())) throw new AssertionError("Unexpected skill callback");
        String reply = messages.getFirst().message();
        System.out.println("TLM_SKILL list=" + (listed == null ? "-" : listed.description()) + " summary=" + matches
                + " selected=" + (selected == null ? "-" : selected.description())
                + " reference=" + (selected == null ? "-" : selected.references().get("en_us.md"))
                + " reply=" + (reply.contains("Unknown skill name 'tlm-lab'") ? "-" : reply));
        return 1;
    }

    private static String name(String domain) {
        return SERVER_MAID_MODELS.getInfo(domain + ":test").map(info -> info.getName()).orElse("-");
    }

    private static String author(String domain) {
        return SettingReader.getSetting(domain + ":test").map(CharacterSetting::getAuthor).orElse("-");
    }
}
