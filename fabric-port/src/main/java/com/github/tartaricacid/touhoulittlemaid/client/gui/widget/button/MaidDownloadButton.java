package com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button;

import com.github.tartaricacid.touhoulittlemaid.client.download.InfoGetManager;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.ModelDownloadGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.util.GuiTools;
import com.github.tartaricacid.touhoulittlemaid.util.TipsHelper;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.ScreenUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

public class MaidDownloadButton extends TouhouImageButton {
    public MaidDownloadButton(int pX, int pY, Identifier texture, AbstractMaidContainerGui<?> parent) {
        super(pX, pY, 41, 20, 0, 86, 20, texture, (b) -> {
            if (!parent.canOpenChildScreen()) return;
            InfoGetManager.STATUE = InfoGetManager.Statue.NOT_UPDATE;
            ScreenUtil.setScreen(new ModelDownloadGui(parent.getMaid()));
        });
    }

    public boolean hasExtraTips() {
        return InfoGetManager.STATUE != InfoGetManager.Statue.NOT_UPDATE;
    }

    public void renderExtraTips(GuiGraphicsExtractor graphics) {
        if (isHoveredOrFocused()) {
            TipsHelper.renderTips(graphics, this, getText());
        } else {
            // 保留首次下载和更新提醒，平时不遮挡右侧的玩家物品栏。
            GuiTools.guiBlit(graphics, resourceLocation, getX() + getWidth(), getY() + 2, 42, 128, 16, 16);
        }
    }

    private MutableComponent getText() {
        if (InfoGetManager.STATUE == InfoGetManager.Statue.FIRST) {
            return Component.translatable("gui.touhou_little_maid.button.model_download.statue.first");
        }
        if (InfoGetManager.STATUE == InfoGetManager.Statue.UPDATE) {
            return Component.translatable("gui.touhou_little_maid.button.model_download.statue.update");
        }
        return Component.empty();
    }
}
