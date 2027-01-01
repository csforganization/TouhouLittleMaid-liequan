package cn.sh1rocu.touhoulittlemaid;

import com.github.tartaricacid.touhoulittlemaid.game.HanetsukiGame;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyMigration;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BoardMatch;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import cn.sh1rocu.touhoulittlemaid.api.event.*;
import cn.sh1rocu.touhoulittlemaid.api.extension.IBedBlock;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.event.InteractMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDamageEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDeathEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidFavorabilityLevelChangeEvent;
import com.github.tartaricacid.touhoulittlemaid.config.CommonConfig;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.debug.event.DebugStickClickEvent;
import com.github.tartaricacid.touhoulittlemaid.debug.target.DebugMaidManager;
import com.github.tartaricacid.touhoulittlemaid.debug.target.SendMaidDebugDataEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStealEdibleMoveBlockTask;
import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.RandomEmoji;
import com.github.tartaricacid.touhoulittlemaid.event.*;
import com.github.tartaricacid.touhoulittlemaid.event.maid.*;
import com.github.tartaricacid.touhoulittlemaid.init.registry.*;
import com.github.tartaricacid.touhoulittlemaid.network.message.SyncMaidRangesPackage;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import fuzs.forgeconfigapiport.fabric.api.v5.ConfigRegistry;
import fuzs.forgeconfigapiport.fabric.api.v5.ModConfigEvents;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.util.EventResult;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.neoforged.fml.config.ModConfig;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;

public class TouhouLittleMaidFabric implements ModInitializer {
    public static final Identifier HIGHEST = Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "event_highest_priority");
    public static final Identifier HIGH = Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "event_high_priority");
    // NORMAL用Fabric的DEFAULT
    // public static final Identifier NORMAL = Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "event_normal_priority");
    public static final Identifier LOW = Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "event_low_priority");
    public static final Identifier LOWEST = Identifier.fromNamespaceAndPath(TouhouLittleMaid.MOD_ID, "event_lowest_priority");

    @Nullable
    private static volatile WeakReference<MinecraftServer> server;

    @Nullable
    public static MinecraftServer getServer() {
        if (server == null) {
            return null;
        }
        return server.get();
    }

    @Override
    public void onInitialize() {
        // AI模块初始化较快，需要最优先加载config，否则ConfigProxySelector的config字段可能为null
        registerConfiguration();
        CommonRegistry.onSetupEvent();
        TouhouLittleMaid.commonSetup();
        CompatRegistry.onEnqueue();
        DatapackRegistry.onAddReloadListenerEvent();
        DatapackSyncEvent.onDatapackSyncEvent();

        subscribeEvents();
        subscribeDebugEvents();
    }

    private static void registerConfiguration() {
        ConfigRegistry.INSTANCE.register(TouhouLittleMaid.FABRIC_ID, ModConfig.Type.COMMON, CommonConfig.init());
        ConfigRegistry.INSTANCE.register(TouhouLittleMaid.FABRIC_ID, ModConfig.Type.SERVER, ServerConfig.init());
    }

    private void subscribeEvents() {
        ItemChefHat.init();
        MaidAutomation.init();
        BoardMatch.init();
        HanetsukiGame.init();
        ServerLifecycleEvents.SERVER_STARTING.register((server) -> TouhouLittleMaidFabric.server = new WeakReference<>(server));
        ServerLifecycleEvents.SERVER_STARTED.register(LegacyMigration::verifyStarted);
        ServerLifecycleEvents.SERVER_STARTED.register(EnterServerEvent::onPowerLimitChanged);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> MaidBackupsManager.awaitPendingBackups());
        ModConfigEvents.loading(TouhouLittleMaid.FABRIC_ID).register(ServerConfig::onLoading);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> SyncMaidRangesPackage.configured().send(handler.player));
        ModConfigEvents.reloading(TouhouLittleMaid.FABRIC_ID).register(config -> {
            MinecraftServer current = getServer();
            if (current == null || !current.isRunning()) return;
            if (config.getType() == ModConfig.Type.SERVER) {
                current.execute(() -> EnterServerEvent.onPowerLimitChanged(current));
            } else if (config.getType() == ModConfig.Type.COMMON) {
                current.execute(() -> current.getPlayerList().getPlayers().forEach(SyncMaidRangesPackage.configured()::send));
            }
        });

        // 女仆床使用原版 OCCUPIED 属性，入睡和离床由 Fabric 按实际状态写回。
        EntitySleepEvents.MODIFY_SLEEPING_DIRECTION.register((entity, sleepingPos, direction) -> {
            var bedState = entity.level().getBlockState(sleepingPos);
            if (bedState.getBlock() instanceof IBedBlock bedBlock && bedBlock.tlm$isBed(bedState, entity.level(), sleepingPos, entity)) {
                return bedState.getValue(HorizontalDirectionalBlock.FACING);
            }
            return direction;
        });
        EntitySleepEvents.ALLOW_BED.register((entity, sleepingPos, bedState, vanillaResult) -> {
            if (bedState.getBlock() instanceof IBedBlock bedBlock && bedBlock.tlm$isBed(bedState, entity.level(), sleepingPos, entity)) {
                return EventResult.ALLOW;
            }
            return EventResult.PASS;
        });
        EntityDeathEvent.onEntityDeath();
        EntityDeathEvent.onPlayerCloned();
        PotentialSpawnsEvent.CALLBACK.register(MobSpawnInfoRegistry.ADD_FAIRY);
        UseItemCallback.EVENT.register(CancelSaddleMaidEvent::onItemRightClick);
        UseEntityCallback.EVENT.register(CopyEntityIdEvent::copyEntityId);
        UseEntityCallback.EVENT.register(InstallChairEvent::onPlayerEntityInteract);
        ServerPlayerEvents.JOIN.register(EnterServerEvent::onAttachCapabilityEvent);
        ProjectileImpactEvent.CALLBACK.register(EntityHurtEvent::onArrowImpact);
        ServerEntityEvents.ENTITY_LOAD.register(EntityJoinWorldEvent::onCreeperJoinWorld);
        ServerEntityEvents.ENTITY_LOAD.register(EntityJoinWorldEvent::onAnimalJoinWorld);
        ModConfigEvents.loading(TouhouLittleMaid.FABRIC_ID).register(MaidMealRegConfigEvent::onEvent);
        EntityTrackingEvents.START_TRACKING.register(MaidTrackEvent::onTrackingPlayer);
        InteractMaidEvent.CALLBACK.register(ApplyGoldenAppleEvent::onInteractMaid);
        InteractMaidEvent.CALLBACK.register(ApplyPotionEffectEvent::onInteractMaid);
        InteractMaidEvent.CALLBACK.register(LOW, DismountMaidEvent::onInteract);
        InteractMaidEvent.CALLBACK.register(GetExpBottleEvent::onInteract);
        InteractMaidEvent.CALLBACK.register(HandleBackpackEvent::onInteractMaid);
        InteractMaidEvent.CALLBACK.register(MaidAreaClickEvent::onInteract);
        MaidDeathEvent.CALLBACK.register(MaidDeathFavorability::onDeath);
        FarmlandTrampleEvent.CALLBACK.register(MaidFarmlandTrample::onFarmlandTrample);
        EntityMountEvent.CALLBACK.register(MaidMountEvent::onMaidMount);
        LivingEntityUseItemFinishEvent.CALLBACK.register(MaidMealRemainder::onFinish);
        InteractMaidEvent.CALLBACK.register(SaddleMaidEvent::onInteract);
        ServerPlayerEvents.AFTER_RESPAWN.register(SaddleMaidEvent::afterRespawn);
        ServerPlayerEvents.LEAVE.register(SaddleMaidEvent::releaseCredits);
        InteractMaidEvent.CALLBACK.register(SlabClickEvent::onInteract);
        InteractMaidEvent.CALLBACK.register(LOWEST, SwitchSittingEvent::onInteractMaid);
        InteractMaidEvent.CALLBACK.register(UseFavorabilityToolEvent::onInteract);
        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER) {
            InteractMaidEvent.CALLBACK.register(UseNameTagEvent::onInteractServer);
        }

        MaidDamageEvent.CALLBACK.register(LOWEST, RandomEmoji::addHurtChatText);

        MaidFavorabilityLevelChangeEvent.CALLBACK.register(MaidDropBaubleEvent::onFavorabilityLevelChange);
    }

    private static void subscribeDebugEvents() {
        InteractMaidEvent.CALLBACK.register(DebugStickClickEvent::onInteract);
        PlayerTickEvent.END.register(SendMaidDebugDataEvent::onPlayerTick);
        ServerPlayerEvents.LEAVE.register(DebugMaidManager::removePlayer);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            DebugMaidManager.clearSubscriptions();
            TouhouLittleMaid.DEBUG = FabricLoader.getInstance().isDevelopmentEnvironment();
            MaidStealEdibleMoveBlockTask.DEBUG = false;
        });
    }
}
