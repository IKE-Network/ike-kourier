package network.ike.kourier.mail.pictures;

import network.ike.kourier.mail.reading.PictureFile;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Fetches a picture of a message from the server that has it.
 *
 * <p>What is asked, and how, is held to what cannot hurt the machine that asks or the network it is
 * on. Only an {@code https} address on the usual port is asked, so the server proves its name and a
 * name that leads into a private network cannot answer for it. An address inside a private network,
 * or on the machine itself, is refused before anything is sent, at the first address and at every
 * address a server sends the request on to. No cookie is kept or sent, and nothing says who asks.
 * An answer is read up to a fixed size, and is kept only when its first bytes show a PNG, JPEG or
 * GIF picture of a size that can be drawn.
 */
public final class PictureFetcher implements AutoCloseable {

    /** The most bytes of one picture. */
    public static final int MOST_BYTES = 5_000_000;

    private static final int MOST_HOPS = 4;
    private static final int AT_ONCE = 6;

    /** What asking for a picture gave. */
    public sealed interface Result permits Fetched, NotFetched {
    }

    /**
     * A picture that was fetched.
     *
     * @param bytes the picture's file
     * @param file  what the file's first bytes say it is
     */
    public record Fetched(byte[] bytes, PictureFile file) implements Result {
    }

    /**
     * A picture that was not fetched.
     *
     * @param why the reason, in words that name no address
     */
    public record NotFetched(String why) implements Result {
    }

    private final HttpClient client;
    private final boolean thisMachineToo;

    private PictureFetcher(SSLContext trusted, boolean thisMachineToo) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5));
        if (trusted != null) {
            builder.sslContext(trusted);
        }
        this.client = builder.build();
        this.thisMachineToo = thisMachineToo;
    }

    /**
     * A fetcher for a station: encrypted connections to public addresses only.
     *
     * @return the fetcher
     */
    public static PictureFetcher ofTheInternet() {
        return new PictureFetcher(null, false);
    }

    /**
     * A fetcher that also asks a server on this machine, on any port, and takes the certificates a
     * given context trusts: for a test's own server, and for nothing a station runs. The
     * connection is encrypted all the same.
     *
     * @param trusted the certificates to take
     * @return the fetcher
     */
    public static PictureFetcher ofThisMachineToo(SSLContext trusted) {
        return new PictureFetcher(Objects.requireNonNull(trusted, "trusted"), true);
    }

    /**
     * Fetches one picture.
     *
     * @param address the picture's address
     * @return the picture, or why there is none
     */
    public Result fetch(String address) {
        URI at;
        try {
            at = new URI(address);
        } catch (URISyntaxException e) {
            return new NotFetched("its address cannot be read");
        }
        try {
            for (int hop = 0; hop < MOST_HOPS; hop++) {
                Optional<String> refusal = refusal(at);
                if (refusal.isPresent()) {
                    return new NotFetched(refusal.get());
                }
                HttpRequest request = HttpRequest.newBuilder(at)
                        .timeout(Duration.ofSeconds(10))
                        .header("Accept", "image/png, image/jpeg, image/gif")
                        .header("User-Agent", "Mozilla/5.0")
                        .GET()
                        .build();
                HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = response.body()) {
                    int status = response.statusCode();
                    if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                        Optional<String> onward = response.headers().firstValue("Location");
                        if (onward.isEmpty()) {
                            return new NotFetched("its server sent the request on to nowhere");
                        }
                        at = at.resolve(new URI(onward.get().strip()));
                        continue;
                    }
                    if (status != 200) {
                        return new NotFetched("its server answered " + status);
                    }
                    byte[] bytes = body.readNBytes(MOST_BYTES + 1);
                    if (bytes.length > MOST_BYTES) {
                        return new NotFetched("it is larger than " + MOST_BYTES / 1_000_000 + " MB");
                    }
                    Optional<PictureFile> file = PictureFile.of(bytes);
                    if (file.isEmpty()) {
                        return new NotFetched("what its server sent is not a PNG, JPEG or GIF picture");
                    }
                    if (!file.get().drawable()) {
                        return new NotFetched("it is too large to draw");
                    }
                    return new Fetched(bytes, file.get());
                }
            }
            return new NotFetched("its server sent the request on too many times");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new NotFetched("it took too long");
        } catch (IOException | URISyntaxException | RuntimeException e) {
            return new NotFetched("its server could not be asked");
        }
    }

    /**
     * Fetches several pictures, a few at a time, within a time that covers them all.
     *
     * @param addresses the pictures' addresses, by the pictures' names
     * @param within    the time allowed for all of them
     * @return what each gave, by name, in the order given
     */
    public Map<String, Result> fetchAll(Map<String, String> addresses, Duration within) {
        Semaphore turns = new Semaphore(AT_ONCE);
        List<String> ids = new ArrayList<>(addresses.keySet());
        List<Callable<Result>> work = new ArrayList<>();
        for (String id : ids) {
            work.add(() -> {
                turns.acquire();
                try {
                    return fetch(addresses.get(id));
                } finally {
                    turns.release();
                }
            });
        }
        Map<String, Result> results = new LinkedHashMap<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Result>> answers = threads.invokeAll(work, within.toMillis(), TimeUnit.MILLISECONDS);
            for (int i = 0; i < ids.size(); i++) {
                Future<Result> answer = answers.get(i);
                Result result;
                try {
                    result = answer.isCancelled() ? new NotFetched("it took too long") : answer.get();
                } catch (ExecutionException e) {
                    result = new NotFetched("its server could not be asked");
                }
                results.put(ids.get(i), result);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            for (String id : ids) {
                results.putIfAbsent(id, new NotFetched("it took too long"));
            }
        }
        return results;
    }

    /** Why an address is not asked; empty when it may be. */
    private Optional<String> refusal(URI at) {
        String scheme = at.getScheme() == null ? "" : at.getScheme().toLowerCase(java.util.Locale.ROOT);
        String host = at.getHost();
        if (!scheme.equals("https")) {
            return Optional.of("its address is not an encrypted one");
        }
        if (host == null || at.getUserInfo() != null) {
            return Optional.of("its address cannot be read");
        }
        if (!thisMachineToo && at.getPort() != -1 && at.getPort() != 443) {
            return Optional.of("its address names an unusual port");
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (!thisMachineToo && closed(address)) {
                    return Optional.of("its address is inside a private network");
                }
            }
        } catch (UnknownHostException e) {
            return Optional.of("its server is not known");
        }
        return Optional.empty();
    }

    /**
     * Whether an address is one of this machine, of a private network, or one no public server has.
     *
     * @param address the address
     * @return whether a request to it is refused
     */
    static boolean closed(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            return first == 0 || first >= 240
                    || (first == 100 && second >= 64 && second <= 127)
                    || (first == 192 && second == 0 && (bytes[2] & 0xFF) == 0)
                    || (first == 198 && (second == 18 || second == 19));
        }
        if (address instanceof Inet6Address) {
            int first = bytes[0] & 0xFF;
            // Unique local addresses, and the translations that carry an IPv4 address inside them.
            return (first & 0xFE) == 0xFC || (first == 0x00 && (bytes[1] & 0xFF) == 0x64)
                    || (first == 0x20 && (bytes[1] & 0xFF) == 0x02);
        }
        return true;
    }

    @Override
    public void close() {
        client.close();
    }
}
