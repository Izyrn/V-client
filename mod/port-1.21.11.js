// Generates the Minecraft 1.21.11 sources of the VYRAN mod from the 26.4 sources (src/main/java).
// 26.x renamed a few GUI APIs; everything else is the same. Run: node mod/port-1.21.11.js
const fs = require("fs");
const path = require("path");
const from = path.join(__dirname, "src/main/java/com/vyran/mod");
const to = path.join(__dirname, "v1_21_11/src/main/java/com/vyran/mod");
fs.mkdirSync(to, { recursive: true });
for (const f of fs.readdirSync(to)) fs.unlinkSync(path.join(to, f));

const rules = [
  // drawing
  [/GuiGraphicsExtractor/g, "GuiGraphics"],
  [/\bg\.text\(/g, "g.drawString("],
  [/import net\.minecraft\.client\.gui\.GuiPipeline;\r?\n/g, ""],
  [/GuiPipeline\.TEXTURED/g, "net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED"],
  // screens
  [/mc\.gui\.screen\(\)/g, "mc.screen"],
  [/\.gui\.setScreen\(/g, ".setScreen("],
  [/public void extractRenderState\(GuiGraphics g\) \{/g, "public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {"],
  [/super\.extractRenderState\(g\);/g, "super.render(g, mouseX, mouseY, delta);"],
  [/protected void extractContents\(GuiGraphics g\) \{/g, "protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float delta) {"],
  [/public void extractBackground\(GuiGraphics g\) \{/g, "public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {"],
  [/extractPanorama\(g\);/g, "renderPanorama(g, delta);"],
  [/extractBlurredBackground\(g\);/g, "renderBlurredBackground(g);"],
  [/extractMenuBackground\(g\);/g, "renderMenuBackground(g);"],
  [/widget\.extractRenderState\(g\);/g, "widget.render(g, mouseX, mouseY, delta);"],
  // key bindings and HUD
  [/keymapping\.v1\.KeyMappingHelper/g, "keybinding.v1.KeyBindingHelper"],
  [/KeyMappingHelper\.registerKeyMapping/g, "KeyBindingHelper.registerKeyBinding"],
  [/g -> drawHud\(g\)/g, "(g, tick) -> drawHud(g)"],
  // world creation settings
  [/new LevelSettings\.DifficultySettings\(Difficulty\.PEACEFUL, false, false\), false,\s*WorldDataConfiguration\.DEFAULT\)/g,
   "false, Difficulty.PEACEFUL, false,\n                                new net.minecraft.world.level.gamerules.GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()), WorldDataConfiguration.DEFAULT)"],
];

for (const f of fs.readdirSync(from).filter(f => f.endsWith(".java"))) {
  let s = fs.readFileSync(path.join(from, f), "utf8");
  for (const [re, rep] of rules) s = s.replace(re, rep);
  fs.writeFileSync(path.join(to, f), s);
}
console.log("Ported", fs.readdirSync(to).length, "files to", to);
