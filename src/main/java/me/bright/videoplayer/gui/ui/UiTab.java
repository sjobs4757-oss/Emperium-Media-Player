package me.bright.videoplayer.gui.ui;

import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

/** A header item from the design, a dot and a label, used as a tab: the selected tab's dot is blue. */
public final class UiTab extends AbstractButton {
    private final String label;
    private final BooleanSupplier selected;
    private final Runnable onSelect;

    public UiTab(String label, BooleanSupplier selected, Runnable onSelect) {
        super(0, 0, Ui.dotLabelWidth(Minecraft.getInstance().font, label) + 4, 16, Component.literal(label));
        this.label = label;
        this.selected = selected;
        this.onSelect = onSelect;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        onSelect.run();
    }

    @Override
    protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        boolean isSelected = selected.getAsBoolean();
        boolean hot = isHoveredOrFocused();
        int dot = isSelected ? Ui.ACCENT : hot ? Ui.TEXT_FAINT : Ui.DOT_IDLE;
        int text = isSelected || hot ? Ui.TEXT : Ui.TEXT_MUTED;
        Ui.dotLabel(g, font, label, getX() + 2, getY() + getHeight() / 2, dot, text);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
