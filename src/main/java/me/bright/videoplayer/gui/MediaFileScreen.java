package me.bright.videoplayer.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.VideoProjector;
import me.bright.videoplayer.gui.ui.Icon;
import me.bright.videoplayer.gui.ui.Ui;
import me.bright.videoplayer.gui.ui.UiButton;
import me.bright.videoplayer.gui.ui.UiPanelScreen;
import me.bright.videoplayer.gui.ui.UiTextField;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

/** Searchable list of the videos in the media folder. Double-click (or Enter) picks one. */
public final class MediaFileScreen extends UiPanelScreen {
    private static final int ROW_HEIGHT = 20;

    private List<String> files = List.of();
    private String filter = "";
    private UiTextField search;
    private FileList list;
    private UiButton selectButton;
    private boolean compact;

    public MediaFileScreen(Screen parent) {
        super(Component.literal("Choose a Video"), parent);
    }

    @Override
    protected void init() {
        layoutPanel(520, 330, 0, false);
        compact = panelH < 290;
        files = VideoProjector.scanMediaFiles();

        int linkY = subtitleY();
        UiButton openFolder = addRenderableWidget(UiButton.link("Open folder",
            b -> Util.getPlatform().openPath(VideoProjector.mediaDirectory())));
        UiButton refresh = addRenderableWidget(UiButton.link("Refresh", b -> {
            files = VideoProjector.scanMediaFiles();
            list.refill();
        }));
        refresh.setPosition(formX + formW - refresh.getWidth(), linkY - 1);
        openFolder.setPosition(refresh.getX() - 14 - openFolder.getWidth(), linkY - 1);

        int searchY = linkY + font.lineHeight + (compact ? 6 : 10);
        search = new UiTextField(font, "Search", Icon.SEARCH, formW);
        search.setFrame(formX, searchY, formW);
        search.setHintText("Type to filter videos");
        search.setValue(filter);
        search.setResponder(value -> {
            filter = value;
            list.refill();
        });
        addRenderableWidget(search);

        int footerY = panelBottom() - (compact ? 9 : pad) - 22;
        int listY = searchY + UiTextField.HEIGHT + 6;
        list = addRenderableWidget(new FileList(formX, listY, formW, footerY - 8 - listY));

        int half = (formW - 6) / 2;
        selectButton = addRenderableWidget(UiButton.primary("Select", half, b -> chooseSelected()));
        selectButton.setPosition(formX, footerY);
        UiButton cancel = addRenderableWidget(UiButton.secondary("Cancel", formW - half - 6, b -> onClose()));
        cancel.setPosition(formX + half + 6, footerY);

        list.refill();
        setInitialFocus(search);
    }

    private int titleY() {
        return panelY + (compact ? 30 : 40);
    }

    private int subtitleY() {
        return compact ? titleY() : titleY() + Ui.titleHeight(font) + 8;
    }

    private void chooseSelected() {
        String file = list.selectedFile();
        if (file == null) {
            return;
        }
        VideoPlayerMod.config().mediaFile = file;
        VideoPlayerMod.config().save();
        onClose();
    }

    @Override
    public void tick() {
        super.tick();
        selectButton.active = list.selectedFile() != null;
    }

    @Override
    protected void renderPanelContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int headerCentre = panelY + (compact ? 14 : 18);
        int x = Ui.dotLabel(g, font, "Emperium Media Player", formX, headerCentre, Ui.ACCENT, Ui.TEXT);
        Ui.dotLabel(g, font, "Media folder", x + 22, headerCentre, Ui.ACCENT, Ui.TEXT);

        String count = files.isEmpty()
            ? "No videos yet"
            : list.size() + " of " + files.size() + " videos";
        if (compact) {
            Ui.text(g, font, "Choose a video", formX, titleY(), Ui.TEXT);
            Ui.text(g, font, count, formX + font.width("Choose a video") + 14, titleY(), Ui.TEXT_MUTED);
        } else {
            Ui.title(g, font, "Choose a video", formX, titleY(), Ui.TEXT);
            Ui.text(g, font, count, formX, subtitleY(), Ui.TEXT_MUTED);
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_UP) {
            list.move(key == GLFW.GLFW_KEY_DOWN ? 1 : -1);
            return true;
        }
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) && list.selectedFile() != null) {
            chooseSelected();
            return true;
        }
        return super.keyPressed(event);
    }

    /** The scrolling list of files, drawn as rounded rows inside a darker well. */
    private final class FileList extends AbstractWidget {
        private final List<String> shown = new ArrayList<>();
        private int selected = -1;
        private double scroll;

        FileList(int x, int y, int width, int height) {
            super(x, y, width, Math.max(ROW_HEIGHT + 8, height), Component.literal("Videos"));
        }

        int size() {
            return shown.size();
        }

        String selectedFile() {
            return selected >= 0 && selected < shown.size() ? shown.get(selected) : null;
        }

        void refill() {
            String needle = filter.trim().toLowerCase(Locale.ROOT);
            String current = VideoPlayerMod.config().mediaFile;
            String previous = selectedFile();
            shown.clear();
            selected = -1;
            for (String file : files) {
                if (needle.isEmpty() || file.toLowerCase(Locale.ROOT).contains(needle)) {
                    shown.add(file);
                }
            }
            int keep = previous != null ? shown.indexOf(previous) : -1;
            selected = keep >= 0 ? keep : shown.indexOf(current);
            scroll = 0.0;
            reveal(selected);
        }

        void move(int direction) {
            if (shown.isEmpty()) {
                return;
            }
            selected = selected < 0 ? 0 : Math.max(0, Math.min(shown.size() - 1, selected + direction));
            reveal(selected);
        }

        private int viewHeight() {
            return getHeight() - 8;
        }

        private double maxScroll() {
            return Math.max(0, shown.size() * ROW_HEIGHT - viewHeight());
        }

        private void reveal(int index) {
            if (index < 0) {
                return;
            }
            double top = index * ROW_HEIGHT;
            if (top < scroll) {
                scroll = top;
            } else if (top + ROW_HEIGHT > scroll + viewHeight()) {
                scroll = top + ROW_HEIGHT - viewHeight();
            }
            scroll = Math.max(0, Math.min(maxScroll(), scroll));
        }

        private int rowAt(double mouseY) {
            int index = (int) Math.floor((mouseY - getY() - 4 + scroll) / ROW_HEIGHT);
            return index >= 0 && index < shown.size() ? index : -1;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            Ui.roundRect(g, x, y, w, h, 12, 0xFF2D303B);
            if (shown.isEmpty()) {
                String message = files.isEmpty()
                    ? "Put videos in videoplayer/media, then Refresh."
                    : "No videos match your search.";
                Ui.centredText(g, font, message, x + w / 2, y + h / 2 - font.lineHeight / 2, Ui.TEXT_FAINT);
                return;
            }

            boolean scrollable = maxScroll() > 0;
            int rowRight = x + w - (scrollable ? 12 : 6);
            int hovered = isMouseOver(mouseX, mouseY) ? rowAt(mouseY) : -1;
            String current = VideoPlayerMod.config().mediaFile;
            g.enableScissor(x, y + 4, x + w, y + h - 4);
            int first = (int) Math.floor(scroll / ROW_HEIGHT);
            int last = Math.min(shown.size() - 1, (int) Math.ceil((scroll + viewHeight()) / ROW_HEIGHT));
            for (int i = Math.max(0, first); i <= last; i++) {
                String file = shown.get(i);
                int rowY = (int) Math.round(y + 4 + i * ROW_HEIGHT - scroll);
                if (i == selected) {
                    Ui.roundRect(g, x + 6, rowY + 1, rowRight - x - 6, ROW_HEIGHT - 2, 8, Ui.ACCENT_SOFT);
                    Ui.circle(g, x + 14, rowY + ROW_HEIGHT / 2.0, 3, Ui.ACCENT);
                } else if (i == hovered) {
                    Ui.roundRect(g, x + 6, rowY + 1, rowRight - x - 6, ROW_HEIGHT - 2, 8, Ui.FIELD);
                }
                int slash = file.lastIndexOf('/');
                String folder = slash < 0 ? "" : file.substring(0, slash + 1);
                String name = slash < 0 ? file : file.substring(slash + 1);
                int textX = x + 24;
                int textY = rowY + (ROW_HEIGHT - font.lineHeight) / 2 + 1;
                boolean isCurrent = file.equals(current);
                int tagWidth = isCurrent ? font.width("current") + 12 : 0;
                int maxText = rowRight - textX - 8 - tagWidth;
                if (!folder.isEmpty() && font.width(folder) < maxText / 2) {
                    Ui.text(g, font, folder, textX, textY, Ui.TEXT_FAINT);
                    textX += font.width(folder);
                    maxText -= font.width(folder);
                }
                Ui.text(g, font, Ui.ellipsize(font, name, maxText), textX, textY, Ui.TEXT);
                if (isCurrent) {
                    int tagX = rowRight - 6 - tagWidth;
                    Ui.pill(g, tagX, rowY + 4, tagWidth, ROW_HEIGHT - 8, Ui.withAlpha(Ui.GOOD, 0x33));
                    Ui.text(g, font, "current", tagX + 6, textY, Ui.GOOD);
                }
            }
            g.disableScissor();

            if (scrollable) {
                double view = viewHeight();
                double content = shown.size() * ROW_HEIGHT;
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
                    chooseSelected();
                }
            }
            return true;
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            if (!isMouseOver(mouseX, mouseY)) {
                return false;
            }
            scroll = Math.max(0, Math.min(maxScroll(), scroll - scrollY * ROW_HEIGHT * 2));
            return true;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            String file = selectedFile();
            output.add(NarratedElementType.TITLE, Component.literal(file == null ? "Videos" : file));
        }
    }
}
