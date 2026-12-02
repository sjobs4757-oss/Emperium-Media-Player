package me.bright.videoplayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

/** Every Video Player setting, saved to config/videoplayer.json. */
public final class VideoPlayerConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final List<String> DEFAULT_ROOM_SITES = List.of(
        "youtube.com", "youtu.be", "twitch.tv", "vimeo.com", "dailymotion.com"
    );

    public enum DisplayMode {
        BLOCKS("Blocks"),
        SKYBOX("Skybox"),
        SCREEN("Screen");

        public final String label;

        DisplayMode(String label) {
            this.label = label;
        }
    }

    public enum Resolution {
        LOW(426, 240),
        MEDIUM(640, 360),
        HIGH(854, 480),
        HD(1280, 720);

        public final int width;
        public final int height;

        Resolution(int width, int height) {
            this.width = width;
            this.height = height;
        }

        public String label() {
            return height + "p";
        }
    }

    /** Online link, absolute path, or a path inside the media folder. */
    public String mediaFile = "video.mp4";
    public String ffmpegCommand = "ffmpeg";
    public DisplayMode displayMode = DisplayMode.BLOCKS;
    public int skyboxTiles = 4;
    public Resolution resolution = Resolution.MEDIUM;
    public int frameRate = 24;
    public int volume = 80;
    public int audibleDistance = 48;
    public boolean audio = true;
    public boolean loop = true;
    /**
     * Let the embedded browser use the GPU. Off by default: Chromium's GPU process can crash
     * the game on some setups. Takes effect after restarting the game.
     */
    public boolean browserGpu = false;
    /** Web pages: stretch the page's main video over the whole page and hide everything else. */
    public boolean browserFillVideo = true;
    public boolean playOnKill = false;
    /** Watch Together server, as host or host:port. */
    public String roomServer = "127.0.0.1:6667";
    /** Connect to rooms through Tor (always on for .onion addresses), hiding this computer's IP. */
    public boolean roomUseTor = false;
    /** Tor's SOCKS proxy as host:port, or "auto" to try 9050 (Tor) then 9150 (Tor Browser). */
    public String roomTorProxy = "auto";
    /** Name shown to others in rooms; blank uses the Minecraft username. */
    public String roomNickname = "";
    /**
     * Rooms may play sites that aren't on the allowed list. Off by default; turned on only
     * after the /video unsafe warning. A leader shares such sites only if everyone has it on.
     */
    public boolean roomAllowAnySite = false;
    /** Sites a room leader's links may come from; other links are not opened. */
    public List<String> roomAllowedSites = new ArrayList<>(DEFAULT_ROOM_SITES);
    public double killVideoSeconds = 3.0;
    /** Screen-mode window position as a fraction of the free space (0 = left/top). */
    public double overlayX = 0.5;
    public double overlayY = 0.5;
    public double overlayScale = 1.0;

    private transient Path file;

    public static VideoPlayerConfig load(Path file) {
        VideoPlayerConfig config = null;
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                config = GSON.fromJson(reader, VideoPlayerConfig.class);
            } catch (IOException | JsonParseException exception) {
                VideoPlayerMod.LOGGER.warn("Could not read {}; using defaults.", file, exception);
            }
        }
        if (config == null) {
            config = new VideoPlayerConfig();
        }
        config.file = file;
        config.clamp();
        if (hasLegacyCoordinates(file)) {
            // Older versions saved block-screen corner coordinates; rewrite the file without them.
            config.save();
        }
        return config;
    }

    private static boolean hasLegacyCoordinates(Path file) {
        try {
            return Files.isRegularFile(file) && Files.readString(file, StandardCharsets.UTF_8).contains("\"corner");
        } catch (IOException exception) {
            return false;
        }
    }

    public void save() {
        clamp();
        if (file == null) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                GSON.toJson(this, writer);
            }
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException exception) {
            VideoPlayerMod.LOGGER.warn("Could not save {}.", file, exception);
        }
    }

    private void clamp() {
        if (mediaFile == null) {
            mediaFile = "";
        }
        if (ffmpegCommand == null || ffmpegCommand.isBlank()) {
            ffmpegCommand = "ffmpeg";
        }
        if (displayMode == null) {
            displayMode = DisplayMode.BLOCKS;
        }
        if (resolution == null) {
            resolution = Resolution.MEDIUM;
        }
        if (roomServer == null || roomServer.isBlank()) {
            roomServer = "127.0.0.1:6667";
        }
        if (roomTorProxy == null || roomTorProxy.isBlank()) {
            roomTorProxy = "auto";
        }
        if (roomNickname == null) {
            roomNickname = "";
        }
        if (roomAllowedSites == null) {
            roomAllowedSites = new ArrayList<>(DEFAULT_ROOM_SITES);
        }
        skyboxTiles = clamp(skyboxTiles, 1, 12);
        frameRate = clamp(frameRate, 10, 60);
        volume = clamp(volume, 0, 100);
        audibleDistance = clamp(audibleDistance, 4, 192);
        killVideoSeconds = clamp(killVideoSeconds, 0.5, 30.0);
        overlayX = clamp(overlayX, 0.0, 1.0);
        overlayY = clamp(overlayY, 0.0, 1.0);
        overlayScale = clamp(overlayScale, 0.25, 4.0);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
