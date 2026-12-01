package me.bright.videoplayer.gui.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Palette and drawing helpers for the Video Player look: dark rounded panels,
 * pill-shaped fields and buttons, and a blue accent. Shapes are drawn at real
 * screen-pixel resolution (not GUI pixels), so rounded corners stay smooth at
 * every GUI scale. All coordinates passed in are GUI coordinates.
 */
public final class Ui {
    // ---- palette -----------------------------------------------------------
    public static final int BACKDROP = 0x9A3B3E4C;
    public static final int PANEL = 0xFF262934;
    public static final int PANEL_EDGE = 0xFF2F3340;
    public static final int FIELD = 0xFF3A3D49;
    public static final int FIELD_HOVER = 0xFF444857;
    public static final int FIELD_DISABLED = 0xFF30333E;
    public static final int ACCENT = 0xFF1E90FF;
    public static final int ACCENT_HOVER = 0xFF47A6FF;
    public static final int ACCENT_DISABLED = 0xFF2A4566;
    public static final int ACCENT_SOFT = 0xFF263A57;
    public static final int DOT_IDLE = 0xFF4A4E5E;
    public static final int TEXT = 0xFFF3F4F6;
    public static final int TEXT_MUTED = 0xFFB4B9C5;
    public static final int TEXT_FAINT = 0xFF7C8191;
    public static final int GOOD = 0xFF3DD68C;
    public static final int WARN = 0xFFFFC24B;
    public static final int BAD = 0xFFFF5D5D;
    public static final int KNOB = 0xFFFFFFFF;
    public static final int TRACK = 0xFF555A6B;

    private Ui() {
    }

    /** Real pixels per GUI pixel. */
    public static int scale() {
        return Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
    }

    private static int px(double gui, int scale) {
        return (int) Math.round(gui * scale);
    }

    // ---- shapes ------------------------------------------------------------

    public static void roundRect(GuiGraphics g, double x, double y, double w, double h, double radius, int color) {
        roundRectSection(g, x, y, w, h, radius, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, color);
    }

    /** A pill: a rounded rectangle whose radius is half its height. */
    public static void pill(GuiGraphics g, double x, double y, double w, double h, int color) {
        roundRect(g, x, y, w, h, Math.min(w, h) / 2.0, color);
    }

    public static void circle(GuiGraphics g, double centreX, double centreY, double radius, int color) {
        roundRect(g, centreX - radius, centreY - radius, radius * 2.0, radius * 2.0, radius, color);
    }

    /** A rounded rectangle with a border of {@code border} real pixels in another colour. */
    public static void roundRectBordered(GuiGraphics g, double x, double y, double w, double h, double radius,
                                         int fill, int borderColor, int borderPixels) {
        int s = scale();
        double b = borderPixels / (double) s;
        roundRect(g, x, y, w, h, radius, borderColor);
        roundRect(g, x + b, y + b, w - 2 * b, h - 2 * b, Math.max(0.0, radius - b), fill);
    }

    /**
     * The part of a rounded rectangle between GUI x positions {@code clipLeft}
     * and {@code clipRight}, so a panel can be painted in vertical sections.
     */
    public static void roundRectSection(GuiGraphics g, double x, double y, double w, double h, double radius,
                                        double clipLeft, double clipRight, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) {
            return;
        }
        int s = scale();
        int left = px(x, s);
        int top = px(y, s);
        int right = px(x + w, s);
        int bottom = px(y + h, s);
        int clipL = Double.isInfinite(clipLeft) ? Integer.MIN_VALUE : px(clipLeft, s);
        int clipR = Double.isInfinite(clipRight) ? Integer.MAX_VALUE : px(clipRight, s);
        int width = right - left;
        int height = bottom - top;
        double r = Math.min(radius * s, Math.min(width, height) / 2.0);

        g.pose().pushMatrix();
        g.pose().scale(1.0f / s, 1.0f / s);
        try {
            int runStart = 0;
            int runInset = inset(0, height, r);
            for (int row = 1; row <= height; row++) {
                int rowInset = row < height ? inset(row, height, r) : -1;
                if (rowInset != runInset) {
                    int x0 = Math.max(left + runInset, clipL);
                    int x1 = Math.min(right - runInset, clipR);
                    if (x1 > x0) {
                        g.fill(x0, top + runStart, x1, top + row, color);
                    }
                    runStart = row;
                    runInset = rowInset;
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    /** A rounded outline ring {@code thicknessPixels} real pixels wide; the inside stays untouched. */
    public static void roundRectOutline(GuiGraphics g, double x, double y, double w, double h, double radius,
                                        int thicknessPixels, int color) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int s = scale();
        int left = px(x, s);
        int top = px(y, s);
        int right = px(x + w, s);
        int bottom = px(y + h, s);
        int width = right - left;
        int height = bottom - top;
        int t = Math.max(1, thicknessPixels);
        double r = Math.min(radius * s, Math.min(width, height) / 2.0);
        double innerR = Math.max(0.0, r - t);
        int innerHeight = height - 2 * t;

        g.pose().pushMatrix();
        g.pose().scale(1.0f / s, 1.0f / s);
        try {
            for (int row = 0; row < height; row++) {
                int outer = inset(row, height, r);
                int x0 = left + outer;
                int x1 = right - outer;
                int innerRow = row - t;
                if (innerRow < 0 || innerRow >= innerHeight) {
                    g.fill(x0, top + row, x1, top + row + 1, color);
                    continue;
                }
                int inner = inset(innerRow, innerHeight, innerR);
                int i0 = left + t + inner;
                int i1 = right - t - inner;
                g.fill(x0, top + row, Math.max(x0, i0), top + row + 1, color);
                g.fill(Math.min(x1, i1), top + row, x1, top + row + 1, color);
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    /** How far a row of a rounded rectangle is pulled in by its corners. */
    private static int inset(int row, int height, double radius) {
        if (radius <= 0.0) {
            return 0;
        }
        double centre = row + 0.5;
        double dy;
        if (centre < radius) {
            dy = radius - centre;
        } else if (centre > height - radius) {
            dy = centre - (height - radius);
        } else {
            return 0;
        }
        return (int) Math.round(radius - Math.sqrt(Math.max(0.0, radius * radius - dy * dy)));
    }

    /** Horizontal gradient made of thin vertical strips, clipped to a rounded rectangle. */
    public static void horizontalGradient(GuiGraphics g, double x, double y, double w, double h,
                                          double panelX, double panelY, double panelW, double panelH,
                                          double radius, int leftColor, int rightColor) {
        int s = scale();
        int strips = Math.max(1, px(w, s) / 2);
        for (int i = 0; i < strips; i++) {
            double t0 = i / (double) strips;
            double t1 = (i + 1) / (double) strips;
            int color = lerpColor(leftColor, rightColor, (t0 + t1) / 2.0);
            double stripLeft = x + w * t0;
            double stripRight = x + w * t1;
            boolean clearOfCorners = stripLeft >= panelX + radius && stripRight <= panelX + panelW - radius;
            if (clearOfCorners) {
                fillPixels(g, stripLeft, Math.max(y, panelY), stripRight, Math.min(y + h, panelY + panelH), color);
            } else {
                roundRectSection(g, panelX, panelY, panelW, panelH, radius, stripLeft, stripRight, color);
            }
        }
    }

    /** A plain rectangle snapped to real pixels. */
    public static void fillPixels(GuiGraphics g, double x0, double y0, double x1, double y1, int color) {
        int s = scale();
        int left = px(x0, s);
        int right = px(x1, s);
        int top = px(y0, s);
        int bottom = px(y1, s);
        if (right <= left || bottom <= top) {
            return;
        }
        g.pose().pushMatrix();
        g.pose().scale(1.0f / s, 1.0f / s);
        try {
            g.fill(left, top, right, bottom, color);
        } finally {
            g.pose().popMatrix();
        }
    }

    public static int lerpColor(int from, int to, double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        int a = (int) Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
        int r = (int) Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int gr = (int) Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = (int) Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (a << 24) | (r << 16) | (gr << 8) | b;
    }

    public static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0xFFFFFF);
    }

    // ---- textures ----------------------------------------------------------

    /**
     * Draws a texture into a rounded rectangle. With {@code cover}, the image is
     * cropped to fill the box without stretching (like CSS object-fit: cover).
     * {@code roundLeft}/{@code roundRight} choose which corners are rounded.
     */
    public static void roundedTexture(GuiGraphics g, Identifier texture, double x, double y, double w, double h,
                                      double radius, int textureWidth, int textureHeight, boolean cover,
                                      boolean roundLeft, boolean roundRight) {
        if (w <= 0 || h <= 0) {
            return;
        }
        float u0 = 0.0f;
        float u1 = 1.0f;
        float v0 = 0.0f;
        float v1 = 1.0f;
        if (cover && textureWidth > 0 && textureHeight > 0) {
            double boxAspect = w / h;
            double textureAspect = textureWidth / (double) textureHeight;
            if (textureAspect > boxAspect) {
                float visible = (float) (boxAspect / textureAspect);
                u0 = (1.0f - visible) / 2.0f;
                u1 = u0 + visible;
            } else {
                float visible = (float) (textureAspect / boxAspect);
                v0 = (1.0f - visible) / 2.0f;
                v1 = v0 + visible;
            }
        }

        int s = scale();
        int left = px(x, s);
        int top = px(y, s);
        int right = px(x + w, s);
        int bottom = px(y + h, s);
        int width = right - left;
        int height = bottom - top;
        double r = Math.min(radius * s, Math.min(width, height) / 2.0);

        g.pose().pushMatrix();
        g.pose().scale(1.0f / s, 1.0f / s);
        try {
            int runStart = 0;
            int runInset = inset(0, height, r);
            for (int row = 1; row <= height; row++) {
                int rowInset = row < height ? inset(row, height, r) : -1;
                if (rowInset != runInset) {
                    int x0 = left + (roundLeft ? runInset : 0);
                    int x1 = right - (roundRight ? runInset : 0);
                    if (x1 > x0) {
                        float su0 = u0 + (u1 - u0) * (x0 - left) / (float) width;
                        float su1 = u0 + (u1 - u0) * (x1 - left) / (float) width;
                        float sv0 = v0 + (v1 - v0) * runStart / (float) height;
                        float sv1 = v0 + (v1 - v0) * row / (float) height;
                        g.blit(texture, x0, top + runStart, x1, top + row, su0, su1, sv0, sv1);
                    }
                    runStart = row;
                    runInset = rowInset;
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    // ---- text --------------------------------------------------------------

    public static void text(GuiGraphics g, Font font, String text, int x, int y, int color) {
        g.drawString(font, text, x, y, color, false);
    }

    public static void text(GuiGraphics g, Font font, Component text, int x, int y, int color) {
        g.drawString(font, text, x, y, color, false);
    }

    public static void centredText(GuiGraphics g, Font font, String text, int centreX, int y, int color) {
        g.drawString(font, text, centreX - font.width(text) / 2, y, color, false);
    }

    /** Scale for headline text that keeps the pixel font crisp: one extra screen pixel per font pixel. */
    public static float titleScale() {
        int s = scale();
        return (s + 1) / (float) s;
    }

    public static void title(GuiGraphics g, Font font, String text, int x, int y, int color) {
        float scale = titleScale();
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        try {
            g.drawString(font, text, 0, 0, color, false);
        } finally {
            g.pose().popMatrix();
        }
    }

    public static int titleHeight(Font font) {
        return (int) Math.ceil(font.lineHeight * titleScale());
    }

    /** Cuts text to fit a width, adding "..." when it is too long. */
    public static String ellipsize(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String dots = "...";
        int keep = Math.max(0, maxWidth - font.width(dots));
        return font.plainSubstrByWidth(text, keep) + dots;
    }

    // ---- composite pieces --------------------------------------------------

    /** A header item from the design: a coloured dot followed by text. */
    public static int dotLabel(GuiGraphics g, Font font, String text, int x, int centreY, int dotColor,
                               int textColor) {
        int radius = 5;
        circle(g, x + radius, centreY, radius, dotColor);
        int textX = x + radius * 2 + 7;
        g.drawString(font, text, textX, centreY - font.lineHeight / 2, textColor, false);
        return textX + font.width(text);
    }

    public static int dotLabelWidth(Font font, String text) {
        return 10 + 7 + font.width(text);
    }

    /** The screen behind a panel: the blurred world, dimmed in the design's grey. */
    public static void backdrop(GuiGraphics g, int width, int height) {
        g.fill(0, 0, width, height, BACKDROP);
    }

    public static void icon(GuiGraphics g, Icon icon, int x, int y, int color) {
        icon.draw(g, x, y, color);
    }
}
