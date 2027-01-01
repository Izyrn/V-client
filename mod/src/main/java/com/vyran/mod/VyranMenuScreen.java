package com.vyran.mod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The Right Shift menu: one switch per module. */
public final class VyranMenuScreen extends Screen {
    private static final int W = 220;

    private final Screen parent;

    public VyranMenuScreen() {
        this(null);
    }

    /** {@code parent} is the screen to go back to (the title screen), or null in game. */
    public VyranMenuScreen(Screen parent) {
        super(Component.literal("VYRAN"));
        this.parent = parent;
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    protected void init() {
        int x = (width - W) / 2;
        int y = height / 2 - (VyranConfig.MODULES.size() * 24) / 2 + 10;
        for (String module : VyranConfig.MODULES.keySet()) {
            addRenderableWidget(Button.builder(label(module), b -> {
                VyranConfig.toggle(module);
                b.setMessage(label(module));
            }).bounds(x + 10, y, W - 20, 20).build());
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.literal("§eMods & Resource Packs..."),
                b -> minecraft.gui.setScreen(new ContentBrowserScreen(this))).bounds(x + 10, y + 6, W - 20, 20).build());
        int half = (W - 24) / 2;
        addRenderableWidget(ReplayEditor.guard(Button.builder(Component.literal(ReplayEditor.LABEL), b -> ReplayEditor.open(this))
                .bounds(x + 10, y + 30, half, 20).build()));
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(x + 14 + half, y + 30, half, 20).build());
    }

    private static Component label(String module) {
        return Component.literal(module + ": " + (VyranConfig.on(module) ? "§eON" : "§7OFF"));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int x = (width - W) / 2;
        int top = height / 2 - (VyranConfig.MODULES.size() * 24) / 2 - 26;
        int bottom = top + 36 + VyranConfig.MODULES.size() * 24 + 58;
        g.fill(0, 0, width, height, 0x88000000);
        g.fill(x, top, x + W, bottom, 0xEE0A0A0A);
        g.fill(x, top, x + W, top + 3, VyranMod.ACCENT);
        g.text(font, "VYRAN", x + 10, top + 12, VyranMod.ACCENT, false);
        g.text(font, "Right Shift", x + W - 10 - font.width("Right Shift"), top + 12, 0xFF888888, false);
        super.extractRenderState(g);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
