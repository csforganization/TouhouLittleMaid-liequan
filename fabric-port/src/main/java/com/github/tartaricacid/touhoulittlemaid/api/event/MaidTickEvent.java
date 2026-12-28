package com.github.tartaricacid.touhoulittlemaid.api.event;

import cn.sh1rocu.touhoulittlemaid.api.event.CancellableEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;

import static cn.sh1rocu.touhoulittlemaid.TouhouLittleMaidFabric.*;

public class MaidTickEvent extends CancellableEvent {
    private final EntityMaid maid;

    public MaidTickEvent(EntityMaid maid) {
        this.maid = maid;
    }

    public EntityMaid getMaid() {
        return maid;
    }

    private static final Callback EMPTY = event -> {};
    public static final Event<Callback> CALLBACK = EventFactory.createWithPhases(Callback.class,
            callbacks -> callbacks.length == 0 ? EMPTY : event -> {
                for (Callback callback : callbacks) callback.post(event);
            }, HIGHEST, HIGH, Event.DEFAULT_PHASE, LOW, LOWEST);

    public static boolean isTickCanceled(EntityMaid maid) {
        Callback listeners = CALLBACK.invoker();
        if (listeners == EMPTY) return false;
        MaidTickEvent event = new MaidTickEvent(maid);
        listeners.post(event);
        return event.isCanceled();
    }

    public interface Callback {
        void post(MaidTickEvent event);
    }
}
