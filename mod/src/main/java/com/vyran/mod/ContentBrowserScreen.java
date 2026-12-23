package com.vyran.mod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.repository.PackRepository;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Browse and install Modrinth mods and resource packs from inside the game. Resource packs switch on at once;
 * mods need a restart (Fabric only loads mods while the game starts), which is one button away.
 */
public final class ContentBrowserScreen extends Screen {
    private static final int ROW = 34;
    /** Mods downloaded or removed in this session; they change only after a restart. */
    static final Set<String> PENDING = new LinkedHashSet<>();

    private final Screen parent;
    private Modrinth.Kind kind = Modrinth.Kind.MOD;
    private String query = "";
    private long typedAt;
    private int page;
    private boolean more;
    private List<Modrinth.Hit> hits = new ArrayList<>();
    private String status = "Loading...";
    private final Set<String> busy = new LinkedHashSet<>();
    private int searchId;
    private EditBox search;

    public ContentBrowserScreen(Screen parent) {
        super(Component.literal("VYRAN Mods & Resource Packs"));
        this.parent = parent;
    }

    private int panelW() { return Math.min(width - 20, 420); }
    private int rows() { return Math.max(2, (height - 120) / ROW); }
    private int left() { return (width - panelW()) / 2; }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    protected void init() {
        int x = left(), w = panelW();
        addRenderableWidget(Button.builder(tab("Mods", Modrinth.Kind.MOD), b -> switchTo(Modrinth.Kind.MOD))
                .bounds(x, 22, w / 2 - 2, 18).build());
        addRenderableWidget(Button.builder(tab("Resource Packs", Modrinth.Kind.PACK), b -> switchTo(Modrinth.Kind.PACK))
                .bounds(x + w / 2 + 2, 22, w / 2 - 2, 18).build());

        search = new EditBox(font, x, 44, w, 18, Component.literal("Search"));
        search.setMaxLength(80);
        search.setValue(query);
        search.setHint(Component.literal("Search Modrinth..."));
        search.setResponder(s -> {
            if (!s.equals(query)) {
                query = s;
                typedAt = System.currentTimeMillis();
            }
        });
        addRenderableWidget(search);
        setInitialFocus(search);

        int y = 68;
        for (Modrinth.Hit hit : hits) {
            Button b = Button.builder(Component.literal(action(hit)), btn -> act(hit))
                    .bounds(x + w - 66, y + 7, 62, 18).build();
            b.active = !busy.contains(hit.id()) && !action(hit).equals("Built in");
            addRenderableWidget(b);
            y += ROW;
        }

        int by = height - 24;
        Button prev = Button.builder(Component.literal("<"), b -> { page--; refresh(); }).bounds(x, by, 20, 20).build();
        prev.active = page > 0;
        addRenderableWidget(prev);
        Button next = Button.builder(Component.literal(">"), b -> { page++; refresh(); }).bounds(x + 24, by, 20, 20).build();
        next.active = more;
        addRenderableWidget(next);
        if (!PENDING.isEmpty()) {
            addRenderableWidget(Button.builder(Component.literal("§eRestart to apply (" + PENDING.size() + ")"), b -> Restart.now())
                    .bounds(x + w - 210, by, 140, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x + w - 66, by, 66, 20).build());
        if (hits.isEmpty() && status.equals("Loading...")) refresh();
    }

    private Component tab(String name, Modrinth.Kind k) {
        return Component.literal(kind == k ? "§e" + name : "§7" + name);
    }

    private void switchTo(Modrinth.Kind k) {
        if (kind == k) return;
        kind = k;
        page = 0;
        hits = new ArrayList<>();
        refresh();
    }

    @Override
    public void tick() {
        if (typedAt != 0 && System.currentTimeMillis() - typedAt > 400) {
            typedAt = 0;
            page = 0;
            refresh();
        }
    }

    private void refresh() {
        int id = ++searchId;
        int n = rows();
        Modrinth.Kind k = kind;
        String q = query;
        status = "Searching...";
        hits = new ArrayList<>();
        rebuildWidgets();
        CompletableFuture.supplyAsync(() -> {
            try {
                return Modrinth.search(k, q, page * n, n + 1);
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage());
            }
        }).whenComplete((list, err) -> minecraft.execute(() -> {
            if (id != searchId) return;
            if (err != null) {
                status = "Could not reach Modrinth: " + rootMessage(err);
            } else {
                more = list.size() > n;
                hits = new ArrayList<>(list.subList(0, Math.min(n, list.size())));
                status = hits.isEmpty() ? "Nothing found for Minecraft " + Modrinth.gameVersion() : "";
            }
            rebuildWidgets();
        }));
    }

    private String action(Modrinth.Hit hit) {
        if (busy.contains(hit.id())) return "...";
        boolean have = Modrinth.installed(kind).containsKey(hit.id());
        if (kind == Modrinth.Kind.MOD && !have && Modrinth.loaded(hit)) return "Built in";
        return have ? "Remove" : "Install";
    }

    private void act(Modrinth.Hit hit) {
        Modrinth.Kind k = kind;
        boolean remove = Modrinth.installed(k).containsKey(hit.id());
        busy.add(hit.id());
        status = (remove ? "Removing " : "Downloading ") + hit.title() + "...";
        rebuildWidgets();
        if (remove && k == Modrinth.Kind.PACK) {
            String file = Modrinth.installed(k).getProperty(hit.id());
            setPack("file/" + file, false);
        }
        CompletableFuture.supplyAsync(() -> {
            try {
                if (remove) {
                    Modrinth.uninstall(k, hit.id());
                    return null;
                }
                return Modrinth.install(k, hit.id());
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage());
            }
        }).whenComplete((file, err) -> minecraft.execute(() -> {
            busy.remove(hit.id());
            if (err != null) {
                status = hit.title() + ": " + rootMessage(err);
            } else if (k == Modrinth.Kind.MOD) {
                if (!PENDING.remove(hit.id())) PENDING.add(hit.id());
                status = hit.title() + (remove ? " removed" : " downloaded") + ". Restart to apply.";
            } else if (!remove) {
                status = setPack("file/" + file, true) ? hit.title() + " is on." : hit.title() + " downloaded; turn it on in Resource Packs.";
            } else {
                status = hit.title() + " removed.";
            }
            rebuildWidgets();
        }));
    }

    /** Turns a resource pack on or off right away (reloads textures, no restart). */
    private boolean setPack(String id, boolean on) {
        PackRepository repo = minecraft.getResourcePackRepository();
        repo.reload();
        if (on ? !repo.isAvailable(id) : !repo.getSelectedIds().contains(id)) return false;
        if (on) repo.addPack(id);
        else repo.removePack(id);
        minecraft.options.updateResourcePacks(repo);
        return true;
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? t.toString() : t.getMessage();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int x = left(), w = panelW();
        g.fill(0, 0, width, height, 0xAA000000);
        g.fill(x - 6, 0, x + w + 6, height, 0xEE0A0A0A);
        g.fill(x - 6, 0, x + w + 6, 2, VyranMod.ACCENT);
        g.text(font, "VYRAN", x, 8, VyranMod.ACCENT, false);
        String sub = "Modrinth \u00b7 Minecraft " + Modrinth.gameVersion();
        g.text(font, sub, x + w - font.width(sub), 8, 0xFF888888, false);

        int y = 68;
        for (Modrinth.Hit hit : hits) {
            g.fill(x, y, x + w, y + ROW - 2, 0x33FFFFFF);
            int tw = w - 76;
            g.text(font, fit(hit.title(), tw), x + 4, y + 3, 0xFFFFFFFF, false);
            g.text(font, fit("by " + hit.author() + " \u00b7 " + downloads(hit.downloads()), tw), x + 4, y + 13, 0xFF888888, false);
            g.text(font, fit(hit.description(), tw), x + 4, y + 23, 0xFFBBBBBB, false);
            y += ROW;
        }
        if (!status.isEmpty()) {
            g.text(font, fit(status, w - (PENDING.isEmpty() ? 124 : 268)), x + 50, height - 18, 0xFFDDDDDD, false);
        }
        super.extractRenderState(g);
    }

    private String fit(String s, int max) {
        if (font.width(s) <= max) return s;
        while (!s.isEmpty() && font.width(s + "...") > max) s = s.substring(0, s.length() - 1);
        return s + "...";
    }

    private static String downloads(long n) {
        if (n >= 1_000_000) return String.format("%.1fM downloads", n / 1e6);
        if (n >= 1_000) return String.format("%.0fK downloads", n / 1e3);
        return n + " downloads";
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
