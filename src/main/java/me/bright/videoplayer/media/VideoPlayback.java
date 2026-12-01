package me.bright.videoplayer.media;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/**
 * Asynchronously decodes video and audio with FFmpeg. Video frames are kept in
 * a small bounded queue; PCM audio is streamed through Java Sound so its gain
 * and stereo balance can follow an in-world source.
 */
public final class VideoPlayback implements AutoCloseable {
    private static final int FRAME_QUEUE_SIZE = 8;
    private static final int FRAME_BUFFER_COUNT = FRAME_QUEUE_SIZE + 2;
    private static final int PREBUFFER_FRAMES = 3;
    private static final int AUDIO_SAMPLE_RATE = 48_000;
    private static final int AUDIO_CHANNELS = 2;
    private static final int AUDIO_SAMPLE_BYTES = 2;
    private static final int AUDIO_BUFFER_MILLIS = 250;

    private final String videoInput;
    private final String audioInput;
    private final boolean networkInput;
    private final String ffmpegCommand;
    private final int width;
    private final int height;
    private final int frameBytes;
    private final int framesPerSecond;
    private final boolean loop;
    private final boolean audioEnabled;
    private final double startOffsetSeconds;
    private final boolean startPaused;
    private final ArrayBlockingQueue<VideoFrame> frames = new ArrayBlockingQueue<>(FRAME_QUEUE_SIZE);
    private final ArrayBlockingQueue<ByteBuffer> freeFrameBuffers =
        new ArrayBlockingQueue<>(FRAME_BUFFER_COUNT);
    private final Object pauseLock = new Object();
    private final Object startLock = new Object();

    private volatile PlaybackState state = PlaybackState.STARTING;
    private volatile boolean closed;
    private volatile boolean paused;
    private volatile boolean videoEof;
    private volatile String failure;
    private volatile String audioWarning;
    private volatile Process videoProcess;
    private volatile Process audioProcess;
    private volatile SourceDataLine audioLine;
    private volatile float spatialGain = 1.0f;
    private volatile float spatialPan;
    private volatile boolean audioReady;
    private volatile boolean videoReady;
    private volatile boolean playbackStarted;

    private Thread videoThread;
    private Thread audioThread;
    private long startNanos;
    private long pausedAtNanos;
    private long pausedNanos;
    private VideoFrame nextFrame;
    private long lastDecodedFrame = -1L;

    public VideoPlayback(
        String videoInput,
        String audioInput,
        boolean networkInput,
        String ffmpegCommand,
        int width,
        int height,
        int framesPerSecond,
        boolean loop,
        boolean audioEnabled,
        double startOffsetSeconds
    ) {
        this(
            videoInput,
            audioInput,
            networkInput,
            ffmpegCommand,
            width,
            height,
            framesPerSecond,
            loop,
            audioEnabled,
            startOffsetSeconds,
            false
        );
    }

    public VideoPlayback(
        String videoInput,
        String audioInput,
        boolean networkInput,
        String ffmpegCommand,
        int width,
        int height,
        int framesPerSecond,
        boolean loop,
        boolean audioEnabled,
        double startOffsetSeconds,
        boolean startPaused
    ) {
        this.videoInput = videoInput;
        this.audioInput = audioInput;
        this.networkInput = networkInput;
        this.ffmpegCommand = ffmpegCommand;
        this.width = width;
        this.height = height;
        this.frameBytes = Math.multiplyExact(Math.multiplyExact(width, height), 4);
        this.framesPerSecond = framesPerSecond;
        this.loop = loop;
        this.audioEnabled = audioEnabled;
        this.startOffsetSeconds = Math.max(0.0, startOffsetSeconds);
        this.startPaused = startPaused;
    }

    public void start() {
        if (closed || videoThread != null) {
            return;
        }
        if (!audioEnabled) {
            audioReady = true;
        }
        videoThread = daemonThread("videoplayer-video-decoder", this::decodeVideo);
        videoThread.start();
        if (audioEnabled) {
            audioThread = daemonThread("videoplayer-video-audio", this::streamAudio);
            audioThread.start();
        }
    }

    public synchronized VideoFrame pollFrame() {
        if (closed || !playbackStarted || paused
            || state == PlaybackState.FAILED || state == PlaybackState.STOPPED) {
            return null;
        }

        long expectedFrame = Math.max(0L, (long) Math.floor(
            elapsedNanos() / 1_000_000_000.0 * framesPerSecond
        ));
        VideoFrame newest = null;
        while (true) {
            if (nextFrame == null) {
                nextFrame = frames.poll();
            }
            if (nextFrame == null || nextFrame.index() > expectedFrame) {
                break;
            }
            if (newest != null) {
                recycleFrame(newest);
            }
            newest = nextFrame;
            nextFrame = null;
        }

        if (videoEof && nextFrame == null && frames.isEmpty()
            && expectedFrame > lastDecodedFrame) {
            state = PlaybackState.FINISHED;
        }
        return newest;
    }

    /** Returns the first buffered frame while a start-paused decoder is armed. */
    public synchronized VideoFrame pollPreloadedFrame() {
        if (closed || !startPaused || !playbackStarted || !paused
            || state == PlaybackState.FAILED || state == PlaybackState.STOPPED) {
            return null;
        }
        if (nextFrame == null) {
            nextFrame = frames.poll();
        }
        if (nextFrame == null || nextFrame.index() > 0L) {
            return null;
        }
        VideoFrame frame = nextFrame;
        nextFrame = null;
        return frame;
    }

    /** Returns a displayed frame to the fixed direct-buffer pool. */
    public void releaseFrame(VideoFrame frame) {
        if (frame != null) {
            recycleFrame(frame);
        }
    }

    public synchronized void pause() {
        if (closed || paused || state != PlaybackState.PLAYING) {
            return;
        }
        paused = true;
        pausedAtNanos = System.nanoTime();
        state = PlaybackState.PAUSED;
        SourceDataLine line = audioLine;
        if (line != null) {
            line.stop();
        }
    }

    public synchronized void resume() {
        if (closed || !paused || state != PlaybackState.PAUSED) {
            return;
        }
        pausedNanos += System.nanoTime() - pausedAtNanos;
        paused = false;
        state = PlaybackState.PLAYING;
        SourceDataLine line = audioLine;
        if (line != null) {
            line.start();
        }
        synchronized (pauseLock) {
            pauseLock.notifyAll();
        }
    }

    public synchronized void togglePause() {
        if (paused) {
            resume();
        } else {
            pause();
        }
    }

    public void updateSpatialAudio(float gain, float pan) {
        spatialGain = clamp(gain, 0.0f, 1.0f);
        spatialPan = clamp(pan, -1.0f, 1.0f);
        applyAudioControls(audioLine);
    }

    public PlaybackState state() {
        return state;
    }

    public boolean isPaused() {
        return paused;
    }

    public String failure() {
        return failure;
    }

    public String audioWarning() {
        return audioWarning;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public int framesPerSecond() {
        return framesPerSecond;
    }

    public String videoInput() {
        return videoInput;
    }

    public String audioInput() {
        return audioInput;
    }

    public boolean networkInput() {
        return networkInput;
    }

    public boolean loops() {
        return loop;
    }

    public boolean audioEnabled() {
        return audioEnabled;
    }

    public double elapsedSeconds() {
        return elapsedNanos() / 1_000_000_000.0;
    }

    /** Returns the current position in the source media, including an initial sync seek. */
    public double positionSeconds() {
        return startOffsetSeconds + elapsedSeconds();
    }

    private long elapsedNanos() {
        if (!playbackStarted) {
            return 0L;
        }
        SourceDataLine line = audioLine;
        if (audioEnabled && line != null && line.isOpen()) {
            return Math.max(0L, line.getLongFramePosition())
                * 1_000_000_000L / AUDIO_SAMPLE_RATE;
        }
        long end = paused ? pausedAtNanos : System.nanoTime();
        return Math.max(0L, end - startNanos - pausedNanos);
    }

    private void decodeVideo() {
        List<String> command = baseCommand();
        addInput(command, videoInput);
        command.addAll(List.of(
            "-map", "0:v:0",
            "-an",
            "-vf", videoFilter(),
            "-pix_fmt", "rgba",
            "-f", "rawvideo",
            "pipe:1"
        ));

        try {
            initializeFrameBuffers();
            Process process = startProcess(command);
            videoProcess = process;
            long index = 0L;
            try (ReadableByteChannel input = Channels.newChannel(process.getInputStream())) {
                while (!closed) {
                    ByteBuffer rgba = takeFrameBuffer();
                    if (rgba == null) {
                        break;
                    }
                    rgba.clear();
                    if (!readFrame(input, rgba)) {
                        recycleBuffer(rgba);
                        break;
                    }
                    rgba.flip();
                    VideoFrame frame = new VideoFrame(index++, rgba);
                    boolean queued = false;
                    while (!closed && !frames.offer(frame, 250L, TimeUnit.MILLISECONDS)) {
                        // Back pressure keeps memory fixed while playback is paused.
                    }
                    if (!closed) {
                        queued = true;
                    }
                    if (!queued) {
                        recycleFrame(frame);
                        break;
                    }
                    lastDecodedFrame = frame.index();
                    if (index >= PREBUFFER_FRAMES) {
                        markVideoReady();
                    }
                }
            }
            if (!closed) {
                int exitCode = process.waitFor();
                videoEof = true;
                if (lastDecodedFrame >= 0L) {
                    markVideoReady();
                }
                if (exitCode != 0 && lastDecodedFrame < 0L) {
                    fail("FFmpeg could not decode the video (exit code " + exitCode + ").");
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException exception) {
            if (!closed) {
                fail("Could not start or read FFmpeg: " + rootMessage(exception));
            }
        } finally {
            destroyProcess(videoProcess);
            videoProcess = null;
        }
    }

    private void streamAudio() {
        AudioFormat format = new AudioFormat(
            AUDIO_SAMPLE_RATE, 16, AUDIO_CHANNELS, true, false
        );
        List<String> command = baseCommand();
        addInput(command, audioInput);
        command.addAll(List.of(
            "-map", "0:a:0?",
            "-vn",
            "-acodec", "pcm_s16le",
            "-ar", Integer.toString(AUDIO_SAMPLE_RATE),
            "-ac", Integer.toString(AUDIO_CHANNELS),
            "-f", "s16le",
            "pipe:1"
        ));

        try {
            Process process = startProcess(command);
            audioProcess = process;
            SourceDataLine line = AudioSystem.getSourceDataLine(format);
            int bytesPerSecond = AUDIO_SAMPLE_RATE * AUDIO_CHANNELS * AUDIO_SAMPLE_BYTES;
            line.open(format, bytesPerSecond * AUDIO_BUFFER_MILLIS / 1000);
            audioLine = line;
            applyAudioControls(line);
            audioReady = true;
            maybeStartPlayback();
            awaitPlaybackStart();
            if (closed || state == PlaybackState.FAILED) {
                return;
            }
            if (!paused) {
                line.start();
            }

            byte[] buffer = new byte[8192];
            try (InputStream input = new BufferedInputStream(process.getInputStream(), 32 * 1024)) {
                while (!closed) {
                    awaitResume();
                    if (closed) {
                        break;
                    }
                    int read = input.read(buffer);
                    if (read < 0) {
                        break;
                    }
                    int offset = 0;
                    while (!closed && offset < read) {
                        awaitResume();
                        offset += line.write(buffer, offset, read - offset);
                    }
                }
            }
            if (!closed) {
                int exitCode = process.waitFor();
                if (exitCode != 0) {
                    audioWarning = "The media has no decodable audio track, or FFmpeg rejected it.";
                }
                line.drain();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException | LineUnavailableException | RuntimeException exception) {
            if (!closed) {
                audioWarning = "Directional audio is unavailable: " + rootMessage(exception);
                audioReady = true;
                maybeStartPlayback();
            }
        } finally {
            SourceDataLine line = audioLine;
            audioLine = null;
            if (line != null) {
                line.stop();
                line.flush();
                line.close();
            }
            destroyProcess(audioProcess);
            audioProcess = null;
        }
    }

    private void initializeFrameBuffers() {
        for (int index = 0; index < FRAME_BUFFER_COUNT && !closed; index++) {
            freeFrameBuffers.offer(ByteBuffer.allocateDirect(frameBytes));
        }
    }

    private ByteBuffer takeFrameBuffer() throws InterruptedException {
        while (!closed) {
            ByteBuffer buffer = freeFrameBuffers.poll(250L, TimeUnit.MILLISECONDS);
            if (buffer != null) {
                return buffer;
            }
        }
        return null;
    }

    private boolean readFrame(ReadableByteChannel input, ByteBuffer destination)
        throws IOException {
        while (destination.hasRemaining() && !closed) {
            int read = input.read(destination);
            if (read < 0) {
                return false;
            }
        }
        return !closed && !destination.hasRemaining();
    }

    private void markVideoReady() {
        videoReady = true;
        maybeStartPlayback();
    }

    private void maybeStartPlayback() {
        synchronized (startLock) {
            if (closed || playbackStarted || !videoReady || !audioReady) {
                return;
            }
            startNanos = System.nanoTime();
            paused = startPaused;
            pausedAtNanos = startPaused ? startNanos : 0L;
            pausedNanos = 0L;
            playbackStarted = true;
            state = startPaused ? PlaybackState.PAUSED : PlaybackState.PLAYING;
            startLock.notifyAll();
        }
    }

    private void awaitPlaybackStart() throws InterruptedException {
        synchronized (startLock) {
            while (!playbackStarted && !closed && state != PlaybackState.FAILED) {
                startLock.wait(250L);
            }
        }
    }

    private void recycleFrame(VideoFrame frame) {
        recycleBuffer(frame.rgba());
    }

    private void recycleBuffer(ByteBuffer buffer) {
        buffer.clear();
        freeFrameBuffers.offer(buffer);
    }

    private List<String> baseCommand() {
        List<String> command = new ArrayList<>();
        command.add(ffmpegCommand);
        command.addAll(List.of("-hide_banner", "-loglevel", "error", "-nostdin"));
        if (loop) {
            command.addAll(List.of("-stream_loop", "-1"));
        }
        if (networkInput) {
            command.addAll(List.of(
                "-reconnect", "1",
                "-reconnect_streamed", "1",
                "-reconnect_delay_max", "5",
                "-rw_timeout", "15000000"
            ));
        }
        return command;
    }

    private void addInput(List<String> command, String input) {
        if (startOffsetSeconds >= 0.05) {
            command.addAll(List.of(
                "-ss", String.format(Locale.ROOT, "%.3f", startOffsetSeconds)
            ));
        }
        command.addAll(List.of("-i", input));
    }

    private String videoFilter() {
        return "scale=" + width + ":" + height
            + ":force_original_aspect_ratio=decrease,pad=" + width + ":" + height
            + ":(ow-iw)/2:(oh-ih)/2:black,fps=" + framesPerSecond;
    }

    private Process startProcess(List<String> command) throws IOException {
        return new ProcessBuilder(command)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    }

    private void awaitResume() throws InterruptedException {
        if (!paused) {
            return;
        }
        synchronized (pauseLock) {
            while (paused && !closed) {
                pauseLock.wait(250L);
            }
        }
    }

    private void applyAudioControls(SourceDataLine line) {
        if (line == null || !line.isOpen()) {
            return;
        }
        try {
            if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                FloatControl gainControl = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                float decibels = spatialGain <= 0.0001f
                    ? gainControl.getMinimum()
                    : (float) (20.0 * Math.log10(spatialGain));
                gainControl.setValue(clamp(decibels, gainControl.getMinimum(), gainControl.getMaximum()));
            }
            FloatControl.Type panType = line.isControlSupported(FloatControl.Type.PAN)
                ? FloatControl.Type.PAN : FloatControl.Type.BALANCE;
            if (line.isControlSupported(panType)) {
                FloatControl panControl = (FloatControl) line.getControl(panType);
                panControl.setValue(clamp(spatialPan, panControl.getMinimum(), panControl.getMaximum()));
            }
        } catch (IllegalArgumentException ignored) {
            // Audio mixers do not all expose writable gain and balance controls.
        }
    }

    private void fail(String message) {
        failure = message;
        state = PlaybackState.FAILED;
        synchronized (startLock) {
            startLock.notifyAll();
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        paused = false;
        state = PlaybackState.STOPPED;
        synchronized (pauseLock) {
            pauseLock.notifyAll();
        }
        synchronized (startLock) {
            startLock.notifyAll();
        }
        stopProcessAsync(videoProcess);
        stopProcessAsync(audioProcess);
        SourceDataLine line = audioLine;
        if (line != null) {
            line.stop();
            line.flush();
            line.close();
        }
        if (videoThread != null) {
            videoThread.interrupt();
        }
        if (audioThread != null) {
            audioThread.interrupt();
        }
        VideoFrame queued;
        while ((queued = frames.poll()) != null) {
            recycleFrame(queued);
        }
        if (nextFrame != null) {
            recycleFrame(nextFrame);
            nextFrame = null;
        }
    }

    private static void stopProcessAsync(Process process) {
        if (process == null) {
            return;
        }
        process.destroy();
        if (process.isAlive()) {
            daemonThread("videoplayer-video-process-reaper", () -> destroyProcess(process)).start();
        }
    }

    private static void destroyProcess(Process process) {
        if (process == null) {
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(300L, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static Thread daemonThread(String name, Runnable runnable) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static String rootMessage(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null || message.isBlank()
            ? root.getClass().getSimpleName() : message;
    }

    public enum PlaybackState {
        STARTING,
        PLAYING,
        PAUSED,
        FINISHED,
        FAILED,
        STOPPED
    }

    public record VideoFrame(long index, ByteBuffer rgba) {
    }
}
