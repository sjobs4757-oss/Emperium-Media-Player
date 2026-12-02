package me.bright.videoplayer.gui;

import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.VideoProjector;
import me.bright.videoplayer.gui.ui.Icon;
import me.bright.videoplayer.gui.ui.Ui;
import me.bright.videoplayer.gui.ui.UiButton;
import me.bright.videoplayer.gui.ui.UiTextField;
import me.bright.videoplayer.web.WebMedia;
import me.bright.videoplayer.web.WebPlayer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * The embedded browser, full screen, with an address bar. Mouse and keyboard
 * go to the page, so you can log in, search and pick a video. Closing it keeps
 * the page playing on the block screen, skybox or window, with the video
 * filling the page when Fill Video is on.
 */
public final class BrowserScreen extends Screen {
    private static final int BAR_HEIGHT = 30;
    private static final int MAX_PAGE_WIDTH = 1920;
    private static final int MAX_PAGE_HEIGHT = 1080;

    private final Screen parent;
    private WebPlayer page;
    private UiTextField address;
    private UiButton backButton;
    private UiButton forwardButton;
    private String shownUrl = "";
    private boolean pageFocused = true;
    private boolean pageDragging;

    public BrowserScreen(Screen parent) {
        super(Component.literal("Emperium Media Player Browser"));
        this.parent = parent;
    }

    private static VideoProjector projector() {
        return VideoPlayerMod.projector();
    }

    @Override
    protected void init() {
        page = projector().openBrowser();

        int top = (BAR_HEIGHT - 22) / 2;
        backButton = addRenderableWidget(UiButton.icon(Icon.BACK, "Back", b -> {
            if (page != null) {
                page.back();
            }
        }));
        backButton.setPosition(6, top);
        forwardButton = addRenderableWidget(UiButton.icon(Icon.FORWARD, "Forward", b -> {
            if (page != null) {
                page.forward();
            }
        }));
        forwardButton.setPosition(32, top);
        UiButton reload = addRenderableWidget(UiButton.icon(Icon.RELOAD, "Reload", b -> {
            if (page != null) {
                page.reload();
            }
        }));
        reload.setPosition(58, top);

        int doneWidth = 60;
        int addressX = 88;
        int addressWidth = Math.max(60, width - addressX - doneWidth - 14);
        address = UiTextField.slim(font, "Address", Icon.GLOBE, addressWidth);
        address.setFrame(addressX, top, addressWidth);
        address.setHintText("Search or type a web address");
        if (page != null) {
            shownUrl = page.url();
            address.setValue(shownUrl);
            address.moveCursorToStart(false);
        }
        addRenderableWidget(address);
        UiButton done = addRenderableWidget(UiButton.primary("Done", doneWidth, b -> onClose()));
        done.setPosition(width - doneWidth - 6, top);

        resizePage();
        if (page != null) {
            page.setFocus(pageFocused);
        }
        updateButtons();
    }

    /** Renders the page at the screen's real pixel size so text stays sharp while browsing. */
    private void resizePage() {
        if (page == null) {
            return;
        }
        double scale = minecraft.getWindow().getGuiScale();
        double pixelWidth = Math.max(1.0, width * scale);
        double pixelHeight = Math.max(1.0, (height - BAR_HEIGHT) * scale);
        double fit = Math.min(1.0, Math.min(MAX_PAGE_WIDTH / pixelWidth, MAX_PAGE_HEIGHT / pixelHeight));
        page.resize((int) Math.round(pixelWidth * fit), (int) Math.round(pixelHeight * fit));
    }

    private void updateButtons() {
        backButton.active = page != null && page.canGoBack();
        forwardButton.active = page != null && page.canGoForward();
    }

    @Override
    public void tick() {
        super.tick();
        if (page == null) {
            return;
        }
        updateButtons();
        String url = page.url();
        if (!address.isFocused() && url != null && !url.equals(shownUrl)) {
            shownUrl = url;
            address.setValue(url);
            address.moveCursorToStart(false);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---- drawing -----------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, BAR_HEIGHT, Ui.PANEL);
        graphics.fill(0, BAR_HEIGHT - 1, width, BAR_HEIGHT, Ui.PANEL_EDGE);
        graphics.fill(0, BAR_HEIGHT, width, height, 0xFF15171D);
        if (page != null && projector().renderBrowserPage(graphics, 0, BAR_HEIGHT, width, height - BAR_HEIGHT)) {
            return;
        }
        String message;
        if (page == null) {
            message = WebMedia.isAvailable() ? "The browser is not open." : WebMedia.MISSING_MESSAGE;
        } else if (page.failure() != null) {
            message = page.failure();
        } else if (page.startupText() != null) {
            message = page.startupText() + "...";
        } else {
            message = "Loading...";
        }
        int centreY = BAR_HEIGHT + (height - BAR_HEIGHT) / 2;
        int cardWidth = Math.min(width - 40, font.width(message) + 60);
        String shown = Ui.ellipsize(font, message, cardWidth - 44);
        Ui.roundRect(graphics, (width - cardWidth) / 2.0, centreY - 22, cardWidth, 44, 14, Ui.PANEL);
        int dotX = (width - Ui.dotLabelWidth(font, shown)) / 2;
        Ui.dotLabel(graphics, font, shown, dotX, centreY,
            page != null && page.failure() != null ? Ui.BAD : Ui.ACCENT, Ui.TEXT);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (page != null && isOverPage(mouseX, mouseY)) {
            graphics.requestCursor(page.cursor());
        }
    }

    // ---- input -------------------------------------------------------------

    private boolean isOverPage(double x, double y) {
        return x >= 0 && x < width && y >= BAR_HEIGHT && y < height;
    }

    private int pageX(double x) {
        return (int) Math.round(Math.max(0.0, Math.min(width, x)) * page.viewWidth() / Math.max(1, width));
    }

    private int pageY(double y) {
        double inside = Math.max(0.0, Math.min(height - BAR_HEIGHT, y - BAR_HEIGHT));
        return (int) Math.round(inside * page.viewHeight() / Math.max(1, height - BAR_HEIGHT));
    }

    private MouseButtonEvent toPage(MouseButtonEvent event) {
        return new MouseButtonEvent(pageX(event.x()), pageY(event.y()), event.buttonInfo());
    }

    private void focusPage() {
        setFocused(null);
        pageFocused = true;
        page.setFocus(true);
    }

    private void navigate() {
        if (page == null) {
            return;
        }
        String url = WebMedia.normalizeAddress(address.getValue());
        shownUrl = url;
        address.setValue(url);
        page.load(url);
        focusPage();
    }

    @Override
    public void mouseMoved(double x, double y) {
        super.mouseMoved(x, y);
        if (page != null && (pageDragging || isOverPage(x, y))) {
            page.mouseMoved(pageX(x), pageY(y));
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (page == null || !isOverPage(event.x(), event.y())) {
            if (super.mouseClicked(event, doubleClick)) {
                pageFocused = false;
                if (page != null) {
                    page.setFocus(false);
                }
                return true;
            }
            return false;
        }
        focusPage();
        pageDragging = true;
        page.mouseClicked(toPage(event), doubleClick);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (page != null && pageDragging) {
            pageDragging = false;
            page.mouseReleased(toPage(event));
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (page != null && pageDragging) {
            page.mouseMoved(pageX(event.x()), pageY(event.y()));
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (page != null && isOverPage(mouseX, mouseY) && scrollY != 0.0) {
            page.mouseScrolled(pageX(mouseX), pageY(mouseY), scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            return super.keyPressed(event);
        }
        if (address.isFocused()) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                navigate();
                return true;
            }
            return super.keyPressed(event);
        }
        if (page != null && pageFocused && getFocused() == null) {
            page.keyPressed(event);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (page != null && pageFocused && getFocused() == null) {
            page.keyReleased(event);
            return true;
        }
        return super.keyReleased(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (page != null && pageFocused && getFocused() == null) {
            page.charTyped(event);
            return true;
        }
        return super.charTyped(event);
    }

    // ---- closing -----------------------------------------------------------

    @Override
    public void removed() {
        projector().browserScreenClosed();
        super.removed();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
