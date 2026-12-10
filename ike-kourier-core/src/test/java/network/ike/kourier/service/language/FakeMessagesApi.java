package network.ike.kourier.service.language;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A real HTTP/1.1 server on localhost that answers as the Messages API does and records the
 * requests it received. It runs inside the tests, so no test reaches the real API.
 *
 * <p>It is written over {@link ServerSocket} because the module {@code jdk.httpserver} is not
 * read by the module under test: the JDK's {@code com.sun.net.httpserver.HttpServer} does not
 * compile here without a change to the build. It answers one request for each connection and
 * closes it.
 */
final class FakeMessagesApi implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One request as the server received it. */
    record Received(String method, String path, String apiKey, String version, String contentType, String body) {

        /** The request body as JSON. */
        JsonNode json() {
            return JSON.readTree(body);
        }
    }

    private final ServerSocket server;
    private final Thread acceptor;
    private final List<Received> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String answer = "{}";
    private volatile long delayMillis;

    FakeMessagesApi() {
        try {
            server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        acceptor = Thread.ofPlatform().daemon().name("fake-messages-api").start(this::accept);
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                Thread.ofPlatform().daemon().start(() -> handle(socket));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String requestLine = line(in);
            if (requestLine.isEmpty()) {
                return;
            }
            Map<String, String> headers = new HashMap<>();
            for (String header = line(in); !header.isEmpty(); header = line(in)) {
                int colon = header.indexOf(':');
                headers.put(header.substring(0, colon).strip().toLowerCase(Locale.ROOT),
                        header.substring(colon + 1).strip());
            }
            int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            String body = new String(in.readNBytes(length), StandardCharsets.UTF_8);
            String[] parts = requestLine.split(" ");
            requests.add(new Received(parts[0], parts[1], headers.get("x-api-key"),
                    headers.get("anthropic-version"), headers.get("content-type"), body));
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            out.write(("HTTP/1.1 " + status + " Answer\r\ncontent-type: application/json\r\ncontent-length: "
                    + bytes.length + "\r\nconnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(bytes);
            out.flush();
        } catch (IOException e) {
            // The client went away, as it does after a timeout.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b = in.read(); b >= 0 && b != '\n'; b = in.read()) {
            if (b != '\r') {
                line.write(b);
            }
        }
        return line.toString(StandardCharsets.ISO_8859_1);
    }

    /** The base URL to give the model under test. */
    URI baseUrl() {
        return URI.create("http://127.0.0.1:" + server.getLocalPort());
    }

    /** The requests received so far, in order. */
    List<Received> requests() {
        return requests;
    }

    /** Answers every later request with this status and body. */
    FakeMessagesApi answer(int newStatus, String body) {
        status = newStatus;
        answer = body;
        return this;
    }

    /** Waits this long before answering every later request. */
    FakeMessagesApi delay(long millis) {
        delayMillis = millis;
        return this;
    }

    /** Answers every later request with a message that calls the tool with this input. */
    FakeMessagesApi answerTool(String disposition, String reason) {
        ObjectNode message = message("tool_use");
        ObjectNode block = message.putArray("content").addObject();
        block.put("type", "tool_use");
        block.put("id", "toolu_test");
        block.put("name", ClaudeDispositionModel.TOOL_NAME);
        ObjectNode input = block.putObject("input");
        input.put("disposition", disposition);
        input.put("reason", reason);
        return answer(200, JSON.writeValueAsString(message));
    }

    /** Answers every later request with a message that holds text and no tool call. */
    FakeMessagesApi answerText(String text, String stopReason) {
        ObjectNode message = message(stopReason);
        ObjectNode block = message.putArray("content").addObject();
        block.put("type", "text");
        block.put("text", text);
        return answer(200, JSON.writeValueAsString(message));
    }

    private static ObjectNode message(String stopReason) {
        ObjectNode message = JSON.createObjectNode();
        message.put("id", "msg_test");
        message.put("type", "message");
        message.put("role", "assistant");
        message.put("model", ClaudeDispositionModel.DEFAULT_MODEL);
        message.put("stop_reason", stopReason);
        ObjectNode usage = message.putObject("usage");
        usage.put("input_tokens", 10);
        usage.put("output_tokens", 10);
        return message;
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        acceptor.interrupt();
    }
}
