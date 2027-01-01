package com.vclient;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import com.fasterxml.jackson.databind.JsonNode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.stage.Stage;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The VYRAN launcher window. */
public final class Vyran extends Application implements FeatureHost {
    /** From the jar manifest (pom version); "dev" when running from source. -Dvyran.fakeVersion overrides it for testing updates. */
    static final String VERSION = System.getProperty("vyran.fakeVersion",
            java.util.Objects.requireNonNullElse(Vyran.class.getPackage().getImplementationVersion(), "dev"));
    static final Path HOME = Path.of(System.getProperty("vyran.dataDir",
            Path.of(System.getenv().getOrDefault("APPDATA", System.getProperty("user.home")), "VYRAN").toString()));

    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "vyran-worker");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, Button> nav = new LinkedHashMap<>();
    private final StackPane content = new StackPane();
    private final TextArea console = new TextArea();
    private final Button accountButton = new Button();
    private final Button updateButton = new Button();
    private Stage stage;
    private Settings settings;
    private Account account;
    private String currentPage = "Play";

    // Play page state that survives page switches.
    private final ComboBox<String> versions = new ComboBox<>();
    private final Button play = new Button("PLAY");
    private final ProgressBar progress = new ProgressBar(0);
    private final Label status = new Label("Ready");
    private volatile boolean running;

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        settings = Settings.load(HOME.resolve("settings.json"));
        account = Account.load(HOME.resolve("account.json"));
        Font.loadFont(Vyran.class.getResourceAsStream("Silkscreen-Bold.ttf"), 20);
        Font.loadFont(Vyran.class.getResourceAsStream("Silkscreen-Regular.ttf"), 20);

        console.setEditable(false);
        console.getStyleClass().add("console");
        console.setWrapText(true);

        BorderPane root = new BorderPane(content);
        root.setTop(topBar());
        root.setBottom(footer());
        Scene scene = new Scene(root, 1180, 740);
        scene.getStylesheets().add(Vyran.class.getResource("vyran.css").toExternalForm());
        stage.setScene(scene);
        stage.setTitle("VYRANS");
        stage.setMinWidth(960);
        stage.setMinHeight(620);
        var icon = Vyran.class.getResourceAsStream("vyran.png");
        if (icon != null) stage.getIcons().add(new javafx.scene.image.Image(icon));
        stage.show();
        show("Play");
        refreshAccount();
        loadVersions();
        String shots = System.getProperty("vyran.screenshots");
        if (shots != null) screenshots(Path.of(shots));
        else checkForUpdate();
    }

    // ---------------------------------------------------------------- self-update

    /** Release found while Minecraft was running; installed as soon as the game closes. */
    private volatile Updater.Release pendingUpdate;
    private volatile boolean updating;

    /** Checks now and then every hour. Updates install by themselves, never while Minecraft is running. */
    private void checkForUpdate() {
        checkForUpdateOnce();
        java.util.concurrent.ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "VYRANS update check");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleAtFixedRate(this::checkForUpdateOnce, 60, 60, java.util.concurrent.TimeUnit.MINUTES);
    }

    private void checkForUpdateOnce() {
        if (updating) return;
        executor.execute(() -> {
            try {
                Updater.Release release = Updater.check();
                if (release == null) {
                    log("VYRANS " + VERSION + " is up to date");
                    return;
                }
                log("VYRANS " + release.version() + " is available (you have " + VERSION + ")");
                Platform.runLater(() -> offerUpdate(release));
            } catch (Exception e) {
                log("Update check failed: " + e.getMessage());
            }
        });
    }

    private void offerUpdate(Updater.Release release) {
        updateButton.setText("Update to " + release.version());
        updateButton.setVisible(true);
        updateButton.setManaged(true);
        updateButton.setOnAction(e -> installUpdate(release));
        if (Updater.appDir() != null && !Boolean.getBoolean("vyran.noAutoUpdate")) {
            if (running) {
                pendingUpdate = release;
                log("VYRANS " + release.version() + " will install when Minecraft closes");
            } else {
                installUpdate(release);
            }
            return;
        }
        // Test hook: -Dvyran.autoUpdate=MARKER installs at once, a single time (the marker file stops a loop).
        String marker = System.getProperty("vyran.autoUpdate");
        if (marker != null && !java.nio.file.Files.exists(Path.of(marker))) {
            try {
                java.nio.file.Files.writeString(Path.of(marker), release.version());
            } catch (java.io.IOException ignored) {
            }
            installUpdate(release);
        }
    }

    private void installUpdate(Updater.Release release) {
        if (running) {
            alert("Close Minecraft first, then update.");
            return;
        }
        if (Updater.appDir() == null) {
            alert("VYRANS " + release.version() + " is out. You are running VYRANS from source, so download it from the website.");
            return;
        }
        if (updating) return;
        updating = true;
        pendingUpdate = null;
        updateButton.setDisable(true);
        updateButton.setText("Updating...");
        status.setText("Updating VYRANS to " + release.version() + "...");
        executor.execute(() -> {
            try {
                Updater.install(release, f -> Platform.runLater(() -> updateButton.setText("Updating " + Math.round(f * 100) + "%")));
                log("Update ready, restarting VYRANS");
                Platform.runLater(() -> {
                    Platform.exit();
                    System.exit(0);
                });
            } catch (Exception ex) {
                log("Update failed: " + ex);
                updating = false;
                Platform.runLater(() -> {
                    updateButton.setDisable(false);
                    updateButton.setText("Update to " + release.version());
                    status.setText("Update failed: " + ex.getMessage() + " (the Update button retries)");
                });
            }
        });
    }

    /** QA helper: -Dvyran.screenshots=DIR saves a PNG of each page, then quits. */
    private void screenshots(Path dir) {
        List<String> pages = List.of("Play", "Boost", "Settings", "Console");
        javafx.animation.PauseTransition first = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(5));
        first.setOnFinished(e -> {
            try {
                java.nio.file.Files.createDirectories(dir);
                for (String page : pages) {
                    show(page);
                    stage.getScene().getRoot().applyCss();
                    stage.getScene().getRoot().layout();
                    javafx.scene.image.WritableImage img = stage.getScene().snapshot(null);
                    int w = (int) img.getWidth(), h = (int) img.getHeight();
                    java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    var reader = img.getPixelReader();
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) out.setRGB(x, y, reader.getArgb(x, y));
                    javax.imageio.ImageIO.write(out, "png", dir.resolve(page.toLowerCase() + ".png").toFile());
                }
            } catch (Exception ex) {
                ex.printStackTrace();
            }
            Platform.exit();
        });
        first.play();
    }

    @Override
    public void stop() {
        executor.shutdownNow();
        try {
            VpnManager.disconnect();
        } catch (RuntimeException ignored) {
        }
    }

    // ---------------------------------------------------------------- layout

    private Node topBar() {
        Region mark = new Region();
        mark.getStyleClass().add("logo-mark");
        Label logo = new Label("VYRANS");
        logo.getStyleClass().add("logo");
        HBox brand = new HBox(10, mark, logo);
        brand.setAlignment(Pos.CENTER_LEFT);
        brand.setOnMouseClicked(e -> show("Play"));
        brand.setStyle("-fx-cursor: hand;");

        HBox links = new HBox(2);
        links.setAlignment(Pos.CENTER);
        for (String name : List.of("Play", "Boost", "Settings", "Browser", "Console")) {
            Button b = new Button(name);
            b.getStyleClass().add("nav");
            b.setOnAction(e -> show(name));
            nav.put(name, b);
            links.getChildren().add(b);
        }
        accountButton.getStyleClass().add("cta");
        accountButton.setOnAction(e -> accountMenu());

        Region l = new Region(), r = new Region();
        HBox.setHgrow(l, Priority.ALWAYS);
        HBox.setHgrow(r, Priority.ALWAYS);
        updateButton.getStyleClass().add("cta");
        updateButton.setVisible(false);
        updateButton.setManaged(false);
        HBox bar = new HBox(10, brand, l, links, r, updateButton, accountButton);
        bar.getStyleClass().add("topbar");
        return bar;
    }

    private Node footer() {
        Label left = new Label("VYRANS " + VERSION + "  ·  Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.");
        HBox box = new HBox(left);
        box.getStyleClass().add("footer");
        return box;
    }

    private void show(String page) {
        currentPage = page;
        nav.forEach((name, b) -> {
            b.getStyleClass().remove("active");
            if (name.equals(page)) b.getStyleClass().add("active");
        });
        Node node = switch (page) {
            case "Boost" -> scroll(boostPage());
            case "Settings" -> scroll(settingsPage());
            case "Browser" -> BrowserPage.build(this);
            case "Console" -> consolePage();
            default -> playPage();
        };
        content.getChildren().setAll(node);
    }

    private static ScrollPane scroll(Node node) {
        ScrollPane pane = new ScrollPane(node);
        pane.setFitToWidth(true);
        pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return pane;
    }

    // ---------------------------------------------------------------- Play

    private Label heroVerNum;

    private Node playPage() {
        heroVerNum = new Label(versions.getValue() != null ? versions.getValue() : settings.version());
        heroVerNum.getStyleClass().add("hero-ver");
        Label verFabric = new Label("Fabric");
        verFabric.getStyleClass().add("hero-fabric");
        HBox verRow = new HBox(14, heroVerNum, verFabric);
        verRow.setAlignment(Pos.BOTTOM_LEFT);

        Label tagline = new Label("Performance unlocked");
        tagline.getStyleClass().add("hero-tagline");

        versions.setPrefWidth(0);
        versions.setMaxWidth(0);
        versions.setVisible(false);
        versions.setManaged(false);
        versions.setOnAction(e -> {
            String v = versions.getValue();
            if (v != null && !v.equals(settings.version())) {
                settings = settings.withVersion(v);
                saveSettings();
                heroVerNum.setText(v);
                refreshVersionCards();
            }
        });

        play.getStyleClass().setAll("button", "launch-btn");
        play.setText("\u25B6  Launch");
        play.setOnAction(e -> launch(false));
        play.setDisable(running);

        progress.setMaxWidth(400);
        progress.setPrefHeight(4);
        status.getStyleClass().add("muted");

        // Full-page background image
        ImageView heroImg = new ImageView();
        var heroRes = Vyran.class.getResource("card-hero.jpg");
        if (heroRes != null) {
            heroImg.setImage(new Image(heroRes.toExternalForm(), 0, 0, true, true));
            heroImg.setPreserveRatio(false);
            heroImg.setOpacity(0.55);
        }

        // Version cards in a horizontal scroll pane
        versionCards.setPadding(new Insets(0));
        versionCards.setSpacing(10);
        refreshVersionCards();

        javafx.scene.control.ScrollPane cardScroll = new javafx.scene.control.ScrollPane(versionCards);
        cardScroll.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        cardScroll.setVbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        cardScroll.setFitToHeight(true);
        cardScroll.setStyle("-fx-background: transparent; -fx-background-color: transparent;");

        Label credits = new Label("Credits to OneClient");
        credits.setStyle("-fx-font-size: 10; -fx-text-fill: rgba(255,255,255,0.2); -fx-padding: 6 0 10 0;");

        // All content stacked at the bottom
        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);

        VBox statusRow = new VBox(4, progress, status);
        statusRow.setPadding(new Insets(0, 0, 14, 0));

        VBox overlay = new VBox(spacer, verRow, tagline, play, statusRow, cardScroll, credits);
        overlay.setSpacing(4);
        overlay.setPadding(new Insets(0, 36, 0, 36));

        // Dark overlay — dims the image for readability
        Region gradient = new Region();
        gradient.setMouseTransparent(true);
        gradient.setStyle("-fx-background-color: linear-gradient(to bottom, " +
                "rgba(0,0,0,0.3) 0%, rgba(0,0,0,0.15) 30%, rgba(0,0,0,0.55) 55%, rgba(0,0,0,0.92) 100%);");

        StackPane page = new StackPane(heroImg, gradient, overlay);
        page.setStyle("-fx-background-color: #0a0a0a;");

        // Bind image to fill the page
        heroImg.fitWidthProperty().bind(page.widthProperty());
        heroImg.fitHeightProperty().bind(page.heightProperty());

        return page;
    }

    private final HBox versionCards = new HBox();

    private void refreshVersionCards() {
        versionCards.getChildren().clear();
        String current = versions.getValue() != null ? versions.getValue() : settings.version();
        String[] showcase = {"26.4", "26.2", "1.21.11", "1.20.1"};
        String[] labels = {"Latest", "Stable", "Classic", "Legacy"};
        String[] images = {"card-26.4.jpg", "card-26.2.jpg", "card-1.21.jpg", "card-1.20.jpg"};
        for (int i = 0; i < showcase.length; i++) {
            String ver = showcase[i];
            String label = labels[i];
            boolean active = ver.equals(current);

            Label vName = new Label(ver + " Fabric");
            vName.setStyle("-fx-font-weight: bold; -fx-font-size: 12; -fx-text-fill: white;");
            Label vTag = new Label(label);
            vTag.setStyle("-fx-font-size: 10; -fx-text-fill: rgba(255,255,255,0.3);");
            VBox info = new VBox(1, vName, vTag);
            info.setStyle("-fx-padding: 8 10; -fx-background-color: rgba(20,20,20,0.9); " +
                    "-fx-background-radius: 0 0 8 8;");

            StackPane thumb = new StackPane();
            thumb.setPrefHeight(100);
            thumb.setMinHeight(100);
            thumb.setMaxHeight(100);
            thumb.setStyle("-fx-background-color: #1a1a1a; -fx-background-radius: 8 8 0 0;");
            var imgRes = Vyran.class.getResource(images[i]);
            if (imgRes != null) {
                ImageView iv = new ImageView(new Image(imgRes.toExternalForm(), 0, 0, true, true));
                iv.setPreserveRatio(true);
                iv.setSmooth(true);
                iv.fitWidthProperty().bind(thumb.widthProperty());
                javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle();
                clip.setArcWidth(16);
                clip.setArcHeight(16);
                clip.widthProperty().bind(thumb.widthProperty());
                clip.setHeight(100);
                iv.setClip(clip);
                thumb.setAlignment(Pos.TOP_CENTER);
                thumb.getChildren().add(iv);
            }

            VBox card = new VBox(thumb, info);
            card.getStyleClass().add("v-card");
            if (active) card.getStyleClass().add("v-card-active");
            card.setPrefWidth(240);
            card.setMinWidth(240);
            final String fv = ver;
            card.setOnMouseClicked(e -> {
                if (versions.getItems().contains(fv)) {
                    versions.setValue(fv);
                }
            });
            card.setCursor(javafx.scene.Cursor.HAND);
            versionCards.getChildren().add(card);
        }
    }

    private void loadVersions() {
        status.setText("Loading versions...");
        executor.execute(() -> {
            try {
                List<String> list = GameInstaller.releases();
                String best = GameInstaller.bestVersion(list, settings.enabledMods());
                Platform.runLater(() -> {
                    versions.getItems().setAll(list);
                    String pick = list.contains(settings.version()) ? settings.version() : best;
                    versions.setValue(pick);
                    status.setText("Ready · " + best + " is recommended");
                });
            } catch (Exception e) {
                Platform.runLater(() -> status.setText("Could not load versions: " + e.getMessage()));
                log("Versions: " + e);
            }
        });
    }

    /** Starts the game; with {@code bench}, the VYRAN mod runs its 60-second FPS test and the game closes itself. */
    private void launch(boolean bench) {
        String version = versions.getValue();
        if (version == null) return;
        if (bench && !GameInstaller.vyranModSupports(version)) {
            status.setText("The FPS test needs the VYRAN mod: pick 26.4 or 1.21.11.");
            return;
        }
        if (account == null) {
            accountMenu();
            if (account == null) return;
        }
        running = true;
        play.setDisable(true);
        progress.setProgress(0);
        executor.execute(() -> {
            try {
                Account acc = account.refreshed();
                if (acc != account) {
                    account = acc;
                    acc.save(HOME.resolve("account.json"));
                }
                GameInstaller.Prepared prepared = new GameInstaller(HOME).prepare(version, acc, settings,
                        (step, f) -> Platform.runLater(() -> { status.setText(step); progress.setProgress(f); }),
                        this::log);
                log("Launching Minecraft " + version + " with " + settings.memoryGb() + " GB" + (bench ? " (FPS test)" : ""));
                List<String> command = new ArrayList<>(prepared.command());
                Boost.preferDedicatedGpu(settings.dedicatedGpu(), Path.of(command.get(0)));
                Path result = prepared.gameDir().resolve("vyran-benchmark.txt");
                if (bench) {
                    command.add(1, "-Dvyran.bench=60");
                    java.nio.file.Files.deleteIfExists(result);
                }
                Process process = new ProcessBuilder(command).directory(prepared.gameDir().toFile())
                        .redirectErrorStream(true).start();
                Platform.runLater(() -> {
                    status.setText(bench ? "FPS test running: hands off for about 2 minutes" : "Minecraft is running");
                    if (!bench) stage.setIconified(true);
                });
                try (BufferedReader out = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line; (line = out.readLine()) != null; ) log(line);
                }
                int code = process.waitFor();
                log("Minecraft closed (exit " + code + ")");
                int disabled = code != 0 && !bench ? GameInstaller.disableUserModsAfterCrash(prepared) : 0;
                if (disabled > 0) log("A downloaded mod stopped Minecraft from starting. Turned off " + disabled
                        + " downloaded mod(s); they are in " + prepared.userMods().resolve("disabled"));
                // Without the player's own mods in the way, a pack that never got to the title screen is the one to blame.
                DroppedMods.Pack broken = code != 0 && !bench && disabled == 0 ? GameInstaller.changePackAfterCrash(prepared, droppedMods) : null;
                if (broken != null) log("The modpack " + broken.name() + " stopped Minecraft from starting, so "
                        + (broken.boost() ? "the Boost mods stay off while it is on" : "it is turned off"));
                String benchText = bench && java.nio.file.Files.isRegularFile(result) ? benchSummary(java.nio.file.Files.readString(result)) : null;
                if (benchText != null) log("FPS test: " + benchText);
                Platform.runLater(() -> {
                    status.setText(benchText != null ? "FPS test: " + benchText
                            : disabled > 0 ? "A downloaded mod crashed the game. It is turned off now: press Play again"
                            : broken != null && broken.boost() ? broken.name() + " did not start with the Boost mods. Press Launch to run it without them"
                            : broken != null ? broken.name() + " crashed the game. It is turned off now, see Console"
                            : code == 0 ? "Ready" : "Minecraft closed with an error, see Console");
                    if (code != 0) stage.setIconified(false);
                });
            } catch (Exception e) {
                log("Launch failed: " + e);
                Platform.runLater(() -> {
                    status.setText("Launch failed: " + e.getMessage());
                    progress.setProgress(0);
                });
            } finally {
                running = false;
                Platform.runLater(() -> {
                    play.setDisable(false);
                    Updater.Release next = pendingUpdate;
                    if (next != null) installUpdate(next);
                });
            }
        });
    }

    /** "avg=743 min=500 low5=590 ..." becomes "743 FPS average, 590 in the worst 5%". */
    static String benchSummary(String raw) {
        Map<String, String> v = new LinkedHashMap<>();
        for (String part : raw.trim().split("\\s+")) {
            int i = part.indexOf("=");
            if (i > 0) v.put(part.substring(0, i), part.substring(i + 1));
        }
        return v.getOrDefault("avg", "?") + " FPS average, " + v.getOrDefault("low5", "?") + " in the worst 5%";
    }

    // ---------------------------------------------------------------- Boost

    private Node boostPage() {
        Label title = new Label("BOOST");
        title.getStyleClass().add("h2");
        Label lead = new Label("Everything here is on by default. Changes apply the next time you press Play.");
        lead.getStyleClass().add("muted");

        // Modrinth search
        TextField searchField = new TextField();
        searchField.setPromptText("Search Modrinth for mods...");
        searchField.setStyle("-fx-background-color: #1a1a1a; -fx-text-fill: white; -fx-prompt-text-fill: #666; " +
                "-fx-background-radius: 6; -fx-padding: 8 12; -fx-font-size: 13;");
        searchField.setMaxWidth(Double.MAX_VALUE);
        VBox searchResults = new VBox(6);
        searchResults.setStyle("-fx-padding: 4 0 12 0;");
        Label searchStatus = new Label("");
        searchStatus.getStyleClass().add("muted");

        searchField.setOnAction(e -> {
            String q = searchField.getText().trim();
            if (q.isEmpty()) return;
            searchStatus.setText("Searching...");
            searchResults.getChildren().clear();
            executor.execute(() -> {
                try {
                    String ver = settings.version().isEmpty() ? "1.21.11" : settings.version();
                    String encoded = java.net.URLEncoder.encode(q, java.nio.charset.StandardCharsets.UTF_8);
                    String verEnc = java.net.URLEncoder.encode("[\"versions:" + ver + "\"]", java.nio.charset.StandardCharsets.UTF_8);
                    JsonNode hits = Http.getJson("https://api.modrinth.com/v2/search?query=" + encoded +
                            "&facets=[[%22categories:fabric%22],[%22project_type:mod%22]," + verEnc + "]&limit=8").path("hits");
                    Platform.runLater(() -> {
                        searchStatus.setText(hits.size() + " results");
                        for (JsonNode hit : hits) {
                            String slug = hit.path("slug").asText();
                            String name = hit.path("title").asText();
                            String desc = hit.path("description").asText();
                            int dl = hit.path("downloads").asInt();
                            String dlStr = dl > 1_000_000 ? (dl / 1_000_000) + "M" : dl > 1_000 ? (dl / 1_000) + "K" : String.valueOf(dl);
                            Label rName = new Label(name);
                            rName.setStyle("-fx-font-weight: bold; -fx-font-size: 12; -fx-text-fill: white;");
                            Label rDesc = new Label(desc);
                            rDesc.setStyle("-fx-font-size: 11; -fx-text-fill: #999;");
                            rDesc.setWrapText(true);
                            Label rDl = new Label(dlStr + " downloads");
                            rDl.setStyle("-fx-font-size: 10; -fx-text-fill: #666;");
                            VBox info = new VBox(2, rName, rDesc, rDl);
                            HBox.setHgrow(info, Priority.ALWAYS);
                            boolean alreadyAdded = settings.enabledMods().contains(slug) ||
                                    Boost.MODS.stream().anyMatch(m -> m.slug().equals(slug));
                            Button addBtn = new Button(alreadyAdded ? "Added" : "+ Add");
                            addBtn.setDisable(alreadyAdded);
                            addBtn.setStyle("-fx-background-color: " + (alreadyAdded ? "#333" : "#4CAF50") +
                                    "; -fx-text-fill: white; -fx-background-radius: 4; -fx-font-size: 11; -fx-cursor: hand;");
                            addBtn.setOnAction(ev -> {
                                List<String> mods = new ArrayList<>(settings.enabledMods());
                                if (!mods.contains(slug)) { mods.add(slug); settings = settings.withMods(mods); saveSettings(); }
                                addBtn.setText("Added");
                                addBtn.setDisable(true);
                                addBtn.setStyle("-fx-background-color: #333; -fx-text-fill: white; -fx-background-radius: 4; -fx-font-size: 11;");
                            });
                            HBox resultRow = new HBox(10, info, addBtn);
                            resultRow.setAlignment(Pos.CENTER_LEFT);
                            resultRow.setStyle("-fx-background-color: #1a1a1a; -fx-padding: 10; -fx-background-radius: 6;");
                            searchResults.getChildren().add(resultRow);
                        }
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> searchStatus.setText("Search failed: " + ex.getMessage()));
                }
            });
        });

        VBox droppedList = new VBox();
        Node dropZone = dropZone(droppedList);
        fillDroppedList(droppedList);

        VBox searchBox = new VBox(6, searchField, searchStatus, searchResults);
        searchBox.setStyle("-fx-padding: 0 0 16 0;");

        // Filter field for installed mods
        TextField filterField = new TextField();
        filterField.setPromptText("Filter installed mods...");
        filterField.setStyle("-fx-background-color: #1a1a1a; -fx-text-fill: white; -fx-prompt-text-fill: #666; " +
                "-fx-background-radius: 6; -fx-padding: 8 12; -fx-font-size: 13;");
        filterField.setMaxWidth(Double.MAX_VALUE);

        VBox rows = new VBox();
        List<String> enabled = new ArrayList<>(settings.enabledMods());

        record ModRow(Boost.Mod mod, Node node) {}
        List<ModRow> allModRows = new ArrayList<>();
        int i = 1;
        for (Boost.Mod mod : Boost.MODS) {
            CheckBox box = new CheckBox();
            box.setSelected(enabled.contains(mod.slug()));
            box.setOnAction(e -> {
                if (box.isSelected()) { if (!enabled.contains(mod.slug())) enabled.add(mod.slug()); }
                else enabled.remove(mod.slug());
                settings = settings.withMods(enabled);
                saveSettings();
            });
            Node r = row(i++, mod.label(), mod.about(), box);
            allModRows.add(new ModRow(mod, r));
            rows.getChildren().add(r);
        }

        filterField.textProperty().addListener((obs, old, text) -> {
            String q = text.trim().toLowerCase();
            rows.getChildren().clear();
            for (ModRow mr : allModRows) {
                if (q.isEmpty() || mr.mod().label().toLowerCase().contains(q)
                        || mr.mod().about().toLowerCase().contains(q)
                        || mr.mod().slug().toLowerCase().contains(q)) {
                    rows.getChildren().add(mr.node());
                }
            }
        });

        VBox filterBox = new VBox(6, filterField);
        filterBox.setStyle("-fx-padding: 0 0 8 0;");

        VBox page = new VBox(title, lead, dropZone, droppedList, searchBox, filterBox, rows);
        page.getStyleClass().add("page");
        // Anywhere on the page works, not only inside the box.
        page.setOnDragOver(e -> {
            if (!adding && droppable(e.getDragboard())) {
                e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
                if (!dropZone.getStyleClass().contains("drop-zone-over")) dropZone.getStyleClass().add("drop-zone-over");
            }
            e.consume();
        });
        page.setOnDragExited(e -> dropZone.getStyleClass().remove("drop-zone-over"));
        page.setOnDragDropped(e -> {
            boolean take = !adding && droppable(e.getDragboard());
            if (take) addDropped(e.getDragboard().getFiles().stream().map(java.io.File::toPath).toList(), droppedList);
            e.setDropCompleted(take);
            e.consume();
        });
        return page;
    }

    // Dropped mods: state that survives page switches.
    private final DroppedMods droppedMods = new DroppedMods(HOME, this::log);
    private final Label dropStatus = new Label("");
    private volatile boolean adding;

    private static boolean droppable(javafx.scene.input.Dragboard board) {
        return board.hasFiles() && board.getFiles().stream().anyMatch(f -> DroppedMods.accepts(f.toPath()));
    }

    /** The version mods are added to: the one Play would start. */
    private String playVersion() {
        return versions.getValue() != null ? versions.getValue() : settings.version();
    }

    private Node dropZone(VBox list) {
        Label head = new Label("Drop mods or a modpack here");
        head.getStyleClass().add("row-title");
        String version = playVersion();
        Label about = new Label("Mods (.jar) are added to " + (version.isEmpty() ? "the version on the Play tab" : version)
                + ". Modpacks (.mrpack) pick their own version.");
        about.getStyleClass().add("row-about");
        about.setWrapText(true);
        Button browse = new Button("Choose files");
        browse.getStyleClass().add("ghost");
        browse.setOnAction(e -> {
            javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
            chooser.setTitle("Add mods or a modpack");
            chooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("Mods and modpacks", "*.jar", "*.mrpack", "*.zip"));
            List<java.io.File> files = chooser.showOpenMultipleDialog(stage);
            if (files != null && !files.isEmpty()) addDropped(files.stream().map(java.io.File::toPath).toList(), list);
        });
        dropStatus.setWrapText(true);
        dropStatus.managedProperty().bind(dropStatus.textProperty().isNotEmpty());
        VBox text = new VBox(4, head, about, dropStatus);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox zone = new HBox(20, text, browse);
        zone.getStyleClass().add("drop-zone");
        return zone;
    }

    private void addDropped(List<Path> files, VBox list) {
        if (adding) return;
        String version = playVersion();
        if (version.isEmpty()) {
            dropStatus.setText("The version list is still loading. Try again in a moment.");
            return;
        }
        adding = true;
        List<String> known = List.copyOf(versions.getItems());
        dropStatus.setText("Adding...");
        executor.execute(() -> {
            List<DroppedMods.Result> results;
            try {
                results = droppedMods.add(files, version, known, s -> Platform.runLater(() -> dropStatus.setText(s)));
            } catch (RuntimeException e) {
                log("Mods: " + e);
                results = List.of(new DroppedMods.Result(false, "Could not add that: " + e.getMessage(), null));
            }
            List<DroppedMods.Result> done = results;
            Platform.runLater(() -> {
                adding = false;
                done.stream().map(DroppedMods.Result::game).filter(java.util.Objects::nonNull).reduce((a, b) -> b).ifPresent(game -> {
                    settings = settings.withVersion(game);
                    saveSettings();
                    versions.setValue(game);
                });
                String message = String.join("\n", done.stream().map(r -> (r.ok() ? "" : "Not added: ") + r.message()).toList());
                dropStatus.setText(running && done.stream().anyMatch(DroppedMods.Result::ok)
                        ? message + "\nMinecraft is open: restart it to load this." : message);
                // The page may have been rebuilt, and a pack changes the version the page is about.
                if (currentPage.equals("Boost")) show("Boost");
                else fillDroppedList(list);
            });
        });
    }

    /** The packs, and the player's own mods for the chosen version. */
    private void fillDroppedList(VBox list) {
        String version = playVersion();
        executor.execute(() -> {
            List<DroppedMods.Pack> packs = droppedMods.packs();
            List<ModJar> mods = version.isEmpty() ? List.of() : droppedMods.mods(version);
            Platform.runLater(() -> {
                list.getChildren().clear();
                int n = 1;
                for (DroppedMods.Pack pack : packs) {
                    CheckBox on = new CheckBox();
                    on.setSelected(pack.on());
                    on.setOnAction(e -> changeDropped(list, () -> droppedMods.setOn(pack, on.isSelected())));
                    list.getChildren().add(row(n++, pack.name(), "Modpack for " + pack.game() + (!pack.on() ? ". Off."
                            : pack.boost() ? ". On, together with the Boost mods that fit it."
                            : ". On, without the Boost mods below: they do not work together."),
                            new HBox(14, on, removeButton(list, pack.name(), () -> droppedMods.removePack(pack)))));
                }
                for (ModJar mod : mods) {
                    String name = mod.own().name();
                    list.getChildren().add(row(n++, name, "Your mod for " + version + ", version " + mod.own().version(),
                            removeButton(list, name, () -> droppedMods.removeMod(mod.file()))));
                }
            });
        });
    }

    private interface FileChange {
        void run() throws java.io.IOException;
    }

    private Button removeButton(VBox list, String name, FileChange change) {
        Button remove = new Button("Remove");
        remove.getStyleClass().add("ghost");
        remove.setMinWidth(Region.USE_PREF_SIZE);
        remove.setOnAction(e -> {
            remove.setDisable(true);
            dropStatus.setText(name + " removed");
            changeDropped(list, change);
        });
        return remove;
    }

    private void changeDropped(VBox list, FileChange change) {
        executor.execute(() -> {
            try {
                change.run();
            } catch (java.io.IOException e) {
                log("Mods: " + e);
                Platform.runLater(() -> dropStatus.setText("That did not work: " + e.getMessage()));
            }
            Platform.runLater(() -> fillDroppedList(list));
        });
    }

    private static Node row(int n, String title, String about, Node control) {
        Label num = new Label(String.format("%02d", n));
        num.getStyleClass().add("row-num");
        Label t = new Label(title);
        t.getStyleClass().add("row-title");
        Label a = new Label(about);
        a.getStyleClass().add("row-about");
        a.setWrapText(true);
        VBox text = new VBox(4, t, a);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox row = new HBox(num, text, control);
        row.getStyleClass().add("row");
        return row;
    }

    // ---------------------------------------------------------------- Settings

    private Node settingsPage() {
        Label title = new Label("SETTINGS");
        title.getStyleClass().add("h2");
        Label lead = new Label("Changes apply the next time you press Play.");
        lead.getStyleClass().add("muted");

        VBox rows = new VBox();
        int i = 1;

        ComboBox<String> runtimeBox = new ComboBox<>();
        runtimeBox.getItems().addAll(Settings.RUNTIME_LABELS);
        int idx = Settings.RUNTIMES.indexOf(settings.runtime());
        runtimeBox.getSelectionModel().select(idx >= 0 ? idx : 0);
        runtimeBox.setPrefWidth(220);
        runtimeBox.setOnAction(e -> {
            int sel = runtimeBox.getSelectionModel().getSelectedIndex();
            if (sel >= 0) { settings = settings.withRuntime(Settings.RUNTIMES.get(sel)); saveSettings(); }
        });
        rows.getChildren().add(row(i++, "Java Runtime",
                "Which Java to use for the game. VYRANS Official is recommended.", runtimeBox));

        CheckBox uncap = new CheckBox();
        uncap.setSelected(settings.uncapFps());
        uncap.setOnAction(e -> { settings = settings.withUncap(uncap.isSelected()); saveSettings(); });
        rows.getChildren().add(row(i++, "Uncapped FPS", "Turns V-Sync off and the frame limit to Unlimited each launch.", uncap));

        CheckBox gpu = new CheckBox();
        gpu.setSelected(settings.dedicatedGpu());
        gpu.setOnAction(e -> { settings = settings.withGpu(gpu.isSelected()); saveSettings(); });
        rows.getChildren().add(row(i++, "Dedicated GPU", "Tells Windows to run the game on your graphics card, not the built-in chip.", gpu));

        int maxGb = Math.max(4, (int) (((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory
                .getOperatingSystemMXBean()).getTotalMemorySize() >> 30) - 2);
        Slider memory = new Slider(2, Math.min(16, maxGb), Math.min(settings.memoryGb(), Math.min(16, maxGb)));
        memory.setMajorTickUnit(1);
        memory.setMinorTickCount(0);
        memory.setSnapToTicks(true);
        memory.setPrefWidth(260);
        Label memLabel = new Label(settings.memoryGb() + " GB");
        memLabel.setMinWidth(50);
        memory.valueProperty().addListener((o, a, b) -> memLabel.setText(b.intValue() + " GB"));
        memory.valueChangingProperty().addListener((o, a, changing) -> {
            if (!changing) { settings = settings.withMemory((int) memory.getValue()); saveSettings(); }
        });
        memory.setOnMouseReleased(e -> { settings = settings.withMemory((int) memory.getValue()); saveSettings(); });
        rows.getChildren().add(row(i, "Memory", "More is not faster. 4\u20136 GB is right for almost everyone.",
                new HBox(10, memory, memLabel)));

        VBox page = new VBox(title, lead, rows);
        page.getStyleClass().add("page");
        return page;
    }

    // ---------------------------------------------------------------- Console

    private Node consolePage() {
        Label title = new Label("CONSOLE");
        title.getStyleClass().add("h2");
        Button folder = new Button("Open game folder");
        folder.getStyleClass().add("ghost");
        folder.setOnAction(e -> executor.execute(() -> {
            try {
                java.nio.file.Files.createDirectories(HOME.resolve("game"));
                java.awt.Desktop.getDesktop().open(HOME.resolve("game").toFile());
            } catch (Exception ex) {
                log("Could not open folder: " + ex.getMessage());
            }
        }));
        Button copy = new Button("Copy log");
        copy.getStyleClass().add("ghost");
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(console.getText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        HBox buttons = new HBox(10, folder, copy);
        VBox.setVgrow(console, Priority.ALWAYS);
        VBox page = new VBox(title, buttons, console);
        page.getStyleClass().add("page");
        return page;
    }

    // ---------------------------------------------------------------- account

    private void refreshAccount() {
        accountButton.setText(account == null ? "Sign in" : account.label());
    }

    private void accountMenu() {
        if (account != null) {
            MenuItem out = new MenuItem("Sign out");
            out.setOnAction(e -> {
                account = null;
                try {
                    java.nio.file.Files.deleteIfExists(HOME.resolve("account.json"));
                } catch (java.io.IOException ignored) {
                }
                refreshAccount();
            });
            new ContextMenu(out).show(accountButton, javafx.geometry.Side.BOTTOM, 0, 4);
            return;
        }
        ButtonType microsoft = new ButtonType("Sign in with Microsoft");
        ButtonType ely = new ButtonType("Sign in with Ely.by");
        ButtonType offline = new ButtonType("Play offline");
        TextField name = new TextField();
        name.setPromptText("Offline name");
        Label info = new Label("Microsoft: official servers.  Ely.by: Ely.by servers and skins.\nOffline: singleplayer and offline servers (type a name below).");
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle("VYRANS");
        dialog.getDialogPane().getStylesheets().add(Vyran.class.getResource("vyran.css").toExternalForm());
        dialog.getDialogPane().setContent(new VBox(12, info, name));
        dialog.getDialogPane().getButtonTypes().addAll(microsoft, ely, offline, ButtonType.CANCEL);
        ButtonType pick = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (pick == offline) {
            String n = name.getText().trim();
            if (!n.matches("[A-Za-z0-9_]{3,16}")) {
                alert("Offline names are 3 to 16 letters, numbers or _.");
                return;
            }
            setAccount(Account.offline(n));
        } else if (pick == microsoft) {
            microsoftSignIn();
        } else if (pick == ely) {
            elyBySignIn();
        }
    }

    private void elyBySignIn() {
        TextField user = new TextField();
        user.setPromptText("Ely.by username or e-mail");
        javafx.scene.control.PasswordField pass = new javafx.scene.control.PasswordField();
        pass.setPromptText("Password (two-factor: password:123456)");
        Label error = new Label();
        error.setStyle("-fx-text-fill: #ff8a80;");
        error.setWrapText(true);
        error.setMaxWidth(380);
        ButtonType signIn = new ButtonType("Sign in");
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle("Sign in with Ely.by");
        dialog.getDialogPane().getStylesheets().add(Vyran.class.getResource("vyran.css").toExternalForm());
        dialog.getDialogPane().setContent(new VBox(10, new Label("Sign in with your ely.by account."), user, pass, error));
        dialog.getDialogPane().getButtonTypes().addAll(signIn, ButtonType.CANCEL);
        Button button = (Button) dialog.getDialogPane().lookupButton(signIn);
        // Keep the dialog open while signing in, and on a wrong password.
        button.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            button.setDisable(true);
            error.setText("Signing in...");
            String u = user.getText(), p = pass.getText();
            executor.execute(() -> {
                try {
                    Account acc = Account.elyBy(u, p);
                    Platform.runLater(() -> {
                        setAccount(acc);
                        dialog.close();
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        error.setText(ex.getMessage());
                        button.setDisable(false);
                    });
                }
            });
        });
        Platform.runLater(user::requestFocus);
        dialog.showAndWait();
    }

    private void microsoftSignIn() {
        Label code = new Label("...");
        code.getStyleClass().add("code");
        Label hint = new Label("Opening microsoft.com/devicelogin. Enter this code there (it is already copied):");
        Dialog<Void> wait = new Dialog<>();
        wait.initOwner(stage);
        wait.setTitle("Sign in with Microsoft");
        wait.getDialogPane().getStylesheets().add(Vyran.class.getResource("vyran.css").toExternalForm());
        wait.getDialogPane().setContent(new VBox(14, hint, code));
        wait.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        var task = executor.submit(() -> {
            try {
                Account acc = Account.signIn(dc -> Platform.runLater(() -> {
                    code.setText(dc.code());
                    ClipboardContent c = new ClipboardContent();
                    c.putString(dc.code());
                    Clipboard.getSystemClipboard().setContent(c);
                    getHostServices().showDocument(dc.url());
                }));
                Platform.runLater(() -> {
                    setAccount(acc);
                    wait.close();
                });
            } catch (InterruptedException ignored) {
                // cancelled
            } catch (Exception e) {
                Platform.runLater(() -> {
                    wait.close();
                    alert("Sign-in failed: " + e.getMessage());
                });
            }
            return null;
        });
        wait.showAndWait();
        task.cancel(true);
    }

    private void setAccount(Account acc) {
        account = acc;
        try {
            acc.save(HOME.resolve("account.json"));
        } catch (java.io.IOException e) {
            log("Could not save account: " + e.getMessage());
        }
        refreshAccount();
    }

    private void alert(String text) {
        Alert a = new Alert(Alert.AlertType.WARNING, text, ButtonType.OK);
        a.initOwner(stage);
        a.setHeaderText(null);
        a.getDialogPane().getStylesheets().add(Vyran.class.getResource("vyran.css").toExternalForm());
        a.showAndWait();
    }

    private void saveSettings() {
        try {
            settings.save(HOME.resolve("settings.json"));
        } catch (java.io.IOException e) {
            log("Could not save settings: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- FeatureHost

    @Override public Stage stage() { return stage; }

    @Override public ExecutorService executor() { return executor; }

    @Override public void log(String line) {
        Platform.runLater(() -> {
            console.appendText(line + "\n");
            if (console.getLength() > 400_000) console.deleteText(0, console.getLength() - 300_000);
        });
    }

    @Override public void themeChanged() {
        if (!currentPage.equals("Browser")) show(currentPage);
    }
}
