package com.vyran.mod;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Function;

/**
 * Opens the replay list of Flashback (by Moulberry), when the player has it installed. Flashback is optional and
 * only reached by reflection, so a missing or changed Flashback can never stop VYRAN from loading.
 *
 * <p>Poly+ creates this class by name from the "polyplus:menu" entry in fabric.mod.json, so it has to stay public
 * with a public no-argument constructor.
 */
public final class ReplayEditor implements Function<Screen, Screen> {
    static final String LABEL = "Replay Editor";
    private static final String MOD_ID = "flashback";
    private static final String MAIN = "com.moulberry.flashback.Flashback";
    private static final String SELECT_SCREEN = "com.moulberry.flashback.screen.select_replay.SelectReplayScreen";
    private static final String UNSUPPORTED = "This version of Flashback doesn't work with VYRAN's Replay Editor button.";

    public ReplayEditor() {}

    /** Why the replay list can't be opened, or null when it can. */
    static String problem() {
        if (!FabricLoader.getInstance().isModLoaded(MOD_ID)) {
            return "Needs the Flashback mod, which isn't installed for this Minecraft version.";
        }
        try {
            Class.forName(SELECT_SCREEN).asSubclass(Screen.class).getConstructor(Screen.class);
            // The same check Flashback's own title screen button makes.
            Object mods = Class.forName(MAIN).getMethod("getReplayIncompatibleMods").invoke(null);
            if (mods instanceof List<?> list && !list.isEmpty()) {
                return "Flashback can't open replays with these mods: " + String.join(", ", list.stream().map(String::valueOf).toList());
            }
            return null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            System.err.println("[VYRAN] Flashback is installed but not usable: " + e);
            return UNSUPPORTED;
        }
    }

    /** Flashback's replay list, or a short notice when it is unavailable. Both go back to {@code parent}. */
    @Override
    public Screen apply(Screen parent) {
        String problem = problem();
        if (problem == null) {
            try {
                return Class.forName(SELECT_SCREEN).asSubclass(Screen.class).getConstructor(Screen.class).newInstance(parent);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                System.err.println("[VYRAN] Could not open Flashback's replay list: " + e);
                problem = UNSUPPORTED;
            }
        }
        return new AlertScreen(() -> Minecraft.getInstance().gui.setScreen(parent),
                Component.literal(LABEL), Component.literal(problem));
    }

    static void open(Screen parent) {
        Minecraft.getInstance().gui.setScreen(new ReplayEditor().apply(parent));
    }

    /** Greys the button out, with the reason as its tooltip, when Flashback can't be used. */
    static <T extends AbstractWidget> T guard(T button) {
        String problem = problem();
        if (problem != null) {
            button.active = false;
            button.setTooltip(Tooltip.create(Component.literal(problem)));
        }
        return button;
    }
}
