package me.bright.videoplayer.gui.ui;

import java.util.List;

import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.VideoProjector;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Base for the mod's menus: the blurred world behind a dark rounded panel with
 * a form on the left and, when there is room, a picture pane on the right that
 * fades into the panel. The pane shows the playing video, or the world itself
 * when nothing plays.
 */
public abstract class UiPanelScreen extends Screen {
    protected static final double RADIUS = 14.0;
    protected static final int HEADER_Y = 16;
    private static final int PREVIEW_MIN_WIDTH = 130;
    private static final int PREVIEW_GAP = 26;

    protected final Screen parent;
    protected int panelX;
    protected int panelY;
    protected int panelW;
    protected int panelH;
    protected int pad;
    protected int formX;
    protected int formW;
    /** Left edge of the picture pane, or -1 when the panel is too narrow for one. */
    protected int previewX = -1;

    protected UiPanelScreen(Component title, Screen parent) {
        super(title);
        this.parent = parent;
    }

    /** Sizes the panel; call at the start of init(). */
    protected void layoutPanel(int maxWidth, int maxHeight, int preferredFormWidth, boolean wantPreview) {
        panelW = Math.min(width - 16, maxWidth);
        panelH = Math.min(height - 16, maxHeight);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        pad = panelW < 380 ? 12 : 22;
        formX = panelX + pad;
        int available = panelW - pad * 2;
        if (wantPreview && available - preferredFormWidth - PREVIEW_GAP >= PREVIEW_MIN_WIDTH) {
            formW = preferredFormWidth;
            previewX = formX + formW + PREVIEW_GAP;
        } else {
            formW = available;
            previewX = -1;
        }
    }

    protected static VideoProjector projector() {
        return VideoPlayerMod.projector();
    }

    protected int panelRight() {
        return panelX + panelW;
    }

    protected int panelBottom() {
        return panelY + panelH;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (minecraft.level != null) {
            renderBlurredBackground(g);
            Ui.backdrop(g, width, height);
        } else {
            g.fill(0, 0, width, height, 0xFF3B3E4C);
        }
        renderPanel(g);
        renderPanelContents(g, mouseX, mouseY, partialTick);
    }

    private void renderPanel(GuiGraphics g) {
        if (previewX < 0) {
            Ui.roundRect(g, panelX, panelY, panelW, panelH, RADIUS, Ui.PANEL);
            return;
        }
        Ui.roundRectSection(g, panelX, panelY, panelW, panelH, RADIUS,
            Double.NEGATIVE_INFINITY, previewX, Ui.PANEL);

        int paneW = panelRight() - previewX;
        VideoProjector projector = projector();
        boolean video = projector != null && projector.prepareVideoTexture()
            && projector.videoTextureWidth() > 0;
        if (video) {
            Ui.roundedTexture(g, VideoProjector.VIDEO_TEXTURE, previewX, panelY, paneW, panelH, RADIUS,
                projector.videoTextureWidth(), projector.videoTextureHeight(), true, false, true);
            Ui.roundRectSection(g, panelX, panelY, panelW, panelH, RADIUS, previewX, Double.POSITIVE_INFINITY,
                Ui.withAlpha(Ui.PANEL, 0x55));
        } else {
            // Nothing playing: let the (blurred) world show through, like the photo in the design.
            Ui.roundRectSection(g, panelX, panelY, panelW, panelH, RADIUS, previewX, Double.POSITIVE_INFINITY,
                Ui.withAlpha(Ui.PANEL, 0xA8));
        }
        int fade = Math.min(80, paneW / 2);
        Ui.horizontalGradient(g, previewX, panelY, fade, panelH, panelX, panelY, panelW, panelH, RADIUS,
            Ui.PANEL, Ui.withAlpha(Ui.PANEL, 0));

        String caption = projector == null ? null : projector.nowPlayingName();
        String text = caption == null ? "Nothing playing" : caption;
        int captionX = previewX + fade / 2;
        int captionY = panelBottom() - pad - 6;
        int maxWidth = panelRight() - pad - captionX - Ui.dotLabelWidth(font, "");
        Ui.dotLabel(g, font, Ui.ellipsize(font, text, Math.max(20, maxWidth)), captionX, captionY,
            caption == null ? Ui.DOT_IDLE : Ui.ACCENT, Ui.TEXT);
    }

    /** Draws text and decorations that sit on the panel, under the widgets. */
    protected abstract void renderPanelContents(GuiGraphics g, int mouseX, int mouseY, float partialTick);

    /** Draws wrapped, muted help text; returns the y below it. */
    protected int helpText(GuiGraphics g, String text, int x, int y, int maxWidth, int color) {
        List<FormattedCharSequence> lines = font.split(Component.literal(text), maxWidth);
        for (FormattedCharSequence line : lines) {
            g.drawString(font, line, x, y, color, false);
            y += font.lineHeight + 2;
        }
        return y;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
