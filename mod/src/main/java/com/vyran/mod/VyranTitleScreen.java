package com.vyran.mod;

import com.mojang.realmsclient.RealmsMainScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.ArrayList;
import java.util.List;

/**
 * VYRAN's title screen: account and skin on the left, logo and main buttons in the middle,
 * Quick Play (the first servers from your multiplayer list, with live player counts) on the right.
 *
 * <p>It is a TitleScreen so that mods which look for one keep working: Flashback only shows its "save replay" and
 * "recover recording" prompts over a TitleScreen. Nothing of the vanilla title screen itself is drawn.
 */
public final class VyranTitleScreen extends TitleScreen {
    private static final int BUTTON_W = 200;
    private static final int BUTTON_H = 20;
    private static final int SERVER_W = 150;

    private final ServerStatusPinger pinger = new ServerStatusPinger();
    private final List<ServerData> servers = new ArrayList<>();
    private final List<VyranButton> cornerButtons = new ArrayList<>();
    private PlayerSkin skin;
    private long opened;

    @Override
    public Component getTitle() {
        return Component.literal("VYRAN");
    }

    @Override
    protected void init() {
        if (opened == 0) opened = System.currentTimeMillis();
        loadSkin();

        int cx = width / 2;
        int top = height / 2 - 18;
        int x = cx - BUTTON_W / 2;
        addRenderableWidget(new VyranButton(x, top, BUTTON_W, BUTTON_H, "Singleplayer", VyranButton.PERSON, false,
                () -> minecraft.gui.setScreen(new SelectWorldScreen(this))));
        addRenderableWidget(new VyranButton(x, top + 24, BUTTON_W, BUTTON_H, "Multiplayer", VyranButton.GLOBE, false,
                () -> minecraft.gui.setScreen(new JoinMultiplayerScreen(this))));
        addRenderableWidget(new VyranButton(x, top + 48, BUTTON_W, BUTTON_H, "Minecraft Realms", VyranButton.WINDOW, false,
                () -> minecraft.gui.setScreen(new RealmsMainScreen(this))));
        int half = (BUTTON_W - 4) / 2;
        addRenderableWidget(new VyranButton(x, top + 72, half, BUTTON_H, "VYRAN Menu", VyranButton.GRID, true,
                () -> minecraft.gui.setScreen(new VyranMenuScreen(this))));
        addRenderableWidget(ReplayEditor.guard(new VyranButton(x + half + 4, top + 72, half, BUTTON_H, ReplayEditor.LABEL,
                VyranButton.FILM, false, () -> ReplayEditor.open(this))));

        int bottom = top + 106;
        addRenderableWidget(new VyranButton(x, bottom, half, BUTTON_H, "Options", VyranButton.GEAR, false,
                () -> minecraft.gui.setScreen(new OptionsScreen(this, minecraft.options))));
        addRenderableWidget(new VyranButton(x + half + 4, bottom, half, BUTTON_H, "Quit Game", VyranButton.POWER, false,
                () -> minecraft.stop()));

        // Top right: screenshots folder and mods folder.
        cornerButtons.clear();
        cornerButtons.add(addRenderableWidget(new VyranButton(width - 26, 8, 20, 20, "", VyranButton.PICTURE, false,
                () -> openFolder("screenshots"))));
        cornerButtons.add(addRenderableWidget(new VyranButton(width - 50, 8, 20, 20, "", VyranButton.FOLDER, false,
                () -> openFolder("mods"))));

        initQuickPlay();
    }

    private void initQuickPlay() {
        pinger.removeAll();
        servers.clear();
        ServerList list = new ServerList(minecraft);
        list.load();
        for (int i = 0; i < list.size() && servers.size() < 3; i++) servers.add(list.get(i));
        int sx = width - SERVER_W - 10;
        int sy = height / 2 - 18;
        if (width < 520) return; // not enough room beside the buttons
        addRenderableWidget(new VyranButton(sx, sy, SERVER_W, 16, "Quick Play", VyranButton.PLAY, false,
                () -> minecraft.gui.setScreen(new JoinMultiplayerScreen(this))));
        for (int i = 0; i < servers.size(); i++) {
            ServerData server = servers.get(i);
            addRenderableWidget(new VyranButton(sx, sy + 20 + i * 30, SERVER_W, 26, "", null, false, () ->
                    ConnectScreen.startConnecting(this, minecraft, ServerAddress.parseString(server.ip), server, false, null)));
            try {
                pinger.pingServer(server, () -> {}, () -> {}, EventLoopGroupHolder.remote(minecraft.options.useNativeTransport()));
            } catch (Exception e) {
                server.status = Component.literal("offline");
            }
        }
    }

    private void loadSkin() {
        var profile = minecraft.getGameProfile();
        skin = DefaultPlayerSkin.get(profile);
        minecraft.getSkinManager().get(profile).thenAccept(found -> found.ifPresent(s -> skin = s));
    }

    private void openFolder(String name) {
        java.io.File dir = new java.io.File(minecraft.gameDirectory, name);
        dir.mkdirs();
        try {
            String os = System.getProperty("os.name").toLowerCase();
            String[] cmd = os.contains("win") ? new String[]{"explorer.exe", dir.getAbsolutePath()}
                    : os.contains("mac") ? new String[]{"open", dir.getAbsolutePath()} : new String[]{"xdg-open", dir.getAbsolutePath()};
            new ProcessBuilder(cmd).start();
        } catch (java.io.IOException ignored) {
        }
    }

    @Override
    public void tick() {
        pinger.tick();
        makeRoomInCorner();
    }

    /** Poly+ puts its own icons in the top right corner of every TitleScreen; ours move below them. */
    private void makeRoomInCorner() {
        boolean taken = false;
        for (var child : children()) {
            if (child instanceof AbstractWidget w && !(w instanceof VyranButton) && w.getX() + w.getWidth() > width - 50 && w.getY() < 28) {
                taken = true;
            }
        }
        for (VyranButton button : cornerButtons) button.setY(taken ? 30 : 8);
    }

    @Override
    public void removed() {
        pinger.removeAll();
    }

    /** TitleScreen leaves this empty and draws its own panorama; put back what every other menu has. */
    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        extractPanorama(g);
        extractBlurredBackground(g);
        extractMenuBackground(g);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        // Darken the panorama a little so the panels read well.
        g.fill(0, 0, width, height, 0x55000000);

        drawAccount(g);
        drawPlayer(g);
        drawLogo(g);
        // Not super: that would draw the vanilla logo and splash text.
        for (var child : children()) {
            if (child instanceof Renderable widget) widget.extractRenderState(g);
        }
        drawServerText(g);

        g.text(font, "Credits to OneClient", 6, height - 22, 0x99BBBBBB, false);
        g.text(font, "VYRAN 1.0 · " + net.minecraft.SharedConstants.getCurrentVersion().name(), 6, height - 12, 0xFFBBBBBB, false);
        String copyright = "Copyright Mojang AB. Do not distribute!";
        g.text(font, copyright, width - font.width(copyright) - 6, height - 12, 0xFFBBBBBB, false);
    }

    private void drawAccount(GuiGraphicsExtractor g) {
        String name = minecraft.getUser().getName();
        int w = font.width(name) + 30;
        VyranButton.rounded(g, 8, 8, w, 20, 0xC8141414, 0x50FFFFFF);
        drawFace(g, 12, 10, 2);
        g.text(font, name, 34, 14, 0xFFFFFFFF, false);
    }

    private void drawLogo(GuiGraphicsExtractor g) {
        int cx = width / 2;
        int y = height / 2 - 18 - 84;
        float scale = 4f;
        String logo = "VYRAN";
        int w = font.width(logo);
        g.pose().pushMatrix();
        g.pose().translate(cx - w * scale / 2f, y);
        g.pose().scale(scale, scale);
        g.text(font, logo, 1, 1, 0xFF3A2A00, false); // shadow
        g.text(font, logo, 0, 0, VyranMod.ACCENT, false);
        g.pose().popMatrix();
        // Little accent bar under the logo, pulsing slowly.
        float t = (System.currentTimeMillis() - opened) / 1000f;
        int bar = 24 + (int) (Math.sin(t * 2) * 6);
        g.fill(cx - bar, y + 40, cx + bar, y + 42, VyranMod.ACCENT);
        String tag = "UNCAP YOUR FRAMES";
        g.text(font, tag, cx - font.width(tag) / 2, y + 48, 0xFFCCCCCC, false);
    }

    /** Front view of the player's skin, built from the skin texture (head, body, arms, legs and their overlays). */
    private void drawPlayer(GuiGraphicsExtractor g) {
        if (width < 520 || skin == null) return;
        int s = Math.max(3, Math.min(7, height / 52));
        int x0 = 40;
        int y0 = height / 2 - 16 * s;
        float t = (System.currentTimeMillis() - opened) / 1000f;
        y0 += (int) Math.round(Math.sin(t * 1.6) * 2); // gentle idle bob
        Identifier tex = skin.body().texturePath();
        boolean slim = skin.model() == PlayerModelType.SLIM;
        int arm = slim ? 3 : 4;
        // shadow
        g.fill(x0 + s, y0 + 33 * s, x0 + 15 * s, y0 + 34 * s, 0x66000000);
        part(g, tex, x0 + 4 * s, y0 + 20 * s, 4, 20, 4, 12, s);   // right leg
        part(g, tex, x0 + 4 * s, y0 + 20 * s, 4, 36, 4, 12, s);
        part(g, tex, x0 + 8 * s, y0 + 20 * s, 20, 52, 4, 12, s);  // left leg
        part(g, tex, x0 + 8 * s, y0 + 20 * s, 4, 52, 4, 12, s);
        part(g, tex, x0 + 4 * s, y0 + 8 * s, 20, 20, 8, 12, s);   // body
        part(g, tex, x0 + 4 * s, y0 + 8 * s, 20, 36, 8, 12, s);
        part(g, tex, x0 + (4 - arm) * s, y0 + 8 * s, 44, 20, arm, 12, s); // right arm
        part(g, tex, x0 + (4 - arm) * s, y0 + 8 * s, 44, 36, arm, 12, s);
        part(g, tex, x0 + 12 * s, y0 + 8 * s, 36, 52, arm, 12, s);        // left arm
        part(g, tex, x0 + 12 * s, y0 + 8 * s, 52, 52, arm, 12, s);
        part(g, tex, x0 + 4 * s, y0, 8, 8, 8, 8, s);              // head
        part(g, tex, x0 + 4 * s, y0, 40, 8, 8, 8, s);             // hat layer
    }

    private void drawFace(GuiGraphicsExtractor g, int x, int y, int s) {
        if (skin == null) return;
        Identifier tex = skin.body().texturePath();
        part(g, tex, x, y, 8, 8, 8, 8, s);
        part(g, tex, x, y, 40, 8, 8, 8, s);
    }

    private static void part(GuiGraphicsExtractor g, Identifier tex, int x, int y, int u, int v, int w, int h, int s) {
        g.blit(GuiPipeline.TEXTURED, tex, x, y, u, v, w * s, h * s, w, h, 64, 64);
    }

    private void drawServerText(GuiGraphicsExtractor g) {
        if (width < 520) return;
        int sx = width - SERVER_W - 10;
        int sy = height / 2 - 18;
        for (int i = 0; i < servers.size(); i++) {
            ServerData server = servers.get(i);
            int y = sy + 20 + i * 30;
            g.fill(sx + 5, y + 5, sx + 21, y + 21, 0xFF2A2A2A);
            g.text(font, server.name.isEmpty() ? "?" : server.name.substring(0, 1).toUpperCase(), sx + 10, y + 9, VyranMod.ACCENT, false);
            String name = font.plainSubstrByWidth(server.name, SERVER_W - 34);
            g.text(font, name, sx + 26, y + 5, 0xFFFFFFFF, false);
            String status;
            int color;
            if (server.players != null) {
                status = server.players.online() + " online";
                color = 0xFF7CDB7C;
            } else if (server.ping < 0 || server.status != null && server.status.getString().toLowerCase().contains("can't")) {
                status = "offline";
                color = 0xFFDB7C7C;
            } else {
                status = "pinging...";
                color = 0xFF999999;
            }
            g.text(font, status, sx + 26, y + 15, color, false);
        }
        if (servers.isEmpty()) {
            String hint = "Add servers in Multiplayer";
            g.text(font, hint, sx + (SERVER_W - font.width(hint)) / 2, sy + 26, 0xFF999999, false);
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }
}
