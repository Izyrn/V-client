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
        DohDns.install();
        VyranConfig.load(FabricLoader.getInstance().getConfigDir());
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("vyran", "vyran"));
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.vyran.menu", InputConstants.KEY_RSHIFT, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!loadedMarked) {
                loadedMarked = true;
                try {
                    java.nio.file.Files.writeString(FabricLoader.getInstance().getGameDir().resolve(".vyran-loaded"), "ok");
                } catch (java.io.IOException ignored) {
                }
                String ver = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft")
                        .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
                mc.getWindow().setTitle("VYRAN - Minecraft " + ver);
                patchPolyPlusBranding();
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

    private static final String VYRAN_SVG =
            "<svg width=\"64\" height=\"19\" viewBox=\"0 0 64 19\" fill=\"none\" xmlns=\"http://www.w3.org/2000/svg\">\n" +
            "<path d=\"M4.59 14.50L-0.02 1.61L2.81 1.61L6.08 11.16L9.23 1.61L11.98 1.61L7.38 14.50L4.59 14.50Z" +
            "M16.69 14.50L16.69 9.08L11.97 1.61L15.04 1.61L18.07 6.72L21.04 1.61L24.04 1.61L19.29 9.09L19.29 14.50L16.69 14.50Z" +
            "M25.32 14.50L25.32 1.61L30.81 1.61Q32.87 1.61 33.81 1.97Q34.75 2.31 35.31 3.20Q35.87 4.08 35.87 5.23Q35.87 6.67 35.01 7.63Q34.17 8.56 32.46 8.81Q33.31 9.31 33.86 9.91Q34.40 10.48 35.34 11.98L36.92 14.50L33.81 14.50L31.92 11.70Q30.92 10.19 30.54 9.80Q30.18 9.41 29.76 9.27Q29.36 9.13 28.46 9.13L27.93 9.13L27.93 14.50L25.32 14.50Z" +
            "M27.93 7.06L29.86 7.06Q31.73 7.06 32.20 6.91Q32.67 6.75 32.92 6.36Q33.18 5.97 33.18 5.39Q33.18 4.75 32.84 4.34Q32.50 3.94 31.86 3.84Q31.54 3.80 29.96 3.80L27.93 3.80L27.93 7.06Z" +
            "M49.93 14.50L47.10 14.50L45.98 11.58L40.84 11.58L39.78 14.50L37.01 14.50L42.03 1.61L44.78 1.61L49.93 14.50Z" +
            "M45.15 9.41L43.37 4.63L41.64 9.41L45.15 9.41Z" +
            "M51.35 14.50L51.35 1.61L53.88 1.61L59.15 10.22L59.15 1.61L61.57 1.61L61.57 14.50L58.96 14.50L53.76 6.09L53.76 14.50L51.35 14.50Z\" fill=\"#1878F1\"/>\n" +
            "</svg>";

    @SuppressWarnings("removal")
    private static void patchPolyPlusBranding() {
        try {
            java.lang.reflect.Field theUnsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) theUnsafe.get(null);

            Class<?> watermark = Class.forName("org.polyfrost.polyplus.client.gui.ClientWatermark");
            putField(unsafe, watermark, "WORDMARK", VYRAN_SVG);
            putFloatField(unsafe, watermark, "WORDMARK_WIDTH", 64.0f);
        } catch (Exception ignored) {}

        try {
            java.nio.file.Path cfg = FabricLoader.getInstance().getGameDir().resolve("config/polyplus.json");
            if (java.nio.file.Files.isRegularFile(cfg)) {
                String json = java.nio.file.Files.readString(cfg);
                json = json.replace("\"oneClientWindowTitle\": true", "\"oneClientWindowTitle\": false");
                json = json.replace("\"watermarkEnabled\": false", "\"watermarkEnabled\": true");
                java.nio.file.Files.writeString(cfg, json);
            }
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("removal")
    private static void putField(sun.misc.Unsafe unsafe, Class<?> cls, String name, Object value) {
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            unsafe.putObject(cls, unsafe.staticFieldOffset(f), value);
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("removal")
    private static void putFloatField(sun.misc.Unsafe unsafe, Class<?> cls, String name, float value) {
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            unsafe.putFloat(cls, unsafe.staticFieldOffset(f), value);
        } catch (Exception ignored) {}
    }
}
