package me.bright.videoplayer.gui;

import java.util.Locale;

import me.bright.videoplayer.VideoPlayerConfig;
import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.VideoProjector;
import me.bright.videoplayer.gui.ui.Ui;
import me.bright.videoplayer.gui.ui.UiButton;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Drag the Screen-mode video window to move it; scroll (or use the buttons) to resize it. */
public final class OverlayEditorScreen extends Screen {
    private static final double SCALE_STEP = 0.05;
    private static final int TOOLBAR_HEIGHT = 34;

    private final Screen parent;
    private boolean dragging;
    private double grabX;
    private double grabY;
    private int toolbarX;
    private int toolbarY;
    private int toolbarW;

    public OverlayEditorScreen(Screen parent) {
        super(Component.literal("Move video window"));
        this.parent = parent;
    }

    private static VideoPlayerConfig config() {
        return VideoPlayerMod.config();
    }

    @Override
    protected void init() {
        int buttonW = 64;
        int gap = 6;
        toolbarW = buttonW * 4 + gap * 3 + 12;
        toolbarX = (width - toolbarW) / 2;
        toolbarY = height - TOOLBAR_HEIGHT - 8;
        int x = toolbarX + 6;
        int y = toolbarY + (TOOLBAR_HEIGHT - 22) / 2;

        UiButton smaller = addRenderableWidget(UiButton.secondary("Smaller", buttonW, b -> resize(-2 * SCALE_STEP)));
        smaller.setPosition(x, y);
        UiButton bigger = addRenderableWidget(UiButton.secondary("Bigger", buttonW, b -> resize(2 * SCALE_STEP)));
        bigger.setPosition(x + (buttonW + gap), y);
        UiButton reset = addRenderableWidget(UiButton.secondary("Reset", buttonW, b -> {
            config().overlayX = 0.5;
            config().overlayY = 0.5;
            config().overlayScale = 1.0;
        }));
        reset.setPosition(x + (buttonW + gap) * 2, y);
        UiButton done = addRenderableWidget(UiButton.primary("Done", buttonW, b -> onClose()));
        done.setPosition(x + (buttonW + gap) * 3, y);
    }

    private void resize(double delta) {
        VideoPlayerConfig config = config();
        // Keep the window's centre where it is while it grows or shrinks.
        VideoOverlay.Placement before = VideoOverlay.placement(width, height);
        double centreX = before.x() + before.width() / 2.0;
        double centreY = before.y() + before.height() / 2.0;
        config.overlayScale = Math.max(0.25, Math.min(4.0, config.overlayScale + delta));
        VideoOverlay.Placement after = VideoOverlay.placement(width, height);
        moveTo(centreX - after.width() / 2.0, centreY - after.height() / 2.0);
    }

    private void moveTo(double x, double y) {
        VideoOverlay.Placement placement = VideoOverlay.placement(width, height);
        double freeX = Math.max(1, width - placement.width());
        double freeY = Math.max(1, height - placement.height());
        config().overlayX = Math.max(0.0, Math.min(1.0, x / freeX));
        config().overlayY = Math.max(0.0, Math.min(1.0, y / freeY));
    }

    private boolean overToolbar(double x, double y) {
        return x >= toolbarX && x < toolbarX + toolbarW && y >= toolbarY && y < toolbarY + TOOLBAR_HEIGHT;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick) || overToolbar(event.x(), event.y())) {
            return true;
        }
        VideoOverlay.Placement p = VideoOverlay.placement(width, height);
        if (event.button() == 0 && event.x() >= p.x() && event.x() < p.x() + p.width()
            && event.y() >= p.y() && event.y() < p.y() + p.height()) {
            dragging = true;
            grabX = event.x() - p.x();
            grabY = event.y() - p.y();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (dragging) {
            moveTo(event.x() - grabX, event.y() - grabY);
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging && event.button() == 0) {
            dragging = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0.0) {
            resize(Math.signum(scrollY) * SCALE_STEP);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        // Arrow keys nudge the window one pixel (Shift: ten).
        int step = (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 ? 10 : 1;
        VideoOverlay.Placement p = VideoOverlay.placement(width, height);
        switch (event.key()) {
            case GLFW.GLFW_KEY_LEFT -> moveTo(p.x() - step, p.y());
            case GLFW.GLFW_KEY_RIGHT -> moveTo(p.x() + step, p.y());
            case GLFW.GLFW_KEY_UP -> moveTo(p.x(), p.y() - step);
            case GLFW.GLFW_KEY_DOWN -> moveTo(p.x(), p.y() + step);
            default -> {
                return super.keyPressed(event);
            }
        }
        return true;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Keep the game visible so the window can be placed against it.
        graphics.fill(0, 0, width, height, 0x40000000);

        VideoProjector projector = VideoPlayerMod.projector();
        VideoOverlay.Placement placement = VideoOverlay.placement(width, height);
        if (projector != null && projector.hasScreenVideo()) {
            VideoOverlay.drawPreview(graphics, font);
        } else {
            VideoOverlay.drawPlaceholder(graphics, font, placement);
        }
        boolean hovered = mouseX >= placement.x() && mouseX < placement.x() + placement.width()
            && mouseY >= placement.y() && mouseY < placement.y() + placement.height();
        if (dragging || hovered) {
            drawOutline(graphics, placement.x() - 2, placement.y() - 2, placement.width() + 4,
                placement.height() + 4);
        }

        // A floating title card at the top and a toolbar at the bottom.
        String hint = String.format(Locale.ROOT, "Drag to move  •  Scroll to resize  •  Arrows to nudge"
            + "  •  Size %.0f%%", config().overlayScale * 100.0);
        int cardW = Math.min(width - 16, Math.max(font.width(hint), font.width(title.getString()) + 17) + 32);
        int cardX = (width - cardW) / 2;
        Ui.roundRect(graphics, cardX, 8, cardW, 34, 12, Ui.PANEL);
        Ui.dotLabel(graphics, font, title.getString(), cardX + 16, 8 + 11, Ui.ACCENT, Ui.TEXT);
        Ui.text(graphics, font, Ui.ellipsize(font, hint, cardW - 32), cardX + 16, 8 + 21, Ui.TEXT_MUTED);

        Ui.roundRect(graphics, toolbarX, toolbarY, toolbarW, TOOLBAR_HEIGHT, 17, Ui.PANEL);
    }

    /** A blue rounded outline around the window. */
    private static void drawOutline(GuiGraphics g, int x, int y, int w, int h) {
        Ui.roundRectOutline(g, x, y, w, h, 11, Math.max(2, Ui.scale()), Ui.ACCENT);
    }

    @Override
    public void onClose() {
        config().save();
        minecraft.setScreen(parent);
    }
}
