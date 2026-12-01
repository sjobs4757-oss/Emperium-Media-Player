package me.bright.videoplayer.gui.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Pill buttons: a solid blue primary, a grey secondary, a round icon button, and a text link. */
public final class UiButton extends Button {
    public enum Style {
        PRIMARY,
        SECONDARY,
        ICON,
        LINK
    }

    private final Style style;
    private Icon icon;

    private UiButton(int x, int y, int width, int height, Component label, OnPress onPress, Style style) {
        super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
        this.style = style;
    }

    public static UiButton primary(String label, int width, OnPress onPress) {
        return new UiButton(0, 0, width, 22, Component.literal(label), onPress, Style.PRIMARY);
    }

    public static UiButton secondary(String label, int width, OnPress onPress) {
        return new UiButton(0, 0, width, 22, Component.literal(label), onPress, Style.SECONDARY);
    }

    public static UiButton icon(Icon icon, String tooltip, OnPress onPress) {
        UiButton button = new UiButton(0, 0, 22, 22, Component.literal(tooltip), onPress, Style.ICON);
        button.icon = icon;
        button.setTooltip(Tooltip.create(Component.literal(tooltip)));
        return button;
    }

    /** Accent-coloured text, like the "Login" link in a sign-up form. */
    public static UiButton link(String label, OnPress onPress) {
        Font font = Minecraft.getInstance().font;
        return new UiButton(0, 0, font.width(label) + 2, font.lineHeight + 2, Component.literal(label), onPress,
            Style.LINK);
    }

    public UiButton withIcon(Icon icon) {
        this.icon = icon;
        return this;
    }

    public UiButton withTooltip(String text) {
        setTooltip(Tooltip.create(Component.literal(text)));
        return this;
    }

    @Override
    protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        boolean hot = active && isHoveredOrFocused();
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        if (style == Style.LINK) {
            int color = !active ? Ui.TEXT_FAINT : hot ? Ui.ACCENT_HOVER : Ui.ACCENT;
            Ui.text(g, font, getMessage().getString(), x + 1, y + 1, color);
            if (hot) {
                g.fill(x + 1, y + font.lineHeight, x + w - 1, y + font.lineHeight + 1, color);
            }
            return;
        }

        int fill;
        int textColor = active ? Ui.TEXT : Ui.TEXT_FAINT;
        if (style == Style.PRIMARY) {
            fill = !active ? Ui.ACCENT_DISABLED : hot ? Ui.ACCENT_HOVER : Ui.ACCENT;
            if (!active) {
                textColor = Ui.TEXT_MUTED;
            }
        } else {
            fill = !active ? Ui.FIELD_DISABLED : hot ? Ui.FIELD_HOVER : Ui.FIELD;
        }
        Ui.pill(g, x, y, w, h, fill);
        if (isFocused() && style != Style.PRIMARY) {
            Ui.roundRectBordered(g, x, y, w, h, h / 2.0, fill, Ui.ACCENT, 1);
        }

        if (style == Style.ICON) {
            if (icon != null) {
                Ui.icon(g, icon, x + (w - Icon.SIZE) / 2, y + (h - Icon.SIZE) / 2, textColor);
            }
            return;
        }

        String label = getMessage().getString();
        int textWidth = font.width(label);
        int contentWidth = textWidth + (icon != null ? Icon.SIZE + 5 : 0);
        int startX = x + (w - contentWidth) / 2;
        int textY = y + (h - font.lineHeight) / 2 + 1;
        if (icon != null) {
            Ui.icon(g, icon, startX, y + (h - Icon.SIZE) / 2, textColor);
            startX += Icon.SIZE + 5;
        }
        Ui.text(g, font, Ui.ellipsize(font, label, w - 12), startX, textY, textColor);
    }
}
