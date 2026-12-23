package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.backpack.IBackpackContainerScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.config.MaidConfigContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.task.MaidTaskConfigGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MaidTabButton;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.TabIndex;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.ToggleTabPackage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public class MaidTabs<T extends AbstractMaidContainer> {
    private final int leftPos;
    private final int topPos;

    public MaidTabs(int leftPos, int topPos) {
        this.leftPos = leftPos;
        this.topPos = topPos;
    }

    public MaidTabButton[] getTabs(AbstractMaidContainerGui<T> screen) {
        T menu = screen.getMenu();
        MaidTabButton main = new MaidTabButton(leftPos + 94, topPos + 5, 107, "main",
                (b) -> ClientPlayNetworking.send(new ToggleTabPackage(menu, TabIndex.MAIN)));
        if (screen instanceof IBackpackContainerScreen) {
            main.active = false;
        }

        MaidTabButton taskConfig = new MaidTabButton(leftPos + 119, topPos + 5, 132, "task_config",
                (b) -> ClientPlayNetworking.send(new ToggleTabPackage(menu, TabIndex.TASK_CONFIG)));
        if (screen instanceof MaidTaskConfigGui<?>) {
            taskConfig.active = false;
        }

        MaidTabButton maidConfig = new MaidTabButton(leftPos + 144, topPos + 5, 157, "maid_config",
                (b) -> ClientPlayNetworking.send(new ToggleTabPackage(menu, TabIndex.MAID_CONFIG)));
        if (screen instanceof MaidConfigContainerGui) {
            maidConfig.active = false;
        }

        return new MaidTabButton[]{main, taskConfig, maidConfig};
    }
}
