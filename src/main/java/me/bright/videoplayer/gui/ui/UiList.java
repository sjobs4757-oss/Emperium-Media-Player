package me.bright.videoplayer.gui.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A scrolling list of rounded rows in a dark well. Click selects; double-click or Enter activates. */
public final class UiList<T> extends AbstractWidget {
    /** Draws one row's contents; the selection and hover backgrounds are already drawn. */
    public interface RowRenderer<T> {
        void render(GuiGraphics g, Font font, T item, int x, int y, int width, int height, boolean selected);
    }

    private final int rowHeight;
    private final Function<T, Object> key;
    private final RowRenderer<T> renderer;
    private final List<T> items = new ArrayList<>();
    private String emptyText = "";
    private Consumer<T> onActivate = item -> { };
    private int selected = -1;
    private double scroll;

    public UiList(int x, int y, int width, int height, int rowHeight, Function<T, Object> key,
                  RowRenderer<T> renderer) {
        super(x, y, width, Math.max(rowHeight + 8, height), Component.literal("List"));
        this.rowHeight = rowHeight;
        this.key = key;
        this.renderer = renderer;
    }

    public UiList<T> emptyText(String text) {
        this.emptyText = text;
        return this;
    }

    public UiList<T> onActivate(Consumer<T> action) {
        this.onActivate = action;
        return this;
    }

    /** Replaces the rows, keeping the selection on the same item when it is still there. */
    public void setItems(List<T> newItems) {
        Object selectedKey = selected() == null ? null : key.apply(selected());
        items.clear();
        items.addAll(newItems);
        selected = -1;
        if (selectedKey != null) {
            for (int i = 0; i < items.size(); i++) {
                if (Objects.equals(key.apply(items.get(i)), selectedKey)) {
                    selected = i;
                    break;
                }
            }
        }
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
    }

    public T selected() {
        return selected >= 0 && selected < items.size() ? items.get(selected) : null;
    }

    private int viewHeight() {
        return getHeight() - 8;
    }

    private double maxScroll() {
        return Math.max(0, items.size() * rowHeight - viewHeight());
    }

    private int rowAt(double mouseY) {
        int index = (int) Math.floor((mouseY - getY() - 4 + scroll) / rowHeight);
        return index >= 0 && index < items.size() ? index : -1;
    }

    private void reveal(int index) {
        double top = index * (double) rowHeight;
        if (top < scroll) {
            scroll = top;
        } else if (top + rowHeight > scroll + viewHeight()) {
            scroll = top + rowHeight - viewHeight();
        }
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        Ui.roundRect(g, x, y, w, h, 12, 0xFF2D303B);
        if (items.isEmpty()) {
            int textWidth = Math.min(w - 20, font.width(emptyText));
            int lineY = y + h / 2 - font.lineHeight / 2;
            for (var line : font.split(Component.literal(emptyText), w - 20)) {
                g.drawString(font, line, x + (w - Math.min(textWidth, font.width(line))) / 2, lineY,
                    Ui.TEXT_FAINT, false);
                lineY += font.lineHeight + 2;
            }
            return;
        }
        boolean scrollable = maxScroll() > 0;
        int rowRight = x + w - (scrollable ? 12 : 6);
        int hovered = isMouseOver(mouseX, mouseY) ? rowAt(mouseY) : -1;
        g.enableScissor(x, y + 4, x + w, y + h - 4);
        int first = Math.max(0, (int) Math.floor(scroll / rowHeight));
        int last = Math.min(items.size() - 1, (int) Math.ceil((scroll + viewHeight()) / rowHeight));
        for (int i = first; i <= last; i++) {
            int rowY = (int) Math.round(y + 4 + i * (double) rowHeight - scroll);
            if (i == selected) {
                Ui.roundRect(g, x + 6, rowY + 1, rowRight - x - 6, rowHeight - 2, 8, Ui.ACCENT_SOFT);
            } else if (i == hovered) {
                Ui.roundRect(g, x + 6, rowY + 1, rowRight - x - 6, rowHeight - 2, 8, Ui.FIELD);
            }
            renderer.render(g, font, items.get(i), x + 6, rowY, rowRight - x - 6, rowHeight, i == selected);
        }
        g.disableScissor();
        if (scrollable) {
            double view = viewHeight();
            double content = items.size() * (double) rowHeight;
            double thumb = Math.max(16, view * view / content);
            double thumbY = y + 4 + (view - thumb) * (scroll / maxScroll());
            Ui.pill(g, x + w - 8, thumbY, 3, thumb, Ui.TRACK);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!isMouseOver(event.x(), event.y()) || event.button() != 0) {
            return false;
        }
        int index = rowAt(event.y());
        if (index >= 0) {
            selected = index;
            if (doubleClick) {
                onActivate.accept(items.get(index));
            }
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!isMouseOver(mouseX, mouseY)) {
            return false;
        }
        scroll = Math.max(0, Math.min(maxScroll(), scroll - scrollY * rowHeight * 2));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (items.isEmpty()) {
            return false;
        }
        switch (event.key()) {
            case GLFW.GLFW_KEY_DOWN -> selected = Math.min(items.size() - 1, selected + 1);
            case GLFW.GLFW_KEY_UP -> selected = Math.max(0, selected - 1);
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (selected() != null) {
                    onActivate.accept(selected());
                }
                return true;
            }
            default -> {
                return false;
            }
        }
        reveal(selected);
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.literal(selected() == null ? "List" : String.valueOf(selected())));
    }
}
