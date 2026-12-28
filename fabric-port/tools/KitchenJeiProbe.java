package dev.liequan.smoke;

import net.minecraft.client.Minecraft;

/** One command queue for the bell, recipe browser and equipment checks. */
public final class KitchenJeiProbe extends SettingsProbe {
    @Override
    protected boolean extraCommand(Minecraft mc, String[] args) {
        if (args[0].equals("ALTAR")) return JeiTransferProbe.openAltar(mc, args[1]);
        return super.extraCommand(mc, args);
    }
}
