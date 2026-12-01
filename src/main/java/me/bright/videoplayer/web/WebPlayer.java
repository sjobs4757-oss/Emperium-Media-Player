package me.bright.videoplayer.web;

import com.mojang.blaze3d.platform.cursor.CursorType;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.texture.AbstractTexture;

/**
 * An embedded web page that plays video. Nothing here mentions MCEF, so the
 * rest of the mod can hold one without MCEF being installed. All methods are
 * called on the client thread. Mouse coordinates are in page pixels.
 */
public interface WebPlayer extends AutoCloseable {

    // ---- lifecycle ---------------------------------------------------------

    /** Called every client tick: injects the page agent and polls video state. */
    void tick();

    /** A short line while Chromium is still downloading or starting, else null. */
    String startupText();

    /** Why the browser could not start, or null. */
    String failure();

    @Override
    void close();

    // ---- picture -----------------------------------------------------------

    /** True once the page has painted at least once. */
    boolean hasFrame();

    int frameWidth();

    int frameHeight();

    /** A texture that always shows the page's latest frame. */
    AbstractTexture texture();

    void resize(int width, int height);

    void setFrameRate(int framesPerSecond);

    int viewWidth();

    int viewHeight();

    // ---- the page's video --------------------------------------------------

    boolean hasVideo();

    boolean isPaused();

    double positionSeconds();

    /** 0 for live streams or before the video's length is known. */
    double durationSeconds();

    /** True for a live stream (no fixed length, no seeking). */
    boolean isLive();

    /** Seconds of video buffered ahead of the playhead. */
    double bufferedAheadSeconds();

    /** True while the video is stalled waiting for data. */
    boolean isWaiting();

    /** Playback speed, used to drift back into sync without visible jumps. */
    void setPlaybackRate(double rate);

    String title();

    void play();

    void pause();

    void seek(double seconds);

    /** Linear gain (0..1) and stereo pan (-1 left .. 1 right) for all page audio. */
    void setAudio(float gain, float pan);

    /** Stretch the main video over the whole page and hide everything else. */
    void setFillVideo(boolean fill);

    // ---- navigation --------------------------------------------------------

    String url();

    void load(String url);

    void back();

    void forward();

    void reload();

    boolean canGoBack();

    boolean canGoForward();

    boolean isLoading();

    // ---- input -------------------------------------------------------------

    void setFocus(boolean focused);

    void mouseMoved(int x, int y);

    void mouseClicked(MouseButtonEvent event, boolean doubleClick);

    void mouseReleased(MouseButtonEvent event);

    void mouseScrolled(int x, int y, double amount);

    void keyPressed(KeyEvent event);

    void keyReleased(KeyEvent event);

    void charTyped(CharacterEvent event);

    CursorType cursor();
}
