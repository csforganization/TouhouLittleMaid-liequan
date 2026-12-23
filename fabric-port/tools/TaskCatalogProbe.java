package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.google.gson.Gson;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.ArrayList;
import java.util.List;

/** Observe the live task list and the predicates used to color its tooltips. */
public final class TaskCatalogProbe implements DedicatedServerModInitializer {
    private record Task(String id, String icon, String name, List<String> descriptions, String summary,
                        List<String> conditions, List<Boolean> matches) {}

    private static List<Task> snapshot(EntityMaid maid) {
        var tasks = TaskManager.getTaskIndex();
        if (!tasks.equals(TaskManager.getNotHiddenTaskList(maid)) || tasks.size() != TaskManager.getTaskMap().size()) {
            throw new AssertionError("Unexpected hidden or duplicate base task");
        }
        var rows = new ArrayList<Task>();
        for (var task : tasks) {
            var id = task.getUid();
            if (TaskManager.findTask(id).orElseThrow() != task || !task.isEnable(maid)) {
                throw new AssertionError("Task unavailable: " + id);
            }
            var conditions = task.getConditionDescription(maid);
            var name = (TranslatableContents) task.getName().getContents();
            var icon = BuiltInRegistries.ITEM.getKey(task.getIcon().getItem());
            rows.add(new Task(id.toString(), icon.toString(), name.getKey(), task.getDescription(maid),
                    task.getMaidActionSummary(), conditions.stream().map(c -> c.getFirst()).toList(),
                    conditions.stream().map(c -> c.getSecond().test(maid)).toList()));
        }
        return rows;
    }

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_test_tasks").requires(src -> src.getEntity() == null).executes(ctx -> {
                    for (var entity : ctx.getSource().getLevel().getAllEntities()) {
                        if (entity instanceof EntityMaid maid && maid.entityTags().contains("tlm_test")) {
                            System.out.println("TLM_CATALOG " + new Gson().toJson(snapshot(maid)));
                            return 1;
                        }
                    }
                    System.out.println("TLM_CATALOG missing");
                    return 0;
                })));
    }
}
