package me.bright.videoplayer.together;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.fabricmc.loader.api.FabricLoader;

/**
 * This computer's hardware ID for the Watch Together whitelist. The raw machine
 * ID never leaves the computer: only a salted SHA-256 hash of it is sent, so
 * the server can recognise the computer without learning anything about it.
 * The hash also includes the server's address, so two different servers get
 * unrelated IDs and cannot tell that the same computer visited both.
 */
public final class Hwid {
    private static final String SALT = "videoplayer-watch-together-v1:";
    private static String machine;

    private Hwid() {
    }

    /** The ID to send to one server (given as host:port). */
    public static synchronized String forServer(String server) {
        if (machine == null) {
            String raw = machineId();
            if (raw == null || raw.isBlank()) {
                raw = fallbackId();
            }
            machine = raw.trim().toLowerCase(Locale.ROOT);
        }
        return sha256(SALT + server.toLowerCase(Locale.ROOT) + "|" + machine);
    }

    private static String machineId() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                return windowsMachineGuid();
            }
            if (os.contains("mac")) {
                return macPlatformUuid();
            }
            for (String file : List.of("/etc/machine-id", "/var/lib/dbus/machine-id")) {
                Path path = Path.of(file);
                if (Files.isReadable(path)) {
                    String id = Files.readString(path).trim();
                    if (!id.isEmpty()) {
                        return id;
                    }
                }
            }
        } catch (IOException | RuntimeException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
        return null;
    }

    private static String windowsMachineGuid() throws IOException, InterruptedException {
        String output = run("reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid");
        Matcher matcher = Pattern.compile("MachineGuid\\s+REG_SZ\\s+(\\S+)").matcher(output);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String macPlatformUuid() throws IOException, InterruptedException {
        String output = run("ioreg", "-rd1", "-c", "IOPlatformExpertDevice");
        Matcher matcher = Pattern.compile("\"IOPlatformUUID\"\\s*=\\s*\"([^\"]+)\"").matcher(output);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try (InputStream input = process.getInputStream()) {
            byte[] bytes = input.readNBytes(64 * 1024);
            process.waitFor(5, TimeUnit.SECONDS);
            return new String(bytes, StandardCharsets.UTF_8);
        } finally {
            process.destroyForcibly();
        }
    }

    /** When the machine ID cannot be read, a random ID kept in the config folder stands in for it. */
    private static String fallbackId() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("videoplayer-device-id");
        try {
            if (Files.isRegularFile(file)) {
                String id = Files.readString(file).trim();
                if (!id.isEmpty()) {
                    return id;
                }
            }
            String id = UUID.randomUUID().toString();
            Files.createDirectories(file.getParent());
            Files.writeString(file, id);
            return id;
        } catch (IOException exception) {
            return "unknown-device";
        }
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
