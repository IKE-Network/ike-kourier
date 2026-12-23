package network.ike.kourier.mail.pictures;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * A real web server on this machine for the tests that fetch pictures: it listens on an encrypted
 * connection, with a certificate made for the test, and it remembers every request it was sent.
 */
public final class PictureServer implements AutoCloseable {

    private static final char[] PASSWORD = "for-this-test-only".toCharArray();

    private record Answer(int status, String type, byte[] body, String location) {
    }

    private final ServerSocket server;
    private final SSLContext context;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final List<String> headers = new CopyOnWriteArrayList<>();

    /**
     * Starts a server.
     *
     * @param folder a folder of the test's, for the certificate
     */
    public PictureServer(Path folder) {
        try {
            Path store = folder.resolve("picture-server-" + System.nanoTime() + ".p12");
            Process keytool = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                    "-genkeypair", "-alias", "server", "-keyalg", "EC", "-dname", "CN=localhost",
                    "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-validity", "3", "-storetype", "PKCS12",
                    "-keystore", store.toString(), "-storepass", new String(PASSWORD))
                    .redirectErrorStream(true).start();
            String said = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!keytool.waitFor(60, TimeUnit.SECONDS) || keytool.exitValue() != 0) {
                throw new IllegalStateException("keytool could not make a certificate: " + said);
            }
            KeyStore keys = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(store)) {
                keys.load(in, PASSWORD);
            }
            KeyManagerFactory own = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            own.init(keys, PASSWORD);
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(keys);
            context = SSLContext.getInstance("TLS");
            context.init(own.getKeyManagers(), trust.getTrustManagers(), null);
            server = context.getServerSocketFactory().createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
        Thread.ofPlatform().daemon().name("picture-server").start(this::accept);
    }

    /**
     * The certificates a fetcher must take to reach this server.
     *
     * @return the context
     */
    public SSLContext trusted() {
        return context;
    }

    /**
     * The address of a path on this server.
     *
     * @param path the path, with its leading slash
     * @return the address
     */
    public String address(String path) {
        return "https://127.0.0.1:" + server.getLocalPort() + path;
    }

    /**
     * Gives a path an answer.
     *
     * @param path the path
     * @param type the content type
     * @param body the content
     */
    public void serve(String path, String type, byte[] body) {
        answers.put(path, new Answer(200, type, body, ""));
    }

    /**
     * Sends requests for a path on to another address.
     *
     * @param path the path
     * @param to   where to
     */
    public void sendOn(String path, String to) {
        answers.put(path, new Answer(302, "", new byte[0], to));
    }

    /**
     * The paths asked for, in order.
     *
     * @return the paths
     */
    public List<String> asked() {
        return List.copyOf(asked);
    }

    /**
     * The header lines of every request, in lower case.
     *
     * @return the lines
     */
    public List<String> headers() {
        return List.copyOf(headers);
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                Thread.ofVirtual().start(() -> answer(socket));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void answer(Socket socket) {
        try (socket) {
            socket.setSoTimeout(10_000);
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.ISO_8859_1));
            String request = in.readLine();
            if (request == null) {
                return;
            }
            List<String> lines = new ArrayList<>();
            for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                lines.add(line.toLowerCase(java.util.Locale.ROOT));
            }
            String path = request.split(" ")[1];
            asked.add(path);
            headers.addAll(lines);
            Answer answer = answers.getOrDefault(path, new Answer(404, "text/plain", "none".getBytes(
                    StandardCharsets.UTF_8), ""));
            StringBuilder head = new StringBuilder("HTTP/1.1 ").append(answer.status()).append(" It\r\n");
            if (!answer.location().isEmpty()) {
                head.append("Location: ").append(answer.location()).append("\r\n");
            }
            if (!answer.type().isEmpty()) {
                head.append("Content-Type: ").append(answer.type()).append("\r\n");
            }
            head.append("Set-Cookie: seen=yes\r\n");
            head.append("Content-Length: ").append(answer.body().length).append("\r\nConnection: close\r\n\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.write(answer.body());
            out.flush();
        } catch (IOException | RuntimeException e) {
            // A connection that fails is a request the fetcher reports as not fetched.
        }
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
