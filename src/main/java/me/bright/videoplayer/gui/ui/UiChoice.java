package me.bright.videoplayer.gui.ui;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A rounded field that cycles through values: click for the next one, right-click for the previous. */
public final class UiChoice<T> extends AbstractButton {
    private final String label;
    private final List<T> values;
    private final Function<T, String> names;
    private final Function<T, String> tooltips;
    private final Consumer<T> onChange;
    private int index;

    public UiChoice(String label, List<T> values, T current, Function<T, String> names,
                    Function<T, String> tooltips, int width, Consumer<T> onChange) {
        super(0, 0, width, UiTextField.HEIGHT, Component.literal(label));
        this.label = label;
        this.values = List.copyOf(values);
        this.names = names;
        this.tooltips = tooltips;
        this.onChange = onChange;
        this.index = Math.max(0, this.values.indexOf(current));
        refreshTooltip();
    }

    public T value() {
        return values.get(index);
    }

    private void cycle(int direction) {
        index = Math.floorMod(index + direction, values.size());
        onChange.accept(value());
        refreshTooltip();
    }

    private void refreshTooltip() {
        if (tooltips != null) {
            setTooltip(Tooltip.create(Component.literal(tooltips.apply(value()))));
        }
    }

    @Override
    protected boolean isValidClickButton(MouseButtonInfo info) {
        return info.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT || info.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        boolean backwards = event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT
            || (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0;
        cycle(backwards ? -1 : 1);
    }

    @Override
    public void onPress(InputWithModifiers input) {
        cycle((input.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 ? -1 : 1);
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
        Ui.text(g, font, label, x + 10, y + 6, active ? Ui.TEXT_MUTED : Ui.TEXT_FAINT);
        String name = Ui.ellipsize(font, names.apply(value()), w - 36);
        Ui.text(g, font, name, x + 10, y + 17, active ? Ui.TEXT : Ui.TEXT_FAINT);

        // Two small chevrons on the right hint that the value cycles.
        int arrowColor = active ? (hot ? Ui.TEXT : Ui.TEXT_MUTED) : Ui.TEXT_FAINT;
        int cx = x + w - 15;
        int cy = y + h / 2;
        for (int i = 0; i < 3; i++) {
            g.fill(cx - i, cy - 5 + i, cx + i + 1, cy - 4 + i, arrowColor);
            g.fill(cx - i, cy + 4 - i, cx + i + 1, cy + 5 - i, arrowColor);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }

    @Override
    public Component getMessage() {
        return Component.literal(label + ": " + names.apply(value()));
    }
}
