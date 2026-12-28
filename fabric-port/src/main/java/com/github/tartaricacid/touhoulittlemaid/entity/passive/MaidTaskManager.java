package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.data.TaskData;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;

import static com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment.TASK;

@MaidManagerDef(alias = "taskManager", exposeView = true)
public class MaidTaskManager {
    private final EntityMaid maid;
    private final SchedulePos schedulePos;
    private String resolvedId;
    private IMaidTask resolvedTask;
    private CookingWork cooking;

    public CookingWork cooking() {
        if (cooking == null) cooking = new CookingWork();
        return cooking;
    }

    // 拾取、跟随等通用行为只查询。没有烹饪工作和在途工单的女仆不创建厨房缓存。
    public boolean isCookingBusy() {
        return cooking != null && cooking.busy();
    }

    public MaidTaskManager(EntityMaid entityMaid) {
        maid = entityMaid;
        this.schedulePos = new SchedulePos(BlockPos.ZERO, maid.level.dimension().identifier());
    }

    public IMaidTask getTask() {
        String taskId = this.getData().taskId();
        // 注册表在初始化后固定。直接读附件，命令、读档和网络换任务都能立即使缓存失效。
        if (ServerConfig.taskDisabled(taskId)) return TaskManager.getIdleTask();
        if (!taskId.equals(resolvedId)) {
            Identifier uid = Identifier.tryParse(taskId);
            resolvedTask = uid == null ? TaskManager.getIdleTask() : TaskManager.findTask(uid).orElse(TaskManager.getIdleTask());
            resolvedId = taskId;
        }
        return resolvedTask;
    }

    public void setTask(IMaidTask task) {
        if (ServerConfig.taskDisabled(task.getUid().toString())) return;
        TaskData oldTask = this.getData();
        String taskNewId = task.getUid().toString();
        if (taskNewId.equals(oldTask.taskId())) {
            return;
        }
        this.setData(oldTask.withTaskId(taskNewId));
    }

    void onTaskChanged(ServerLevel level, @Nullable TaskData previous, @Nullable TaskData current) {
        if (previous == current) return;
        if (previous == null) previous = new TaskData();
        if (current == null) current = new TaskData();
        boolean changed = !previous.taskId().equals(current.taskId());
        // 只移动 Home 中心或调整半径时保留当前寻路和已安装的行为。
        if (!changed && previous.schedule() == current.schedule()) return;
        maid.getItemManager().waitForTap(0);
        if (changed && cooking != null) {
            // 读档首次挂载烹饪任务时，保留存下来的借用记录。
            if (previous.taskId().equals(TaskCooking.UID.toString())) cooking.leaveKitchen(level, maid);
            else cooking.pause(maid);
            if (!cooking.busy()) cooking = null;
        }
        maid.refreshBrain(level);
    }

    public MaidSchedule getSchedule() {
        return this.getData().schedule();
    }

    public void setSchedule(MaidSchedule schedule) {
        TaskData data = this.getData();
        this.setData(data.withSchedule(schedule));
        if (this.maid.level instanceof ServerLevel) {
            // 换班后把新地点写入重建好的 Brain，跟随模式不设置家园行走目标。
            if (this.maid.isHomeModeEnable()) {
                this.schedulePos.restrictTo(this.maid);
                this.maid.getSchedulePos().walkHome(this.maid);
            }
        }
    }

    public Activity getScheduleDetail() {
        EnvironmentAttribute<Activity> schedule = this.getSchedule().getEnvironmentAttribute();
        return maid.level.environmentAttributes().getValue(schedule, maid.blockPosition());
    }

    public void clearHome() {
        this.schedulePos.clear(this.maid);
    }

    public void enforceDisabledTask() {
        if (ServerConfig.hasDisabledTasks() && ServerConfig.taskDisabled(getData().taskId())) {
            setTask(TaskManager.getIdleTask());
        }
    }

    void tick() {
        Profiler.get().push("maidSchedulePos");
        this.schedulePos.tick(this.maid);
        Profiler.get().pop();
    }

    void read(ValueInput input) {
        this.schedulePos.load(input, this.maid);
        if (cooking != null) cooking.pause(maid);
        var orders = input.childrenList("CookingJobs").orElse(null);
        if ((orders == null || orders.isEmpty()) && input.child("CookingUtensils").isEmpty()) cooking = null;
        else cooking().read(input);
    }

    void save(ValueOutput output) {
        this.schedulePos.save(output);
        if (cooking != null) cooking.save(output);
    }

    void setHomeTo(BlockPos pos, int distance) {
        TaskData data = this.getData();
        // 日程每 40 刻确认一次范围。中心和半径未变化时不重复写入同步附件。
        if (data.restrictRadius() == distance && data.restrictCenter().equals(pos)) return;
        TaskData newData = new TaskData(data.taskId(), data.schedule(), pos, distance);
        this.setData(newData);
    }

    BlockPos getHomePosition() {
        return this.getData().restrictCenter();
    }

    int getHomeRadius() {
        return this.getData().restrictRadius();
    }

    private TaskData getData() {
        return maid.getAttachedOrCreate(TASK);
    }

    private void setData(TaskData data) {
        maid.setAttached(TASK, data);
    }

    interface View {
        MaidTaskManager getTaskManager();

        default IMaidTask getTask() {
            // TODO 受 Brain 初始化顺序影响，getTaskManager 居然可能为 null
            // TODO 临时修正
            if (getTaskManager() == null) {
                return TaskManager.getIdleTask();
            }
            return getTaskManager().getTask();
        }

        default void setTask(IMaidTask task) {
            getTaskManager().setTask(task);
        }

        default MaidSchedule getSchedule() {
            // TODO 受 Brain 初始化顺序影响，getTaskManager 居然可能为 null
            // TODO 临时修正
            if (getTaskManager() == null) {
                return MaidSchedule.ALL;
            }
            return getTaskManager().getSchedule();
        }

        default void setSchedule(MaidSchedule schedule) {
            getTaskManager().setSchedule(schedule);
        }

        default Activity getScheduleDetail() {
            return getTaskManager().getScheduleDetail();
        }

        default void clearHome() {
            getTaskManager().clearHome();
        }

        default SchedulePos getSchedulePos() {
            return getTaskManager().schedulePos;
        }
    }
}
