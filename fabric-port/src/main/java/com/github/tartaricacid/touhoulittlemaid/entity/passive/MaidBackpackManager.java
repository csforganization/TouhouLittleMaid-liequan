package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.api.backpack.IMaidBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.EmptyBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.FurnaceBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.TankBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.FurnaceBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.data.BackpackData;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyBackpack;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;

@MaidManagerDef(alias = "backpackManager", exposeView = true)
public class MaidBackpackManager {
    public static final String STATE_TAG = "MaidBackpackState";
    private final EntityMaid maid;
    private final MaidAutomation automation;
    private int backpackDelay = 0;
    private BackpackData resolvedData;
    private IMaidBackpack resolvedBackpack;
    private FurnaceBackpackData furnaceData;
    private TankBackpackData tankData;

    MaidBackpackManager(EntityMaid maid) {
        this.maid = maid;
        this.automation = new MaidAutomation(maid);
    }

    public MaidAutomation automation() {
        return automation;
    }

    public IMaidBackpack getMaidBackpackType() {
        BackpackData data = this.maid.getAttachedOrCreate(InitDataAttachment.BACKPACK);
        if (data != resolvedData) {
            Identifier id = Identifier.tryParse(data.type());
            IMaidBackpack empty = BackpackManager.getEmptyBackpack();
            resolvedBackpack = id == null ? empty : BackpackManager.findBackpack(id).orElse(empty);
            resolvedData = data;
        }
        return resolvedBackpack;
    }

    public boolean hasBackpack() {
        IMaidBackpack type = this.getMaidBackpackType();
        return !(type instanceof EmptyBackpack);
    }

    public void setMaidBackpackType(IMaidBackpack backpack) {
        // 存档恢复和网络同步都直接更新附件，不能用构造时的本地缓存判断是否变化。
        BackpackData data = new BackpackData(backpack.getId().toString());
        if (!data.equals(maid.getAttached(InitDataAttachment.BACKPACK))) {
            maid.setAttached(InitDataAttachment.BACKPACK, data);
            furnaceData = null;
            tankData = null;
        }
    }

    public FurnaceBackpackData getFurnaceData() {
        if (furnaceData == null) {
            furnaceData = new FurnaceBackpackData();
        }
        return furnaceData;
    }

    public TankBackpackData getTankData() {
        if (tankData == null) {
            tankData = new TankBackpackData(maid);
        }
        return tankData;
    }

    /** 只返回当前背包已载入的实物槽。检查旧物品时不创建空储罐或熔炉。 */
    @Nullable
    public Container loadedUtilityInventory() {
        if (furnaceData != null && getMaidBackpackType() instanceof FurnaceBackpack) return furnaceData;
        if (tankData != null && getMaidBackpackType() instanceof TankBackpack) return tankData;
        return null;
    }

    void save(ValueOutput output) {
        automation.save(output.child("MaidAutomation"));
        if (furnaceData != null && getMaidBackpackType() instanceof FurnaceBackpack) {
            furnaceData.save(output.child(STATE_TAG).child("furnace"));
        } else if (tankData != null && getMaidBackpackType() instanceof TankBackpack) {
            tankData.save(output.child(STATE_TAG).child("tank"));
        }
    }

    void read(ValueInput input) {
        automation.read(input.childOrEmpty("MaidAutomation"));
        // /data merge 会在原实体上重读存档。已打开的菜单仍持有这些容器和进度条，必须原位更新。
        ValueInput state = input.childOrEmpty(STATE_TAG);
        if (furnaceData != null || state.child("furnace").isPresent()) {
            getFurnaceData().read(state.childOrEmpty("furnace"));
        }
        if (tankData != null || state.child("tank").isPresent()) {
            getTankData().read(state.childOrEmpty("tank"));
        }
        LegacyBackpack.read(maid, input.child(STATE_TAG).isPresent());
    }

    public void setBackpackDelay() {
        backpackDelay = 20;
    }

    public boolean backpackHasDelay() {
        return backpackDelay > 0;
    }

    void tick() {
        if (maid.level() instanceof ServerLevel level) automation.tick(level);
        if (backpackDelay > 0) {
            backpackDelay--;
        }
        if (furnaceData != null && maid.level() instanceof ServerLevel level && getMaidBackpackType() instanceof FurnaceBackpack) {
            furnaceData.serverTick(level, maid);
        }
    }

    interface View {
        MaidBackpackManager getBackpackManager();

        default IMaidBackpack getMaidBackpackType() {
            return getBackpackManager().getMaidBackpackType();
        }

        default boolean hasBackpack() {
            return getBackpackManager().hasBackpack();
        }

        default void setMaidBackpackType(IMaidBackpack backpack) {
            getBackpackManager().setMaidBackpackType(backpack);
        }

        default void setBackpackDelay() {
            getBackpackManager().setBackpackDelay();
        }

        default boolean backpackHasDelay() {
            return getBackpackManager().backpackHasDelay();
        }
    }
}
