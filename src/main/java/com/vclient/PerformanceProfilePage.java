package com.vclient;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * The Performance profile page: install or update OneClient's Modrinth pack into its own instance, play it, choose
 * memory, switch its mods on and off, add your own, and see who made every mod.
 */
final class PerformanceProfilePage {
    private final FeatureHost host;
    private final VBox root = new VBox(18);
    private final VBox header = UiKit.section("OneClient performance pack",
            "Installs the same mods and configs as OneClient's official Modrinth pack (exact Minecraft, Fabric Loader and"
                    + " Java versions it lists) into a separate folder. Mods download from their original addresses on"
                    + " your PC. Your normal VYRN mods, worlds and options.txt are never touched.");
    private final VBox message = new VBox(10);
    private final VBox modsCard = UiKit.section("Mods", "Switch a mod off to rename it to .jar.disabled. Mods you add"
            + " yourself and the mods you switch off are kept when you update.");
    private final VBox brandCard = UiKit.section("Polyfrost / OneClient mods", "Mods made by Polyfrost (the OneClient"
            + " team), and mods that use an online service. Online-service mods start off unless another mod needs them.");
    private final VBox creditsCard = UiKit.section("Credits", "Every file in the pack, with its authors and license."
            + " VYRN only downloads them for you; all rights stay with their authors.");
    private final ComboBox<String> versionPicker = new ComboBox<>();
    private final Label status = UiKit.muted("Checking Modrinth...");
    private final Label progress = ModsUi.text("", 11, ModsUi.MUTED, false);
    private final AtomicBoolean busy = new AtomicBoolean();
    private final TextField search = new TextField();
    private final VBox modRows = new VBox(6);
    private List<PerformanceMods.Mod> mods = List.of();
    private PerformanceState state = new PerformanceState();
    private Button installButton;
    private Button playButton;
    private Spinner<Integer> memory;

    private PerformanceProfilePage(FeatureHost host) {
        this.host = host;
    }

    static VBox build(FeatureHost host) {
        PerformanceProfilePage page = new PerformanceProfilePage(host);
        page.assemble();
        return page.root;
    }

    private void assemble() {
        versionPicker.setPromptText("Minecraft version");
        versionPicker.setOnAction(event -> reloadInstance());
        installButton = UiKit.button("INSTALL", true, this::install);
        playButton = UiKit.button("▶  PLAY", true, this::play);
        Button folder = UiKit.button("OPEN FOLDER", false, () -> {
            Path instance = instance();
            if (instance != null) Widgets.openFolder(instance);
        });
        memory = new Spinner<>(1, LauncherSettings.maxMemory(), PerformancePack.DEFAULT_MEMORY_GB);
        memory.setPrefWidth(84);
        memory.valueProperty().addListener((observable, before, after) -> saveMemory(after));
        progress.setWrapText(true);
        header.getChildren().addAll(
                UiKit.row(10, ModsUi.text("Minecraft", 12, ModsUi.MUTED, true), versionPicker,
                        ModsUi.text("Memory (GB)", 12, ModsUi.MUTED, true), memory, UiKit.grow(),
                        installButton, playButton, folder),
                status, progress);
        search.setPromptText("Search mods");
        search.textProperty().addListener((observable, before, after) -> renderMods());
        Button add = UiKit.button("+ ADD YOUR OWN MOD", false, this::addOwnMod);
        modsCard.getChildren().addAll(UiKit.row(10, search, UiKit.grow(), add), modRows);
        HBox.setHgrow(search, Priority.ALWAYS);
        root.getChildren().addAll(header, message, modsCard, brandCard, compareCard(), creditsCard);
        playButton.setDisable(true);
        loadVersions();
    }

    // ---- versions / install ------------------------------------------------------------------------

    private void loadVersions() {
        host.executor().execute(() -> {
            String wanted = homeGameVersion();
            try {
                List<String> supported = PerformancePack.supportedVersions(line -> {});
                Platform.runLater(() -> {
                    versionPicker.getItems().setAll(supported);
                    if (!wanted.isEmpty() && !supported.contains(wanted)) {
                        show(ModsUi.warningBox("OneClient's pack does not support Minecraft " + wanted,
                                "It has Fabric releases for: " + String.join(", ", supported)
                                        + ". Pick one of those above; VYRN will not mix in mods from another version.", null));
                    }
                    versionPicker.setValue(supported.contains(wanted) ? wanted : supported.isEmpty() ? null : supported.getFirst());
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    status.setText("Could not reach Modrinth: " + e.getMessage());
                    // Still let an installed profile play offline.
                    if (!wanted.isEmpty()) {
                        versionPicker.getItems().setAll(wanted);
                        versionPicker.setValue(wanted);
                    }
                });
            }
        });
    }

    /** Minecraft version of the profile picked on the Home page, or empty. */
    private String homeGameVersion() {
        try {
            String selected = host.selectedVersionId();
            Path directory = host.settings().minecraftDirectory();
            for (MinecraftLauncher.InstalledVersion version : host.instanceLauncher().findVersions(directory)) {
                if (version.id().equals(selected)) return ModrinthModService.resolveTarget(directory, version).gameVersion();
            }
        } catch (IOException | RuntimeException e) {
            // fall through: the page just picks the pack's newest version
        }
        return "";
    }

    private Path instance() {
        String version = versionPicker.getValue();
        if (version == null) return null;
        try {
            return PerformancePack.instanceDirectory(version);
        } catch (IOException e) {
            return null;
        }
    }

    private void reloadInstance() {
        Path instance = instance();
        if (instance == null) return;
        String version = versionPicker.getValue();
        host.executor().execute(() -> {
            try {
                PerformanceState loaded = PerformanceState.load(instance);
                List<PerformanceMods.Mod> scanned = PerformanceMods.scan(instance, loaded);
                boolean ready = loaded.installed()
                        && PerformancePack.installedProfile(host.settings().minecraftDirectory(), loaded) != null;
                Platform.runLater(() -> {
                    state = loaded;
                    mods = scanned;
                    memory.getValueFactory().setValue(loaded.memoryGb);
                    installButton.setText(loaded.installed() ? "UPDATE" : "INSTALL");
                    playButton.setDisable(!ready);
                    status.setText(loaded.installed()
                            ? "Installed: OneClient " + loaded.packVersion + " for Minecraft " + loaded.minecraft
                            + " with Fabric Loader " + loaded.fabricLoader + ". Checking for updates..."
                            : "Not installed yet for Minecraft " + version + ".");
                    renderAll();
                });
                if (!host.settings().offlineMode()) checkLatest(version, loaded);
            } catch (IOException e) {
                Platform.runLater(() -> show(ModsUi.warningBox("Could not read the Performance profile", e.getMessage(), null)));
            }
        });
    }

    private void checkLatest(String version, PerformanceState loaded) {
        try {
            PerformancePack.PackVersion latest = PerformancePack.newestRelease(version, line -> {});
            Platform.runLater(() -> {
                if (!version.equals(versionPicker.getValue())) return;
                if (!loaded.installed()) {
                    status.setText("Not installed yet. Newest pack: OneClient " + latest.number() + ".");
                } else if (latest.id().equals(loaded.packVersionId)) {
                    status.setText("Installed: OneClient " + loaded.packVersion + " for Minecraft " + loaded.minecraft
                            + " (Fabric Loader " + loaded.fabricLoader + "). Up to date.");
                } else {
                    status.setText("Installed: OneClient " + loaded.packVersion + ". Update available: " + latest.number()
                            + ". Updating keeps your toggles, your own mods and configs you changed.");
                }
            });
        } catch (PerformancePack.UnsupportedVersionException e) {
            Platform.runLater(() -> show(ModsUi.warningBox("OneClient's pack does not support Minecraft " + version,
                    "Supported versions: " + String.join(", ", e.supported) + ".", null)));
        } catch (Exception e) {
            Platform.runLater(() -> status.setText(status.getText().replace(" Checking for updates...", "")
                    + " (Could not check for updates: " + e.getMessage() + ")"));
        }
    }

    private void install() {
        String version = versionPicker.getValue();
        if (version == null) return;
        if (host.settings().offlineMode()) {
            show(ModsUi.warningBox("Offline mode is on", "Turn it off on the Home page to install or update.", null));
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        message.getChildren().clear();
        installButton.setDisable(true);
        playButton.setDisable(true);
        Consumer<String> output = output();
        host.executor().execute(() -> {
            try {
                PerformancePack.Result result = PerformancePack.install(host.instanceLauncher(),
                        host.settings().minecraftDirectory(), version, output);
                Platform.runLater(() -> {
                    VBox box = ModsUi.glassCard(6, new Insets(16));
                    box.getChildren().add(ModsUi.text("OneClient " + result.packVersion() + " is ready", 15, ModsUi.GOOD, true));
                    box.getChildren().add(UiKit.muted(result.downloaded() + " files downloaded, " + result.kept()
                            + " already up to date, " + result.removed() + " old files removed."));
                    if (!result.switchedOff().isEmpty()) {
                        box.getChildren().add(UiKit.muted("Off by default (online service, nothing needs it): "
                                + String.join(", ", result.switchedOff())));
                    }
                    if (!result.keptConfigs().isEmpty()) {
                        box.getChildren().add(UiKit.muted("Kept your changed configs: " + String.join(", ", result.keptConfigs())));
                    }
                    show(box);
                });
            } catch (PerformancePack.UnsupportedVersionException e) {
                Platform.runLater(() -> show(ModsUi.warningBox("OneClient's pack does not support Minecraft " + version,
                        "Supported versions: " + String.join(", ", e.supported) + ".", null)));
            } catch (Exception e) {
                String[] failure = ModsUi.describeFailure("Installing the Performance profile", e.getMessage());
                Platform.runLater(() -> show(ModsUi.warningBox(failure[0], failure[1], this::install)));
            } finally {
                busy.set(false);
                Platform.runLater(() -> {
                    installButton.setDisable(false);
                    progress.setText("");
                    reloadInstance();
                });
            }
        });
    }

    private void play() {
        Path instance = instance();
        MinecraftLauncher.InstalledVersion profile =
                PerformancePack.installedProfile(host.settings().minecraftDirectory(), state);
        if (instance == null || profile == null) return;
        if (GameSession.running()) {
            show(ModsUi.warningBox("Minecraft is already running", "Close it first.", null));
            return;
        }
        List<String> problems = enabledProblems();
        if (!problems.isEmpty() && !confirm("Some mods are missing what they need",
                String.join("\n", problems) + "\n\nThe game may refuse to start. Play anyway?")) {
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        message.getChildren().clear();
        playButton.setDisable(true);
        playButton.setText("RUNNING...");
        int memoryGb = memory.getValue();
        Consumer<String> output = output();
        host.executor().execute(() -> {
            try {
                host.launchInstance(profile, instance, memoryGb, output);
            } catch (Exception e) {
                String[] failure = ModsUi.describeFailure("Starting the Performance profile", e.getMessage());
                Platform.runLater(() -> show(ModsUi.warningBox(failure[0], failure[1], null)));
            } finally {
                busy.set(false);
                Platform.runLater(() -> {
                    playButton.setText("▶  PLAY");
                    playButton.setDisable(false);
                    progress.setText("");
                });
            }
        });
    }

    private Consumer<String> output() {
        return line -> {
            host.log(line);
            Platform.runLater(() -> progress.setText(line.length() > 220 ? line.substring(0, 220) + "..." : line));
        };
    }

    private void saveMemory(int gigabytes) {
        Path instance = instance();
        if (instance == null || !state.installed() || state.memoryGb == gigabytes) return;
        state.memoryGb = gigabytes;
        PerformanceState snapshot = state.copy();
        host.executor().execute(() -> {
            try {
                snapshot.save(instance);
            } catch (IOException e) {
                host.log("Could not save the Performance profile memory: " + e.getMessage());
            }
        });
    }

    // ---- mods ------------------------------------------------------------------------------------------

    private void renderAll() {
        renderMods();
        renderBrand();
        renderCredits();
    }

    private void renderMods() {
        modRows.getChildren().clear();
        if (mods.isEmpty()) {
            modRows.getChildren().add(ModsUi.emptyCard("⚡", "No mods yet", "Press INSTALL to download OneClient's pack."));
            return;
        }
        String filter = search.getText() == null ? "" : search.getText().strip().toLowerCase(Locale.ROOT);
        long on = mods.stream().filter(PerformanceMods.Mod::enabled).count();
        modRows.getChildren().add(UiKit.muted(on + " of " + mods.size() + " mods on, "
                + mods.stream().filter(mod -> !mod.managed()).count() + " added by you."));
        for (PerformanceMods.Mod mod : mods) {
            if (!filter.isEmpty() && !(mod.name() + " " + mod.id() + " " + mod.fileName()).toLowerCase(Locale.ROOT).contains(filter)) {
                continue;
            }
            modRows.getChildren().add(modRow(mod));
        }
    }

    private HBox modRow(PerformanceMods.Mod mod) {
        var pill = ModsUi.switchPill(mod.enabled(), wanted -> toggle(mod, wanted));
        Label name = ModsUi.text(mod.name(), 13, mod.enabled() ? ModsUi.TEXT : ModsUi.MUTED, true);
        Label version = ModsUi.text(mod.version(), 11, ModsUi.MUTED, false);
        FlowPane chips = new FlowPane(6, 6);
        chips.getChildren().add(ModsUi.chip(mod.managed() ? "OneClient pack" : "Added by you",
                mod.managed() ? ModsUi.MUTED : ModsUi.GOOD));
        if (polyfrost(mod)) chips.getChildren().add(ModsUi.chip("Polyfrost", ModsUi.ACCENT));
        if (PerformancePack.ONLINE_SERVICE_PROJECTS.containsKey(mod.projectId())) {
            chips.getChildren().add(ModsUi.chip("Online service", ModsUi.WARNING));
        }
        if (mod.enabled()) {
            List<String> unknown = PerformanceMods.unknownDependencies(mods, mod);
            List<PerformanceMods.Mod> off = PerformanceMods.missingFor(mods, mod);
            if (!unknown.isEmpty() || !off.isEmpty()) {
                List<String> needs = new ArrayList<>(unknown);
                off.forEach(other -> needs.add(other.name() + " (off)"));
                chips.getChildren().add(ModsUi.chip("Needs " + String.join(", ", needs), ModsUi.WARNING));
            }
        }
        VBox text = new VBox(2, UiKit.row(8, name, version), chips);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox row = UiKit.row(14, pill, text);
        row.setPadding(new Insets(8, 12, 8, 12));
        row.setStyle("-fx-background-color: rgba(255,255,255,0.04); -fx-background-radius: 12;");
        Tooltip.install(row, new Tooltip(mod.fileName() + (mod.id().isEmpty() ? "" : "\nMod id: " + mod.id())
                + (mod.license().isEmpty() ? "" : "\nLicense: " + mod.license())));
        return row;
    }

    private void toggle(PerformanceMods.Mod mod, boolean enabled) {
        Path instance = instance();
        if (instance == null) return;
        if (!enabled) {
            List<PerformanceMods.Mod> needed = PerformanceMods.dependents(mods, mod);
            if (!needed.isEmpty() && !confirm("Other mods need " + mod.name(),
                    names(needed) + (needed.size() == 1 ? " needs " : " need ") + mod.name()
                            + ". With it off, Minecraft will refuse to start until you switch those off too."
                            + "\n\nSwitch " + mod.name() + " off anyway?")) {
                renderMods();
                return;
            }
        } else {
            List<PerformanceMods.Mod> missing = PerformanceMods.missingFor(mods, mod);
            if (!missing.isEmpty()) {
                Optional<ButtonType> choice = ask("Switch on what " + mod.name() + " needs?",
                        mod.name() + " needs " + names(missing) + ", which " + (missing.size() == 1 ? "is" : "are")
                                + " off. Switch " + (missing.size() == 1 ? "it" : "them") + " on too?");
                if (choice.isEmpty() || choice.get() == ButtonType.CANCEL) {
                    renderMods();
                    return;
                }
                if (choice.get() == ButtonType.YES) {
                    for (PerformanceMods.Mod dependency : missing) apply(instance, dependency, true);
                }
            }
        }
        apply(instance, mod, enabled);
        reloadInstance();
    }

    private void apply(Path instance, PerformanceMods.Mod mod, boolean enabled) {
        try {
            PerformanceMods.setEnabled(instance, state, mod, enabled);
        } catch (IOException e) {
            show(ModsUi.warningBox("Could not switch " + mod.name() + (enabled ? " on" : " off"), e.getMessage(), null));
        }
    }

    private void addOwnMod() {
        Path instance = instance();
        if (instance == null || !state.installed()) {
            show(ModsUi.warningBox("Install the profile first", "Your own mods go into the Performance profile's mods folder.", null));
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Add a Fabric mod for Minecraft " + state.minecraft);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Fabric mods (*.jar)", "*.jar"));
        File picked = chooser.showOpenDialog(host.stage());
        if (picked == null) return;
        try {
            Path added = PerformanceMods.addMod(instance, picked.toPath());
            host.log("Added " + added.getFileName() + " to the Performance profile.");
            reloadInstance();
        } catch (IOException e) {
            show(ModsUi.warningBox("Could not add the mod", e.getMessage(), null));
        }
    }

    /** Enabled mods whose dependencies are missing or switched off, as readable lines. */
    private List<String> enabledProblems() {
        List<String> problems = new ArrayList<>();
        for (PerformanceMods.Mod mod : mods) {
            if (!mod.enabled()) continue;
            List<String> needs = new ArrayList<>(PerformanceMods.unknownDependencies(mods, mod));
            PerformanceMods.missingFor(mods, mod).forEach(other -> needs.add(other.name() + " (off)"));
            if (!needs.isEmpty()) problems.add(mod.name() + " needs " + String.join(", ", needs));
        }
        return problems;
    }

    // ---- Polyfrost / credits / compare -------------------------------------------------------------------

    private boolean polyfrost(PerformanceMods.Mod mod) {
        PerformancePack.Credit credit = creditFor(mod);
        return credit != null && (credit.authors().startsWith("Polyfrost") || credit.url().contains("/Polyfrost/"));
    }

    private PerformancePack.Credit creditFor(PerformanceMods.Mod mod) {
        String jar = mod.fileName().replaceFirst("\\.disabled$", "");
        for (PerformancePack.Credit credit : state.credits) if (credit.path().equals("mods/" + jar)) return credit;
        return null;
    }

    private void renderBrand() {
        brandCard.getChildren().remove(2, brandCard.getChildren().size());
        List<PerformanceMods.Mod> listed = mods.stream()
                .filter(mod -> polyfrost(mod) || PerformancePack.ONLINE_SERVICE_PROJECTS.containsKey(mod.projectId()))
                .toList();
        if (listed.isEmpty()) {
            brandCard.getChildren().add(UiKit.muted(state.installed() ? "None found." : "Install the profile to see them."));
            return;
        }
        for (PerformanceMods.Mod mod : listed) {
            List<PerformanceMods.Mod> users = mods.stream().filter(other -> !other.file().equals(mod.file())
                    && other.depends().stream().anyMatch(mod.provides()::contains)).toList();
            String online = PerformancePack.ONLINE_SERVICE_PROJECTS.get(mod.projectId());
            String line = mod.name() + (mod.enabled() ? "" : " (off)") + " — "
                    + (users.isEmpty() ? "nothing needs it" : "needed by " + names(users))
                    + (online == null ? "" : ". Online service: " + online);
            Label label = ModsUi.text(line, 12, online == null ? ModsUi.MUTED : ModsUi.WARNING, false);
            label.setWrapText(true);
            brandCard.getChildren().add(label);
        }
    }

    private void renderCredits() {
        creditsCard.getChildren().remove(2, creditsCard.getChildren().size());
        VBox list = new VBox(6);
        Hyperlink pack = new Hyperlink("OneClient modpack by Polyfrost — GPL-3.0-only — " + PerformancePack.PROJECT_URL);
        pack.setOnAction(event -> ExternalLinks.open(PerformancePack.PROJECT_URL, host::log));
        list.getChildren().add(pack);
        if (state.credits.isEmpty()) {
            list.getChildren().add(UiKit.muted(state.installed()
                    ? "Credits could not be loaded from Modrinth; press UPDATE to try again." : "Install the profile to list them."));
        }
        for (PerformancePack.Credit credit : state.credits) {
            Label name = ModsUi.text(credit.name(), 12, ModsUi.TEXT, true);
            Label detail = ModsUi.text("by " + credit.authors() + "  ·  " + credit.license(), 11, ModsUi.MUTED, false);
            detail.setWrapText(true);
            Hyperlink link = new Hyperlink(credit.url());
            link.setOnAction(event -> ExternalLinks.open(credit.url(), host::log));
            list.getChildren().add(new VBox(0, UiKit.row(8, name, detail), link));
        }
        creditsCard.getChildren().add(Widgets.details(state.credits.size() + " files — show credits", list));
    }

    private VBox compareCard() {
        VBox card = UiKit.section("Compare FPS with OneClient", "Change one thing only: the launcher. Everything below must match.");
        String steps = String.join("\n",
                "1. Install the same pack version in both: compare the OneClient version shown above with the one OneClient installs.",
                "2. Memory: set the same amount here and in OneClient (4 GB is the default here). Close other programs.",
                "3. Resolution: same window size or the same fullscreen resolution, same monitor, same refresh rate.",
                "4. Video settings: copy options.txt (and config/sodium-options.json) from one instance to the other so"
                        + " render distance, simulation distance, max FPS (set Unlimited), VSync (off), graphics and shaders match.",
                "5. World: copy the same world folder into both saves/ folders. Use a fixed seed, /gamerule doDaylightCycle false,"
                        + " /time set noon, /weather clear, /gamerule doWeatherCycle false.",
                "6. Spot: /tp to the same coordinates and look the same way (/tp @s X Y Z YAW PITCH), then wait 30 seconds"
                        + " for chunks to load.",
                "7. Measure: restart the game, load the world, wait 30 seconds, then stand still for 60 seconds and note the"
                        + " FPS from F3 (average and lowest). Repeat 3 times in each launcher and compare the averages.",
                "8. Same power plan and plugged in (laptops), and the same GPU (check F3's right side shows the same GPU).");
        Label text = UiKit.muted(steps);
        card.getChildren().add(text);
        return card;
    }

    // ---- dialogs / helpers --------------------------------------------------------------------------------

    private static String names(List<PerformanceMods.Mod> mods) {
        return mods.stream().map(PerformanceMods.Mod::name).collect(Collectors.joining(", "));
    }

    private boolean confirm(String title, String body) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, body, ButtonType.OK, ButtonType.CANCEL);
        alert.initOwner(host.stage());
        alert.setTitle(title);
        alert.setHeaderText(title);
        return alert.showAndWait().filter(ButtonType.OK::equals).isPresent();
    }

    private Optional<ButtonType> ask(String title, String body) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, body, ButtonType.YES, ButtonType.NO, ButtonType.CANCEL);
        alert.initOwner(host.stage());
        alert.setTitle(title);
        alert.setHeaderText(title);
        return alert.showAndWait();
    }

    private void show(javafx.scene.Node node) {
        message.getChildren().setAll(node);
    }
}
