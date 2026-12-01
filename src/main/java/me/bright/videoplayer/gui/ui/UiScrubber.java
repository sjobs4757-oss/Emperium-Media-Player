package me.bright.videoplayer.gui.ui;

import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * A rounded field showing playback: the time played and the length, a blue
 * progress track with the buffered part ahead in a lighter shade, and a knob
 * you can drag to seek. Read-only when inactive (for example, room members).
 */
public final class UiScrubber extends AbstractWidget {
    private static final int TRACK_INSET = 10;

    private final DoubleSupplier position;
    private final DoubleSupplier duration;
    private final DoubleSupplier buffered;
    private final BooleanSupplier live;
    private final DoubleConsumer onSeek;
    private boolean dragging;
    private double dragFraction;

    public UiScrubber(int width, DoubleSupplier position, DoubleSupplier duration, DoubleSupplier buffered,
                      BooleanSupplier live, DoubleConsumer onSeek) {
        super(0, 0, width, UiTextField.HEIGHT, Component.literal("Playback position"));
        this.position = position;
        this.duration = duration;
        this.buffered = buffered;
        this.live = live;
        this.onSeek = onSeek;
    }

    private boolean seekable() {
        return active && duration.getAsDouble() > 0.0 && !live.getAsBoolean();
    }

    private double trackLeft() {
        return getX() + TRACK_INSET;
    }

    private double trackWidth() {
        return Math.max(1, getWidth() - TRACK_INSET * 2);
    }

    private double fractionAt(double mouseX) {
        return Math.max(0.0, Math.min(1.0, (mouseX - trackLeft()) / trackWidth()));
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (!seekable()) {
            return;
        }
        dragging = true;
        dragFraction = fractionAt(event.x());
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
        if (dragging) {
            dragFraction = fractionAt(event.x());
        }
    }

    @Override
    public void onRelease(MouseButtonEvent event) {
        if (dragging) {
            dragging = false;
            dragFraction = fractionAt(event.x());
            onSeek.accept(dragFraction);
        }
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean canSeek = seekable();
        boolean hot = canSeek && (isHovered() || dragging);
        Ui.roundRect(g, x, y, w, h, Math.min(14.0, h / 2.0), hot ? Ui.FIELD_HOVER : Ui.FIELD);

        double length = duration.getAsDouble();
        boolean isLive = live.getAsBoolean();
        double now = Math.max(0.0, position.getAsDouble());
        double fraction = length > 0.0 ? Math.min(1.0, now / length) : 0.0;
        if (dragging) {
            fraction = dragFraction;
            now = length * dragFraction;
        }

        String left = length > 0.0 || isLive ? format(now) : "--:--";
        Ui.text(g, font, left, x + TRACK_INSET, y + 6, Ui.TEXT);
        if (isLive) {
            String tag = "LIVE";
            int tagW = font.width(tag) + 10;
            Ui.pill(g, x + w - TRACK_INSET - tagW, y + 4, tagW, 11, Ui.withAlpha(Ui.BAD, 0x40));
            Ui.text(g, font, tag, x + w - TRACK_INSET - tagW + 5, y + 6, Ui.BAD);
        } else {
            String right = length > 0.0 ? format(length) : "--:--";
            Ui.text(g, font, right, x + w - TRACK_INSET - font.width(right), y + 6, Ui.TEXT_MUTED);
        }

        double trackY = y + h - 9;
        double trackHeight = 3;
        double trackX = trackLeft();
        double width = trackWidth();
        Ui.pill(g, trackX, trackY, width, trackHeight, Ui.TRACK);
        if (length > 0.0 && !isLive) {
            double aheadEnd = Math.min(1.0, (position.getAsDouble() + buffered.getAsDouble()) / length);
            if (aheadEnd > fraction) {
                Ui.pill(g, trackX, trackY, width * aheadEnd, trackHeight, 0xFF7C8296);
            }
            Ui.pill(g, trackX, trackY, Math.max(trackHeight, width * fraction), trackHeight,
                active ? Ui.ACCENT : Ui.ACCENT_DISABLED);
            Ui.circle(g, trackX + width * fraction, trackY + trackHeight / 2.0, hot ? 4.5 : 4.0,
                active ? Ui.KNOB : Ui.TEXT_FAINT);
        } else if (isLive) {
            Ui.pill(g, trackX, trackY, width, trackHeight, Ui.withAlpha(Ui.BAD, 0x90));
        }
        if (canSeek) {
            handleCursor(g);
        }
    }

    private static String format(double seconds) {
        int total = Math.max(0, (int) Math.floor(seconds));
        int hours = total / 3600;
        int minutes = total / 60 % 60;
        int rest = total % 60;
        return hours > 0
            ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, rest)
            : String.format(Locale.ROOT, "%d:%02d", minutes, rest);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.literal("Playback " + format(position.getAsDouble())
            + " of " + format(duration.getAsDouble())));
    }
}
