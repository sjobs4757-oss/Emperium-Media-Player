package me.bright.videoplayer.together;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A minimal IRC client. Network work runs on two daemon threads; every
 * callback is handed to the given executor (the game thread), so listeners
 * never need locking. Knows nothing about Minecraft.
 */
public final class IrcClient implements AutoCloseable {
    public static final int MAX_LINE = 8000;
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 180_000;
    private static final String CLOSE_SENTINEL = "\u0000close";

    public interface Listener {
        void onRegistered(String nick);

        /** The server issued this computer a whitelist token (first login with an access code). */
        void onToken(String token);

        void onMessage(Message message);

        void onDisconnected(String reason);
    }

    /** A parsed IRC line. {@code params} includes the trailing parameter, if any, as its last element. */
    public record Message(String prefix, String command, List<String> params) {
        public String nick() {
            if (prefix == null) {
                return null;
            }
            int bang = prefix.indexOf('!');
            return bang < 0 ? prefix : prefix.substring(0, bang);
        }

        public String param(int index) {
            return index < params.size() ? params.get(index) : "";
        }

        public String trailing() {
            return params.isEmpty() ? "" : params.get(params.size() - 1);
        }

        static Message parse(String line) {
            String rest = line;
            if (rest.startsWith("@")) {
                int space = rest.indexOf(' ');
                rest = space < 0 ? "" : rest.substring(space + 1);
            }
            String prefix = null;
            if (rest.startsWith(":")) {
                int space = rest.indexOf(' ');
                prefix = space < 0 ? rest.substring(1) : rest.substring(1, space);
                rest = space < 0 ? "" : rest.substring(space + 1);
            }
            String trailing = null;
            int colon = rest.indexOf(" :");
            if (colon >= 0) {
                trailing = rest.substring(colon + 2);
                rest = rest.substring(0, colon);
            } else if (rest.startsWith(":")) {
                trailing = rest.substring(1);
                rest = "";
            }
            List<String> parts = new ArrayList<>();
            for (String part : rest.trim().split(" +")) {
                if (!part.isEmpty()) {
                    parts.add(part);
                }
            }
            if (parts.isEmpty()) {
                return null;
            }
            String command = parts.remove(0).toUpperCase(java.util.Locale.ROOT);
            if (trailing != null) {
                parts.add(trailing);
            }
            return new Message(prefix, command, List.copyOf(parts));
        }
    }

    private final Executor callbacks;
    private final Listener listener;
    private final BlockingQueue<String> outgoing = new LinkedBlockingQueue<>();
    private volatile Socket socket;
    private volatile boolean closed;
    private volatile boolean registered;
    private volatile String disconnectReason;
    private String nick;
    private int nickAttempts;

    public IrcClient(Executor callbacks, Listener listener) {
        this.callbacks = callbacks;
        this.listener = listener;
    }

    /** Connects and registers in the background. {@code password} goes in the IRC PASS command. */
    public void connect(String host, int port, String password, String nick) {
        this.nick = nick;
        Thread reader = new Thread(() -> run(host, port, password), "videoplayer-irc-reader");
        reader.setDaemon(true);
        reader.start();
    }

    public boolean isRegistered() {
        return registered;
    }

    public String nick() {
        return nick;
    }

    /** Queues a raw line; CR/LF are stripped and over-long lines cut. */
    public void send(String line) {
        if (closed) {
            return;
        }
        String clean = line.replace("\r", "").replace("\n", "");
        if (clean.length() > MAX_LINE) {
            clean = clean.substring(0, MAX_LINE);
        }
        outgoing.offer(clean);
    }

    private void run(String host, int port, String password) {
        Thread writer = null;
        try (Socket connection = new Socket()) {
            socket = connection;
            connection.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            connection.setSoTimeout(READ_TIMEOUT_MS);
            connection.setTcpNoDelay(true);
            OutputStream output = connection.getOutputStream();
            writer = new Thread(() -> writeLoop(output), "videoplayer-irc-writer");
            writer.setDaemon(true);
            writer.start();

            send("PASS " + password);
            send("NICK " + nick);
            send("USER " + nick + " 0 * :Video Player");

            BufferedReader input = new BufferedReader(
                new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while (!closed && (line = input.readLine()) != null) {
                Message message = Message.parse(line);
                if (message != null) {
                    handle(message);
                }
            }
        } catch (IOException exception) {
            if (!closed && disconnectReason == null) {
                disconnectReason = exception.getMessage() == null
                    ? exception.getClass().getSimpleName() : exception.getMessage();
            }
        } finally {
            closed = true;
            registered = false;
            outgoing.offer(CLOSE_SENTINEL);
            String reason = disconnectReason == null ? "Connection closed" : disconnectReason;
            callbacks.execute(() -> listener.onDisconnected(reason));
        }
    }

    private void writeLoop(OutputStream output) {
        try {
            while (true) {
                String line = outgoing.poll(30, TimeUnit.SECONDS);
                if (line == null) {
                    continue;
                }
                if (CLOSE_SENTINEL.equals(line)) {
                    return;
                }
                output.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
                output.flush();
            }
        } catch (IOException | InterruptedException exception) {
            closeQuietly();
        }
    }

    private void handle(Message message) {
        switch (message.command()) {
            case "PING" -> send("PONG :" + message.trailing());
            case "001" -> {
                registered = true;
                nick = message.param(0);
                String confirmed = nick;
                callbacks.execute(() -> listener.onRegistered(confirmed));
            }
            case "433" -> {
                if (!registered && nickAttempts++ < 5) {
                    nick = (nick.length() >= 30 ? nick.substring(0, 29) : nick) + "_";
                    send("NICK " + nick);
                }
            }
            case "464" -> disconnectReason = message.trailing();
            case "ERROR" -> {
                if (disconnectReason == null) {
                    disconnectReason = message.trailing();
                }
            }
            case "VPTOKEN" -> {
                String token = message.trailing();
                callbacks.execute(() -> listener.onToken(token));
            }
            default -> callbacks.execute(() -> listener.onMessage(message));
        }
    }

    private void closeQuietly() {
        closed = true;
        Socket current = socket;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
                // Already closing.
            }
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        if (registered) {
            disconnectReason = "Disconnected";
            outgoing.offer("QUIT :Bye");
            // Give the writer a moment to send QUIT before the socket goes away.
            Thread closer = new Thread(() -> {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                closeQuietly();
            }, "videoplayer-irc-close");
            closer.setDaemon(true);
            closer.start();
        } else {
            disconnectReason = "Disconnected";
            closeQuietly();
        }
    }
}
