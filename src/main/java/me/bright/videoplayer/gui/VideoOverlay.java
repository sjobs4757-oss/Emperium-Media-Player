package me.bright.videoplayer.gui;

import java.util.Locale;

import me.bright.videoplayer.VideoPlayerConfig;
import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.VideoProjector;
import me.bright.videoplayer.gui.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix3x2fc;

/**
 * The Screen-mode video window: drawn on the HUD, above the pause menu and
 * chat (with a scrub bar there), and moved/resized in {@link OverlayEditorScreen}.
 */
public final class VideoOverlay {
    public static final int BASE_WIDTH = 320;
    public static final int BASE_HEIGHT = 180;
    private static final int CONTROLS_HEIGHT = 38;
    private static final int TRACK_LEFT = 64;
    private static final int TRACK_RIGHT = BASE_WIDTH - 64;
    private static final int TRACK_Y = BASE_HEIGHT - 20;

    private static boolean scrubbing;
    private static double scrubFraction;
    private static boolean interactive;
    private static int mouseX;
    private static int mouseY;
    private static double screenLeft;
    private static double screenTop;
    private static double screenRight;
    private static double screenBottom;
    private static double controlsTop;
    private static double trackLeft;
    private static double trackRight;
    private static boolean screenBoundsValid;

    private VideoOverlay() {
    }

    /** Top-left corner and scale of the window for the current GUI size. */
    public record Placement(int x, int y, float scale) {
        public int width() {
            return Math.round(BASE_WIDTH * scale);
        }

        public int height() {
            return Math.round(BASE_HEIGHT * scale);
        }
    }

    public static Placement placement(int guiWidth, int guiHeight) {
        VideoPlayerConfig config = VideoPlayerMod.config();
        float scale = (float) config.overlayScale;
        int width = Math.round(BASE_WIDTH * scale);
        int height = Math.round(BASE_HEIGHT * scale);
        int x = (int) Math.round(config.overlayX * Math.max(0, guiWidth - width));
        int y = (int) Math.round(config.overlayY * Math.max(0, guiHeight - height));
        return new Placement(x, y, scale);
    }

    /** HUD layer: the window during normal play. */
    public static void renderHud(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof VideoPauseScreen || minecraft.screen instanceof VideoChatScreen
            || minecraft.screen instanceof OverlayEditorScreen) {
            return; // those screens draw it on top themselves
        }
        draw(graphics, minecraft.font, false);
    }

    /** Pause menu and chat: the window on top, with the scrub bar under the mouse. */
    public static void renderInteractive(GuiGraphics graphics, Font font, int mx, int my) {
        interactive = true;
        mouseX = mx;
        mouseY = my;
        try {
            draw(graphics, font, true);
        } finally {
            interactive = false;
        }
    }

    private static void draw(GuiGraphics graphics, Font font, boolean withControls) {
        VideoProjector projector = VideoPlayerMod.projector();
        if (projector == null || !projector.hasScreenVideo()) {
            screenBoundsValid = false;
            return;
        }
        Placement placement = placement(graphics.guiWidth(), graphics.guiHeight());
        graphics.pose().pushMatrix();
        graphics.pose().translate(placement.x(), placement.y());
        graphics.pose().scale(placement.scale(), placement.scale());
        try {
            captureScreenBounds(graphics.pose());
            if (!projector.renderHudVideo(graphics, 0, 0, BASE_WIDTH, BASE_HEIGHT)) {
                return;
            }
            if (projector.isPlaybackPaused()) {
                drawPauseIcon(graphics);
            }
            if (withControls && (scrubbing || isInside(mouseX, mouseY,
                screenLeft, screenTop, screenRight - screenLeft, screenBottom - screenTop))) {
                drawScrubber(graphics, font, projector);
            }
        } finally {
            graphics.pose().popMatrix();
        }
    }

    /** The live window without controls, for the editor. */
    public static void drawPreview(GuiGraphics graphics, Font font) {
        draw(graphics, font, false);
    }

    /** Placeholder for the editor when nothing is playing. */
    public static void drawPlaceholder(GuiGraphics graphics, Font font, Placement placement) {
        int x = placement.x();
        int y = placement.y();
        int w = placement.width();
        int h = placement.height();
        Ui.roundRect(graphics, x, y, w, h, Math.min(12.0, h / 6.0), Ui.withAlpha(Ui.PANEL, 0xE6));
        String title = "Video window";
        int titleX = x + (w - Ui.dotLabelWidth(font, title)) / 2;
        Ui.dotLabel(graphics, font, title, titleX, y + h / 2 - 6, Ui.ACCENT, Ui.TEXT);
        Ui.centredText(graphics, font, "Nothing playing yet", x + w / 2, y + h / 2 + 6, Ui.TEXT_MUTED);
    }

    // ---- scrubbing -------------------------------------------------------------

    public static boolean beginScrub(double mx, double my) {
        VideoProjector projector = VideoPlayerMod.projector();
        if (projector == null || projector.durationSeconds() <= 0.0 || !isOverControls(mx, my)) {
            return false;
        }
        scrubbing = true;
        setScrubFraction(mx);
        return true;
    }

    public static boolean updateScrub(double mx, double my) {
        if (!scrubbing) {
            return false;
        }
        setScrubFraction(mx);
        return true;
    }

    public static boolean endScrub(double mx, double my) {
        VideoProjector projector = VideoPlayerMod.projector();
        if (!scrubbing || projector == null) {
            return false;
        }
        setScrubFraction(mx);
        scrubbing = false;
        projector.seekToFraction(scrubFraction);
        return true;
    }

    public static void cancelScrub() {
        scrubbing = false;
    }

    private static void drawPauseIcon(GuiGraphics graphics) {
        double centreX = BASE_WIDTH / 2.0;
        double centreY = BASE_HEIGHT / 2.0;
        Ui.circle(graphics, centreX, centreY, 22, Ui.withAlpha(Ui.PANEL, 0xC8));
        int barWidth = 5;
        int barHeight = 18;
        int gap = 4;
        Ui.pill(graphics, centreX - gap - barWidth, centreY - barHeight / 2.0, barWidth, barHeight, Ui.TEXT);
        Ui.pill(graphics, centreX + gap, centreY - barHeight / 2.0, barWidth, barHeight, Ui.TEXT);
    }

    private static void drawScrubber(GuiGraphics graphics, Font font, VideoProjector projector) {
        double duration = projector.durationSeconds();
        double position = projector.playbackPositionSeconds();
        double progress = duration <= 0.0 ? 0.0 : position / duration;
        if (scrubbing) {
            progress = scrubFraction;
            position = duration * progress;
        }
        progress = clamp(progress, 0.0, 1.0);

        // A floating pill: position, the track, then the length.
        Ui.pill(graphics, 8, BASE_HEIGHT - 31, BASE_WIDTH - 16, 22, Ui.withAlpha(Ui.PANEL, 0xE0));
        int textY = TRACK_Y - font.lineHeight / 2 + 1;
        Ui.text(graphics, font, formatTime(position), 20, textY, Ui.TEXT);
        String total = duration > 0.0 ? formatTime(duration) : "--:--";
        Ui.text(graphics, font, total, BASE_WIDTH - 20 - font.width(total), textY, Ui.TEXT_MUTED);

        double trackWidth = TRACK_RIGHT - TRACK_LEFT;
        double progressX = TRACK_LEFT + trackWidth * progress;
        Ui.pill(graphics, TRACK_LEFT, TRACK_Y - 1.5, trackWidth, 3, Ui.TRACK);
        Ui.pill(graphics, TRACK_LEFT, TRACK_Y - 1.5, Math.max(3, progressX - TRACK_LEFT), 3, Ui.ACCENT);
        Ui.circle(graphics, progressX, TRACK_Y, scrubbing ? 5 : 4, Ui.KNOB);
    }

    private static boolean isOverControls(double mx, double my) {
        return screenBoundsValid && isInside(mx, my, screenLeft, controlsTop,
            screenRight - screenLeft, screenBottom - controlsTop);
    }

    private static void setScrubFraction(double mx) {
        double trackWidth = Math.max(1.0, trackRight - trackLeft);
        scrubFraction = clamp((mx - trackLeft) / trackWidth, 0.0, 1.0);
    }

    /** Screen-space rectangle of the window, so mouse input lines up exactly. */
    private static void captureScreenBounds(Matrix3x2fc pose) {
        double ltx = transformX(pose, 0, 0);
        double lty = transformY(pose, 0, 0);
        double rbx = transformX(pose, BASE_WIDTH, BASE_HEIGHT);
        double rby = transformY(pose, BASE_WIDTH, BASE_HEIGHT);
        screenLeft = Math.min(ltx, rbx);
        screenTop = Math.min(lty, rby);
        screenRight = Math.max(ltx, rbx);
        screenBottom = Math.max(lty, rby);
        controlsTop = transformY(pose, 0, BASE_HEIGHT - CONTROLS_HEIGHT);
        double first = transformX(pose, TRACK_LEFT, TRACK_Y);
        double last = transformX(pose, TRACK_RIGHT, TRACK_Y);
        trackLeft = Math.min(first, last);
        trackRight = Math.max(first, last);
        screenBoundsValid = screenRight > screenLeft && screenBottom > screenTop && trackRight > trackLeft;
    }

    private static double transformX(Matrix3x2fc pose, double x, double y) {
        return pose.m00() * x + pose.m10() * y + pose.m20();
    }

    private static double transformY(Matrix3x2fc pose, double x, double y) {
        return pose.m01() * x + pose.m11() * y + pose.m21();
    }

    private static boolean isInside(double mx, double my, double x, double y, double w, double h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String formatTime(double seconds) {
        int total = Math.max(0, (int) Math.floor(seconds));
        int hours = total / 3600;
        int minutes = total / 60 % 60;
        int remainingSeconds = total % 60;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, remainingSeconds);
        }
        return String.format(Locale.ROOT, "%d:%02d", minutes, remainingSeconds);
    }
}
