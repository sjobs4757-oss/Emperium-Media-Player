package me.bright.videoplayer.gui.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/**
 * A rounded field from the design: a small label on top, the text below and an
 * icon on the right. The vanilla text box does the typing; this draws the frame
 * around it and makes the whole frame clickable.
 */
public final class UiTextField extends EditBox {
    public static final int HEIGHT = 30;
    public static final int SLIM_HEIGHT = 22;
    private static final int PAD_X = 10;
    private static final int TEXT_TOP = 17;

    private final String label;
    private boolean slim;
    private final Icon icon;
    private int frameX;
    private int frameY;
    private int frameWidth;
    private int frameHeight = HEIGHT;

    public UiTextField(Font font, String label, Icon icon, int width) {
        super(font, 0, 0, Math.max(10, width - PAD_X * 2 - (icon != null ? Icon.SIZE + 8 : 0)), font.lineHeight,
            Component.literal(label));
        this.label = label;
        this.icon = icon;
        this.frameWidth = width;
        setBordered(false);
        setTextShadow(false);
        setTextColor(Ui.TEXT);
        setMaxLength(8192);
    }

    /** A single-line pill without a label, with the icon on the left, like a browser address bar. */
    public static UiTextField slim(Font font, String narration, Icon icon, int width) {
        UiTextField field = new UiTextField(font, narration, icon, width);
        field.slim = true;
        field.frameHeight = SLIM_HEIGHT;
        return field;
    }

    private int iconSpace() {
        return icon != null ? Icon.SIZE + 8 : 0;
    }

    /** Places the whole frame; the text box inside follows. */
    public void setFrame(int x, int y, int width) {
        frameX = x;
        frameY = y;
        frameWidth = width;
        setWidth(Math.max(10, width - PAD_X * 2 - iconSpace()));
        if (slim) {
            setX(x + PAD_X + iconSpace());
            setY(y + (frameHeight - 8) / 2);
        } else {
            setX(x + PAD_X);
            setY(y + TEXT_TOP);
        }
    }

    public void setFrameHeight(int height) {
        frameHeight = height;
    }

    public int frameX() {
        return frameX;
    }

    public int frameY() {
        return frameY;
    }

    public int frameWidth() {
        return frameWidth;
    }

    public void setHintText(String hint) {
        setHint(Component.literal(hint).withStyle(Style.EMPTY.withColor(Ui.TEXT_FAINT & 0xFFFFFF)));
    }

    private boolean inFrame(double x, double y) {
        return x >= frameX && x < frameX + frameWidth && y >= frameY && y < frameY + frameHeight;
    }

    @Override
    public boolean isMouseOver(double x, double y) {
        return visible && active && inFrame(x, y);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!visible || !active || event.button() != 0 || !inFrame(event.x(), event.y())) {
            return false;
        }
        onClick(event, doubleClick);
        return true;
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (!isVisible()) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        boolean hovered = inFrame(mouseX, mouseY);
        int fill = !active ? Ui.FIELD_DISABLED : hovered && !isFocused() ? Ui.FIELD_HOVER : Ui.FIELD;
        double radius = Math.min(14.0, frameHeight / 2.0);
        if (isFocused()) {
            Ui.roundRectBordered(g, frameX, frameY, frameWidth, frameHeight, radius, fill, Ui.ACCENT,
                Math.max(1, Ui.scale() / 2));
        } else {
            Ui.roundRect(g, frameX, frameY, frameWidth, frameHeight, radius, fill);
        }
        int iconColor = isFocused() ? Ui.TEXT : Ui.TEXT_MUTED;
        if (slim) {
            if (icon != null) {
                Ui.icon(g, icon, frameX + PAD_X, frameY + (frameHeight - Icon.SIZE) / 2, iconColor);
            }
        } else {
            Ui.text(g, font, label, frameX + PAD_X, frameY + 6, isFocused() ? Ui.ACCENT_HOVER : Ui.TEXT_MUTED);
            if (icon != null) {
                Ui.icon(g, icon, frameX + frameWidth - PAD_X - Icon.SIZE, frameY + (frameHeight - Icon.SIZE) / 2,
                    iconColor);
            }
        }
        super.renderWidget(g, mouseX, mouseY, partialTick);
    }
}
