package network.ike.kourier.mail.pictures;

import network.ike.kourier.mail.pictures.PictureFetcher.Fetched;
import network.ike.kourier.mail.pictures.PictureFetcher.NotFetched;
import network.ike.kourier.mail.pictures.PictureFetcher.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PictureFetcherTest {

    @TempDir
    Path folder;

    private static String why(Result result) {
        return assertInstanceOf(NotFetched.class, result).why();
    }

    @Test
    void aPictureIsFetchedOverAnEncryptedConnectionAndMeasured() {
        byte[] chart = Png.of(320, 120, 0x336699);
        try (PictureServer server = new PictureServer(folder);
             PictureFetcher fetcher = PictureFetcher.ofThisMachineToo(server.trusted())) {
            server.serve("/chart.png", "image/png", chart);

            Fetched fetched = assertInstanceOf(Fetched.class, fetcher.fetch(server.address("/chart.png")));

            assertArrayEquals(chart, fetched.bytes());
            assertEquals("image/png", fetched.file().type());
            assertEquals(320, fetched.file().width());
            assertEquals(120, fetched.file().height());
            assertFalse(fetched.file().speck());
            assertEquals(List.of("/chart.png"), server.asked());
        }
    }

    @Test
    void aRequestSaysNothingOfWhoAsksAndKeepsNoCookie() {
        try (PictureServer server = new PictureServer(folder);
             PictureFetcher fetcher = PictureFetcher.ofThisMachineToo(server.trusted())) {
            server.serve("/a.png", "image/png", Png.of(10, 10, 0));
            fetcher.fetch(server.address("/a.png"));
            // The server set a cookie with its first answer; the second request does not bring it back.
            fetcher.fetch(server.address("/a.png"));

            for (String header : server.headers()) {
                assertFalse(header.startsWith("cookie:"), header);
                assertFalse(header.startsWith("referer:"), header);
                assertFalse(header.startsWith("authorization:"), header);
                assertFalse(header.startsWith("from:"), header);
                if (header.startsWith("user-agent:")) {
                    assertEquals("user-agent: mozilla/5.0", header);
                }
            }
            assertEquals(2, server.asked().size());
        }
    }

    @Test
    void anAddressInsideAPrivateNetworkIsRefusedBeforeAnythingIsSent() {
        try (PictureServer server = new PictureServer(folder); PictureFetcher fetcher = PictureFetcher.ofTheInternet()) {
            server.serve("/a.png", "image/png", Png.of(10, 10, 0));

            assertEquals("its address names an unusual port", why(fetcher.fetch(server.address("/a.png"))));
            for (String address : List.of("https://127.0.0.1/a.png", "https://localhost/a.png",
                    "https://10.1.2.3/a.png", "https://192.168.1.1/admin/logo.png", "https://172.16.5.5/a.png",
                    "https://169.254.169.254/latest/meta-data", "https://[::1]/a.png", "https://100.64.0.1/a.png",
                    "https://[fd00::1]/a.png", "https://0.0.0.0/a.png")) {
                assertEquals("its address is inside a private network", why(fetcher.fetch(address)), address);
            }
            assertEquals("its address is not an encrypted one", why(fetcher.fetch("http://example.org/a.png")));
            assertEquals("its address is not an encrypted one", why(fetcher.fetch("file:///etc/hosts")));
            assertEquals("its address cannot be read", why(fetcher.fetch("https://someone@example.org/a.png")));
            assertEquals(List.of(), server.asked());
        }
    }

    @Test
    void theAddressesNoPublicServerHasAreKnown() throws UnknownHostException {
        for (String closed : List.of("127.0.0.1", "10.0.0.1", "172.31.255.255", "192.168.0.1", "169.254.1.1",
                "100.64.0.1", "100.127.255.255", "0.0.0.0", "224.0.0.1", "240.0.0.1", "255.255.255.255", "198.18.0.1",
                "192.0.0.1", "::1", "::", "fe80::1", "fc00::1", "fd12:3456::1", "ff02::1", "64:ff9b::a00:1",
                "2002:a00:1::1")) {
            assertTrue(PictureFetcher.closed(InetAddress.getByName(closed)), closed);
        }
        for (String open : List.of("93.184.216.34", "8.8.8.8", "100.63.255.255", "100.128.0.1", "172.32.0.1",
                "2606:2800:220:1:248:1893:25c8:1946")) {
            assertFalse(PictureFetcher.closed(InetAddress.getByName(open)), open);
        }
    }

    @Test
    void aRequestSentOnIsFollowedAFewTimesAndEachAddressIsCheckedAgain() {
        try (PictureServer server = new PictureServer(folder);
             PictureFetcher fetcher = PictureFetcher.ofThisMachineToo(server.trusted())) {
            server.serve("/final.png", "image/png", Png.of(20, 20, 0xFFFFFF));
            server.sendOn("/one", "/two");
            server.sendOn("/two", server.address("/final.png"));
            server.sendOn("/plain", "http://127.0.0.1:1/final.png");
            server.sendOn("/round", "/round");

            assertInstanceOf(Fetched.class, fetcher.fetch(server.address("/one")));
            assertEquals(List.of("/one", "/two", "/final.png"), server.asked());
            // An address a server sends the request on to is held to the same rules as the first.
            assertEquals("its address is not an encrypted one", why(fetcher.fetch(server.address("/plain"))));
            assertEquals("its server sent the request on too many times", why(fetcher.fetch(server.address("/round"))));
        }
    }

    @Test
    void whatIsNotAPictureThatCanBeDrawnIsNotKept() {
        byte[] large = new byte[PictureFetcher.MOST_BYTES + 10];
        System.arraycopy(Png.of(4, 4, 0), 0, large, 0, 40);
        try (PictureServer server = new PictureServer(folder);
             PictureFetcher fetcher = PictureFetcher.ofThisMachineToo(server.trusted())) {
            server.serve("/page.png", "image/png", "<html><script>1</script></html>".getBytes(StandardCharsets.UTF_8));
            server.serve("/drawing.svg", "image/svg+xml",
                    "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>1</script></svg>".getBytes(StandardCharsets.UTF_8));
            server.serve("/large.png", "image/png", large);
            server.serve("/giant.png", "image/png", giant());

            String notOne = "what its server sent is not a PNG, JPEG or GIF picture";
            assertEquals(notOne, why(fetcher.fetch(server.address("/page.png"))));
            assertEquals(notOne, why(fetcher.fetch(server.address("/drawing.svg"))));
            assertEquals("it is larger than 5 MB", why(fetcher.fetch(server.address("/large.png"))));
            assertEquals("it is too large to draw", why(fetcher.fetch(server.address("/giant.png"))));
            assertEquals("its server answered 404", why(fetcher.fetch(server.address("/missing.png"))));
        }
    }

    @Test
    void aSpeckIsFetchedAndKnownForWhatItIs() {
        try (PictureServer server = new PictureServer(folder);
             PictureFetcher fetcher = PictureFetcher.ofThisMachineToo(server.trusted())) {
            server.serve("/seen", "image/png", Png.of(1, 1, 0xFFFFFF));

            Fetched fetched = assertInstanceOf(Fetched.class, fetcher.fetch(server.address("/seen")));

            assertTrue(fetched.file().speck());
        }
    }

    @Test
    void severalPicturesAreFetchedTogetherAndEachHasItsOwnResult() {
        try (PictureServer server = new PictureServer(folder);
             PictureFetcher fetcher = PictureFetcher.ofThisMachineToo(server.trusted())) {
            Map<String, String> addresses = new LinkedHashMap<>();
            for (int i = 1; i <= 9; i++) {
                server.serve("/" + i + ".png", "image/png", Png.of(10 * i, 10, i));
                addresses.put("p" + i, server.address("/" + i + ".png"));
            }
            addresses.put("p10", server.address("/missing.png"));

            Map<String, Result> results = fetcher.fetchAll(addresses, Duration.ofSeconds(30));

            assertEquals(List.copyOf(addresses.keySet()), List.copyOf(results.keySet()));
            for (int i = 1; i <= 9; i++) {
                assertEquals(10 * i, assertInstanceOf(Fetched.class, results.get("p" + i)).file().width());
            }
            assertEquals("its server answered 404", why(results.get("p10")));
        }
    }

    /** The first bytes of a PNG that says it is 60,000 pixels a side: nothing more is needed to refuse it. */
    private static byte[] giant() {
        byte[] file = Png.of(1, 1, 0);
        file[16] = 0;
        file[17] = 0;
        file[18] = (byte) 0xEA;
        file[19] = 0x60;
        file[20] = 0;
        file[21] = 0;
        file[22] = (byte) 0xEA;
        file[23] = 0x60;
        return file;
    }
}
