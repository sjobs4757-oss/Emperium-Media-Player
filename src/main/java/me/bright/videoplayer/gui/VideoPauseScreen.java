package me.bright.videoplayer.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.input.MouseButtonEvent;

/** Vanilla pause menu with the active Video Player rendered above its controls. */
public final class VideoPauseScreen extends PauseScreen {
    public VideoPauseScreen(boolean showPauseMenu) {
        super(showPauseMenu);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.nextStratum();
        VideoOverlay.renderInteractive(graphics, getFont(), mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && VideoOverlay.beginScrub(event.x(), event.y())) {
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (event.button() == 0 && VideoOverlay.updateScrub(event.x(), event.y())) {
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0 && VideoOverlay.endScrub(event.x(), event.y())) {
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void removed() {
        VideoOverlay.cancelScrub();
        super.removed();
    }
}
