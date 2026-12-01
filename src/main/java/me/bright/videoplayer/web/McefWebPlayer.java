package me.bright.videoplayer.web;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.cursor.CursorType;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import me.bright.videoplayer.VideoPlayerMod;
import net.dimaskama.mcef.api.MCEFApi;
import net.dimaskama.mcef.api.MCEFBrowser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefDevToolsClient;
import org.cef.browser.CefFrame;

/** The only class that talks to MCEF Modern. Loaded only when that mod is installed. */
final class McefWebPlayer implements WebPlayer {
    private static final String AGENT_RESOURCE = "/videoplayer/web/agent.js";
    private static final int AGENT_INTERVAL_TICKS = 20;
    private static final int STATE_INTERVAL_TICKS = 5;
    private static final String STATE_REQUEST =
        "{\"expression\":\"window.__vp ? window.__vp.state() : null\",\"returnByValue\":true}";
    private static String agentSource;

    private final BrowserTexture texture = new BrowserTexture();
    private final MCEFApi.Initialization initialization;
    private MCEFBrowser browser;
    private CefDevToolsClient devTools;
    private volatile String failure;
    private boolean closed;

    private String pendingUrl;
    private int viewWidth;
    private int viewHeight;
    private int frameRate;
    private boolean focused;

    private boolean fill;
    private float gain = 1.0f;
    private float pan;
    private boolean settingsDirty = true;
    private int ticks;

    private volatile boolean stateRequestInFlight;
    private volatile MediaState state = MediaState.NONE;
    private volatile long stateAtNanos;

    private McefWebPlayer(String url, int width, int height, int framesPerSecond) {
        this.pendingUrl = url;
        this.viewWidth = Math.max(1, width);
        this.viewHeight = Math.max(1, height);
        this.frameRate = framesPerSecond;
        this.initialization = MCEFApi.initialize();
    }

    static WebPlayer create(String url, int width, int height, int framesPerSecond) {
        McefWebPlayer player = new McefWebPlayer(url, width, height, framesPerSecond);
        player.initialization.getFuture().whenCompleteAsync(
            (api, error) -> player.onReady(api, error),
            Minecraft.getInstance()
        );
        return player;
    }

    private void onReady(MCEFApi api, Throwable error) {
        if (closed) {
            return;
        }
        if (error != null || api == null) {
            failure = "The embedded browser could not start: "
                + (error == null ? "unknown error" : rootMessage(error));
            return;
        }
        try {
            MCEFBrowser created = api.createBrowser(pendingUrl, false);
            created.resize(viewWidth, viewHeight);
            browser = created;
            cef().setWindowlessFrameRate(frameRate);
            created.setFocus(focused);
        } catch (RuntimeException | LinkageError exception) {
            failure = "The embedded browser could not open the page: " + rootMessage(exception);
            VideoPlayerMod.LOGGER.warn("Could not create an MCEF browser.", exception);
        }
    }

    private CefBrowser cef() {
        return browser.getCefBrowser();
    }

    // ---- lifecycle ---------------------------------------------------------

    @Override
    public void tick() {
        if (closed || browser == null) {
            return;
        }
        ticks++;
        if (ticks % AGENT_INTERVAL_TICKS == 1) {
            runInAllFrames(agent() + "\n;" + settingsScript());
            settingsDirty = false;
        } else if (settingsDirty && ticks % 2 == 0) {
            runInAllFrames(settingsScript());
            settingsDirty = false;
        }
        if (ticks % STATE_INTERVAL_TICKS == 0) {
            requestState();
        }
    }

    @Override
    public String startupText() {
        if (browser != null || failure != null) {
            return null;
        }
        return switch (initialization.getStage()) {
            case DOWNLOADING -> {
                float percent = initialization.getPercentage();
                yield percent >= 0.0f
                    ? String.format(Locale.ROOT, "Downloading browser %.0f%%", percent)
                    : "Downloading browser";
            }
            case EXTRACTING, INSTALL -> "Installing browser";
            default -> "Starting browser";
        };
    }

    @Override
    public String failure() {
        return failure;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        texture.detach();
        CefDevToolsClient tools = devTools;
        devTools = null;
        MCEFBrowser open = browser;
        browser = null;
        try {
            if (tools != null) {
                tools.close();
            }
            if (open != null) {
                open.close();
            }
        } catch (RuntimeException | LinkageError exception) {
            // Chromium may already be shutting down with the game.
            VideoPlayerMod.LOGGER.debug("Could not close the browser cleanly.", exception);
        }
    }

    // ---- picture -----------------------------------------------------------

    @Override
    public boolean hasFrame() {
        return browser != null && browser.getTextureView() != null;
    }

    @Override
    public int frameWidth() {
        GpuTexture current = browser == null ? null : browser.getTexture();
        return current == null ? 0 : current.getWidth(0);
    }

    @Override
    public int frameHeight() {
        GpuTexture current = browser == null ? null : browser.getTexture();
        return current == null ? 0 : current.getHeight(0);
    }

    @Override
    public AbstractTexture texture() {
        return texture;
    }

    @Override
    public void resize(int width, int height) {
        width = Math.max(1, width);
        height = Math.max(1, height);
        if (width == viewWidth && height == viewHeight) {
            return;
        }
        viewWidth = width;
        viewHeight = height;
        if (browser != null) {
            browser.resize(width, height);
        }
    }

    @Override
    public void setFrameRate(int framesPerSecond) {
        if (framesPerSecond == frameRate) {
            return;
        }
        frameRate = framesPerSecond;
        if (browser != null) {
            cef().setWindowlessFrameRate(framesPerSecond);
        }
    }

    @Override
    public int viewWidth() {
        return viewWidth;
    }

    @Override
    public int viewHeight() {
        return viewHeight;
    }

    // ---- the page's video --------------------------------------------------

    @Override
    public boolean hasVideo() {
        return state.found();
    }

    @Override
    public boolean isPaused() {
        return state.paused();
    }

    @Override
    public double positionSeconds() {
        MediaState current = state;
        double position = current.time();
        if (current.found() && !current.paused() && !current.ended()) {
            position += (System.nanoTime() - stateAtNanos) / 1_000_000_000.0;
        }
        if (current.duration() > 0.0) {
            position = Math.min(position, current.duration());
        }
        return Math.max(0.0, position);
    }

    @Override
    public double durationSeconds() {
        return state.duration();
    }

    @Override
    public boolean isLive() {
        return state.live();
    }

    @Override
    public double bufferedAheadSeconds() {
        return state.buffered();
    }

    @Override
    public boolean isWaiting() {
        return state.waiting();
    }

    @Override
    public void setPlaybackRate(double rate) {
        double clamped = Math.max(0.5, Math.min(2.0, rate));
        command(String.format(Locale.ROOT, "{op:'rate',rate:%.3f}", clamped));
    }

    @Override
    public String title() {
        return state.title();
    }

    @Override
    public void play() {
        command("{op:'play'}");
        MediaState current = state;
        if (current.found() && current.paused()) {
            setState(current.withPaused(false, current.time()));
        }
    }

    @Override
    public void pause() {
        command("{op:'pause'}");
        MediaState current = state;
        if (current.found() && !current.paused()) {
            setState(current.withPaused(true, positionSeconds()));
        }
    }

    @Override
    public void seek(double seconds) {
        double target = Math.max(0.0, seconds);
        command(String.format(Locale.ROOT, "{op:'seek',time:%.3f}", target));
        MediaState current = state;
        if (current.found()) {
            setState(current.withPaused(current.paused(), target));
        }
    }

    @Override
    public void setAudio(float gain, float pan) {
        gain = Math.max(0.0f, Math.min(1.0f, gain));
        pan = Math.max(-1.0f, Math.min(1.0f, pan));
        if (Math.abs(gain - this.gain) > 0.01f || Math.abs(pan - this.pan) > 0.02f
            || (gain == 0.0f) != (this.gain == 0.0f)) {
            this.gain = gain;
            this.pan = pan;
            settingsDirty = true;
        }
    }

    @Override
    public void setFillVideo(boolean fill) {
        if (fill != this.fill) {
            this.fill = fill;
            settingsDirty = true;
        }
    }

    // ---- navigation --------------------------------------------------------

    @Override
    public String url() {
        if (browser == null) {
            return pendingUrl;
        }
        String current = cef().getURL();
        return current == null || current.isBlank() ? pendingUrl : current;
    }

    @Override
    public void load(String url) {
        pendingUrl = url;
        setState(MediaState.NONE);
        if (browser != null) {
            cef().loadURL(url);
        }
    }

    @Override
    public void back() {
        if (browser != null && cef().canGoBack()) {
            setState(MediaState.NONE);
            cef().goBack();
        }
    }

    @Override
    public void forward() {
        if (browser != null && cef().canGoForward()) {
            setState(MediaState.NONE);
            cef().goForward();
        }
    }

    @Override
    public void reload() {
        if (browser != null) {
            setState(MediaState.NONE);
            cef().reload();
        }
    }

    @Override
    public boolean canGoBack() {
        return browser != null && cef().canGoBack();
    }

    @Override
    public boolean canGoForward() {
        return browser != null && cef().canGoForward();
    }

    @Override
    public boolean isLoading() {
        return browser == null || cef().isLoading();
    }

    // ---- input -------------------------------------------------------------

    @Override
    public void setFocus(boolean focused) {
        this.focused = focused;
        if (browser != null) {
            browser.setFocus(focused);
        }
    }

    @Override
    public void mouseMoved(int x, int y) {
        if (browser != null) {
            browser.onMouseMoved(x, y);
        }
    }

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (browser != null) {
            browser.onMouseClicked(event, doubleClick);
        }
    }

    @Override
    public void mouseReleased(MouseButtonEvent event) {
        if (browser != null) {
            browser.onMouseReleased(event);
        }
    }

    @Override
    public void mouseScrolled(int x, int y, double amount) {
        if (browser != null) {
            browser.onMouseScrolled(x, y, amount);
        }
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (browser != null) {
            browser.onKeyPressed(event);
        }
    }

    @Override
    public void keyReleased(KeyEvent event) {
        if (browser != null) {
            browser.onKeyReleased(event);
        }
    }

    @Override
    public void charTyped(CharacterEvent event) {
        if (browser != null) {
            browser.onCharTyped(event);
        }
    }

    @Override
    public CursorType cursor() {
        return browser == null ? CursorTypes.ARROW : browser.getCursorType();
    }

    // ---- page agent --------------------------------------------------------

    private String settingsScript() {
        return String.format(Locale.ROOT,
            "window.__vp && window.__vp.set({fill:%s,gain:%.4f,pan:%.4f});",
            fill, gain, pan);
    }

    private void command(String json) {
        if (browser == null) {
            return;
        }
        String script = "window.__vp && window.__vp.cmd(" + json + ");";
        cef().executeJavaScript(script, url(), 0);
    }

    /** Runs a script in the main frame and every iframe, so embedded players are reached too. */
    private void runInAllFrames(String script) {
        CefBrowser cef = cef();
        List<String> identifiers;
        try {
            identifiers = cef.getFrameIdentifiers();
        } catch (RuntimeException exception) {
            identifiers = List.of();
        }
        if (identifiers == null || identifiers.isEmpty()) {
            cef.executeJavaScript(script, url(), 0);
            return;
        }
        for (String identifier : identifiers) {
            CefFrame frame = cef.getFrameByIdentifier(identifier);
            if (frame == null) {
                continue;
            }
            try {
                if (frame.isValid()) {
                    frame.executeJavaScript(script, frame.getURL(), 0);
                }
            } finally {
                frame.dispose();
            }
        }
    }

    private void requestState() {
        if (stateRequestInFlight) {
            return;
        }
        CefDevToolsClient tools = devTools;
        if (tools == null || tools.isClosed()) {
            try {
                tools = cef().getDevToolsClient();
            } catch (RuntimeException exception) {
                return;
            }
            devTools = tools;
            if (tools == null) {
                return;
            }
        }
        stateRequestInFlight = true;
        try {
            tools.executeDevToolsMethod("Runtime.evaluate", STATE_REQUEST).whenComplete((json, error) -> {
                stateRequestInFlight = false;
                if (error == null && json != null && !closed) {
                    MediaState parsed = parseState(json);
                    if (parsed != null) {
                        setState(parsed);
                    }
                }
            });
        } catch (RuntimeException exception) {
            stateRequestInFlight = false;
        }
    }

    private void setState(MediaState next) {
        state = next;
        stateAtNanos = System.nanoTime();
    }

    /** Reads {"result":{"type":"string","value":"{...agent state...}"}}, nested at any depth. */
    private static MediaState parseState(String json) {
        try {
            JsonElement element = JsonParser.parseString(json);
            while (element != null && element.isJsonObject()) {
                JsonObject object = element.getAsJsonObject();
                if (object.has("value")) {
                    element = object.get("value");
                    break;
                }
                element = object.get("result");
            }
            if (element == null || element.isJsonNull()) {
                return MediaState.NONE;
            }
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                return null;
            }
            JsonObject agent = JsonParser.parseString(element.getAsString()).getAsJsonObject();
            boolean found = agent.has("found") && agent.get("found").getAsBoolean();
            String title = agent.has("title") ? agent.get("title").getAsString() : "";
            if (!found) {
                return new MediaState(false, false, false, 0.0, 0.0, false, 0.0, false, title);
            }
            return new MediaState(
                true,
                agent.get("paused").getAsBoolean(),
                agent.get("ended").getAsBoolean(),
                finite(agent.get("time")),
                finite(agent.get("duration")),
                agent.has("live") && agent.get("live").getAsBoolean(),
                finite(agent.get("buffered")),
                agent.has("waiting") && agent.get("waiting").getAsBoolean(),
                title
            );
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static double finite(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return 0.0;
        }
        double value = element.getAsDouble();
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    private static synchronized String agent() {
        if (agentSource == null) {
            try (InputStream input = McefWebPlayer.class.getResourceAsStream(AGENT_RESOURCE)) {
                if (input == null) {
                    throw new IllegalStateException("Missing " + AGENT_RESOURCE);
                }
                agentSource = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException exception) {
                throw new IllegalStateException("Could not read " + AGENT_RESOURCE, exception);
            }
        }
        return agentSource;
    }

    private static String rootMessage(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null || message.isBlank() ? root.getClass().getSimpleName() : message;
    }

    private record MediaState(boolean found, boolean paused, boolean ended, double time,
                              double duration, boolean live, double buffered, boolean waiting,
                              String title) {
        static final MediaState NONE = new MediaState(false, false, false, 0.0, 0.0, false, 0.0, false, "");

        MediaState withPaused(boolean nowPaused, double atTime) {
            return new MediaState(found, nowPaused, ended, atTime, duration, live, buffered, waiting, title);
        }
    }

    /**
     * Shows MCEF's own GPU texture under a Minecraft texture id, so world and
     * GUI rendering can use it like any other texture. It never owns or closes
     * MCEF's texture; the browser does.
     */
    private final class BrowserTexture extends AbstractTexture {
        private BrowserTexture() {
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        }

        private void sync() {
            MCEFBrowser current = browser;
            this.texture = current == null ? null : current.getTexture();
            this.textureView = current == null ? null : current.getTextureView();
        }

        private void detach() {
            this.texture = null;
            this.textureView = null;
        }

        @Override
        public GpuTexture getTexture() {
            sync();
            return this.texture;
        }

        @Override
        public GpuTextureView getTextureView() {
            sync();
            return this.textureView;
        }

        @Override
        public void close() {
            detach();
        }
    }
}
