package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.task;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.TaskConfigContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.RefreshMaidBrainPackage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public abstract class MaidTaskConfigGui<T extends TaskConfigContainer> extends AbstractMaidContainerGui<T> {
    public MaidTaskConfigGui(T screenContainer, Inventory inv, Component titleIn) {
        super(screenContainer, inv, titleIn);
    }

    @Override
    public void onClose() {
        // 原版会关闭玩家此刻的菜单，过期的页面不能代替新页面退出。
        if (minecraft.player == null || minecraft.player.containerMenu != menu) {
            return;
        }
        // 重置女仆 Brain，让女仆重新读取任务相关数据
        if (this.maid != null) {
            ClientPlayNetworking.send(new RefreshMaidBrainPackage(maid.getId(), menu.containerId));
        }
        super.onClose();
    }
}
