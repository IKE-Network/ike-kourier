package network.ike.kourier.curator.view;

import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.stage.Stage;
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
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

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
        Fx.start();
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

    @SuppressWarnings("unchecked")
    private static ListView<Desk.Waiting> list(CuratorView view) {
        return (ListView<Desk.Waiting>) view.lookup(".curator-waiting");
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

    private static String nothing(CuratorView view) {
        return ((Label) list(view).getPlaceholder()).getText();
    }

    /** A view of some stations, in a window on the screen that exists only in memory. */
    private CuratorView view(List<StationAddress> stations) throws Exception {
        CuratorClient client = new CuratorClient(folder, this::station);
        return Fx.on(() -> {
            KourierPluginContext context = new KourierPluginContext() {
                @Override
                public List<StationAddress> stations() {
                    return stations;
                }

                @Override
                public Path home() {
                    return folder;
                }
            };
            CuratorView built = new CuratorView(context, client, ZoneId.of("America/Los_Angeles"));
            Stage stage = new Stage();
            stage.setScene(new Scene(built, 1100, 720));
            stage.show();
            return built;
        });
    }

    @Test
    void anEmptyListSaysWhyItIsEmpty() throws Exception {
        // No station: nothing was read, so the list does not say that nothing waits.
        CuratorView none = view(List.of());
        try {
            assertEquals("No station to read.", Fx.on(() -> nothing(none)));
            assertEquals("No station is on this Mac, and none of a fleet is known. Add stations in the Kourier "
                    + "Dashboard.", Fx.on(() -> status(none)));
        } finally {
            none.close();
        }

        // A station that cannot be read.
        CuratorView unread = view(List.of(new StationAddress("this-mac.local", "missing", true)));
        try {
            Fx.await("the failure to be shown", () -> status(unread).equals("Could not read missing (this Mac)."));
            assertEquals("missing (this Mac) could not be read.", Fx.on(() -> nothing(unread)));
        } finally {
            unread.close();
        }

        // A station that was read and has nothing waiting.
        assertEquals(0, station(List.of("kourier", "--station", "desk", "create", "mail-adapter", "scoring", "kernel",
                "curator"), "").exit());
        CuratorView empty = view(List.of(new StationAddress("this-mac.local", "desk", true)));
        try {
            Fx.await("the station to be read", () -> status(empty).equals("0 kouriers wait for the curator."));
            assertEquals("Nothing waits for the curator.", Fx.on(() -> nothing(empty)));
        } finally {
            empty.close();
        }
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
            CuratorView view = Fx.on(() -> {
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
                // A window, on the screen that exists only in memory: a scene that is never shown is not
                // laid out as a person sees it.
                Stage stage = new Stage();
                stage.setScene(new Scene(built, 1100, 720));
                stage.show();
                return built;
            });
            Fx.await("the waiting kourier", () -> list(view).getItems().size() == 1);
            MessagePane message = Fx.on(() -> (MessagePane) view.lookup(".curator-message"));
            String shown = Fx.on(message::text);
            assertTrue(shown.startsWith(TestAgent.APPROVAL.subject() + "\nFrom  " + TestAgent.APPROVAL.sender() + "\n"),
                    shown);
            assertTrue(shown.endsWith("An invented message, written by the kourier station to try itself out."), shown);
            Fx.settle();
            Fx.snapshot(Fx.on(view::getScene), Path.of("target", "curator-view.png"));

            Fx.on(() -> {
                view.applyCss();
                button(view, "Accept").fire();
                return null;
            });
            Fx.await("the decision to be recorded", () -> status(view).startsWith("Accepted: "));
            assertTrue(Fx.on(() -> status(view)).contains("The station takes it up on its next pass."),
                    Fx.on(() -> status(view)));
            for (int pass = 0; pass < 4; pass++) {
                assertEquals(List.of(), program.pass(now.plusSeconds(600 + 60L * pass)).failures());
            }
            Fx.on(() -> {
                view.reload();
                return null;
            });
            Fx.await("nothing to wait for the curator", () -> list(view).getItems().isEmpty());
            Fx.on(() -> {
                view.close();
                return null;
            });
        }
    }

    private static int pictures(Node node) {
        int count = node instanceof javafx.scene.image.ImageView ? 1 : 0;
        if (node instanceof javafx.scene.Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                count += pictures(child);
            }
        }
        return count;
    }

    private void run(String... words) {
        List<String> line = new java.util.ArrayList<>(List.of("kourier", "--station", "desk"));
        line.addAll(List.of(words));
        CuratorClient.Answer answer = station(line, "");
        assertEquals(0, answer.exit(), answer.err());
    }

    @Test
    void theShownMessagesPicturesAreAskedOfTheStationAndNamingTheSenderAsSafeIsThePersonsWord() throws Exception {
        run("create", "mail-adapter", "scoring", "kernel", "curator");
        run("launch-test", TestAgent.APPROVAL.word());
        run("launch-test", TestAgent.CRITICAL.word());
        run("launch-test", TestAgent.INFORMATION.word());
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 6; pass++) {
                assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
            }
        }
        CuratorView view = view(List.of(new StationAddress("this-mac.local", "desk", true)));
        Fx.await("the waiting kouriers", () -> list(view).getItems().size() == 3);
        MessagePane message = Fx.on(() -> (MessagePane) view.lookup(".curator-message"));
        Fx.run(() -> {
            for (Desk.Waiting one : list(view).getItems()) {
                if (one.subject().equals(TestAgent.INFORMATION.subject())) {
                    list(view).getSelectionModel().select(one);
                }
            }
        });

        // The view asks the station for the pictures by itself: the logo the message carries appears.
        Fx.await("the carried logo", () -> pictures(message.area()) == 1);
        Fx.await("the offer to load", () -> message.load().isVisible());
        assertTrue(Fx.on(message::text).contains("1 picture is not loaded. 1 tracking picture was blocked."));
        Fx.settle();
        Fx.snapshot(Fx.on(view::getScene), Path.of("target", "curator-view-pictures.png"));

        // Naming the sender as safe goes to the station, which then asks for this message's pictures. The
        // one picture is at a name that never resolves, so no server is reached and it cannot be had.
        Fx.run(() -> message.always().fire());
        Fx.await("the station's answer", () -> !message.load().isVisible());
        CuratorClient.Answer senders = station(List.of("kourier", "--station", "desk", "safe-senders"), "");
        assertEquals("lee@example.org\n1 sender named as safe.", senders.out().strip());
        String text = Fx.on(message::text);
        assertTrue(text.contains("1 picture could not be loaded. 1 tracking picture was blocked."), text);
        assertEquals(1, Fx.on(() -> pictures(message.area())));
        Fx.run(view::close);
    }
}
