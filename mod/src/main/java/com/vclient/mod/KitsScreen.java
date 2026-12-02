package com.vclient.mod;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.List;

/** Client Kits: save how your inventory is laid out, then re-sort it back with one click. */
public final class KitsScreen extends Screen {
    private static final int KITS = 3;

    public KitsScreen() {
        super(Text.literal("Client Kits"));
    }

    @Override
    protected void init() {
        clearChildren();
        int left = width / 2 - 140;
        int top = height / 2 - 60;
        for (int kit = 1; kit <= KITS; kit++) {
            int number = kit;
            int y = top + (kit - 1) * 30;
            addDrawableChild(ButtonWidget.builder(Text.literal("Save kit " + kit), button -> {
                Essentials.saveKit(client, number);
                init();
            }).dimensions(left + 120, y, 80, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Apply"), button -> {
                Essentials.loadKit(client, number);
                close();
            }).dimensions(left + 204, y, 76, 20).build()).active = Essentials.hasKit(kit);
        }
        addDrawableChild(ButtonWidget.builder(Text.literal("Close"), button -> close())
                .dimensions(left + 120, top + KITS * 30, 160, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int left = width / 2 - 140;
        int top = height / 2 - 60;
        context.drawCenteredTextWithShadow(textRenderer, "Client Kits", width / 2, top - 30, Hud.ACCENT);
        context.drawCenteredTextWithShadow(textRenderer, "Save your inventory layout, apply it to re-sort later",
                width / 2, top - 18, Hud.MUTED);
        for (int kit = 1; kit <= KITS; kit++) {
            List<String> items = Essentials.kitPreview(kit);
            String summary = items.isEmpty() ? "empty" : textRenderer.trimToWidth(String.join(", ", items), 110);
            context.drawText(textRenderer, "Kit " + kit, left, top + (kit - 1) * 30 + 2, Hud.TEXT, true);
            context.drawText(textRenderer, summary, left, top + (kit - 1) * 30 + 12, Hud.MUTED, false);
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
