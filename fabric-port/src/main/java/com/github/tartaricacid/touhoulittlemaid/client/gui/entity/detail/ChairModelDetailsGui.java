package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.detail;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model.ChairModelGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.ModelDetailsButton;
import com.github.tartaricacid.touhoulittlemaid.client.resource.pojo.ChairModelInfo;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EntitySpawnReason;

import javax.annotation.Nullable;

public class ChairModelDetailsGui extends AbstractModelDetailsGui<EntityChair, ChairModelInfo> {
    private EntityMaid maid;
    private boolean showPassenger = false;

    public ChairModelDetailsGui(EntityChair sourceEntity, ChairModelInfo modelInfo) {
        this(sourceEntity, modelInfo, new ChairModelGui(sourceEntity));
    }

    public ChairModelDetailsGui(EntityChair sourceEntity, ChairModelInfo modelInfo, ChairModelGui picker) {
        super(picker, InitEntities.CHAIR.create(sourceEntity.level(), EntitySpawnReason.COMMAND), modelInfo);
        this.guiEntity.setModelId(modelInfo.getModelId().toString());
        this.guiEntity.setId(-1);
        if (Minecraft.getInstance().level != null) {
            this.maid = InitEntities.MAID.create(Minecraft.getInstance().level, EntitySpawnReason.COMMAND);
            if (this.maid != null) {
                this.maid.setModelId("authors_and_credits:wine_fox_maid");
                this.maid.setId(-1);
            }
        }
    }

    @Override
    protected void initSideButton() {
        ModelDetailsButton showPassengerButton = new ModelDetailsButton(2, 17, "gui.touhou_little_maid.skin_details.show_passenger",
                this::applyShowPassengerLogic);
        this.addRenderableWidget(showPassengerButton);
    }

    @Override
    protected void tickPreview() {
        guiEntity.tickCount++;
        if (maid != null) {
            maid.tickCount++;
        }
    }

    @Override
    @Nullable
    protected ModelPreviewRenderer.Companion companion() {
        return showPassenger && maid != null
                ? new ModelPreviewRenderer.Companion(ModelPreviewRenderer.extract(maid), -0.375F + modelInfo.getMountedYOffset()) : null;
    }

    private void applyShowPassengerLogic(boolean isStateTriggered) {
        this.showPassenger = isStateTriggered;
        if (isStateTriggered && maid != null) {
            maid.startRiding(guiEntity, true, false);
        } else {
            guiEntity.ejectPassengers();
        }
    }
}
