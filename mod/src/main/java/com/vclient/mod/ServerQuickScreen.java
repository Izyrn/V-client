package com.vclient.mod;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.ServerList;
import net.minecraft.text.Text;

/** Server List: your saved servers, joinable from in game (you leave the current server first). */
public final class ServerQuickScreen extends Screen {
    private static final int MAX = 9;
    private int saved;

    public ServerQuickScreen() {
        super(Text.literal("Server List"));
    }

    @Override
    protected void init() {
        ServerList list = new ServerList(client);
        list.loadFile();
        saved = list.size();
        int left = width / 2 - 110;
        int top = height / 2 - 100;
        int shown = Math.min(MAX, saved);
        for (int i = 0; i < shown; i++) {
            ServerInfo info = list.get(i);
            addDrawableChild(ButtonWidget.builder(Text.literal(info.name), button -> join(info))
                    .dimensions(left, top + 24 + i * 22, 220, 20).build());
        }
        addDrawableChild(ButtonWidget.builder(Text.literal("Close"), button -> close())
                .dimensions(left, top + 30 + Math.max(1, shown) * 22, 220, 20).build());
    }

    private void join(ServerInfo info) {
        client.disconnect(new TitleScreen(), false);
        ConnectScreen.connect(new TitleScreen(), client, ServerAddress.parse(info.address), info, false, null);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, "Server List", width / 2, height / 2 - 96, Hud.ACCENT);
        if (saved == 0) {
            context.drawCenteredTextWithShadow(textRenderer, "No saved servers. Add some in Multiplayer.", width / 2,
                    height / 2 - 70, Hud.MUTED);
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
