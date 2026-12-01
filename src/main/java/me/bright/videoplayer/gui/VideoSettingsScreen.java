package me.bright.videoplayer.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import me.bright.videoplayer.VideoPlayerConfig;
import me.bright.videoplayer.VideoPlayerConfig.DisplayMode;
import me.bright.videoplayer.VideoPlayerConfig.Resolution;
import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.VideoProjector;
import me.bright.videoplayer.gui.ui.Icon;
import me.bright.videoplayer.gui.ui.Ui;
import me.bright.videoplayer.gui.ui.UiButton;
import me.bright.videoplayer.gui.ui.UiChoice;
import me.bright.videoplayer.gui.ui.UiPanelScreen;
import me.bright.videoplayer.gui.ui.UiSlider;
import me.bright.videoplayer.gui.ui.UiTab;
import me.bright.videoplayer.gui.ui.UiTextField;
import me.bright.videoplayer.gui.ui.UiToggle;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Video Player settings: a dark rounded panel with dot tabs in the header, a
 * large title with the live status under it, pill-shaped fields, and a preview
 * of the playing video on the right.
 */
public final class VideoSettingsScreen extends UiPanelScreen {
    private static final String[] TAB_NAMES = {"Video", "Placement", "Audio", "Kill Video"};
    private static final String[] TAB_TITLES = {
        "What to play", "Where it shows", "Sound", "Play on kill"
    };
    private static int currentTab;

    private int gap = 6;
    private boolean compact;
    private int pendingTab = -1;
    private UiButton playButton;
    private UiButton pauseButton;
    private UiSlider skyTiles;
    private UiSlider hearingRange;
    private UiButton moveWindow;
    private int contentTop;
    private int contentBottom;
    private int helpY = -1;
    private String helpTextValue;
    private int cornerY = -1;
    private boolean showAppName = true;

    public VideoSettingsScreen(Screen parent) {
        super(Component.literal("Video Player"), parent);
    }

    private static VideoPlayerConfig config() {
        return VideoPlayerMod.config();
    }

    @Override
    protected void init() {
        layoutPanel(600, 340, 312, true);
        compact = panelH < 300;
        gap = compact ? 4 : 6;
        helpY = -1;
        helpTextValue = null;
        cornerY = -1;
        skyTiles = null;
        hearingRange = null;
        moveWindow = null;

        // Header: the app name, then one dot tab per page (the name is dropped when space is short).
        List<UiTab> tabs = new ArrayList<>();
        int tabsWidth = 0;
        for (int i = 0; i < TAB_NAMES.length; i++) {
            int index = i;
            UiTab tab = new UiTab(TAB_NAMES[i], () -> currentTab == index, () -> pendingTab = index);
            tabs.add(tab);
            tabsWidth += tab.getWidth() + (i > 0 ? 12 : 0);
        }
        int nameWidth = Ui.dotLabelWidth(font, "Video Player") + 22;
        showAppName = formX + nameWidth + tabsWidth <= panelRight() - pad;
        int tabX = showAppName ? formX + nameWidth : formX;
        for (UiTab tab : tabs) {
            tab.setPosition(tabX, headerCentre() - tab.getHeight() / 2);
            addRenderableWidget(tab);
            tabX += tab.getWidth() + 12;
        }

        contentTop = compact
            ? titleY() + font.lineHeight + 9
            : titleY() + Ui.titleHeight(font) + 8 + font.lineHeight + 12;
        contentBottom = footerY() - 6;

        switch (currentTab) {
            case 1 -> buildPlacement();
            case 2 -> buildAudio();
            case 3 -> buildKill();
            default -> buildVideo();
        }

        // Footer: a wide primary Play, then the playback controls.
        int footerY = footerY();
        int buttonGap = gap;
        int playWidth = Math.max(80, (formW - buttonGap * 3) * 34 / 100);
        int restWidth = (formW - playWidth - buttonGap * 3) / 3;
        playButton = addRenderableWidget(UiButton.primary("Play", playWidth, b -> {
            config().save();
            projector().startPlayback();
            onClose();
        }).withIcon(Icon.PLAY).withTooltip("Start the video, or preload and arm it when Play On Kill is on."));
        playButton.setPosition(formX, footerY);
        pauseButton = addRenderableWidget(UiButton.secondary("Pause", restWidth, b -> projector().togglePause()));
        pauseButton.setPosition(formX + playWidth + buttonGap, footerY);
        UiButton stop = addRenderableWidget(UiButton.secondary("Stop", restWidth, b -> projector().stopPlayback(true))
            .withTooltip("Stop playback and close the decoder or browser."));
        stop.setPosition(pauseButton.getRight() + buttonGap, footerY);
        UiButton done = addRenderableWidget(UiButton.secondary("Done", formX + formW - stop.getRight() - buttonGap,
            b -> onClose()));
        done.setPosition(stop.getRight() + buttonGap, footerY);

        updateLiveState();
    }

    private int headerCentre() {
        return panelY + (compact ? 14 : 18);
    }

    private int titleY() {
        return panelY + (compact ? 30 : 40);
    }

    private int footerY() {
        return panelBottom() - (compact ? 9 : pad) - 22;
    }

    // ---- tabs --------------------------------------------------------------

    private int half() {
        return (formW - gap) / 2;
    }

    private <T extends AbstractWidget> T place(T widget, int x, int y, int width) {
        widget.setPosition(x, y);
        widget.setWidth(width);
        return addRenderableWidget(widget);
    }

    private UiTextField field(String label, Icon icon, String value, int x, int y, int width) {
        UiTextField field = new UiTextField(font, label, icon, width);
        field.setFrame(x, y, width);
        field.setValue(value);
        field.moveCursorToStart(false);
        return addRenderableWidget(field);
    }

    private void buildVideo() {
        VideoPlayerConfig config = config();
        int y = contentTop;
        int right = formX + half() + gap;

        UiTextField media = field("Video file or web link", Icon.FILM, config.mediaFile, formX, y, formW);
        media.setHintText("https://... or a file in the media folder");
        media.setResponder(value -> config.mediaFile = value.trim());
        media.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
            "A web link (YouTube, Twitch, any site) opens in the embedded browser. "
                + "A path or media-folder file plays with FFmpeg.")));
        y += UiTextField.HEIGHT + gap;

        int third = (formW - gap * 2) / 3;
        int lastThird = formW - (third + gap) * 2;
        place(UiButton.secondary("Files", third,
                b -> minecraft.setScreen(new MediaFileScreen(this)))
            .withIcon(Icon.FOLDER).withTooltip("Pick a video from the media folder."), formX, y, third);
        place(UiButton.secondary("Browser", third,
                b -> minecraft.setScreen(new BrowserScreen(this)))
            .withIcon(Icon.GLOBE).withTooltip("Browse the web in game (F9): log in, search and pick a video. "
                + "The page you leave open is what plays."), formX + third + gap, y, third);
        place(UiButton.secondary("Together", lastThird,
                b -> minecraft.setScreen(new RoomsScreen(this)))
            .withIcon(Icon.PLAY).withTooltip("Watch together (F10): join or create a room and watch the same "
                + "web video in sync with others."), formX + (third + gap) * 2, y, lastThird);
        y += 22 + gap;

        place(new UiChoice<>("Display", List.of(DisplayMode.values()), config.displayMode, mode -> mode.label,
            mode -> switch (mode) {
                case BLOCKS -> "On the block-face screen set in the Placement tab.";
                case SKYBOX -> "Repeated around the whole sky.";
                case SCREEN -> "In an on-screen window you can move and resize.";
            }, half(), mode -> config.displayMode = mode), formX, y, half());
        place(new UiChoice<>("Resolution", List.of(Resolution.values()), config.resolution, Resolution::label,
            r -> "Local files decode at " + r.width + "x" + r.height + "; web pages render at "
                + Math.max(r.width, Resolution.HIGH.width) + "x" + Math.max(r.height, Resolution.HIGH.height)
                + ". Higher needs more CPU and texture bandwidth.",
            half(), r -> config.resolution = r), right, y, half());
        y += UiTextField.HEIGHT + gap;

        place(new UiSlider("Frame rate", 10, 60, 1, config.frameRate, half(), v -> (int) v + " fps",
            v -> config.frameRate = (int) v), formX, y, half());
        place(new UiToggle("Loop", config.loop, half(), "Local files: start again when the video ends. "
            + "Web pages follow the site's own player.", v -> config.loop = v), right, y, half());
        y += UiTextField.HEIGHT + gap;

        place(new UiToggle("Fill video", config.browserFillVideo, half(), "Web pages: stretch the page's video "
            + "over the whole picture and hide the rest of the site.", v -> config.browserFillVideo = v),
            formX, y, half());
        UiTextField ffmpeg = field("FFmpeg", Icon.TERMINAL, config.ffmpegCommand, right, y, half());
        ffmpeg.setHintText("ffmpeg, or its full path");
        ffmpeg.setResponder(value -> config.ffmpegCommand = value.trim());
        ffmpeg.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
            "The FFmpeg program used for local files.")));
    }

    private void buildPlacement() {
        VideoPlayerConfig config = config();
        int y = contentTop;
        int right = formX + half() + gap;

        cornerY = y;
        y += UiTextField.HEIGHT + gap;

        place(UiButton.secondary("Set corner A", half(), b -> projector().saveCorner(true))
            .withTooltip("Save the block face you are looking at as the first corner."), formX, y, half());
        place(UiButton.secondary("Set corner B", half(), b -> projector().saveCorner(false))
            .withTooltip("Save the block face you are looking at as the opposite corner."), right, y, half());
        y += 22 + gap;
        place(UiButton.secondary("Clear block screen", formW, b -> projector().clearScreen())
            .withTooltip("Forget both corners."), formX, y, formW);
        y += 22 + gap;

        skyTiles = place(new UiSlider("Sky tiles", 1, 12, 1, config.skyboxTiles, half(),
            v -> Integer.toString((int) v), v -> config.skyboxTiles = (int) v)
            .withTooltip("How many copies of the video go around the horizon (Skybox mode)."), formX, y, half());
        moveWindow = place(UiButton.secondary("Move window", half(),
                b -> minecraft.setScreen(new OverlayEditorScreen(this)))
            .withTooltip("Drag and resize the on-screen window (Screen mode)."), right, y, half());
        moveWindow.setHeight(UiTextField.HEIGHT);
        y += UiTextField.HEIGHT + gap + 4;

        helpY = y;
        helpTextValue = "Look at a block face and press Set corner A, then look at the opposite corner "
            + "on the same flat surface and press Set corner B.";
    }

    private void buildAudio() {
        VideoPlayerConfig config = config();
        int y = contentTop;
        int right = formX + half() + gap;
        place(new UiToggle("Sound", config.audio, half(), "Play the video's sound.", v -> config.audio = v),
            formX, y, half());
        place(new UiSlider("Volume", 0, 100, 1, config.volume, half(), v -> (int) v + "%",
            v -> config.volume = (int) v), right, y, half());
        y += UiTextField.HEIGHT + gap;
        hearingRange = place(new UiSlider("Hearing range", 4, 192, 1, config.audibleDistance, formW,
            v -> (int) v + " blocks", v -> config.audibleDistance = (int) v)
            .withTooltip("Distance at which a block screen's sound fades to silence."), formX, y, formW);
        y += UiTextField.HEIGHT + gap + 4;
        helpY = y;
        helpTextValue = "Block screens play directional sound that fades with distance, for local files and "
            + "web pages alike. Skybox and window videos play at full volume. Minecraft's Music & Jukebox "
            + "volume applies on top.";
    }

    private void buildKill() {
        VideoPlayerConfig config = config();
        int y = contentTop;
        int right = formX + half() + gap;
        place(new UiToggle("Play on kill", config.playOnKill, half(),
            "Play preloads the video and hides it; it shows when you kill a player.",
            v -> config.playOnKill = v), formX, y, half());
        place(new UiSlider("Show for", 0.5, 30.0, 0.5, config.killVideoSeconds, half(),
            v -> String.format(Locale.ROOT, "%.1f s", v), v -> config.killVideoSeconds = v), right, y, half());
        y += UiTextField.HEIGHT + gap + 4;
        helpY = y;
        helpTextValue = "With Play on kill on, press Play once: the video loads in the background and waits. "
            + "When a player you hit within the last 10 seconds dies, it plays for the Show for time, then "
            + "rewinds and waits for the next kill. Stop disarms it.";
    }

    // ---- live state --------------------------------------------------------

    @Override
    public void tick() {
        super.tick();
        if (pendingTab >= 0) {
            int next = pendingTab;
            pendingTab = -1;
            if (next != currentTab) {
                currentTab = next;
                rebuildWidgets();
                return;
            }
        }
        updateLiveState();
    }

    private void updateLiveState() {
        VideoProjector projector = projector();
        if (pauseButton != null) {
            boolean paused = projector.isPlaybackPaused();
            pauseButton.setMessage(Component.literal(paused ? "Resume" : "Pause"));
            pauseButton.withIcon(paused ? Icon.PLAY : Icon.PAUSE);
            pauseButton.active = projector.hasActivePlayback();
        }
        DisplayMode mode = config().displayMode;
        if (skyTiles != null) {
            skyTiles.active = mode == DisplayMode.SKYBOX;
        }
        if (moveWindow != null) {
            moveWindow.active = mode == DisplayMode.SCREEN;
        }
        if (hearingRange != null) {
            hearingRange.active = mode == DisplayMode.BLOCKS;
        }
    }

    // ---- drawing -----------------------------------------------------------

    @Override
    protected void renderPanelContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (showAppName) {
            Ui.dotLabel(g, font, "Video Player", formX, headerCentre(), Ui.ACCENT, Ui.TEXT);
        }

        String status = projector().statusText();
        if (compact) {
            Ui.text(g, font, TAB_TITLES[currentTab], formX, titleY(), Ui.TEXT);
            int statusX = formX + font.width(TAB_TITLES[currentTab]) + 14;
            Ui.text(g, font, Ui.ellipsize(font, status, formX + formW - statusX), statusX, titleY(),
                statusColor(status));
        } else {
            Ui.title(g, font, TAB_TITLES[currentTab], formX, titleY(), Ui.TEXT);
            int statusY = titleY() + Ui.titleHeight(font) + 8;
            Ui.text(g, font, "Status", formX, statusY, Ui.TEXT_MUTED);
            Ui.text(g, font, Ui.ellipsize(font, status, formW - font.width("Status") - 10),
                formX + font.width("Status") + 10, statusY, statusColor(status));
        }

        if (cornerY >= 0) {
            drawCorner(g, "Corner A", projector().cornerText(true), formX, cornerY, half());
            drawCorner(g, "Corner B", projector().cornerText(false), formX + half() + gap, cornerY, half());
        }
        if (helpY >= 0 && helpTextValue != null) {
            int y = helpY;
            for (var line : font.split(Component.literal(helpTextValue), formW - 8)) {
                if (y + font.lineHeight > contentBottom) {
                    break;
                }
                g.drawString(font, line, formX + 4, y, Ui.TEXT_FAINT, false);
                y += font.lineHeight + 2;
            }
        }
    }

    /** A read-only field showing a saved corner. */
    private void drawCorner(GuiGraphics g, String label, String value, int x, int y, int w) {
        Ui.roundRect(g, x, y, w, UiTextField.HEIGHT, 14, Ui.FIELD);
        Ui.text(g, font, label, x + 10, y + 6, Ui.TEXT_MUTED);
        boolean set = value != null;
        Ui.text(g, font, Ui.ellipsize(font, set ? value : "not set", w - 30), x + 10, y + 17,
            set ? Ui.TEXT : Ui.TEXT_FAINT);
        Ui.circle(g, x + w - 14, y + UiTextField.HEIGHT / 2.0, 3.5, set ? Ui.GOOD : Ui.BAD);
    }

    private static int statusColor(String status) {
        String lower = status.toLowerCase(Locale.ROOT);
        if (lower.contains("error") || lower.startsWith("set the")) {
            return Ui.BAD;
        }
        if (lower.startsWith("playing") || lower.contains("armed") || lower.startsWith("showing")) {
            return Ui.GOOD;
        }
        if (lower.startsWith("paused") || lower.contains("loading") || lower.startsWith("starting")
            || lower.startsWith("installing") || lower.startsWith("browsing")) {
            return Ui.WARN;
        }
        return Ui.TEXT;
    }

    @Override
    public void removed() {
        config().save();
        super.removed();
    }

    @Override
    public void onClose() {
        config().save();
        super.onClose();
    }
}
