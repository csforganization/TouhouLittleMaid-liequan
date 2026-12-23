package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.backpack;

import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.BaubleButton;
import com.github.tartaricacid.touhoulittlemaid.compat.curios.client.CuriosButton;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.TabIndex;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.ToggleTabPackage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public interface IBackpackContainerScreen {
    default BaubleButton getBaubleButton(AbstractMaidContainer menu, int leftPos, int topPos) {
        return new BaubleButton(leftPos, topPos, false,
                btn -> ClientPlayNetworking.send(new ToggleTabPackage(menu, TabIndex.BAUBLE)));
    }

    default CuriosButton getCuriosButton(EntityMaid maid, int leftPos, int topPos) {
        return new CuriosButton(leftPos, topPos, false, btn -> {
            OpenMaidGuiPackage message = new OpenMaidGuiPackage(maid.getId(), TabIndex.CURIOS);
            ClientPlayNetworking.send(message);
        });
    }
}
