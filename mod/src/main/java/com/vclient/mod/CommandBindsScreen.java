package com.vclient.mod;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/** Command Binds editor: what each bound key sends. Starting with "/" it runs a command, otherwise it chats. */
public final class CommandBindsScreen extends Screen {
    private final TextFieldWidget[] fields = new TextFieldWidget[4];

    public CommandBindsScreen() {
        super(Text.literal("Command Binds"));
    }

    @Override
    protected void init() {
        int left = width / 2 - 130;
        int top = height / 2 - 60;
        for (int i = 0; i < fields.length; i++) {
            String previous = fields[i] == null ? VConfig.text("bind" + (i + 1)) : fields[i].getText();
            TextFieldWidget field = new TextFieldWidget(textRenderer, left + 60, top + i * 26, 200, 20,
                    Text.literal("Bind " + (i + 1)));
            field.setMaxLength(256);
            field.setPlaceholder(Text.literal("/spawn   or   gg"));
            field.setText(previous);
            fields[i] = field;
            addDrawableChild(field);
        }
        addDrawableChild(ButtonWidget.builder(Text.literal("Save"), button -> close())
                .dimensions(left + 60, top + fields.length * 26 + 4, 200, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int left = width / 2 - 130;
        int top = height / 2 - 60;
        context.drawCenteredTextWithShadow(textRenderer, "Command Binds", width / 2, top - 32, Hud.ACCENT);
        context.drawCenteredTextWithShadow(textRenderer, "Pick each key in the module settings",
                width / 2, top - 20, Hud.MUTED);
        for (int i = 0; i < fields.length; i++) {
            String key = KeyNames.name(VConfig.integer(Module.COMMAND_BINDS, "key" + (i + 1)));
            context.drawText(textRenderer, textRenderer.trimToWidth(key, 56), left, top + i * 26 + 6, Hud.TEXT, true);
        }
    }

    @Override
    public void removed() {
        for (int i = 0; i < fields.length; i++) {
            if (fields[i] != null) VConfig.setText("bind" + (i + 1), fields[i].getText());
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
