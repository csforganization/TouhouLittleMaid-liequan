package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.data.GameData;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import it.unimi.dsi.fastutil.objects.Object2IntArrayMap;
import net.minecraft.world.phys.Vec3;

import java.util.Map;

/**
 * 女仆游戏相关内容，主要维护管理下棋相关的数据
 */
@MaidManagerDef(alias = "gameManager", exposeView = true)
public class MaidGameManager {
    private static final String GOMOKU = "Gomoku";
    private static final byte NONE = 0, WIN = 1, LOSE = 2;
    // 原版玩家在普通平地持续前冲的稳态速度（格/刻），包含前向输入、疾跑和地面摩擦。
    private static final double SPRINT = 0.1 * 1.3 * 0.98 / (1.0 - 0.6 * 0.91);

    private final EntityMaid maid;
    // 拾回主人扔来的球也要临时让出跟随路线，但只有需要对战的这一刻才限速。
    private boolean onCourt;
    private int matchTick = Integer.MIN_VALUE;
    private boolean waitingForServe;

    public void setWaitingForServe(boolean waitingForServe) {
        this.waitingForServe = waitingForServe;
    }

    public boolean isWaitingForServe() {
        return waitingForServe;
    }

    public void setOnCourt(boolean onCourt) {
        this.onCourt = onCourt;
        if (!onCourt) matchTick = Integer.MIN_VALUE;
    }

    public void markHanetsukiMatch() {
        matchTick = maid.tickCount;
    }

    public boolean isOnCourt() {
        return onCourt;
    }

    Vec3 limitCourtMovement(Vec3 movement) {
        if (matchTick != maid.tickCount || !ServerConfig.HANETSUKI_FAIR.get()) return movement;
        double horizontal = movement.horizontalDistanceSqr();
        if (horizontal <= SPRINT * SPRINT || !HanetsukiGame.ready(maid)) return movement;
        double scale = SPRINT / Math.sqrt(horizontal);
        return new Vec3(movement.x * scale, movement.y, movement.z * scale);
    }

    public MaidGameManager(EntityMaid maid) {
        this.maid = maid;
    }

    public Object2IntArrayMap<String> getWinCounts() {
        return maid.getAttachedOrCreate(InitDataAttachment.GAME).winCounts();
    }

    public void setWinCounts(Map<String, Integer> stringIntegerMap) {
        GameData gameData = maid.getAttachedOrCreate(InitDataAttachment.GAME).withWinCounts(stringIntegerMap);
        maid.setAttached(InitDataAttachment.GAME, gameData);
    }

    private byte getGameStatue() {
        return maid.getAttachedOrCreate(InitDataAttachment.GAME).gameStatue();
    }

    private void setGameStatue(byte gameStatue) {
        GameData gameData = maid.getAttachedOrCreate(InitDataAttachment.GAME).withGameStatue(gameStatue);
        maid.setAttached(InitDataAttachment.GAME, gameData);
    }

    public int getGomokuWinCount() {
        return getWinCounts().getOrDefault(GOMOKU, 0);
    }

    public void increaseGomokuWinCount() {
        GameData next = maid.getAttachedOrCreate(InitDataAttachment.GAME).withIncreasedWinCount(GOMOKU);
        maid.setAttached(InitDataAttachment.GAME, next);
    }

    public boolean isWin() {
        return this.getGameStatue() == WIN;
    }

    public boolean isLost() {
        return this.getGameStatue() == LOSE;
    }

    public void markStatue(boolean isWin) {
        this.setGameStatue(isWin ? WIN : LOSE);
        if (isWin) {
            maid.playSound(InitSounds.GAME_WIN, 1, 1);
        } else {
            maid.playSound(InitSounds.GAME_LOST, 1, 1);
        }
    }

    public void resetStatue() {
        this.setGameStatue(NONE);
    }

    void tick() {
        if (!(this.maid.getVehicle() instanceof EntitySit) && getGameStatue() != NONE) {
            resetStatue();
        }
    }

    public interface View {
        MaidGameManager getGameManager();
    }
}
