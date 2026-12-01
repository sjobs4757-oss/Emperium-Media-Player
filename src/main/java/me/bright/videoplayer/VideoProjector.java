package me.bright.videoplayer;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.bright.videoplayer.VideoPlayerConfig.DisplayMode;
import me.bright.videoplayer.VideoPlayerConfig.Resolution;
import me.bright.videoplayer.gui.BrowserScreen;
import me.bright.videoplayer.gui.VideoChatScreen;
import me.bright.videoplayer.gui.VideoPauseScreen;
import me.bright.videoplayer.gui.ui.Ui;
import me.bright.videoplayer.media.VideoPlayback;
import me.bright.videoplayer.media.VideoPlayback.PlaybackState;
import me.bright.videoplayer.media.VideoPlayback.VideoFrame;
import me.bright.videoplayer.together.WatchTogether;
import me.bright.videoplayer.web.WebMedia;
import me.bright.videoplayer.web.WebPlayer;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

/**
 * Renders a local video (decoded by FFmpeg) or a web page (MCEF Modern's
 * embedded Chromium) on block faces, the sky, or an on-screen window.
 */
public final class VideoProjector {
    public static final Identifier VIDEO_TEXTURE = Identifier.fromNamespaceAndPath(
        VideoPlayerMod.MOD_ID, "frame"
    );
    private static final double SURFACE_OFFSET = 0.003;
    private static final int SKYBOX_COLUMNS_PER_TILE = 12;
    private static final int SKYBOX_ROWS_PER_BAND = 8;
    private static final long KILL_CREDIT_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(10L);
    public static final Set<String> VIDEO_EXTENSIONS = Set.of(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "flv", "ogv",
        "mpg", "mpeg", "ts", "m2ts"
    );

    private final VideoPlayerConfig config;

    /** Local-file playback; null while a web page (or nothing) is playing. */
    private VideoPlayback playback;
    /** Web-page playback; null while a local file (or nothing) is playing. */
    private WebPlayer web;
    private DynamicTexture texture;
    private boolean webTextureRegistered;
    private int textureWidth;
    private int textureHeight;
    private String reportedFailure;
    private String reportedAudioWarning;
    private boolean pauseAfterSeek;
    private boolean windowFocusKnown;
    private boolean windowWasActive;
    private boolean recoverPlaybackOnFocus;
    private boolean killPlaybackMode;
    private boolean killFrameReady;
    private boolean killArmedAnnounced;
    private boolean killPending;
    private long killVisibleUntilNanos;
    private UUID lastAttackedPlayer;
    private long lastPlayerAttackNanos;
    private volatile double durationSeconds;
    private volatile Process durationProbeProcess;
    private long durationProbeRequest;

    public VideoProjector(VideoPlayerConfig config) {
        this.config = config;
        ensureMediaDirectory();
        removeLegacyHelpers();
    }

    public VideoPlayerConfig config() {
        return config;
    }

    // ---- messages -----------------------------------------------------------

    private static void message(ChatFormatting color, String text) {
        Minecraft minecraft = Minecraft.getInstance();
        Component line = Component.literal("[Video Player] ").withStyle(ChatFormatting.GOLD)
            .append(Component.literal(text).withStyle(color));
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(line, false);
        } else {
            VideoPlayerMod.LOGGER.info(text);
        }
    }

    static void info(String text) {
        message(ChatFormatting.WHITE, text);
    }

    static void warn(String text) {
        message(ChatFormatting.YELLOW, text);
    }

    static void error(String text) {
        message(ChatFormatting.RED, text);
    }

    // ---- events ---------------------------------------------------------------

    public void onDisconnect() {
        stopPlayback(false);
    }

    /** The local player hit an entity; remembers other players for Play On Kill. */
    public void onAttack(Entity entity) {
        if (!killPlaybackMode || !(entity instanceof Player target)) {
            return;
        }
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (localPlayer == null || target.getUUID().equals(localPlayer.getUUID())) {
            return;
        }
        lastAttackedPlayer = target.getUUID();
        lastPlayerAttackNanos = System.nanoTime();
    }

    /** The server announced an entity's death (entity event 3). */
    public void onEntityDeath(LivingEntity entity) {
        if (!killPlaybackMode || !(entity instanceof Player dead)) {
            return;
        }
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (localPlayer != null && dead.getUUID().equals(localPlayer.getUUID())) {
            return;
        }
        creditKill(dead.getUUID());
    }

    private void creditKill(UUID dead) {
        long now = System.nanoTime();
        if (lastAttackedPlayer == null || !lastAttackedPlayer.equals(dead)
            || now - lastPlayerAttackNanos > KILL_CREDIT_WINDOW_NANOS) {
            return;
        }
        lastAttackedPlayer = null;
        lastPlayerAttackNanos = 0L;
        triggerKillVideo();
    }

    /** Swaps the vanilla pause and chat screens for ones that show the video window. */
    public Screen replaceScreen(Screen screen) {
        if (screen == null || displayMode() != DisplayMode.SCREEN || !hasActivePlayback()
            || (killPlaybackMode && !isKillClipVisible())) {
            return screen;
        }
        if (screen.getClass() == PauseScreen.class) {
            return new VideoPauseScreen(((PauseScreen) screen).showsPauseMenu());
        }
        if (screen.getClass() == ChatScreen.class) {
            VideoChatScreen videoChat = VideoChatScreen.copyOf((ChatScreen) screen);
            return videoChat != null ? videoChat : screen;
        }
        return screen;
    }

    public void onTick(Minecraft minecraft) {
        if (web != null) {
            checkKillFallback(minecraft);
            tickWeb(minecraft, web);
            return;
        }
        VideoPlayback active = playback;
        active = updateKillPlaybackState(active);
        active = recoverAfterWindowFocusChange(minecraft, active);
        checkKillFallback(minecraft);
        if (active == null) {
            return;
        }

        String failure = active.failure();
        if (failure != null && !failure.equals(reportedFailure)) {
            reportedFailure = failure;
            error(failure);
        }
        String audioWarning = active.audioWarning();
        if (audioWarning != null && !audioWarning.equals(reportedAudioWarning)) {
            reportedAudioWarning = audioWarning;
            warn(audioWarning);
        }

        LocalPlayer player = minecraft.player;
        ScreenGeometry screen = currentScreen(minecraft.level);
        if (player != null && displayMode() != DisplayMode.BLOCKS) {
            updateOverlayAudio(minecraft);
        } else if (player != null && screen != null) {
            updateSpatialAudio(minecraft, player, screen.center());
        } else {
            applyAudio(0.0f, 0.0f);
        }
    }

    private void tickWeb(Minecraft minecraft, WebPlayer page) {
        page.tick();
        String failure = page.failure();
        if (failure != null && !failure.equals(reportedFailure)) {
            reportedFailure = failure;
            error(failure);
        }

        boolean browsing = minecraft.screen instanceof BrowserScreen;
        page.setFillVideo(fillVideo() && !browsing);
        page.setFrameRate(config.frameRate);

        LocalPlayer player = minecraft.player;
        ScreenGeometry screen = currentScreen(minecraft.level);
        if (browsing || (player != null && displayMode() != DisplayMode.BLOCKS)) {
            updateOverlayAudio(minecraft);
        } else if (player != null && screen != null) {
            updateSpatialAudio(minecraft, player, screen.center());
        } else {
            applyAudio(0.0f, 0.0f);
        }

        if (killPlaybackMode) {
            tickWebKill(page);
        }
    }

    /** Keeps a kill-video page paused at its start until a kill, then shows it for a while. */
    private void tickWebKill(WebPlayer page) {
        if (killVisibleUntilNanos != 0L && System.nanoTime() >= killVisibleUntilNanos) {
            killVisibleUntilNanos = 0L;
            page.pause();
            page.seek(0.0);
        }
        if (isKillClipVisible()) {
            return;
        }
        if (page.hasVideo()) {
            if (!page.isPaused()) {
                page.pause();
            }
            if (page.durationSeconds() > 0.0 && page.positionSeconds() > 0.5) {
                page.seek(0.0);
            }
        }
        boolean ready = page.hasVideo() && page.isPaused() && page.hasFrame();
        if (ready && !killFrameReady) {
            killFrameReady = true;
            if (!killArmedAnnounced) {
                killArmedAnnounced = true;
                info("Kill video preloaded and armed.");
            }
            if (killPending) {
                triggerKillVideo();
            }
        } else if (!ready) {
            killFrameReady = false;
        }
    }

    /** Backup for servers that do not send the death event: the hit player's health hit zero. */
    private void checkKillFallback(Minecraft minecraft) {
        if (!killPlaybackMode || lastAttackedPlayer == null || minecraft.level == null) {
            return;
        }
        Player target = minecraft.level.getPlayerByUUID(lastAttackedPlayer);
        if (target != null && target.isDeadOrDying()) {
            creditKill(target.getUUID());
        }
    }

    public void onWorldRender(WorldRenderContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        VideoPlayback active = playback;
        DisplayMode mode = displayMode();
        if (active == null && web == null) {
            return;
        }
        if (active != null && killPlaybackMode && !killFrameReady) {
            preloadKillFrame(minecraft, active);
        }
        if (mode == DisplayMode.SCREEN || (killPlaybackMode && !isKillClipVisible())) {
            return;
        }
        ScreenGeometry screen = mode == DisplayMode.BLOCKS ? currentScreen(minecraft.level) : null;
        if (mode == DisplayMode.BLOCKS && screen == null) {
            return;
        }

        if (!prepareFrame(minecraft)) {
            return;
        }
        PoseStack poseStack = context.matrices();
        Vec3 camera = context.worldState().cameraRenderState.pos;
        if (poseStack == null || camera == null) {
            return;
        }
        if (mode == DisplayMode.SKYBOX) {
            renderSkybox(poseStack, minecraft);
        } else {
            renderScreen(poseStack, camera, screen);
        }
    }

    /** Brings the video texture up to date; false when there is nothing to draw yet. */
    private boolean prepareFrame(Minecraft minecraft) {
        WebPlayer page = web;
        if (page != null) {
            if (!page.hasFrame()) {
                return false;
            }
            if (!webTextureRegistered) {
                releaseTexture();
                minecraft.getTextureManager().register(VIDEO_TEXTURE, page.texture());
                webTextureRegistered = true;
            }
            textureWidth = page.frameWidth();
            textureHeight = page.frameHeight();
            return textureWidth > 0 && textureHeight > 0;
        }
        VideoPlayback active = playback;
        if (active == null) {
            return false;
        }
        pollAndUpload(minecraft, active);
        return texture != null;
    }

    // ---- settings a Watch Together leader controls --------------------------------

    private static WatchTogether.Overrides roomOverrides() {
        WatchTogether together = VideoPlayerMod.together();
        return together == null ? null : together.overrides();
    }

    /** The display mode in effect: the room leader's while following a room, else the player's own. */
    public DisplayMode displayMode() {
        WatchTogether.Overrides overrides = roomOverrides();
        return overrides != null ? overrides.mode() : config.displayMode;
    }

    private int skyboxTiles() {
        WatchTogether.Overrides overrides = roomOverrides();
        return overrides != null ? overrides.tiles() : config.skyboxTiles;
    }

    private String cornerA() {
        WatchTogether.Overrides overrides = roomOverrides();
        return overrides != null ? overrides.cornerA() : config.cornerA;
    }

    private String cornerB() {
        WatchTogether.Overrides overrides = roomOverrides();
        return overrides != null ? overrides.cornerB() : config.cornerB;
    }

    private boolean fillVideo() {
        WatchTogether.Overrides overrides = roomOverrides();
        return overrides != null ? overrides.fill() : config.browserFillVideo;
    }

    /** True (with a chat warning) when a room leader controls this player's playback. */
    private boolean roomControlsPlayback() {
        WatchTogether together = VideoPlayerMod.together();
        if (together != null && together.controlsPlayback()) {
            warn("The room leader controls playback. Leave the room to play something yourself.");
            return true;
        }
        return false;
    }

    private static boolean inRoom() {
        WatchTogether together = VideoPlayerMod.together();
        return together != null && together.inRoom();
    }

    /**
     * Plays the room's link (Watch Together member). Reuses the open page when
     * there is one. Returns false when the browser is not available.
     */
    public boolean playRoomMedia(String url) {
        if (!WebMedia.isAvailable()) {
            if (!WebMedia.MISSING_MESSAGE.equals(reportedFailure)) {
                reportedFailure = WebMedia.MISSING_MESSAGE;
                error(WebMedia.MISSING_MESSAGE);
            }
            return false;
        }
        WebPlayer page = web;
        if (page != null && !killPlaybackMode) {
            page.load(url);
            return true;
        }
        stopPlayback(false);
        startWebPlayback(url);
        return true;
    }

    public boolean hasActivePlayback() {
        return playback != null || web != null;
    }

    /** Brings {@link #VIDEO_TEXTURE} up to date for a GUI preview; false when there is no picture yet. */
    public boolean prepareVideoTexture() {
        return hasActivePlayback() && prepareFrame(Minecraft.getInstance());
    }

    public int videoTextureWidth() {
        return textureWidth;
    }

    public int videoTextureHeight() {
        return textureHeight;
    }

    /** What is playing, for captions: the page title, the file name, or null. */
    public String nowPlayingName() {
        WebPlayer page = web;
        if (page != null) {
            String title = page.title();
            return title != null && !title.isBlank() ? title : page.url();
        }
        VideoPlayback active = playback;
        if (active == null) {
            return null;
        }
        String input = active.videoInput();
        int slash = Math.max(input.lastIndexOf('/'), input.lastIndexOf(File.separatorChar));
        return slash >= 0 ? input.substring(slash + 1) : input;
    }

    private void pollAndUpload(Minecraft minecraft, VideoPlayback active) {
        VideoFrame frame = active.pollFrame();
        if (frame == null) {
            return;
        }
        try {
            uploadFrame(minecraft, active, frame);
        } finally {
            active.releaseFrame(frame);
        }
        if (pauseAfterSeek && active == playback) {
            pauseAfterSeek = false;
            active.pause();
        }
    }

    /** True when Screen mode has something to show in the on-screen window. */
    public boolean hasScreenVideo() {
        return displayMode() == DisplayMode.SCREEN && hasActivePlayback()
            && (!killPlaybackMode || isKillClipVisible());
    }

    /** Draws Screen-mode playback into the given window rectangle. */
    public boolean renderHudVideo(GuiGraphics graphics, int x, int y, int width, int height) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!hasScreenVideo() || width <= 0 || height <= 0) {
            return false;
        }
        boolean ready = prepareFrame(minecraft);
        double radius = Math.min(12.0, height / 6.0);
        if (!ready || textureWidth <= 0 || textureHeight <= 0) {
            Ui.roundRect(graphics, x, y, width, height, radius, Ui.withAlpha(Ui.PANEL, 0xE6));
            return true;
        }
        Ui.roundRect(graphics, x, y, width, height, radius, 0xFF000000);
        Ui.roundedTexture(graphics, VIDEO_TEXTURE, x, y, width, height, radius, textureWidth, textureHeight,
            false, true, true);
        return true;
    }

    // ---- browser ----------------------------------------------------------------

    /** The open web page, or null. */
    public WebPlayer webPlayer() {
        return web;
    }

    /**
     * Returns the open web page, opening the configured link (or the home page)
     * when none is open. Null when MCEF Modern is missing.
     */
    public WebPlayer openBrowser() {
        WatchTogether together = VideoPlayerMod.together();
        if (together != null && together.controlsPlayback()) {
            warn("The room leader picks what plays. Leave the room to browse.");
            return null;
        }
        if (web != null) {
            return web;
        }
        if (!WebMedia.isAvailable()) {
            error(WebMedia.MISSING_MESSAGE);
            return null;
        }
        String link = config.mediaFile.trim();
        String target = WebMedia.isWebUrl(link) ? link : WebMedia.HOME_PAGE;
        stopPlayback(false);
        startWebPlayback(target);
        return web;
    }

    /** The browser screen closed: back to the display size, and remember the page. */
    public void browserScreenClosed() {
        WebPlayer page = web;
        if (page == null) {
            return;
        }
        page.setFocus(false);
        page.resize(webWidth(), webHeight());
        String url = page.url();
        if (WebMedia.isWebUrl(url) && !url.equals(config.mediaFile)) {
            config.mediaFile = url;
            config.save();
        }
    }

    /** Draws the browser page for the browser screen; false while it has not painted yet. */
    public boolean renderBrowserPage(GuiGraphics graphics, int x, int y, int width, int height) {
        if (web == null || !prepareFrame(Minecraft.getInstance())) {
            return false;
        }
        graphics.blit(VIDEO_TEXTURE, x, y, x + width, y + height, 0.0f, 1.0f, 0.0f, 1.0f);
        return true;
    }

    private int webWidth() {
        return Math.max(config.resolution.width, Resolution.HIGH.width);
    }

    private int webHeight() {
        return Math.max(config.resolution.height, Resolution.HIGH.height);
    }

    private void startWebPlayback(String url) {
        web = WebMedia.create(url, webWidth(), webHeight(), config.frameRate);
        reportedFailure = null;
        reportedAudioWarning = null;
        if (killPlaybackMode) {
            info("Preloading " + url + " for the kill trigger.");
        } else {
            info("Opening " + url + " in the browser.");
        }
        if (web.startupText() != null) {
            info("Starting the embedded browser (its first start downloads Chromium)...");
        }
    }

    // ---- kill video -------------------------------------------------------------

    private void preloadKillFrame(Minecraft minecraft, VideoPlayback active) {
        if (!killPlaybackMode || killFrameReady || active != playback) {
            return;
        }
        VideoFrame frame = active.pollPreloadedFrame();
        if (frame == null) {
            return;
        }
        try {
            uploadFrame(minecraft, active, frame);
        } finally {
            active.releaseFrame(frame);
        }
        if (texture == null) {
            return;
        }
        killFrameReady = true;
        if (!killArmedAnnounced) {
            killArmedAnnounced = true;
            info("Kill video preloaded and armed.");
        }
        if (killPending) {
            triggerKillVideo();
        }
    }

    private boolean isKillClipVisible() {
        return killPlaybackMode && killVisibleUntilNanos > System.nanoTime();
    }

    private void triggerKillVideo() {
        if (!killPlaybackMode) {
            return;
        }
        WebPlayer page = web;
        if (page != null) {
            if (!killFrameReady) {
                killPending = true;
                return;
            }
            killPending = false;
            killVisibleUntilNanos = System.nanoTime()
                + (long) (Math.max(0.5, config.killVideoSeconds) * 1_000_000_000.0);
            page.play();
            return;
        }
        VideoPlayback active = playback;
        if (active == null || !killFrameReady) {
            killPending = true;
            return;
        }
        long now = System.nanoTime();
        long duration = (long) (Math.max(0.5, config.killVideoSeconds) * 1_000_000_000.0);
        killVisibleUntilNanos = now + duration;
        killPending = false;
        if (active.state() == PlaybackState.PAUSED) {
            active.resume();
        } else if (active.state() != PlaybackState.PLAYING) {
            killPending = true;
            killVisibleUntilNanos = 0L;
        }
    }

    private VideoPlayback updateKillPlaybackState(VideoPlayback active) {
        if (!killPlaybackMode || active == null || killVisibleUntilNanos == 0L
            || System.nanoTime() < killVisibleUntilNanos) {
            return active;
        }
        rearmKillPlayback(active);
        return playback;
    }

    private void rearmKillPlayback(VideoPlayback active) {
        if (active == null || active != playback) {
            return;
        }
        VideoPlayback replacement = new VideoPlayback(
            active.videoInput(),
            active.audioInput(),
            active.networkInput(),
            config.ffmpegCommand.trim(),
            active.width(),
            active.height(),
            active.framesPerSecond(),
            true,
            active.audioEnabled(),
            0.0,
            true
        );
        playback = replacement;
        active.close();
        reportedFailure = null;
        reportedAudioWarning = null;
        killFrameReady = false;
        killPending = false;
        killVisibleUntilNanos = 0L;
        replacement.start();
    }

    // ---- state for the UI ----------------------------------------------------------

    public boolean isPlaybackPaused() {
        WebPlayer page = web;
        if (page != null) {
            return page.hasVideo() && page.isPaused();
        }
        VideoPlayback active = playback;
        return active != null && active.isPaused();
    }

    public double durationSeconds() {
        WebPlayer page = web;
        return page != null ? page.durationSeconds() : durationSeconds;
    }

    public double playbackPositionSeconds() {
        WebPlayer page = web;
        if (page != null) {
            return page.positionSeconds();
        }
        VideoPlayback active = playback;
        if (active == null) {
            return 0.0;
        }
        double position = active.positionSeconds();
        double duration = durationSeconds;
        if (duration > 0.0 && active.loops()) {
            position %= duration;
        }
        return Math.max(0.0, position);
    }

    /** Short status line, like a module's info text. */
    public String statusText() {
        WebPlayer page = web;
        if (page != null) {
            return webStatusText(page);
        }
        VideoPlayback active = playback;
        if (active == null) {
            return displayMode() != DisplayMode.BLOCKS || hasSavedScreen()
                ? "Stopped" : "Set the screen corners";
        }
        if (killPlaybackMode) {
            if (active.state() == PlaybackState.FAILED) {
                return "Decoder error";
            }
            if (!killFrameReady) {
                return "Preloading kill video";
            }
            return isKillClipVisible() ? "Showing kill video" : "Kill video armed";
        }
        int seconds = (int) active.positionSeconds();
        return switch (active.state()) {
            case STARTING -> "Starting";
            case PLAYING -> "Playing " + formatTime(seconds);
            case PAUSED -> "Paused " + formatTime(seconds);
            case FINISHED -> "Finished";
            case FAILED -> "Decoder error";
            case STOPPED -> "Stopped";
        };
    }

    private String webStatusText(WebPlayer page) {
        if (page.failure() != null) {
            return "Browser error";
        }
        String startup = page.startupText();
        if (startup != null) {
            return startup;
        }
        if (killPlaybackMode) {
            if (!killFrameReady) {
                return "Preloading kill video";
            }
            return isKillClipVisible() ? "Showing kill video" : "Kill video armed";
        }
        if (!page.hasVideo()) {
            return page.isLoading() ? "Loading page" : "Browsing (no video yet)";
        }
        String time = page.durationSeconds() > 0.0 ? formatTime((int) page.positionSeconds()) : "live";
        return (page.isPaused() ? "Paused " : "Playing ") + time;
    }

    /** Seeks the web video, or restarts the decoders at a selected point. */
    public void seekToFraction(double fraction) {
        double duration = durationSeconds();
        if (duration > 0.0 && Double.isFinite(duration)) {
            seekToSeconds(duration * Math.max(0.0, Math.min(1.0, fraction)), true);
        }
    }

    /** Jumps forwards or backwards by a number of seconds (the -10 s / +10 s buttons). */
    public void seekBy(double deltaSeconds) {
        seekToSeconds(playbackPositionSeconds() + deltaSeconds, false);
    }

    private void seekToSeconds(double seconds, boolean announce) {
        if (killPlaybackMode || roomControlsPlayback()) {
            return;
        }
        WebPlayer page = web;
        if (page != null) {
            double duration = page.durationSeconds();
            if (!page.hasVideo() || duration <= 0.0) {
                return;
            }
            double target = Math.min(Math.max(0.0, duration - 0.05), Math.max(0.0, seconds));
            page.seek(target);
            if (announce) {
                info("Seeking to " + formatTime((int) target) + ".");
            }
            return;
        }
        VideoPlayback active = playback;
        double duration = durationSeconds;
        if (active == null || duration <= 0.0 || !Double.isFinite(duration)) {
            return;
        }
        double target = Math.min(Math.max(0.0, duration - 0.05), Math.max(0.0, seconds));
        replacePlaybackAt(active, target, active.isPaused(), true);
        if (announce) {
            info("Seeking to " + formatTime((int) target) + ".");
        }
    }

    /** Seconds buffered ahead of the playhead (web pages only; 0 otherwise). */
    public double bufferedAheadSeconds() {
        WebPlayer page = web;
        return page != null && page.hasVideo() ? page.bufferedAheadSeconds() : 0.0;
    }

    public boolean isLiveStream() {
        WebPlayer page = web;
        return page != null && page.isLive();
    }

    /** Restarts stale decoders at their live timestamp after the game regains focus. */
    private VideoPlayback recoverAfterWindowFocusChange(Minecraft minecraft, VideoPlayback active) {
        boolean windowActive = minecraft.isWindowActive();
        if (killPlaybackMode && !isKillClipVisible()) {
            windowWasActive = windowActive;
            windowFocusKnown = true;
            recoverPlaybackOnFocus = false;
            return active;
        }
        if (!windowFocusKnown) {
            windowWasActive = windowActive;
            windowFocusKnown = true;
        }
        if (!windowActive) {
            if (active != null && (active.state() == PlaybackState.PLAYING
                || active.state() == PlaybackState.PAUSED)) {
                recoverPlaybackOnFocus = true;
            }
            windowWasActive = false;
            return active;
        }
        if (!windowWasActive && recoverPlaybackOnFocus && active != null
            && (active.state() == PlaybackState.PLAYING
                || active.state() == PlaybackState.PAUSED)) {
            replacePlaybackAt(active, playbackPositionSeconds(), active.isPaused(), false);
            active = playback;
        }
        recoverPlaybackOnFocus = false;
        windowWasActive = true;
        return active;
    }

    private void replacePlaybackAt(
        VideoPlayback active,
        double target,
        boolean keepPaused,
        boolean clearTexture
    ) {
        if (active == null || active != playback) {
            return;
        }
        VideoPlayback replacement = new VideoPlayback(
            active.videoInput(),
            active.audioInput(),
            active.networkInput(),
            config.ffmpegCommand.trim(),
            active.width(),
            active.height(),
            active.framesPerSecond(),
            active.loops(),
            active.audioEnabled(),
            Math.max(0.0, target)
        );
        playback = replacement;
        active.close();
        if (clearTexture) {
            releaseTexture();
        }
        reportedFailure = null;
        reportedAudioWarning = null;
        pauseAfterSeek = keepPaused;
        replacement.start();
    }

    // ---- screen corners ----------------------------------------------------------

    public void saveCorner(boolean first) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !(minecraft.hitResult instanceof BlockHitResult hit)
            || hit.getType() != HitResult.Type.BLOCK) {
            warn("Join a world and look directly at the block face for this screen corner.");
            return;
        }

        SavedCorner corner = new SavedCorner(
            minecraft.level.dimension().identifier().toString(),
            hit.getBlockPos().immutable(),
            hit.getDirection()
        );
        if (!first) {
            SavedCorner other = parseCorner(config.cornerA);
            if (other == null) {
                warn("Set Corner A first.");
                return;
            }
            if (!samePlane(other, corner)) {
                warn("Corner B must use the same face direction and block plane as Corner A.");
                return;
            }
        }

        if (first) {
            config.cornerA = corner.encode();
            SavedCorner other = parseCorner(config.cornerB);
            if (other != null && !samePlane(corner, other)) {
                config.cornerB = "";
            }
        } else {
            config.cornerB = corner.encode();
        }
        config.save();
        info("Saved screen Corner " + (first ? "A" : "B") + " at " + shortPos(corner.pos())
            + " on the " + corner.face().getName() + " face.");
    }

    public void clearScreen() {
        stopPlayback(false);
        config.cornerA = "";
        config.cornerB = "";
        config.save();
        info("Cleared the projector screen.");
    }

    // ---- playback control ----------------------------------------------------------

    public void startPlayback() {
        if (roomControlsPlayback()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            warn("Join a world before playing a video.");
            return;
        }
        if (displayMode() == DisplayMode.BLOCKS && currentScreen(minecraft.level) == null) {
            warn("Set both screen corners on the same block-face plane, or choose Screen display mode.");
            return;
        }

        MediaSelection source = resolveMediaSelection();
        if (source == null) {
            return;
        }
        if (source.onlineUrl() != null) {
            startLinkPlayback(source.onlineUrl());
            return;
        }
        String decoder = config.ffmpegCommand.trim();
        if (decoder.isEmpty()) {
            warn("Set FFmpeg Command to an executable name or absolute path.");
            return;
        }
        if (inRoom()) {
            warn("Rooms share web links only; the rest of the room won't see this local file.");
        }

        stopPlayback(false);
        resetKillState();
        Path localFile = source.localFile();
        beginDecodedPlayback(
            localFile.toString(),
            localFile.toString(),
            false,
            decoder,
            config.resolution,
            localFile.getFileName().toString(),
            0.0
        );
    }

    /** Opens a link in the embedded browser, reusing an open page when only playing normally. */
    private void startLinkPlayback(String url) {
        if (!WebMedia.isAvailable()) {
            error(WebMedia.MISSING_MESSAGE);
            return;
        }
        WebPlayer page = web;
        if (page != null && !killPlaybackMode && !config.playOnKill) {
            if (!url.equals(page.url())) {
                page.load(url);
                info("Opening " + url + " in the browser.");
            } else {
                page.play();
                info("Playing the open page.");
            }
            return;
        }
        stopPlayback(false);
        resetKillState();
        startWebPlayback(url);
    }

    private void resetKillState() {
        // Play On Kill makes no sense for a shared room video.
        killPlaybackMode = config.playOnKill && !inRoom();
        killFrameReady = false;
        killArmedAnnounced = false;
        killPending = false;
        killVisibleUntilNanos = 0L;
        lastAttackedPlayer = null;
        lastPlayerAttackNanos = 0L;
    }

    private void beginDecodedPlayback(
        String videoInput,
        String audioInput,
        boolean networkInput,
        String decoder,
        Resolution selected,
        String displayName,
        double knownDurationSeconds
    ) {
        playback = new VideoPlayback(
            videoInput,
            audioInput,
            networkInput,
            decoder,
            selected.width,
            selected.height,
            config.frameRate,
            killPlaybackMode || config.loop,
            config.audio,
            0.0,
            killPlaybackMode
        );
        reportedFailure = null;
        reportedAudioWarning = null;
        durationSeconds = Math.max(0.0, knownDurationSeconds);
        if (durationSeconds <= 0.0) {
            startDurationProbe(decoder, videoInput);
        }
        playback.start();
        if (killPlaybackMode) {
            info("Preloading " + displayName + " for the kill trigger at "
                + selected.width + "x" + selected.height + " / " + config.frameRate + " fps.");
        } else {
            info("Playing " + displayName + " at " + selected.width + "x"
                + selected.height + " / " + config.frameRate + " fps.");
        }
    }

    private void startDurationProbe(String decoder, String mediaInput) {
        long request = ++durationProbeRequest;
        Thread thread = new Thread(() -> {
            Process process = null;
            try {
                process = new ProcessBuilder(List.of(
                    ffprobeCommand(decoder),
                    "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    "--",
                    mediaInput
                )).redirectErrorStream(true).start();
                durationProbeProcess = process;
                if (!process.waitFor(20L, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return;
                }
                String output = new String(
                    process.getInputStream().readAllBytes(), StandardCharsets.UTF_8
                ).trim();
                if (process.exitValue() != 0) {
                    return;
                }
                double measured = output.lines()
                    .map(String::trim)
                    .mapToDouble(VideoProjector::parsePositiveDouble)
                    .filter(value -> value > 0.0 && Double.isFinite(value))
                    .findFirst()
                    .orElse(0.0);
                if (measured > 0.0) {
                    Minecraft.getInstance().execute(() -> {
                        if (request == durationProbeRequest && playback != null) {
                            durationSeconds = measured;
                        }
                    });
                }
            } catch (IOException ignored) {
                // FFprobe normally ships with FFmpeg; playback still works without seeking.
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                if (durationProbeProcess == process) {
                    durationProbeProcess = null;
                }
                if (process != null && process.isAlive()) {
                    process.destroyForcibly();
                }
            }
        }, "videoplayer-duration-probe");
        thread.setDaemon(true);
        thread.start();
    }

    private void stopDurationProbe() {
        durationProbeRequest++;
        Process process = durationProbeProcess;
        durationProbeProcess = null;
        if (process != null && process.isAlive()) {
            process.destroy();
        }
    }

    private static String ffprobeCommand(String decoder) {
        try {
            Path path = Path.of(decoder);
            Path fileNamePath = path.getFileName();
            if (fileNamePath == null) {
                return "ffprobe";
            }
            String fileName = fileNamePath.toString();
            int marker = fileName.toLowerCase(Locale.ROOT).lastIndexOf("ffmpeg");
            String probeName = marker < 0 ? "ffprobe"
                : fileName.substring(0, marker) + "ffprobe"
                    + fileName.substring(marker + "ffmpeg".length());
            Path parent = path.getParent();
            return parent == null ? probeName : parent.resolve(probeName).toString();
        } catch (InvalidPathException ignored) {
            return "ffprobe";
        }
    }

    private static double parsePositiveDouble(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException ignored) {
            return 0.0;
        }
    }

    public void togglePause() {
        if (roomControlsPlayback()) {
            return;
        }
        if (killPlaybackMode) {
            warn("The kill video is preloaded and controlled automatically. Use Stop to disarm it.");
            return;
        }
        WebPlayer page = web;
        if (page != null) {
            if (!page.hasVideo()) {
                warn("No video found on the page yet.");
                return;
            }
            if (page.isPaused()) {
                page.play();
                info("Video resumed.");
            } else {
                page.pause();
                info("Video paused.");
            }
            return;
        }
        if (playback == null) {
            warn("Start a video before pausing it.");
            return;
        }
        playback.togglePause();
        info(playback.isPaused() ? "Video paused." : "Video resumed.");
    }

    public void stopPlayback(boolean announce) {
        if (announce && roomControlsPlayback()) {
            return;
        }
        boolean hadActivity = hasActivePlayback();
        VideoPlayback active = playback;
        playback = null;
        if (active != null) {
            active.close();
        }
        releaseTexture();
        WebPlayer page = web;
        web = null;
        if (page != null) {
            page.close();
        }
        stopDurationProbe();
        durationSeconds = 0.0;
        pauseAfterSeek = false;
        recoverPlaybackOnFocus = false;
        killPlaybackMode = false;
        killFrameReady = false;
        killArmedAnnounced = false;
        killPending = false;
        killVisibleUntilNanos = 0L;
        lastAttackedPlayer = null;
        lastPlayerAttackNanos = 0L;
        if (announce && hadActivity) {
            info("Video stopped.");
        }
    }

    // ---- texture and rendering ---------------------------------------------------

    private void uploadFrame(Minecraft minecraft, VideoPlayback active, VideoFrame frame) {
        ensureTexture(minecraft, active.width(), active.height());
        NativeImage pixels = texture == null ? null : texture.getPixels();
        if (pixels == null) {
            return;
        }
        long expectedBytes = (long) textureWidth * textureHeight * 4L;
        if (frame.rgba().remaining() < expectedBytes) {
            return;
        }
        MemoryUtil.memCopy(MemoryUtil.memAddress(frame.rgba()), pixels.getPointer(), expectedBytes);
        texture.upload();
    }

    private void ensureTexture(Minecraft minecraft, int width, int height) {
        if (texture != null && textureWidth == width && textureHeight == height) {
            return;
        }
        releaseTexture();
        texture = new DynamicTexture(() -> "Video Player frame", width, height, false);
        textureWidth = width;
        textureHeight = height;
        minecraft.getTextureManager().register(VIDEO_TEXTURE, texture);
    }

    private void releaseTexture() {
        if (texture == null && !webTextureRegistered) {
            return;
        }
        // The web texture only borrows the browser's GPU texture; releasing it closes nothing.
        Minecraft.getInstance().getTextureManager().release(VIDEO_TEXTURE);
        texture = null;
        webTextureRegistered = false;
        textureWidth = 0;
        textureHeight = 0;
    }

    private static MultiBufferSource.BufferSource buffers() {
        return Minecraft.getInstance().renderBuffers().bufferSource();
    }

    private void renderScreen(PoseStack poseStack, Vec3 camera, ScreenGeometry screen) {
        MultiBufferSource.BufferSource buffers = buffers();
        RenderType renderType = RenderTypes.entityTranslucentEmissive(VIDEO_TEXTURE);
        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vertices = buffers.getBuffer(renderType);
        for (ScreenVertex vertex : screen.vertices()) {
            vertices.addVertex(
                pose,
                (float) vertex.position().x,
                (float) vertex.position().y,
                (float) vertex.position().z
            ).setColor(255, 255, 255, 255)
                .setUv(vertex.u(), vertex.v())
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, screen.face().getStepX(), screen.face().getStepY(), screen.face().getStepZ());
        }
        buffers.endBatch(renderType);
        poseStack.popPose();
    }

    /**
     * Tiles ordinary video around the horizon without changing its apparent aspect ratio.
     * Separate copies cover the polar caps so their unavoidable pinching stays away from
     * the central viewing band.
     */
    private void renderSkybox(PoseStack poseStack, Minecraft minecraft) {
        MultiBufferSource.BufferSource buffers = buffers();
        RenderType renderType = RenderTypes.entityCutoutNoCull(VIDEO_TEXTURE);
        float radius = Math.max(48.0f, minecraft.options.getEffectiveRenderDistance() * 16.0f - 8.0f);
        poseStack.pushPose();
        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vertices = buffers.getBuffer(renderType);

        float aspectRatio = textureHeight > 0
            ? Math.max(0.1f, textureWidth / (float) textureHeight)
            : 16.0f / 9.0f;
        int horizontalTiles = Math.max(1, Math.min(12, skyboxTiles()));
        float tileWidthRadians = (float) (Math.PI * 2.0 / horizontalTiles);
        float centerHalfHeight = Math.min((float) (Math.PI * 0.49), tileWidthRadians / (2.0f * aspectRatio));

        renderSkyboxBand(vertices, pose, radius, -centerHalfHeight, centerHalfHeight, horizontalTiles);
        renderSkyboxBand(vertices, pose, radius, (float) (-Math.PI * 0.5), -centerHalfHeight, horizontalTiles);
        renderSkyboxBand(vertices, pose, radius, centerHalfHeight, (float) (Math.PI * 0.5), horizontalTiles);
        buffers.endBatch(renderType);
        poseStack.popPose();
    }

    private static void renderSkyboxBand(
        VertexConsumer vertices,
        PoseStack.Pose pose,
        float radius,
        float bottomLatitude,
        float topLatitude,
        int horizontalTiles
    ) {
        float tileWidth = (float) (Math.PI * 2.0 / horizontalTiles);
        float firstLongitude = (float) -Math.PI - tileWidth * 0.5f;
        for (int row = 0; row < SKYBOX_ROWS_PER_BAND; row++) {
            float row0 = row / (float) SKYBOX_ROWS_PER_BAND;
            float row1 = (row + 1) / (float) SKYBOX_ROWS_PER_BAND;
            float latitude0 = bottomLatitude + (topLatitude - bottomLatitude) * row0;
            float latitude1 = bottomLatitude + (topLatitude - bottomLatitude) * row1;
            float v0 = 1.0f - row0;
            float v1 = 1.0f - row1;
            for (int tile = 0; tile < horizontalTiles; tile++) {
                float tileStart = firstLongitude + tile * tileWidth;
                for (int column = 0; column < SKYBOX_COLUMNS_PER_TILE; column++) {
                    float column0 = column / (float) SKYBOX_COLUMNS_PER_TILE;
                    float column1 = (column + 1) / (float) SKYBOX_COLUMNS_PER_TILE;
                    float longitude0 = tileStart + tileWidth * column0;
                    float longitude1 = tileStart + tileWidth * column1;
                    float u0 = 1.0f - column0;
                    float u1 = 1.0f - column1;
                    addSkyboxVertex(vertices, pose, radius, longitude0, latitude0, u0, v0);
                    addSkyboxVertex(vertices, pose, radius, longitude1, latitude0, u1, v0);
                    addSkyboxVertex(vertices, pose, radius, longitude1, latitude1, u1, v1);
                    addSkyboxVertex(vertices, pose, radius, longitude0, latitude1, u0, v1);
                }
            }
        }
    }

    private static void addSkyboxVertex(
        VertexConsumer vertices,
        PoseStack.Pose pose,
        float radius,
        float longitude,
        float latitude,
        float u,
        float v
    ) {
        float cosLatitude = (float) Math.cos(latitude);
        float unitX = (float) Math.sin(longitude) * cosLatitude;
        float unitY = (float) Math.sin(latitude);
        float unitZ = (float) Math.cos(longitude) * cosLatitude;
        vertices.addVertex(pose, unitX * radius, unitY * radius, unitZ * radius)
            .setColor(255, 255, 255, 255)
            .setUv(u, v)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(LightTexture.FULL_BRIGHT)
            .setNormal(pose, -unitX, -unitY, -unitZ);
    }

    // ---- audio ----------------------------------------------------------------------

    private void updateSpatialAudio(Minecraft minecraft, LocalPlayer player, Vec3 source) {
        if (!hasActivePlayback()) {
            return;
        }
        Vec3 listener = player.getEyePosition();
        Vec3 offset = source.subtract(listener);
        double distance = offset.length();
        double maximum = config.audibleDistance;
        float attenuation = (float) Math.max(0.0, 1.0 - distance / maximum);
        attenuation *= attenuation;

        float gameVolume = minecraft.options.getFinalSoundSourceVolume(SoundSource.RECORDS);
        float gain = config.volume / 100.0f * gameVolume * attenuation;

        Vec3 horizontal = new Vec3(offset.x, 0.0, offset.z);
        float pan = 0.0f;
        if (horizontal.lengthSqr() > 1.0e-6) {
            Vec3 direction = horizontal.normalize();
            Vec3 forward = player.getLookAngle();
            Vec3 right = new Vec3(forward.x, 0.0, forward.z).normalize().cross(new Vec3(0.0, 1.0, 0.0));
            pan = (float) Math.max(-1.0, Math.min(1.0, direction.dot(right)));
        }
        applyAudio(gain, pan);
    }

    private void updateOverlayAudio(Minecraft minecraft) {
        float gameVolume = minecraft.options.getFinalSoundSourceVolume(SoundSource.RECORDS);
        applyAudio(config.volume / 100.0f * gameVolume, 0.0f);
    }

    /** FFmpeg audio goes through Java Sound; web audio is scaled and panned inside the page. */
    private void applyAudio(float gain, float pan) {
        VideoPlayback active = playback;
        if (active != null) {
            active.updateSpatialAudio(gain, pan);
        }
        WebPlayer page = web;
        if (page != null) {
            page.setAudio(config.audio ? gain : 0.0f, pan);
        }
    }

    // ---- screen geometry ---------------------------------------------------------

    private ScreenGeometry currentScreen(ClientLevel level) {
        if (level == null) {
            return null;
        }
        SavedCorner first = parseCorner(cornerA());
        SavedCorner second = parseCorner(cornerB());
        if (first == null || second == null || !samePlane(first, second)
            || !first.dimension().equals(level.dimension().identifier().toString())) {
            return null;
        }
        return geometry(first, second);
    }

    /** "x, y, z (face)" for a saved corner, or null when it is not set. */
    public String cornerText(boolean first) {
        SavedCorner corner = parseCorner(first ? cornerA() : cornerB());
        return corner == null ? null : shortPos(corner.pos()) + " (" + corner.face().getName() + ")";
    }

    public boolean hasSavedScreen() {
        SavedCorner first = parseCorner(cornerA());
        SavedCorner second = parseCorner(cornerB());
        return first != null && second != null && samePlane(first, second);
    }

    // ---- media files -------------------------------------------------------------

    /** Video files in the media folder, as paths relative to it. */
    public static List<String> scanMediaFiles() {
        Path directory = mediaDirectory();
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths
                .filter(Files::isRegularFile)
                .filter(Files::isReadable)
                .filter(VideoProjector::hasVideoExtension)
                .map(directory::relativize)
                .map(Path::toString)
                .map(path -> path.replace(File.separatorChar, '/'))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .limit(1_000L)
                .toList();
        } catch (IOException | SecurityException ignored) {
            return List.of();
        }
    }

    private static boolean hasVideoExtension(Path path) {
        Path namePath = path.getFileName();
        if (namePath == null) {
            return false;
        }
        String name = namePath.toString();
        int separator = name.lastIndexOf('.');
        return separator >= 0 && separator + 1 < name.length()
            && VIDEO_EXTENSIONS.contains(name.substring(separator + 1).toLowerCase(Locale.ROOT));
    }

    private MediaSelection resolveMediaSelection() {
        String value = config.mediaFile.trim();
        if (value.isEmpty()) {
            warn("Set the video file or link first.");
            return null;
        }
        if (WebMedia.isWebUrl(value)) {
            return new MediaSelection(null, value);
        }
        if (value.contains("://")) {
            warn("Web links must use http:// or https://.");
            return null;
        }
        try {
            Path path;
            if (value.startsWith("~/") || value.startsWith("~\\")) {
                path = Path.of(System.getProperty("user.home"), value.substring(2));
            } else {
                path = Path.of(value);
            }
            if (!path.isAbsolute()) {
                path = mediaDirectory().resolve(path);
            }
            path = path.toAbsolutePath().normalize();
            if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
                warn("Video file not found or unreadable: " + path);
                return null;
            }
            return new MediaSelection(path, null);
        } catch (InvalidPathException exception) {
            warn("Invalid video path: " + exception.getMessage());
            return null;
        }
    }

    private static void ensureMediaDirectory() {
        try {
            Files.createDirectories(mediaDirectory());
        } catch (IOException exception) {
            VideoPlayerMod.LOGGER.warn("Could not create the media folder.", exception);
        }
    }

    public static Path mediaDirectory() {
        return FabricLoader.getInstance().getGameDir().resolve("videoplayer").resolve("media");
    }

    /** Deletes the yt-dlp and QuickJS copies that older versions extracted for online links. */
    private static void removeLegacyHelpers() {
        Path runtime = FabricLoader.getInstance().getGameDir().resolve("videoplayer").resolve("runtime");
        if (!Files.isDirectory(runtime)) {
            return;
        }
        try {
            for (String name : List.of("yt-dlp", "yt-dlp.tmp", "qjs", "qjs.tmp")) {
                Files.deleteIfExists(runtime.resolve(name));
            }
            Files.deleteIfExists(runtime);
        } catch (IOException exception) {
            // A non-empty folder or a locked file is harmless; leave it.
        }
    }

    // ---- helpers -------------------------------------------------------------------

    private static String rootMessage(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null || message.isBlank() ? root.getClass().getSimpleName() : message;
    }

    private static boolean samePlane(SavedCorner first, SavedCorner second) {
        if (!first.dimension().equals(second.dimension()) || first.face() != second.face()) {
            return false;
        }
        return switch (first.face().getAxis()) {
            case X -> first.pos().getX() == second.pos().getX();
            case Y -> first.pos().getY() == second.pos().getY();
            case Z -> first.pos().getZ() == second.pos().getZ();
        };
    }

    private static ScreenGeometry geometry(SavedCorner first, SavedCorner second) {
        BlockPos a = first.pos();
        BlockPos b = second.pos();
        double minX = Math.min(a.getX(), b.getX());
        double minY = Math.min(a.getY(), b.getY());
        double minZ = Math.min(a.getZ(), b.getZ());
        double maxX = Math.max(a.getX(), b.getX()) + 1.0;
        double maxY = Math.max(a.getY(), b.getY()) + 1.0;
        double maxZ = Math.max(a.getZ(), b.getZ()) + 1.0;
        Direction face = first.face();
        ScreenVertex[] vertices = switch (face) {
            case NORTH -> quad(
                new Vec3(maxX, minY, minZ - SURFACE_OFFSET),
                new Vec3(minX, minY, minZ - SURFACE_OFFSET),
                new Vec3(minX, maxY, minZ - SURFACE_OFFSET),
                new Vec3(maxX, maxY, minZ - SURFACE_OFFSET)
            );
            case SOUTH -> quad(
                new Vec3(minX, minY, maxZ + SURFACE_OFFSET),
                new Vec3(maxX, minY, maxZ + SURFACE_OFFSET),
                new Vec3(maxX, maxY, maxZ + SURFACE_OFFSET),
                new Vec3(minX, maxY, maxZ + SURFACE_OFFSET)
            );
            case WEST -> quad(
                new Vec3(minX - SURFACE_OFFSET, minY, minZ),
                new Vec3(minX - SURFACE_OFFSET, minY, maxZ),
                new Vec3(minX - SURFACE_OFFSET, maxY, maxZ),
                new Vec3(minX - SURFACE_OFFSET, maxY, minZ)
            );
            case EAST -> quad(
                new Vec3(maxX + SURFACE_OFFSET, minY, maxZ),
                new Vec3(maxX + SURFACE_OFFSET, minY, minZ),
                new Vec3(maxX + SURFACE_OFFSET, maxY, minZ),
                new Vec3(maxX + SURFACE_OFFSET, maxY, maxZ)
            );
            case UP -> quad(
                new Vec3(minX, maxY + SURFACE_OFFSET, maxZ),
                new Vec3(maxX, maxY + SURFACE_OFFSET, maxZ),
                new Vec3(maxX, maxY + SURFACE_OFFSET, minZ),
                new Vec3(minX, maxY + SURFACE_OFFSET, minZ)
            );
            case DOWN -> quad(
                new Vec3(minX, minY - SURFACE_OFFSET, minZ),
                new Vec3(maxX, minY - SURFACE_OFFSET, minZ),
                new Vec3(maxX, minY - SURFACE_OFFSET, maxZ),
                new Vec3(minX, minY - SURFACE_OFFSET, maxZ)
            );
        };
        Vec3 center = new Vec3(
            (minX + maxX) * 0.5 + face.getStepX() * SURFACE_OFFSET,
            (minY + maxY) * 0.5 + face.getStepY() * SURFACE_OFFSET,
            (minZ + maxZ) * 0.5 + face.getStepZ() * SURFACE_OFFSET
        );
        return new ScreenGeometry(vertices, center, face, new AABB(minX, minY, minZ, maxX, maxY, maxZ));
    }

    private static ScreenVertex[] quad(Vec3 bottomLeft, Vec3 bottomRight, Vec3 topRight, Vec3 topLeft) {
        return new ScreenVertex[] {
            new ScreenVertex(bottomLeft, 0.0f, 1.0f),
            new ScreenVertex(bottomRight, 1.0f, 1.0f),
            new ScreenVertex(topRight, 1.0f, 0.0f),
            new ScreenVertex(topLeft, 0.0f, 0.0f)
        };
    }

    private static SavedCorner parseCorner(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        String[] parts = encoded.split(";", -1);
        if (parts.length != 5) {
            return null;
        }
        try {
            Direction face = Direction.byName(parts[4]);
            if (face == null) {
                return null;
            }
            return new SavedCorner(
                parts[0],
                new BlockPos(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3])),
                face
            );
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static String shortPos(BlockPos pos) {
        return pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }

    private static String formatTime(int seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private record SavedCorner(String dimension, BlockPos pos, Direction face) {
        private String encode() {
            return dimension + ";" + pos.getX() + ";" + pos.getY() + ";" + pos.getZ() + ";" + face.getName();
        }
    }

    private record ScreenVertex(Vec3 position, float u, float v) {
    }

    private record ScreenGeometry(ScreenVertex[] vertices, Vec3 center, Direction face, AABB bounds) {
    }

    private record MediaSelection(Path localFile, String onlineUrl) {
    }
}
