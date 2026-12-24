package com.vyran.mod;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.ArrayDeque;
import java.util.Deque;

/** VYRAN in-game: HUD modules, the Right Shift menu and the benchmark. */
public final class VyranMod implements ClientModInitializer {
    static final int ACCENT = 0xFFFFC72C;
    static final int PANEL = 0x99000000;
    private static KeyMapping menuKey;

    private final Deque<Long> leftClicks = new ArrayDeque<>();
    private final Deque<Long> rightClicks = new ArrayDeque<>();
    private boolean leftWasDown;
    private boolean rightWasDown;
    private boolean loadedMarked;

    @Override
    public void onInitializeClient() {
        VyranConfig.load(FabricLoader.getInstance().getConfigDir());
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("vyran", "vyran"));
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.vyran.menu", InputConstants.KEY_RSHIFT, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!loadedMarked) {
                // Tells the launcher this start worked (it turns downloaded mods off after a start that did not).
                loadedMarked = true;
                try {
                    java.nio.file.Files.writeString(FabricLoader.getInstance().getGameDir().resolve(".vyran-loaded"), "ok");
                } catch (java.io.IOException ignored) {
                }
                // Override window title: replace any pack branding with VYRAN.
                String ver = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft")
                        .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
                mc.getWindow().setTitle("VYRAN - Minecraft " + ver);
            }
            // Swap the vanilla title screen for VYRAN's (exact class only, so other mods' subclasses are left alone).
            if (mc.gui.screen() != null && mc.gui.screen().getClass() == net.minecraft.client.gui.screens.TitleScreen.class) {
                mc.gui.setScreen(new VyranTitleScreen());
            }
            while (menuKey.consumeClick()) {
                if (mc.gui.screen() == null) mc.gui.setScreen(new VyranMenuScreen());
            }
            NowPlaying.tick();
            if (VyranConfig.on("Toggle Sprint") && mc.player != null && mc.options.keyUp.isDown()
                    && !mc.player.isShiftKeyDown()) {
                mc.player.setSprinting(true);
            }
        });
        Benchmark.init();

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("vyran", "hud"), g -> drawHud(g));
    }

    private void drawHud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Font font = mc.font;
        long now = System.currentTimeMillis();
        boolean left = mc.options.keyAttack.isDown();
        boolean right = mc.options.keyUse.isDown();
        if (left && !leftWasDown) leftClicks.add(now);
        if (right && !rightWasDown) rightClicks.add(now);
        leftWasDown = left;
        rightWasDown = right;
        while (!leftClicks.isEmpty() && now - leftClicks.peekFirst() > 1000) leftClicks.pollFirst();
        while (!rightClicks.isEmpty() && now - rightClicks.peekFirst() > 1000) rightClicks.pollFirst();

        int y = 4;
        if (VyranConfig.on("FPS")) y = label(g, font, mc.getFps() + " FPS", y);
        if (VyranConfig.on("CPS")) y = label(g, font, leftClicks.size() + " | " + rightClicks.size() + " CPS", y);
        if (VyranConfig.on("Coordinates")) {
            y = label(g, font, String.format("%.0f %.0f %.0f", mc.player.getX(), mc.player.getY(), mc.player.getZ()), y);
        }
        if (VyranConfig.on("Keystrokes")) {
            int x = 4, s = 18, gap = 2;
            y += 2;
            key(g, font, "W", x + s + gap, y, s, s, mc.options.keyUp.isDown());
            key(g, font, "A", x, y + s + gap, s, s, mc.options.keyLeft.isDown());
            key(g, font, "S", x + s + gap, y + s + gap, s, s, mc.options.keyDown.isDown());
            key(g, font, "D", x + 2 * (s + gap), y + s + gap, s, s, mc.options.keyRight.isDown());
            int w = (3 * s + 2 * gap - gap) / 2;
            key(g, font, "LMB", x, y + 2 * (s + gap), w, s, left);
            key(g, font, "RMB", x + w + gap, y + 2 * (s + gap), w, s, right);
            key(g, font, "", x, y + 3 * (s + gap), 3 * s + 2 * gap, 8, mc.options.keyJump.isDown());
        }
        NowPlaying.draw(g, font, g.guiWidth());
        Benchmark.drawOverlay(g, font);
    }

    private static int label(GuiGraphicsExtractor g, Font font, String text, int y) {
        int w = font.width(text);
        g.fill(2, y - 2, 2 + w + 8, y + 10, PANEL);
        g.fill(2, y - 2, 4, y + 10, ACCENT);
        g.text(font, text, 7, y, 0xFFFFFFFF, false);
        return y + 14;
    }

    private static void key(GuiGraphicsExtractor g, Font font, String text, int x, int y, int w, int h, boolean down) {
        g.fill(x, y, x + w, y + h, down ? ACCENT : PANEL);
        if (!text.isEmpty()) {
            g.text(font, text, x + (w - font.width(text)) / 2, y + (h - 8) / 2, down ? 0xFF111111 : 0xFFFFFFFF, false);
        }
    }
}
