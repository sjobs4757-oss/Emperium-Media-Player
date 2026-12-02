package me.bright.videoplayer.together;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * A minimal IRC client over TLS 1.3. The server's certificate is pinned: only
 * the exact certificate whose SHA-256 fingerprint came with the invite is
 * accepted, so a relay or anyone in between can neither read the traffic nor
 * pretend to be the server. Network work runs on two daemon threads; every
 * callback is handed to the given executor (the game thread), so listeners
 * never need locking. Knows nothing about Minecraft.
 */
public final class IrcClient implements AutoCloseable {
    public static final int MAX_LINE = 8000;
    /** Longest line accepted from the server; anything longer ends the connection. */
    private static final int MAX_INCOMING_LINE = 16 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int PROXY_CONNECT_TIMEOUT_MS = 45_000;
    private static final int HANDSHAKE_TIMEOUT_MS = 20_000;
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

    /**
     * Connects and registers in the background. {@code password} goes in the IRC PASS command.
     * With {@code socksProxies} (for example Tor), the connection goes through the first proxy
     * that answers, and the host name is resolved by the proxy, never locally.
     */
    public void connect(String host, int port, String password, String nick, List<InetSocketAddress> socksProxies,
                        String pinnedFingerprint) {
        this.nick = nick;
        Thread reader = new Thread(() -> run(host, port, password, socksProxies, pinnedFingerprint),
            "videoplayer-irc-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private static Socket open(String host, int port, List<InetSocketAddress> proxies) throws IOException {
        if (proxies == null || proxies.isEmpty()) {
            Socket direct = new Socket();
            try {
                direct.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                return direct;
            } catch (IOException exception) {
                direct.close();
                throw exception;
            }
        }
        StringBuilder tried = new StringBuilder();
        for (InetSocketAddress proxy : proxies) {
            if (!listening(proxy)) {
                if (tried.length() > 0) {
                    tried.append(" or ");
                }
                tried.append(proxy.getPort());
                continue;
            }
            Socket socket = new Socket(new Proxy(Proxy.Type.SOCKS, proxy));
            try {
                // Unresolved, so the proxy does the DNS lookup: no lookup leaves this computer.
                socket.connect(InetSocketAddress.createUnresolved(host, port), PROXY_CONNECT_TIMEOUT_MS);
                return socket;
            } catch (IOException exception) {
                socket.close();
                throw new IOException("Tor could not reach the room server ("
                    + (exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage())
                    + ")");
            }
        }
        throw new IOException("Tor isn't running (nothing on port " + tried
            + "). Start Tor or the Tor Browser, then connect again.");
    }

    /** Wraps the connection in TLS 1.3, accepting only the pinned certificate. */
    private static Socket secure(Socket raw, String host, int port, String pin) throws IOException {
        if (pin == null || !pin.matches("[0-9a-f]{64}")) {
            raw.close();
            throw new IOException("No certificate pin for this server: paste your access code again");
        }
        PinnedTrust trust = new PinnedTrust(pin);
        try {
            SSLContext context = SSLContext.getInstance("TLSv1.3");
            context.init(null, new TrustManager[] {trust}, new SecureRandom());
            SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket(raw, host, port, true);
            socket.setEnabledProtocols(new String[] {"TLSv1.3"});
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            socket.startHandshake();
            return socket;
        } catch (GeneralSecurityException exception) {
            raw.close();
            throw new IOException("TLS is unavailable: " + exception.getMessage());
        } catch (SSLException exception) {
            raw.close();
            if (trust.mismatch) {
                throw new IOException("This server's certificate doesn't match your access code, so the connection "
                    + "was refused (it may not be the real server)");
            }
            throw new IOException("Secure connection failed (" + exception.getMessage() + ")");
        }
    }

    /** Trusts exactly one certificate, by SHA-256 fingerprint; no CAs, no host names. */
    private static final class PinnedTrust implements X509TrustManager {
        private final byte[] expected;
        private volatile boolean mismatch;

        PinnedTrust(String pin) {
            this.expected = HexFormat.of().parseHex(pin);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain == null || chain.length == 0) {
                throw new CertificateException("No certificate");
            }
            byte[] actual;
            try {
                actual = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
            } catch (GeneralSecurityException exception) {
                throw new CertificateException(exception);
            }
            if (!MessageDigest.isEqual(expected, actual)) {
                mismatch = true;
                throw new CertificateException("Certificate does not match the pin");
            }
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("Not a server");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }

    /** Whether something accepts connections at the proxy's address (Tor running or not). */
    private static boolean listening(InetSocketAddress proxy) {
        try (Socket probe = new Socket()) {
            probe.connect(proxy, 1500);
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    /**
     * Reads one line, split on LF only. Lines with a bare CR or NUL inside are dropped
     * (returned empty) so nothing can smuggle a second, forged line; over-long lines end
     * the connection.
     */
    private static String readLine(InputStream input, ByteArrayOutputStream buffer) throws IOException {
        buffer.reset();
        while (true) {
            int next = input.read();
            if (next < 0) {
                return buffer.size() == 0 ? null : decode(buffer);
            }
            if (next == '\n') {
                return decode(buffer);
            }
            if (buffer.size() >= MAX_INCOMING_LINE) {
                throw new IOException("The server sent an over-long line");
            }
            buffer.write(next);
        }
    }

    private static String decode(ByteArrayOutputStream buffer) {
        String line = buffer.toString(StandardCharsets.UTF_8);
        if (line.endsWith("\r")) {
            line = line.substring(0, line.length() - 1);
        }
        return line.indexOf('\r') >= 0 || line.indexOf('\0') >= 0 ? "" : line;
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

    private void run(String host, int port, String password, List<InetSocketAddress> proxies, String pin) {
        Thread writer = null;
        try (Socket connection = secure(open(host, port, proxies), host, port, pin)) {
            socket = connection;
            if (closed) {
                return;
            }
            connection.setSoTimeout(READ_TIMEOUT_MS);
            connection.setTcpNoDelay(true);
            OutputStream output = connection.getOutputStream();
            writer = new Thread(() -> writeLoop(output), "videoplayer-irc-writer");
            writer.setDaemon(true);
            writer.start();

            send("PASS " + password);
            send("NICK " + nick);
            send("USER " + nick + " 0 * :Emperium Media Player");

            InputStream input = new BufferedInputStream(connection.getInputStream());
            ByteArrayOutputStream buffer = new ByteArrayOutputStream(512);
            String line;
            while (!closed && (line = readLine(input, buffer)) != null) {
                if (line.isEmpty()) {
                    continue;
                }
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
