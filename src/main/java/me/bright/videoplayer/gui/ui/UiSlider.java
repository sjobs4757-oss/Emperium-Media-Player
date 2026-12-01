package me.bright.videoplayer.gui.ui;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** A rounded field with a label, the current value, and a thin blue track with a round knob. */
public final class UiSlider extends AbstractSliderButton {
    private static final int TRACK_INSET = 10;

    private final String label;
    private final double min;
    private final double max;
    private final double step;
    private final DoubleFunction<String> format;
    private final DoubleConsumer onChange;

    public UiSlider(String label, double min, double max, double step, double current, int width,
                    DoubleFunction<String> format, DoubleConsumer onChange) {
        super(0, 0, width, UiTextField.HEIGHT, Component.empty(), toFraction(current, min, max));
        this.label = label;
        this.min = min;
        this.max = max;
        this.step = step;
        this.format = format;
        this.onChange = onChange;
        updateMessage();
    }

    public UiSlider withTooltip(String text) {
        setTooltip(Tooltip.create(Component.literal(text)));
        return this;
    }

    private static double toFraction(double value, double min, double max) {
        return max <= min ? 0.0 : Math.max(0.0, Math.min(1.0, (value - min) / (max - min)));
    }

    private double current() {
        double raw = min + (max - min) * value;
        double snapped = step > 0 ? Math.round((raw - min) / step) * step + min : raw;
        return Math.max(min, Math.min(max, snapped));
    }

    private double trackLeft() {
        return getX() + TRACK_INSET;
    }

    private double trackWidth() {
        return Math.max(1, getWidth() - TRACK_INSET * 2);
    }

    private void setFromMouse(double mouseX) {
        setValue(Math.max(0.0, Math.min(1.0, (mouseX - trackLeft()) / trackWidth())));
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        super.onClick(event, doubleClick);
        setFromMouse(event.x());
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
        super.onDrag(event, dragX, dragY);
        setFromMouse(event.x());
    }

    @Override
    protected void updateMessage() {
        setMessage(Component.literal(label + ": " + format.apply(current())));
    }

    @Override
    protected void applyValue() {
        onChange.accept(current());
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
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

        String valueText = format.apply(current());
        Ui.text(g, font, label, x + TRACK_INSET, y + 6, active ? Ui.TEXT_MUTED : Ui.TEXT_FAINT);
        Ui.text(g, font, valueText, x + w - TRACK_INSET - font.width(valueText), y + 6,
            active ? Ui.TEXT : Ui.TEXT_FAINT);

        double trackY = y + h - 9;
        double trackHeight = 3;
        double left = trackLeft();
        double width = trackWidth();
        double knobX = left + width * value;
        Ui.pill(g, left, trackY, width, trackHeight, active ? Ui.TRACK : Ui.FIELD_DISABLED);
        Ui.pill(g, left, trackY, Math.max(trackHeight, knobX - left), trackHeight,
            active ? Ui.ACCENT : Ui.ACCENT_DISABLED);
        Ui.circle(g, knobX, trackY + trackHeight / 2.0, hot ? 4.5 : 4.0, active ? Ui.KNOB : Ui.TEXT_FAINT);
        handleCursor(g);
    }
}
