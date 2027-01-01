package com.vyran.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

/** A flat dark VYRAN button: rounded corners, a thin border that turns yellow on hover, optional accent fill and icon. */
public class VyranButton extends AbstractButton {
    public interface Icon {
        void draw(GuiGraphicsExtractor g, int x, int y, int color);
    }

    private final Runnable action;
    private final boolean accent;
    private final Icon icon;

    public VyranButton(int x, int y, int w, int h, String label, Icon icon, boolean accent, Runnable action) {
        super(x, y, w, h, Component.literal(label));
        this.action = action;
        this.accent = accent;
        this.icon = icon;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        action.run();
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor g) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hover = isHovered() || isFocused();
        if (!active) hover = false;
        int fill = accent ? (hover ? 0xFFFFD453 : VyranMod.ACCENT) : (hover ? 0xE0242424 : 0xC8141414);
        int border = accent ? 0 : (hover ? VyranMod.ACCENT : 0x50FFFFFF);
        int text = accent ? 0xFF111111 : active ? 0xFFFFFFFF : 0xFF777777;
        rounded(g, x, y, w, h, fill, border);

        String label = getMessage().getString();
        var font = Minecraft.getInstance().font;
        int textW = font.width(label);
        int iconW = icon == null ? 0 : (label.isEmpty() ? 9 : 13);
        int start = x + (w - textW - iconW) / 2;
        if (icon != null) icon.draw(g, start, y + (h - 9) / 2, text);
        if (!label.isEmpty()) g.text(font, label, start + iconW, y + (h - 8) / 2, text, false);
    }

    /** Filled rectangle with 1px-cut corners and an optional 1px border. */
    static void rounded(GuiGraphicsExtractor g, int x, int y, int w, int h, int fill, int border) {
        g.fill(x + 1, y, x + w - 1, y + h, fill);
        g.fill(x, y + 1, x + 1, y + h - 1, fill);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, fill);
        if (border != 0) {
            g.fill(x + 1, y, x + w - 1, y + 1, border);
            g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
            g.fill(x, y + 1, x + 1, y + h - 1, border);
            g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }

    // Small pixel icons (9x9), drawn with fills so no textures are needed.
    static final Icon PERSON = (g, x, y, c) -> { g.fill(x + 3, y, x + 6, y + 3, c); g.fill(x + 1, y + 4, x + 8, y + 9, c); };
    static final Icon GLOBE = (g, x, y, c) -> {
        g.fill(x + 2, y, x + 7, y + 1, c); g.fill(x + 2, y + 8, x + 7, y + 9, c);
        g.fill(x, y + 2, x + 1, y + 7, c); g.fill(x + 8, y + 2, x + 9, y + 7, c);
        g.fill(x + 1, y + 1, x + 2, y + 2, c); g.fill(x + 7, y + 1, x + 8, y + 2, c);
        g.fill(x + 1, y + 7, x + 2, y + 8, c); g.fill(x + 7, y + 7, x + 8, y + 8, c);
        g.fill(x + 4, y, x + 5, y + 9, c); g.fill(x, y + 4, x + 9, y + 5, c);
    };
    static final Icon WINDOW = (g, x, y, c) -> {
        g.fill(x, y + 1, x + 9, y + 3, c); g.fill(x, y + 3, x + 1, y + 8, c); g.fill(x + 8, y + 3, x + 9, y + 8, c);
        g.fill(x, y + 7, x + 9, y + 8, c);
    };
    static final Icon GRID = (g, x, y, c) -> {
        g.fill(x, y, x + 4, y + 4, c); g.fill(x + 5, y, x + 9, y + 4, c);
        g.fill(x, y + 5, x + 4, y + 9, c); g.fill(x + 5, y + 5, x + 9, y + 9, c);
    };
    static final Icon GEAR = (g, x, y, c) -> {
        g.fill(x + 2, y + 2, x + 7, y + 7, c); g.fill(x + 4, y, x + 5, y + 9, c); g.fill(x, y + 4, x + 9, y + 5, c);
        g.fill(x + 1, y + 1, x + 2, y + 2, c); g.fill(x + 7, y + 1, x + 8, y + 2, c);
        g.fill(x + 1, y + 7, x + 2, y + 8, c); g.fill(x + 7, y + 7, x + 8, y + 8, c);
    };
    static final Icon POWER = (g, x, y, c) -> {
        g.fill(x + 4, y, x + 5, y + 4, c);
        g.fill(x + 1, y + 2, x + 2, y + 7, c); g.fill(x + 7, y + 2, x + 8, y + 7, c);
        g.fill(x + 2, y + 7, x + 7, y + 8, c); g.fill(x + 2, y + 1, x + 3, y + 2, c); g.fill(x + 6, y + 1, x + 7, y + 2, c);
    };
    static final Icon PICTURE = (g, x, y, c) -> {
        g.fill(x, y + 1, x + 9, y + 2, c); g.fill(x, y + 7, x + 9, y + 8, c);
        g.fill(x, y + 1, x + 1, y + 8, c); g.fill(x + 8, y + 1, x + 9, y + 8, c);
        g.fill(x + 2, y + 5, x + 4, y + 7, c); g.fill(x + 4, y + 4, x + 7, y + 7, c);
    };
    static final Icon FOLDER = (g, x, y, c) -> { g.fill(x, y + 1, x + 4, y + 2, c); g.fill(x, y + 2, x + 9, y + 8, c); };
    static final Icon FILM = (g, x, y, c) -> {
        g.fill(x, y + 1, x + 9, y + 2, c); g.fill(x, y + 7, x + 9, y + 8, c); g.fill(x, y + 4, x + 2, y + 5, c); g.fill(x + 7, y + 4, x + 9, y + 5, c);
        g.fill(x, y + 2, x + 1, y + 7, c); g.fill(x + 2, y + 2, x + 3, y + 7, c); g.fill(x + 6, y + 2, x + 7, y + 7, c); g.fill(x + 8, y + 2, x + 9, y + 7, c);
    };
    static final Icon PLAY = (g, x, y, c) -> {
        for (int i = 0; i < 4; i++) g.fill(x + 2 + i, y + 1 + i, x + 3 + i, y + 8 - i, c);
    };
}
