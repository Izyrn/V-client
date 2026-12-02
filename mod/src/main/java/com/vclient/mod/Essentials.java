package com.vclient.mod;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.debug.DebugHudEntryVisibility;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.Perspective;

import net.minecraft.component.type.ContainerComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;

import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The "essentials" pack: Low Health Indicator, Health on XP Bar, HP Indicator, Shield Status and View, Safe Drop,
 * Free Look, Inventory Sneak, Hitboxes, Command Binds, Client Kits, Server List, Shulker Tooltip and Mouse Tweaks.
 * Rendering hooks live in small mixins that call into here; every call is wrapped so a failure only switches that
 * feature off.
 */
public final class Essentials {
    private static final int BIND_COUNT = 4;
    private static final boolean[] BIND_DOWN = new boolean[BIND_COUNT];
    private static boolean serverKeyDown;
    private static boolean kitsKeyDown;

    private static boolean freeLook;
    private static float lookYaw;
    private static float lookPitch;
    private static Perspective viewBefore;
    private static boolean viewChanged;

    private static boolean sneakForced;
    private static boolean hitboxesOn;
    private static long dropAskedAt;
    private static String dropAskedFor = "";
    private static long lastScroll;
    private static ItemStack shieldStack;
    private static int pendingKit;
    private static int pendingTicks;
    private static boolean kitRetry;

    private static net.minecraft.component.ComponentType<ContainerComponent> containerType;

    @SuppressWarnings("unchecked")
    private static net.minecraft.component.ComponentType<ContainerComponent> container() {
        if (containerType == null) {
            containerType = (net.minecraft.component.ComponentType<ContainerComponent>) Registries.DATA_COMPONENT_TYPE
                    .get(Identifier.of("minecraft", "container"));
        }
        return containerType;
    }

    static boolean isShield(ItemStack stack) {
        return "shield".equals(Registries.ITEM.getId(stack.getItem()).getPath());
    }

    private Essentials() {}

    // ---- tick ---------------------------------------------------------------------------------------------

    public static void tick(MinecraftClient client) {
        if (client.player == null) {
            stopFreeLook(client);
            sneakForced = false;
            return;
        }
        boolean inGame = client.currentScreen == null;
        if (pendingKit > 0 && --pendingTicks <= 0) {
            int kit = pendingKit;
            pendingKit = 0;
            kitRetry = true;
            try {
                loadKit(client, kit);
            } finally {
                kitRetry = false;
            }
        }

        boolean wantLook = inGame && VConfig.enabled(Module.FREE_LOOK)
                && VClientMod.keyDown(client, VConfig.integer(Module.FREE_LOOK, "key"));
        if (wantLook && !freeLook) startFreeLook(client);
        if (!wantLook && freeLook) stopFreeLook(client);

        boolean wantSneak = VConfig.enabled(Module.INVENTORY_SNEAK) && client.currentScreen instanceof HandledScreen<?>
                && (VClientMod.keyDown(client, GLFW.GLFW_KEY_LEFT_SHIFT) || VClientMod.keyDown(client, GLFW.GLFW_KEY_RIGHT_SHIFT));
        if (wantSneak) {
            client.options.sneakKey.setPressed(true);
            sneakForced = true;
        } else if (sneakForced) {
            client.options.sneakKey.setPressed(false);
            sneakForced = false;
        }

        Safe.run("Player Hitboxes", () -> applyHitboxes(client));

        if (VConfig.enabled(Module.COMMAND_BINDS)) {
            for (int i = 0; i < BIND_COUNT; i++) {
                boolean down = inGame && VClientMod.keyDown(client, VConfig.integer(Module.COMMAND_BINDS, "key" + (i + 1)));
                if (down && !BIND_DOWN[i]) runBind(client, i);
                BIND_DOWN[i] = down;
            }
        }
        boolean serverDown = inGame && VConfig.enabled(Module.SERVER_LIST)
                && VClientMod.keyDown(client, VConfig.integer(Module.SERVER_LIST, "key"));
        if (serverDown && !serverKeyDown) client.setScreen(new ServerQuickScreen());
        serverKeyDown = serverDown;
        boolean kitsDown = inGame && VConfig.enabled(Module.KITS)
                && VClientMod.keyDown(client, VConfig.integer(Module.KITS, "key"));
        if (kitsDown && !kitsKeyDown) client.setScreen(new KitsScreen());
        kitsKeyDown = kitsDown;
    }

    // ---- free look ----------------------------------------------------------------------------------------

    private static void startFreeLook(MinecraftClient client) {
        freeLook = true;
        lookYaw = client.player.getYaw();
        lookPitch = client.player.getPitch();
        if (VConfig.integer(Module.FREE_LOOK, "view") == 0) {
            viewBefore = client.options.getPerspective();
            client.options.setPerspective(Perspective.values()[1]);
            viewChanged = true;
        }
    }

    private static void stopFreeLook(MinecraftClient client) {
        if (!freeLook) return;
        freeLook = false;
        if (viewChanged && viewBefore != null) client.options.setPerspective(viewBefore);
        viewChanged = false;
    }

    public static boolean freeLookActive() {
        return freeLook;
    }

    public static float lookYaw() {
        return lookYaw;
    }

    public static float lookPitch() {
        return lookPitch;
    }

    /** Mouse movement while free look is held turns the camera, not the player. */
    public static void rotateLook(double deltaX, double deltaY) {
        lookYaw += (float) deltaX * 0.15f;
        lookPitch = Math.clamp(lookPitch + (float) deltaY * 0.15f, -90f, 90f);
    }

    // ---- hitboxes -----------------------------------------------------------------------------------------

    private static void applyHitboxes(MinecraftClient client) {
        boolean want = VConfig.enabled(Module.HITBOXES);
        if (want == hitboxesOn) return;
        hitboxesOn = want;
        client.debugHudEntryList.setEntryVisibility(Identifier.of("minecraft", "entity_hitboxes"),
                DebugHudEntryVisibility.CODEC.byId(want ? "alwaysOn" : "never"));
    }

    // ---- command binds ------------------------------------------------------------------------------------

    private static void runBind(MinecraftClient client, int index) {
        String text = VConfig.text("bind" + (index + 1)).trim();
        if (text.isEmpty() || client.getNetworkHandler() == null) return;
        if (text.startsWith("/")) client.getNetworkHandler().sendChatCommand(text.substring(1));
        else client.getNetworkHandler().sendChatMessage(text);
    }

    // ---- safe drop ----------------------------------------------------------------------------------------

    private static boolean important(ItemStack stack) {
        String id = Registries.ITEM.getId(stack.getItem()).getPath();
        if (stack.hasEnchantments() || stack.get(container()) != null) return true;
        for (String word : new String[]{"netherite", "diamond", "totem", "elytra", "shulker", "trident", "mace",
                "enchanted_golden_apple", "ender_chest", "beacon", "nether_star", "dragon", "heavy_core", "emerald_block",
                "crossbow", "shield"}) {
            if (id.contains(word)) return true;
        }
        return false;
    }

    /** False when the drop should be blocked this time (the player must press the drop key again to confirm). */
    public static boolean allowDrop(MinecraftClient client) {
        if (!VConfig.enabled(Module.DROP_CONFIRM) || client.player == null) return true;
        ItemStack held = client.player.getMainHandStack();
        if (held.isEmpty()) return true;
        if (VConfig.integer(Module.DROP_CONFIRM, "mode") == 0 && !important(held)) return true;
        long now = System.currentTimeMillis();
        String id = Registries.ITEM.getId(held.getItem()) + "#" + held.getCount();
        long window = (long) (VConfig.get(Module.DROP_CONFIRM, "window") * 1000);
        if (id.equals(dropAskedFor) && now - dropAskedAt <= window) {
            dropAskedFor = "";
            return true;
        }
        dropAskedFor = id;
        dropAskedAt = now;
        client.inGameHud.setOverlayMessage(Text.literal("Press drop again to throw away ").append(held.getName())
                .styled(s -> s.withColor(0xFFD166)), false);
        return false;
    }

    // ---- mouse tweaks -------------------------------------------------------------------------------------

    /** Scrolling over a slot shift-clicks it. Returns true when the scroll was used. */
    public static boolean scrollMove(net.minecraft.screen.slot.Slot slot, java.util.function.Consumer<net.minecraft.screen.slot.Slot> click) {
        if (!VConfig.enabled(Module.MOUSE_TWEAKS) || !VConfig.bool(Module.MOUSE_TWEAKS, "scroll")) return false;
        if (slot == null || !slot.hasStack()) return false;
        long now = System.currentTimeMillis();
        if (now - lastScroll < 60) return true;
        lastScroll = now;
        click.accept(slot);
        return true;
    }

    public static void quickMove(MinecraftClient client, net.minecraft.screen.slot.Slot slot, int syncId) {
        client.interactionManager.clickSlot(syncId, slot.id, 0, SlotActionType.QUICK_MOVE, client.player);
    }

    // ---- shulker tooltip ----------------------------------------------------------------------------------

    public static void addShulkerLines(ItemStack stack, List<Text> lines) {
        if (!VConfig.enabled(Module.SHULKER_TIP)) return;
        ContainerComponent container = stack.get(container());
        if (container == null) return;
        Map<String, Integer> totals = new LinkedHashMap<>();
        int stacks = 0;
        for (ItemStack inside : container.iterateNonEmpty()) {
            totals.merge(inside.getName().getString(), inside.getCount(), Integer::sum);
            stacks++;
        }
        if (stacks == 0) {
            lines.add(Text.literal("Empty").styled(s -> s.withColor(0xAAAAAA)));
            return;
        }
        lines.add(Text.literal(stacks + " / 27 slots used").styled(s -> s.withColor(0x55FFFF)));
        int limit = (int) VConfig.get(Module.SHULKER_TIP, "lines");
        int shown = 0;
        for (Map.Entry<String, Integer> entry : totals.entrySet()) {
            if (shown++ >= limit) {
                lines.add(Text.literal("+" + (totals.size() - limit) + " more...").styled(s -> s.withColor(0x666666)));
                break;
            }
            lines.add(Text.literal("  " + entry.getKey() + " x" + entry.getValue()).styled(s -> s.withColor(0xAAAAAA)));
        }
    }

    // ---- HP indicator -------------------------------------------------------------------------------------

    public static Text withHealth(Text name, net.minecraft.entity.Entity entity) {
        if (!VConfig.enabled(Module.HP_INDICATOR) || !(entity instanceof LivingEntity living)) return name;
        if (!(living instanceof PlayerEntity) && !VConfig.bool(Module.HP_INDICATOR, "mobs")) return name;
        MinecraftClient client = MinecraftClient.getInstance();
        if (living == client.player) return name;
        float health = living.getHealth() + living.getAbsorptionAmount();
        String value = VConfig.bool(Module.HP_INDICATOR, "hearts")
                ? String.format(Locale.ROOT, "%.1f ❤", health / 2f) : String.format(Locale.ROOT, "%.0f", health);
        int color = health >= living.getMaxHealth() * 0.6f ? 0x7CF29A
                : health >= living.getMaxHealth() * 0.3f ? 0xFFD166 : 0xFF6B6B;
        return Text.empty().append(name).append(Text.literal(" " + value).styled(s -> s.withColor(color)));
    }

    // ---- HUD ----------------------------------------------------------------------------------------------

    public static String[] shieldText(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null) return new String[]{"Shield: ", "-"};
        if (shieldStack == null) shieldStack = new ItemStack(Registries.ITEM.get(Identifier.of("minecraft", "shield")));
        var cooldowns = player.getItemCooldownManager();
        if (cooldowns.isCoolingDown(shieldStack)) {
            float seconds = cooldowns.getCooldownProgress(shieldStack, 0) * 5f;
            return new String[]{"Shield: ", String.format(Locale.ROOT, "DISABLED %.1fs", seconds)};
        }
        boolean holding = isShield(player.getMainHandStack()) || isShield(player.getOffHandStack());
        if (!holding) return new String[]{"Shield: ", "none in hand"};
        return new String[]{"Shield: ", player.isBlocking() ? "BLOCKING" : "ready"};
    }

    public static void render(DrawContext context, MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || player.isDead()) return;
        int width = client.getWindow().getScaledWidth();
        int height = client.getWindow().getScaledHeight();
        if (VConfig.enabled(Module.LOW_HEALTH)) {
            float hearts = player.getHealth() / 2f;
            float threshold = (float) VConfig.get(Module.LOW_HEALTH, "threshold");
            if (hearts <= threshold) {
                double severity = 1.0 - Math.max(0, hearts - 0.5) / threshold;
                double pulse = 0.65 + 0.35 * Math.sin(System.currentTimeMillis() / 220.0);
                double strength = VConfig.get(Module.LOW_HEALTH, "strength") / 100.0;
                int edge = 46;
                for (int i = 0; i < edge; i++) {
                    double fade = 1.0 - i / (double) edge;
                    int alpha = (int) Math.min(200, 170 * strength * severity * pulse * fade * fade);
                    if (alpha < 2) continue;
                    int color = alpha << 24 | 0xE01020;
                    context.fill(0, i, width, i + 1, color);
                    context.fill(0, height - 1 - i, width, height - i, color);
                    context.fill(i, i + 1, i + 1, height - i - 1, color);
                    context.fill(width - 1 - i, i + 1, width - i, height - i - 1, color);
                }
            }
        }
        if (VConfig.enabled(Module.XP_HEALTH) && !player.isCreative() && !player.isSpectator()) {
            float health = player.getHealth() + (VConfig.bool(Module.XP_HEALTH, "absorption") ? player.getAbsorptionAmount() : 0);
            String text = String.format(Locale.ROOT, "%.1f ❤", health / 2f);
            context.drawText(client.textRenderer, text, width / 2 - 88, height - 30, 0xFFFF6B6B, true);
        }
    }

    // ---- client kits --------------------------------------------------------------------------------------

    /** Saves the 36 inventory slots (hotbar first) as "item*count", "-" for an empty slot. */
    public static void saveKit(MinecraftClient client, int kit) {
        if (client.player == null) return;
        StringBuilder layout = new StringBuilder();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = client.player.getInventory().getStack(i);
            if (i > 0) layout.append(',');
            layout.append(stack.isEmpty() ? "-" : Registries.ITEM.getId(stack.getItem()) + "*" + stack.getCount());
        }
        VConfig.setText("kit" + kit, layout.toString());
        client.inGameHud.setOverlayMessage(Text.literal("Kit " + kit + " saved").styled(s -> s.withColor(0x7CF29A)), false);
    }

    public static boolean hasKit(int kit) {
        return !VConfig.text("kit" + kit).isEmpty();
    }

    private static int slotId(int inventoryIndex) {
        return inventoryIndex < 9 ? 36 + inventoryIndex : inventoryIndex;
    }

    private static String kitId(String entry) {
        int star = entry.indexOf('*');
        return star < 0 ? entry : entry.substring(0, star);
    }

    private static int kitCount(String entry) {
        int star = entry.indexOf('*');
        if (star < 0) return 1;
        try {
            return Math.max(1, Integer.parseInt(entry.substring(star + 1)));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static void say(MinecraftClient client, String message, int color) {
        client.inGameHud.setOverlayMessage(Text.literal(message).styled(s -> s.withColor(color)), false);
    }

    /**
     * Rebuilds the saved kit: items you already carry are swapped into their saved slots, and in creative mode any item
     * still missing is given to you. In survival, items you do not have cannot be created, so they are reported.
     */
    public static void loadKit(MinecraftClient client, int kit) {
        if (client.player == null || client.interactionManager == null) return;
        String[] want = VConfig.text("kit" + kit).split(",");
        if (want.length != 36) {
            say(client, "Kit " + kit + " is empty", 0xFF6B6B);
            return;
        }
        if (!client.player.currentScreenHandler.getCursorStack().isEmpty()) {
            say(client, "Put down the item on your cursor first", 0xFF6B6B);
            return;
        }
        String[] have = new String[36];
        for (int i = 0; i < 36; i++) {
            ItemStack stack = client.player.getInventory().getStack(i);
            have[i] = stack.isEmpty() ? "-" : Registries.ITEM.getId(stack.getItem()).toString();
        }
        int syncId = client.player.playerScreenHandler.syncId;
        int moved = 0;
        for (int target = 0; target < 36; target++) {
            String wanted = kitId(want[target]);
            if (wanted.equals("-") || have[target].equals(wanted)) continue;
            int source = -1;
            for (int j = 0; j < 36 && source < 0; j++) {
                if (j != target && have[j].equals(wanted) && !have[j].equals(kitId(want[j]))) source = j;
            }
            if (source < 0) continue;
            for (int slot : new int[]{slotId(target), slotId(source), slotId(target)}) {
                client.interactionManager.clickSlot(syncId, slot, 0, SlotActionType.PICKUP, client.player);
            }
            String swap = have[target];
            have[target] = have[source];
            have[source] = swap;
            moved++;
        }
        int given = 0;
        int requested = 0;
        int missing = 0;
        for (int target = 0; target < 36; target++) {
            String wanted = kitId(want[target]);
            if (wanted.equals("-") || have[target].equals(wanted)) continue;
            if (client.player.isCreative()) {
                ItemStack give = new ItemStack(Registries.ITEM.get(Identifier.of(wanted)), kitCount(want[target]));
                client.interactionManager.clickCreativeStack(give, slotId(target));
                given++;
            } else if (!kitRetry && client.getNetworkHandler() != null && VConfig.bool(Module.KITS, "giveCommand")) {
                client.getNetworkHandler().sendChatCommand("give @s " + wanted + " " + kitCount(want[target]));
                requested++;
            } else {
                missing++;
            }
        }
        String result = "Kit " + kit + ": " + moved + " moved";
        if (given > 0) result += ", " + given + " given";
        if (requested > 0) {
            result += ", asked the server for " + requested + " with /give";
            pendingKit = kit;
            pendingTicks = 12;
        }
        if (missing > 0) result += ", " + missing + " missing";
        if (moved == 0 && given == 0 && missing == 0 && requested == 0) result = "Kit " + kit + " already matches your inventory";
        say(client, result, missing > 0 ? 0xFFD166 : 0x7CF29A);
    }

    static List<String> kitPreview(int kit) {
        List<String> names = new ArrayList<>();
        String saved = VConfig.text("kit" + kit);
        if (saved.isEmpty()) return names;
        for (String entry : saved.split(",")) {
            String id = kitId(entry);
            if (!id.equals("-") && !names.contains(id)) names.add(id.replace("minecraft:", ""));
        }
        return names;
    }
}
