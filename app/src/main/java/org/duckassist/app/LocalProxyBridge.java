package org.duckassist.app;

import android.util.Base64;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Lightweight local HTTP/CONNECT proxy bridge on 127.0.0.1 that tunnels WebView
 * traffic through upstream HTTP, HTTPS, or SOCKS5(h) proxies with optional
 * username/password authentication.
 */
public class LocalProxyBridge {

    private static final String TAG = "LocalProxyBridge";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final LocalProxyBridge INSTANCE = new LocalProxyBridge();

    private ServerSocket serverSocket;
    private ExecutorService acceptExecutor;
    private ExecutorService relayExecutor;
    private volatile boolean running = false;
    private volatile int localPort = -1;

    private String upstreamType = "socks5";
    private String upstreamHost = "";
    private int upstreamPort = 1080;
    private String username = "";
    private String password = "";

    private LocalProxyBridge() {}

    public static LocalProxyBridge getInstance() {
        return INSTANCE;
    }

    /**
     * Starts or reconfigures the local proxy bridge. Returns the bound loopback port,
     * or -1 if starting failed.
     */
    public synchronized int startOrUpdate(String type, String host, int port, String user, String pass) {
        String normalizedType = type != null ? type.trim().toLowerCase(Locale.US) : "socks5";
        String normalizedHost = host != null ? host.trim() : "";
        String normalizedUser = user != null ? user : "";
        String normalizedPass = pass != null ? pass : "";

        if (running
                && normalizedType.equals(upstreamType)
                && normalizedHost.equals(upstreamHost)
                && port == upstreamPort
                && normalizedUser.equals(username)
                && normalizedPass.equals(password)
                && localPort > 0) {
            return localPort;
        }

        stop();

        if (normalizedHost.isEmpty() || port <= 0 || port > 65535) {
            return -1;
        }

        this.upstreamType = normalizedType;
        this.upstreamHost = normalizedHost;
        this.upstreamPort = port;
        this.username = normalizedUser;
        this.password = normalizedPass;

        try {
            serverSocket = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
            localPort = serverSocket.getLocalPort();
            running = true;
            acceptExecutor = Executors.newSingleThreadExecutor();
            relayExecutor = Executors.newCachedThreadPool();

            final ServerSocket activeServer = serverSocket;
            acceptExecutor.execute(() -> acceptLoop(activeServer));
            Log.d(TAG, "Started local proxy bridge on 127.0.0.1:" + localPort + " -> " + upstreamType + "://" + upstreamHost + ":" + upstreamPort);
            return localPort;
        } catch (IOException e) {
            Log.e(TAG, "Failed to start local proxy bridge", e);
            stop();
            return -1;
        }
    }

    public synchronized void stop() {
        running = false;
        localPort = -1;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (acceptExecutor != null) {
            acceptExecutor.shutdownNow();
            acceptExecutor = null;
        }
        if (relayExecutor != null) {
            relayExecutor.shutdownNow();
            relayExecutor = null;
        }
    }

    public int getLocalPort() {
        return localPort;
    }

    private void acceptLoop(ServerSocket server) {
        while (running && !server.isClosed()) {
            try {
                Socket client = server.accept();
                ExecutorService pool = relayExecutor;
                if (pool != null && !pool.isShutdown()) {
                    pool.execute(() -> handleClient(client));
                } else {
                    closeQuietly(client);
                }
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "Accept error", e);
                }
                break;
            }
        }
    }

    private void handleClient(Socket client) {
        Socket upstream = null;
        try {
            client.setSoTimeout(30000);
            BufferedInputStream clientIn = new BufferedInputStream(client.getInputStream());
            OutputStream clientOut = client.getOutputStream();

            String requestLine = readLine(clientIn);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }

            List<String> headers = new ArrayList<>();
            String line;
            while ((line = readLine(clientIn)) != null && !line.isEmpty()) {
                headers.add(line);
            }

            String[] parts = requestLine.split(" ");
            if (parts.length < 3) {
                sendError(clientOut, "400 Bad Request");
                return;
            }

            String method = parts[0].toUpperCase(Locale.US);
            String target = parts[1];
            String version = parts[2];

            if ("socks5".equals(upstreamType) || "socks5h".equals(upstreamType)) {
                upstream = handleSocks5(method, target, version, headers, clientIn, clientOut);
            } else {
                upstream = handleHttpUpstream(method, target, version, headers, clientIn, clientOut);
            }

            if (upstream != null) {
                client.setSoTimeout(0);
                upstream.setSoTimeout(0);
                relayBidirectional(clientIn, clientOut, upstream.getInputStream(), upstream.getOutputStream());
            }
        } catch (Exception e) {
            Log.d(TAG, "Proxy connection closed: " + e.getMessage());
        } finally {
            closeQuietly(upstream);
            closeQuietly(client);
        }
    }

    private Socket handleSocks5(
            String method,
            String target,
            String version,
            List<String> headers,
            InputStream clientIn,
            OutputStream clientOut) throws IOException {

        HostPort dest = parseDestination(method, target, headers);
        if (dest == null) {
            sendError(clientOut, "400 Bad Request");
            return null;
        }

        Socket socks = new Socket();
        socks.connect(new InetSocketAddress(upstreamHost, upstreamPort), CONNECT_TIMEOUT_MS);
        socks.setSoTimeout(CONNECT_TIMEOUT_MS);
        InputStream sIn = socks.getInputStream();
        OutputStream sOut = socks.getOutputStream();

        boolean hasAuth = !username.isEmpty() || !password.isEmpty();
        if (hasAuth) {
            sOut.write(new byte[]{0x05, 0x02, 0x00, 0x02});
        } else {
            sOut.write(new byte[]{0x05, 0x01, 0x00});
        }
        sOut.flush();

        byte[] greeting = readExact(sIn, 2);
        if (greeting[0] != 0x05) {
            closeQuietly(socks);
            sendError(clientOut, "502 Bad Gateway");
            return null;
        }

        int authMethod = greeting[1] & 0xFF;
        if (authMethod == 0x02) {
            if (!hasAuth) {
                closeQuietly(socks);
                sendError(clientOut, "407 Proxy Authentication Required");
                return null;
            }
            byte[] userBytes = username.getBytes(StandardCharsets.UTF_8);
            byte[] passBytes = password.getBytes(StandardCharsets.UTF_8);
            if (userBytes.length > 255 || passBytes.length > 255) {
                closeQuietly(socks);
                sendError(clientOut, "400 Bad Request");
                return null;
            }
            ByteArrayOutputStream authBuf = new ByteArrayOutputStream();
            authBuf.write(0x01);
            authBuf.write(userBytes.length);
            authBuf.write(userBytes);
            authBuf.write(passBytes.length);
            authBuf.write(passBytes);
            sOut.write(authBuf.toByteArray());
            sOut.flush();

            byte[] authResp = readExact(sIn, 2);
            if (authResp[1] != 0x00) {
                closeQuietly(socks);
                sendError(clientOut, "407 Proxy Authentication Required");
                return null;
            }
        } else if (authMethod != 0x00) {
            closeQuietly(socks);
            sendError(clientOut, "502 Bad Gateway");
            return null;
        }

        // Send CONNECT using ATYP 0x03 (domain name) for remote DNS resolution (SOCKS5h)
        byte[] hostBytes = dest.host.getBytes(StandardCharsets.UTF_8);
        if (hostBytes.length > 255) {
            closeQuietly(socks);
            sendError(clientOut, "400 Bad Request");
            return null;
        }
        ByteArrayOutputStream reqBuf = new ByteArrayOutputStream();
        reqBuf.write(0x05);
        reqBuf.write(0x01); // CONNECT
        reqBuf.write(0x00); // RSV
        reqBuf.write(0x03); // DOMAINNAME
        reqBuf.write(hostBytes.length);
        reqBuf.write(hostBytes);
        reqBuf.write((dest.port >> 8) & 0xFF);
        reqBuf.write(dest.port & 0xFF);
        sOut.write(reqBuf.toByteArray());
        sOut.flush();

        byte[] replyHeader = readExact(sIn, 4);
        if (replyHeader[0] != 0x05 || replyHeader[1] != 0x00) {
            closeQuietly(socks);
            sendError(clientOut, "502 Bad Gateway");
            return null;
        }

        int atyp = replyHeader[3] & 0xFF;
        if (atyp == 0x01) {
            readExact(sIn, 4 + 2);
        } else if (atyp == 0x04) {
            readExact(sIn, 16 + 2);
        } else if (atyp == 0x03) {
            int len = readExact(sIn, 1)[0] & 0xFF;
            readExact(sIn, len + 2);
        }

        if ("CONNECT".equals(method)) {
            clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            clientOut.flush();
        } else {
            String path = extractPath(target);
            StringBuilder rebuilt = new StringBuilder();
            rebuilt.append(method).append(" ").append(path).append(" ").append(version).append("\r\n");
            for (String h : headers) {
                if (!h.toLowerCase(Locale.US).startsWith("proxy-connection:")) {
                    rebuilt.append(h).append("\r\n");
                }
            }
            rebuilt.append("\r\n");
            sOut.write(rebuilt.toString().getBytes(StandardCharsets.ISO_8859_1));
            sOut.flush();
        }

        return socks;
    }

    private Socket handleHttpUpstream(
            String method,
            String target,
            String version,
            List<String> headers,
            InputStream clientIn,
            OutputStream clientOut) throws IOException {

        Socket upstream;
        if ("https".equals(upstreamType)) {
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket sslSocket = (SSLSocket) factory.createSocket();
            sslSocket.connect(new InetSocketAddress(upstreamHost, upstreamPort), CONNECT_TIMEOUT_MS);
            sslSocket.startHandshake();
            upstream = sslSocket;
        } else {
            upstream = new Socket();
            upstream.connect(new InetSocketAddress(upstreamHost, upstreamPort), CONNECT_TIMEOUT_MS);
        }
        upstream.setSoTimeout(30000);

        OutputStream uOut = upstream.getOutputStream();
        StringBuilder req = new StringBuilder();
        req.append(method).append(" ").append(target).append(" ").append(version).append("\r\n");
        boolean hasProxyAuth = false;
        for (String h : headers) {
            if (h.toLowerCase(Locale.US).startsWith("proxy-authorization:")) {
                hasProxyAuth = true;
            }
            req.append(h).append("\r\n");
        }
        if (!hasProxyAuth && (!username.isEmpty() || !password.isEmpty())) {
            String creds = username + ":" + password;
            String encoded = Base64.encodeToString(creds.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            req.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n");
        }
        req.append("\r\n");
        uOut.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
        uOut.flush();

        return upstream;
    }

    private void relayBidirectional(InputStream cIn, OutputStream cOut, InputStream uIn, OutputStream uOut) {
        ExecutorService pool = relayExecutor;
        if (pool == null || pool.isShutdown()) {
            return;
        }
        java.util.concurrent.Future<?> upToClient = pool.submit(() -> copyStream(uIn, cOut));
        copyStream(cIn, uOut);
        try {
            upToClient.get();
        } catch (Exception ignored) {
        }
    }

    private void copyStream(InputStream in, OutputStream out) {
        byte[] buf = new byte[16384];
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
        }
    }

    private HostPort parseDestination(String method, String target, List<String> headers) {
        if ("CONNECT".equals(method)) {
            return splitHostPort(target, 443);
        }
        try {
            URI uri = URI.create(target);
            if (uri.getHost() != null) {
                int port = uri.getPort();
                if (port <= 0) {
                    port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
                }
                return new HostPort(uri.getHost(), port);
            }
        } catch (Exception ignored) {
        }
        for (String h : headers) {
            if (h.toLowerCase(Locale.US).startsWith("host:")) {
                return splitHostPort(h.substring(5).trim(), 80);
            }
        }
        return null;
    }

    private HostPort splitHostPort(String value, int defaultPort) {
        if (value == null || value.isEmpty()) return null;
        if (value.startsWith("[")) {
            int close = value.indexOf(']');
            if (close > 1) {
                String host = value.substring(1, close);
                int port = defaultPort;
                if (close + 1 < value.length() && value.charAt(close + 1) == ':') {
                    port = parsePort(value.substring(close + 2), defaultPort);
                }
                return new HostPort(host, port);
            }
            return null;
        }
        int colon = value.lastIndexOf(':');
        if (colon > 0) {
            return new HostPort(value.substring(0, colon), parsePort(value.substring(colon + 1), defaultPort));
        }
        return new HostPort(value, defaultPort);
    }

    private int parsePort(String s, int fallback) {
        try {
            int p = Integer.parseInt(s.trim());
            return (p > 0 && p <= 65535) ? p : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private String extractPath(String target) {
        try {
            URI uri = URI.create(target);
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) path = "/";
            if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
            return path;
        } catch (Exception e) {
            return target.startsWith("/") ? target : "/";
        }
    }

    private String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
        }
        if (b == -1 && buf.size() == 0) return null;
        return buf.toString(StandardCharsets.ISO_8859_1.name());
    }

    private byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new IOException("Unexpected EOF");
            off += n;
        }
        return buf;
    }

    private void sendError(OutputStream out, String status) {
        try {
            String resp = "HTTP/1.1 " + status + "\r\nConnection: close\r\n\r\n";
            out.write(resp.getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (IOException ignored) {
        }
    }

    private void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static class HostPort {
        final String host;
        final int port;

        HostPort(String host, int port) {
            this.host = host;
            this.port = port;
        }
    }
}
