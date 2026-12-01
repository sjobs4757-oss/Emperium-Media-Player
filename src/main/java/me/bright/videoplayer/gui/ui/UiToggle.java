package me.bright.videoplayer.gui.ui;

import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

/** A rounded field with a label and an on/off switch. */
public final class UiToggle extends AbstractButton {
    private final String label;
    private final Consumer<Boolean> onChange;
    private boolean value;

    public UiToggle(String label, boolean value, int width, String tooltip, Consumer<Boolean> onChange) {
        super(0, 0, width, UiTextField.HEIGHT, Component.literal(label));
        this.label = label;
        this.value = value;
        this.onChange = onChange;
        if (tooltip != null) {
            setTooltip(Tooltip.create(Component.literal(tooltip)));
        }
    }

    public boolean value() {
        return value;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        value = !value;
        onChange.accept(value);
    }

    @Override
    protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean hot = active && isHoveredOrFocused();
        int fill = !active ? Ui.FIELD_DISABLED : hot ? Ui.FIELD_HOVER : Ui.FIELD;
        double radius = Math.min(14.0, h / 2.0);
        if (isFocused()) {
            Ui.roundRectBordered(g, x, y, w, h, radius, fill, Ui.ACCENT, Math.max(1, Ui.scale() / 2));
        } else {
            Ui.roundRect(g, x, y, w, h, radius, fill);
        }

        int trackW = 22;
        int trackH = 12;
        int trackX = x + w - 10 - trackW;
        int trackY = y + (h - trackH) / 2;
        Ui.text(g, font, Ui.ellipsize(font, label, trackX - x - 16), x + 10, y + (h - font.lineHeight) / 2 + 1,
            active ? Ui.TEXT : Ui.TEXT_FAINT);
        int trackColor = !active ? Ui.FIELD_DISABLED : value ? Ui.ACCENT : Ui.TRACK;
        Ui.pill(g, trackX, trackY, trackW, trackH, trackColor);
        double knobRadius = trackH / 2.0 - 2.0;
        double knobX = value ? trackX + trackW - 2 - knobRadius : trackX + 2 + knobRadius;
        Ui.circle(g, knobX, trackY + trackH / 2.0, knobRadius, active ? Ui.KNOB : Ui.TEXT_FAINT);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
