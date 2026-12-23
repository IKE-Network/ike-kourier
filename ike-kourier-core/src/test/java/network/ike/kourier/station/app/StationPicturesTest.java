package network.ike.kourier.station.app;

import network.ike.kourier.mail.pictures.PictureFetcher;
import network.ike.kourier.mail.pictures.PictureServer;
import network.ike.kourier.mail.pictures.Png;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pictures of waiting messages, against a real station in a temporary folder and a real web
 * server on this machine. Every message is invented.
 */
class StationPicturesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] LOGO = Png.of(140, 40, 0x1F5F8B);
    private static final byte[] CHART = Png.of(320, 120, 0x336699);

    @TempDir
    Path folder;

    private record Answer(int exit, String out, String err) {
    }

    private KourierRoot root() {
        return new KourierRoot(folder.resolve("root"));
    }

    private StationHome home() {
        return root().station("desk");
    }

    private Answer given(String input, String osascript, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = StationCommand.run(args, root(), home -> {
            throw new AssertionError("No command here starts or stops a station.");
        }, null, osascript, new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(exit, out.toString(StandardCharsets.UTF_8).strip(), err.toString(StandardCharsets.UTF_8).strip());
    }

    private Answer run(String... args) {
        return given("", null, args);
    }

    private void create() {
        assertEquals(0, run("--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator").exit());
    }

    /** A designed message with a carried logo, a chart on the server, and three pictures that track. */
    private static List<String> newsletter(PictureServer server) {
        return List.of(
                "Content-Type: multipart/related; boundary=\"page\"",
                "",
                "--page",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<p><img src=\"cid:logo@example.org\" alt=\"Example Works\" width=\"140\" height=\"40\"></p>",
                "<p>This month's figures.</p>",
                "<p><img src=\"" + server.address("/chart.png") + "\" alt=\"Figures\" width=\"320\" height=\"120\"></p>",
                "<p><img src=\"" + server.address("/chart.png") + "\" alt=\"The same figures\"></p>",
                "<p><img src=\"" + server.address("/gone.png") + "\" alt=\"A picture that is gone\"></p>",
                "<img src=\"" + server.address("/declared-pixel?who=0123") + "\" width=\"1\" height=\"1\">",
                "<img src=\"" + server.address("/undeclared-pixel?who=0123") + "\" alt=\"\">",
                "--page",
                "Content-Type: image/png",
                "Content-Transfer-Encoding: base64",
                "Content-ID: <logo@example.org>",
                "",
                Base64.getEncoder().encodeToString(LOGO),
                "--page--",
                "");
    }

    private static void serve(PictureServer server) {
        server.serve("/chart.png", "image/png", CHART);
        server.serve("/declared-pixel?who=0123", "image/png", Png.of(1, 1, 0xFFFFFF));
        server.serve("/undeclared-pixel?who=0123", "image/png", Png.of(1, 1, 0xFFFFFF));
    }

    /** Launches a message and runs the station until it waits for the curator. */
    private static UUID waiting(StationProgram program, StationHome home, TestAgent agent, List<String> entity,
                                Instant now) {
        UUID kourier = entity == null ? ExampleKourier.launch(home, now, agent)
                : ExampleKourier.launch(home, now, agent, entity);
        for (int pass = 0; pass < 6; pass++) {
            assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
        }
        return kourier;
    }

    private static JsonNode picture(JsonNode answer, String id) {
        for (JsonNode one : answer.get("pictures")) {
            if (one.get("id").asString().equals(id)) {
                return one;
            }
        }
        throw new AssertionError("No picture " + id + " in " + answer);
    }

    @Test
    void aCarriedPictureIsGivenAtOnceAndAServerIsAskedOnlyWhenThePersonSaysSo() throws IOException {
        create();
        try (PictureServer server = new PictureServer(folder)) {
            serve(server);
            Supplier<PictureFetcher> fetchers = () -> PictureFetcher.ofThisMachineToo(server.trusted());
            try (StationProgram program = new StationProgram(home(), null, fetchers)) {
                Instant now = Instant.now();
                waiting(program, home(), TestAgent.APPROVAL, null, now);
                waiting(program, home(), TestAgent.CRITICAL, null, now.plusSeconds(600));
                UUID kourier = waiting(program, home(), TestAgent.INFORMATION, newsletter(server), now.plusSeconds(1200));

                Answer asked = run("--station", "desk", "curator-pictures", kourier.toString());
                assertEquals(0, asked.exit(), asked.err());
                JsonNode answer = JSON.readTree(asked.out());

                // Nothing was asked of the server: the sender is on no list, and nobody said to load.
                assertEquals(List.of(), server.asked());
                assertEquals("{\"address\":\"lee@example.org\",\"proven\":true,\"safe\":false}",
                        answer.get("sender").toString());
                assertEquals("not-loaded", answer.get("remote").asString());
                assertEquals(1, answer.get("trackers").asInt());
                assertEquals(5, answer.get("pictures").size());
                JsonNode logo = picture(answer, "p1");
                assertEquals("inside", logo.get("source").asString());
                assertEquals("shown", logo.get("state").asString());
                assertEquals("image/png", logo.get("type").asString());
                assertEquals(140, logo.get("width").asInt());
                assertArrayEquals(LOGO, Base64.getDecoder().decode(logo.get("data").asString()));
                assertEquals("{\"id\":\"p2\",\"source\":\"remote\",\"state\":\"not-loaded\"}",
                        picture(answer, "p2").toString());
                // The view is told nothing it could ask a server with.
                assertFalse(asked.out().contains("127.0.0.1"), asked.out());

                JsonNode loaded = JSON.readTree(StationPictures.answer(home(), kourier, true, fetchers));

                // The picture declared as a pixel was never asked for. The address named twice was asked once.
                assertEquals(List.of("/chart.png", "/gone.png", "/undeclared-pixel?who=0123"),
                        server.asked().stream().sorted().toList());
                assertEquals("loaded", loaded.get("remote").asString());
                assertArrayEquals(CHART, Base64.getDecoder().decode(picture(loaded, "p2").get("data").asString()));
                assertEquals(320, picture(loaded, "p2").get("width").asInt());
                assertEquals("shown", picture(loaded, "p3").get("state").asString());
                assertEquals("{\"id\":\"p4\",\"source\":\"remote\",\"state\":\"failed\",\"why\":\"its server answered 404\"}",
                        picture(loaded, "p4").toString());
                // The picture that turned out to be a speck is counted with the declared one.
                assertEquals("tracking", picture(loaded, "p6").get("state").asString());
                assertEquals(2, loaded.get("trackers").asInt());

                // Each picture is asked for once: the answer comes from what the station kept.
                StationPictures.answer(home(), kourier, true, fetchers);
                Answer again = run("--station", "desk", "curator-pictures", kourier.toString());
                assertEquals(3, server.asked().size());
                assertEquals("loaded", JSON.readTree(again.out()).get("remote").asString());
            }
        }
    }

    @Test
    void picturesOfASafeAndProvenSenderAreFetchedWhenTheMessageArrivesAndForgottenWhenItIsDecided()
            throws IOException {
        create();
        try (PictureServer server = new PictureServer(folder)) {
            serve(server);
            Supplier<PictureFetcher> fetchers = () -> PictureFetcher.ofThisMachineToo(server.trusted());
            assertEquals("1 sender added to the safe senders.",
                    given("lee@example.org\n", null, "--station", "desk", "safe-senders", "add").out());
            try (StationProgram program = new StationProgram(home(), null, fetchers)) {
                Instant now = Instant.now();
                waiting(program, home(), TestAgent.APPROVAL, null, now);
                waiting(program, home(), TestAgent.CRITICAL, null, now.plusSeconds(600));
                assertEquals(List.of(), server.asked());

                UUID kourier = waiting(program, home(), TestAgent.INFORMATION, newsletter(server), now.plusSeconds(1200));

                // The station asked by itself, before anyone read the message.
                assertEquals(List.of("/chart.png", "/gone.png", "/undeclared-pixel?who=0123"),
                        server.asked().stream().sorted().toList());
                assertEquals("example.net", Files.readString(home().mailSigner()).strip());
                JsonNode answer = JSON.readTree(run("--station", "desk", "curator-pictures", kourier.toString()).out());
                assertEquals("{\"address\":\"lee@example.org\",\"proven\":true,\"safe\":true}",
                        answer.get("sender").toString());
                assertEquals("loaded", answer.get("remote").asString());
                assertArrayEquals(CHART, Base64.getDecoder().decode(picture(answer, "p2").get("data").asString()));
                assertEquals(3, server.asked().size());
                assertTrue(Files.isDirectory(home().pictures().resolve(kourier.toString())));

                String recommendation = "";
                for (JsonNode one : JSON.readTree(run("--station", "desk", "curator-waiting").out()).get("waiting")) {
                    if (one.get("kourier").asString().equals(kourier.toString())) {
                        recommendation = one.get("suggestions").get(0).get("recommendation").asString();
                    }
                }
                Answer decided = run("--station", "desk", "curator-decide", kourier.toString(), "accept",
                        recommendation);
                assertEquals(0, decided.exit(), decided.err());
                for (int pass = 0; pass < 6; pass++) {
                    program.pass(now.plusSeconds(2400 + 60L * pass));
                }

                // A kourier that waits no longer has nothing kept for it.
                assertFalse(Files.exists(home().pictures().resolve(kourier.toString())));
            }
        }
    }

    @Test
    void nothingIsFetchedForASenderWhoIsNotProvenOrNotNamedAsSafe() throws IOException {
        create();
        try (PictureServer server = new PictureServer(folder)) {
            serve(server);
            Supplier<PictureFetcher> fetchers = () -> PictureFetcher.ofThisMachineToo(server.trusted());
            // The junk agent writes from example.com, and the mail service found that it is not from there.
            assertEquals("2 senders added to the safe senders.",
                    run("--station", "desk", "safe-senders", "add", "@example.com", "dana@example.org").out());
            try (StationProgram program = new StationProgram(home(), null, fetchers)) {
                Instant now = Instant.now();
                waiting(program, home(), TestAgent.APPROVAL, null, now);
                waiting(program, home(), TestAgent.CRITICAL, null, now.plusSeconds(600));
                UUID unproven = waiting(program, home(), TestAgent.JUNK, newsletter(server), now.plusSeconds(1200));
                UUID unnamed = waiting(program, home(), TestAgent.INFORMATION, newsletter(server), now.plusSeconds(1800));

                assertEquals(List.of(), server.asked());
                JsonNode first = JSON.readTree(run("--station", "desk", "curator-pictures", unproven.toString()).out());
                assertEquals("{\"address\":\"winner@example.com\",\"proven\":false,\"safe\":true}",
                        first.get("sender").toString());
                assertEquals("not-loaded", first.get("remote").asString());
                JsonNode second = JSON.readTree(run("--station", "desk", "curator-pictures", unnamed.toString()).out());
                assertEquals("{\"address\":\"lee@example.org\",\"proven\":true,\"safe\":false}",
                        second.get("sender").toString());

                // Naming the sender as safe is enough for the station to fetch on its next pass.
                run("--station", "desk", "safe-senders", "add", "lee@example.org");
                program.pass(now.plusSeconds(3000));

                assertEquals(3, server.asked().size());
                assertTrue(Files.isDirectory(home().pictures().resolve(unnamed.toString())));
                assertFalse(Files.exists(home().pictures().resolve(unproven.toString())));
            }
        }
    }

    @Test
    void theListOfSafeSendersIsShownAddedToAndTakenFrom() throws IOException {
        create();
        assertEquals("0 senders named as safe.", run("--station", "desk", "safe-senders").out());

        assertEquals("2 senders added to the safe senders.",
                run("--station", "desk", "safe-senders", "add", "Lee@Example.org", "@example.net").out());
        assertEquals("Nothing changed: the list has that sender.",
                given("lee@example.org", null, "--station", "desk", "safe-senders", "add").out());
        assertEquals("@example.net\nlee@example.org\n2 senders named as safe.",
                run("--station", "desk", "safe-senders").out());
        assertEquals(List.of("@example.net", "lee@example.org"), Files.readAllLines(home().safeSenders()));

        Answer wrong = run("--station", "desk", "safe-senders", "add", "not-an-address");
        assertTrue(wrong.exit() != 0, wrong.out());
        assertTrue(wrong.err().contains("\"not-an-address\" is not a mail address, or @ and a domain."), wrong.err());
        Answer none = run("--station", "desk", "safe-senders", "add");
        assertTrue(none.err().contains("add needs a mail address, or @ and a domain."), none.err());

        assertEquals("1 sender taken from the safe senders.",
                run("--station", "desk", "safe-senders", "remove", "@example.net").out());
        assertEquals("lee@example.org\n1 sender named as safe.", run("--station", "desk", "safe-senders").out());
    }

    @Test
    void theAddressBooksAddressesAreTakenAsSafeInPlaceOfThoseTakenBefore() throws IOException {
        create();
        Path osascript = folder.resolve("osascript");
        Path book = folder.resolve("address-book.txt");
        // A stand-in for the system's program: it answers as that one does, with commas between addresses.
        Files.writeString(osascript, """
                #!/bin/sh
                [ "$1" = "-e" ] || exit 2
                [ -f "%s" ] || { echo "Not authorised to send Apple events to Contacts. (-1743)" >&2; exit 1; }
                cat "%s"
                """.formatted(book, book), StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(osascript, PosixFilePermissions.fromString("rwx------"));

        Answer refused = given("", osascript.toString(), "--station", "desk", "safe-senders", "contacts");
        assertTrue(refused.exit() != 0, refused.out());
        assertTrue(refused.err().contains("The address book could not be read."), refused.err());
        assertTrue(refused.err().contains("allow the use of Contacts"), refused.err());

        Files.writeString(book, "dana@example.org, lee@example.org, Sam@Example.net, dana@example.org\n");
        assertEquals("3 senders taken from the address book as safe, in place of any taken before.",
                given("", osascript.toString(), "--station", "desk", "safe-senders", "contacts").out());
        assertEquals(List.of("dana@example.org", "lee@example.org", "sam@example.net"),
                Files.readAllLines(home().contactSenders()));
        assertEquals("0 senders named as safe, and 3 taken from the address book.",
                run("--station", "desk", "safe-senders").out());

        Files.writeString(book, "lee@example.org\n");
        assertEquals("1 sender taken from the address book as safe, in place of any taken before.",
                given("", osascript.toString(), "--station", "desk", "safe-senders", "contacts").out());
        assertEquals(List.of("lee@example.org"), Files.readAllLines(home().contactSenders()));
        // What the owner named by hand is a list of its own, which reading the address book leaves alone.
        assertFalse(Files.exists(home().safeSenders()));
    }
}
