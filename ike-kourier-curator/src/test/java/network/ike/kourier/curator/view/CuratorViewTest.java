package network.ike.kourier.curator.view;

import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import network.ike.kourier.station.app.KourierRoot;
import network.ike.kourier.station.app.StationCommand;
import network.ike.kourier.station.app.StationProgram;
import network.ike.kourier.station.app.TestAgent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The view against a real station: the waiting kourier is shown, and Accept settles it. A picture of
 * the view, with the kourier shown, is left in {@code target/curator-view.png}.
 */
class CuratorViewTest {

    @TempDir
    Path folder;

    @BeforeAll
    static void startHeadless() throws Exception {
        System.setProperty("glass.platform", "Monocle");
        System.setProperty("monocle.platform", "Headless");
        System.setProperty("prism.order", "sw");
        CompletableFuture<Void> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(null));
        } catch (IllegalStateException alreadyStarted) {
            started.complete(null);
        }
        started.get(30, TimeUnit.SECONDS);
    }

    private KourierRoot root() {
        return new KourierRoot(folder.resolve("root"));
    }

    /** Runs the station's command in this process, on the test's own stations, as the view's runner. */
    private CuratorClient.Answer station(List<String> line, String input) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = StationCommand.run(line.subList(1, line.size()).toArray(String[]::new), root(), null,
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new CuratorClient.Answer(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(work.call());
            } catch (Exception | Error e) {
                result.completeExceptionally(e);
            }
        });
        return result.get(30, TimeUnit.SECONDS);
    }

    private static void await(String what, BooleanSupplier condition) throws Exception {
        Instant until = Instant.now().plus(Duration.ofSeconds(30));
        while (!onFx(condition::getAsBoolean)) {
            if (Instant.now().isAfter(until)) {
                throw new AssertionError("Timed out waiting for " + what);
            }
            Thread.sleep(50);
        }
    }

    @SuppressWarnings("unchecked")
    private static ListView<Desk.Waiting> list(CuratorView view) {
        return (ListView<Desk.Waiting>) view.lookup(".curator-waiting");
    }

    /** Draws the view as it stands into a PNG, for a person to look at. */
    private static void snapshot(CuratorView view, Path file) throws Exception {
        javafx.scene.image.WritableImage drawn = onFx(() -> {
            view.applyCss();
            view.layout();
            return view.getScene().snapshot(null);
        });
        int width = (int) drawn.getWidth();
        int height = (int) drawn.getHeight();
        java.awt.image.BufferedImage image =
                new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, drawn.getPixelReader().getArgb(x, y));
            }
        }
        java.nio.file.Files.createDirectories(file.toAbsolutePath().getParent());
        assertTrue(javax.imageio.ImageIO.write(image, "png", file.toFile()));
    }

    private static String status(CuratorView view) {
        return ((Label) view.lookup(".curator-status")).getText();
    }

    private static Button button(CuratorView view, String text) {
        for (Node node : view.lookupAll(".button")) {
            if (node instanceof Button button && button.getText().equals(text) && !button.isDisabled()) {
                return button;
            }
        }
        throw new AssertionError("No enabled button " + text);
    }

    @Test
    void theWaitingMessageIsShownAndAcceptingItSettlesTheThread() throws Exception {
        String[] create = {"--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator"};
        assertEquals(0, station(List.of("kourier", create[0], create[1], create[2], create[3], create[4], create[5],
                create[6]), "").exit());
        CuratorClient.Answer launched = station(List.of("kourier", "--station", "desk", "launch-test",
                TestAgent.APPROVAL.word()), "");
        assertEquals(0, launched.exit(), launched.err());
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 6; pass++) {
                assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
            }

            CuratorClient client = new CuratorClient(folder, this::station);
            CuratorView view = onFx(() -> {
                KourierPluginContext context = new KourierPluginContext() {
                    @Override
                    public List<StationAddress> stations() {
                        return List.of(new StationAddress("this-mac.local", "desk", true));
                    }

                    @Override
                    public Path home() {
                        return folder;
                    }
                };
                CuratorView built = new CuratorView(context, client,
                        ZoneId.of("America/Los_Angeles"));
                new Scene(built, 1100, 720);
                built.applyCss();
                return built;
            });
            await("the waiting kourier", () -> list(view).getItems().size() == 1);
            assertEquals(TestAgent.APPROVAL.subject(), onFx(() -> ((Label) view.lookupAll(".curator-heading")
                    .iterator().next()).getText()));
            assertTrue(onFx(() -> view.lookupAll(".text-area").iterator().next() instanceof javafx.scene.control.TextArea
                    area && area.getText().contains(TestAgent.APPROVAL.subject())));

            snapshot(view, Path.of("target", "curator-view.png"));

            onFx(() -> {
                view.applyCss();
                button(view, "Accept").fire();
                return null;
            });
            await("the decision to be recorded", () -> status(view).startsWith("Accepted: "));
            assertTrue(onFx(() -> status(view)).contains("The station takes it up on its next pass."),
                    onFx(() -> status(view)));
            for (int pass = 0; pass < 4; pass++) {
                assertEquals(List.of(), program.pass(now.plusSeconds(600 + 60L * pass)).failures());
            }
            onFx(() -> {
                view.reload();
                return null;
            });
            await("nothing to wait for the curator", () -> list(view).getItems().isEmpty());
            onFx(() -> {
                view.close();
                return null;
            });
        }
    }
}
