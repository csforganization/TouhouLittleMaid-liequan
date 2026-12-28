package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.CorrectionGizmo;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuColor;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuType;
import net.minecraft.client.renderer.entity.state.EntityRenderState;

import javax.annotation.Nullable;

public class EntityDanmakuRenderState extends EntityRenderState {
    public DanmakuColor color;
    public DanmakuType type;
    @Nullable public CorrectionGizmo correction;
}
