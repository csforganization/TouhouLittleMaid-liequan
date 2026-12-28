package com.github.tartaricacid.touhoulittlemaid.client.particle;

import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/** 归影铃的世界粒子。只在召回成功时生成，生命周期和换世界清理由原版粒子引擎管理。 */
public final class RecallBellParticle extends SingleQuadParticle {
    private enum Part { RING, SPIRAL, SPARK, BELL, PHOTO }

    private final Player source;
    private final Part part;
    private final double angle;
    private final int delay;
    private final float strength;

    public static void play(@Nullable Player player) {
        var mc = Minecraft.getInstance();
        var world = mc.level;
        if (player == null || world == null || player.level() != world || !player.isAlive()
                || mc.player == null || player != mc.player && player.isInvisibleTo(mc.player)) return;
        world.playLocalSound(player, SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 0.55F, 1.4F);

        float strength = mc.options.screenEffectScale().get().floatValue();
        int count = switch (mc.options.particles().get()) {
            case ALL -> 12;
            case DECREASED -> 6;
            case MINIMAL -> 0;
        };
        if (strength <= 0 || count == 0) return;

        var atlas = mc.getAtlasManager();
        var star = atlas.getAtlasOrThrow(AtlasIds.PARTICLES).getSprite(IdentifierUtil.modLoc("recall_star"));
        var items = atlas.getAtlasOrThrow(AtlasIds.ITEMS);
        // 方向在响铃时确定，转头不会把粒子甩到屏幕另一边。
        double facing = Math.toRadians(player.getYRot()) + Math.PI / 2;
        for (int i = 0; i < count; i++) {
            double a = facing + i * (2 * Math.PI / count);
            boolean gold = (i & 1) == 0;
            mc.particleEngine.add(new RecallBellParticle(world, player, star, Part.RING, a, 0, gold, strength));
            mc.particleEngine.add(new RecallBellParticle(world, player, star, Part.SPARK, a, 16, !gold, strength));
            int offset = i / 2 * (12 / count);
            mc.particleEngine.add(new RecallBellParticle(world, player, star, Part.SPIRAL,
                    facing + (gold ? 0 : Math.PI), offset, gold, strength));
        }
        // 置于肩膀斜前方，普通第一人称平视也能看到物品变换。
        double shoulder = facing + 0.55;
        mc.particleEngine.add(new RecallBellParticle(world, player, items.getSprite(IdentifierUtil.modLoc("item/recall_bell")),
                Part.BELL, shoulder, 0, true, strength));
        mc.particleEngine.add(new RecallBellParticle(world, player, items.getSprite(IdentifierUtil.modLoc("item/photo")),
                Part.PHOTO, shoulder, 11, false, strength));
    }

    private RecallBellParticle(ClientLevel level, Player player, TextureAtlasSprite sprite, Part part,
                               double angle, int delay, boolean gold, float strength) {
        super(level, player.getX(), player.getY(), player.getZ(), sprite);
        this.source = player;
        this.part = part;
        this.angle = angle;
        this.delay = delay;
        this.strength = strength;
        this.hasPhysics = false;
        this.lifetime = delay + switch (part) {
            case RING -> 9;
            case SPIRAL -> 18;
            case SPARK, BELL -> 11;
            case PHOTO -> 16;
        };
        if (!icon()) {
            if (gold) setColor(1, 0.79F, 0.27F);
            else setColor(0.36F, 0.96F, 0.88F);
        }
        update();
        xo = x;
        yo = y;
        zo = z;
    }

    private boolean icon() {
        return part == Part.BELL || part == Part.PHOTO;
    }

    @Override
    public void tick() {
        if (++age >= lifetime || source.isRemoved() || !source.isAlive() || source.level() != level
                || source.distanceToSqr(x, y, z) > 36 || source.isInvisible() && hiddenFromViewer()) {
            remove();
            return;
        }
        xo = x;
        yo = y;
        zo = z;
        oRoll = roll;
        update();
    }

    private boolean hiddenFromViewer() {
        var viewer = Minecraft.getInstance().player;
        return viewer == null || viewer != source && source.isInvisibleTo(viewer);
    }

    private void update() {
        if (age < delay) {
            setPos(source.getX(), source.getY(), source.getZ());
            setAlpha(0);
            return;
        }
        float t = (age - delay) / (float) (lifetime - delay);
        float fade = Math.min(1, Math.min(6 * t, (1 - t) * 4));
        double a = angle;
        double radius;
        double height;
        if (part == Part.RING) {
            radius = 0.33 + 0.78 * (1 - (1 - t) * (1 - t));
            height = 0.055 + 0.12 * t;
            quadSize = 0.13F * (1 - t * 0.5F);
        } else if (part == Part.SPIRAL) {
            a += t * 2.5 * Math.PI;
            radius = 0.86 - 0.22 * t;
            height = 0.08 + 0.79 * t;
            quadSize = 0.14F - 0.018F * delay;
        } else if (part == Part.SPARK) {
            radius = 0.49 + 0.83 * (1 - (1 - t) * (1 - t));
            height = 0.73 + t * (0.32 + 0.17 * Math.sin(3 * angle));
            quadSize = 0.13F * (1 - t * 0.5F);
        } else {
            radius = 1.1;
            height = 0.73 + age * 0.008;
            roll = part == Part.BELL ? 0.3F * (float) Math.sin(8 * t) : -0.16F * (1 - t);
            quadSize = 0.205F * fade;
        }
        setPos(source.getX() + radius * Math.cos(a), source.getY() + height * source.getBbHeight(),
                source.getZ() + radius * Math.sin(a));
        setAlpha(strength * fade);
    }

    @Override
    public void extract(QuadParticleRenderState state, Camera camera, float delta) {
        if (alpha <= 0) return;
        // 以原版即将绘制的插值位置计算，快跑或转头时也不让近处的图案挡住准星。
        var eye = camera.position();
        double dx = Mth.lerp(delta, xo, x) - eye.x;
        double dy = Mth.lerp(delta, yo, y) - eye.y;
        double dz = Mth.lerp(delta, zo, z) - eye.z;
        double d2 = dx * dx + dy * dy + dz * dz;
        if (d2 >= 6.25) {
            super.extract(state, camera, delta);
            return;
        }
        if (d2 < 0.16) return;
        float scale = (float) Math.sqrt(d2) * 0.4F;
        if (d2 < 2.25) {
            var view = camera.forwardVector();
            double along = dx * view.x() + dy * view.y() + dz * view.z();
            if (along > 0) {
                double limit = icon() ? 0.92 : 0.97;
                double margin = limit - along * along / d2;
                if (margin <= 0) return;
                scale *= (float) Math.min(1, margin / (1 - limit));
            }
        }
        float size = quadSize;
        try {
            quadSize = size * scale;
            super.extract(state, camera, delta);
        } finally {
            quadSize = size;
        }
    }

    @Override
    protected int getLightCoords(float delta) {
        return LightCoordsUtil.FULL_BRIGHT;
    }

    @Override
    protected Layer getLayer() {
        return icon() ? Layer.TRANSLUCENT_ITEMS : Layer.TRANSLUCENT;
    }
}
