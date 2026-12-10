package network.ike.kourier.dashboard;

import javafx.application.Platform;
import javafx.scene.Scene;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The window's contents over a model on stand-in programs, built headless with Monocle and never
 * shown on a display: what the rows, buttons, table, chain and failure line say, that the buttons
 * are enabled only where they make sense, that Stop asks first and names the machine, and that the
 * chosen kourier stays chosen when the list is read again.
 */
class KourierDashboardViewTest {

    private static final Machine LOCAL = new Machine("this-mac", true);
    private static final Machine STUDIO = new Machine("kec-studio.local", false);
    private static final Machine GRAPHLET = new Machine("graphlet.local", false);

    @TempDir
    Path work;

    private StandIns standIns;
    private FleetModel model;
    private KourierDashboardView view;
    private final List<String> asked = new ArrayList<>();
    private volatile boolean answer = true;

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

    @BeforeEach
    void build() throws Exception {
        standIns = new StandIns(work);
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.node(LOCAL, StandIns.STOPPED);
        standIns.unreachable("graphlet.local", true);
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\nthis-mac.local\ngraphlet.local\n");
        model = new FleetModel(new Fleet(peers, () -> "this-mac"), new NodeClient(standIns.access()));
        view = onFx(() -> {
            KourierDashboardView made = new KourierDashboardView(model, ZoneId.of("America/Los_Angeles"),
                    (heading, text, yes) -> {
                        asked.add(heading + " | " + text + " | " + yes);
                        return answer;
                    });
            Scene scene = new Scene(made.root(), 1100, 700);
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            return made;
        });
        model.poll().get(30, TimeUnit.SECONDS);
        settle();
    }

    @AfterEach
    void close() {
        model.close();
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> done = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                done.complete(work.call());
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        return done.get(30, TimeUnit.SECONDS);
    }

    private static void onFx(Runnable work) throws Exception {
        onFx(() -> {
            work.run();
            return null;
        });
    }

    /** Lets every reading under way end and the window show it. */
    private void settle() throws Exception {
        for (Machine machine : model.machines()) {
            model.refresh(machine).get(30, TimeUnit.SECONDS);
        }
        onFx(() -> view.update());
    }

    private Machine local() {
        return model.machines().get(1);
    }

    private boolean disabled(NodeAction action) throws Exception {
        return onFx(() -> view.buttons.get(action).isDisable());
    }

    @Test
    void theWindowShowsThisMachineFirstWithItsStateAndTheButtonsThatMakeSense() throws Exception {
        assertEquals(local(), onFx(() -> view.machines.getSelectionModel().getSelectedItem()));
        assertEquals("this-mac.local (this Mac): Stopped", onFx(() -> view.machineHeading.getText()));
        String details = onFx(() -> view.machineDetails.getText());
        assertTrue(details.startsWith("3 kouriers, 1 waiting for the curator or in dialog, 0 set aside,"
                + " 0 dead letters; version 1-SNAPSHOT\n"), details);
        assertTrue(details.contains("Background service: installed"), details);

        assertEquals("Reinstall", onFx(() -> view.buttons.get(NodeAction.INSTALL).getText()));
        assertFalse(disabled(NodeAction.INSTALL));
        assertTrue(disabled(NodeAction.INITIALISE));
        assertFalse(disabled(NodeAction.START));
        assertTrue(disabled(NodeAction.STOP));
        assertFalse(disabled(NodeAction.REFRESH));
        assertEquals("", onFx(() -> view.failure.getText()));
        assertEquals(2, onFx(() -> view.kourierRows.size()));

        assertFalse(onFx(() -> view.developerOptions.isSelected()), "developer options are off to begin with");
        assertFalse(onFx(() -> view.buttons.get(NodeAction.LAUNCH_EXAMPLE).isVisible()));
        onFx(() -> view.developerOptions.setSelected(true));
        assertTrue(onFx(() -> view.buttons.get(NodeAction.LAUNCH_EXAMPLE).isVisible()));

        // The five standard test agents are one menu, offered where the node can take a kourier.
        assertEquals(List.of("Failsafe agent", "Agent for approval", "Agent for information only",
                "Agent with junk", "Agent with critical information"),
                onFx(() -> view.testAgents.getItems().stream().map(item -> item.getText()).toList()));
        assertFalse(onFx(() -> view.testAgents.isDisable()));
    }

    @Test
    void anUnreachableMachineOffersOnlyRefreshAndShowsItsFailureInFull() throws Exception {
        onFx(() -> view.machines.getSelectionModel().select(GRAPHLET));
        settle();

        assertEquals("graphlet.local: Unreachable", onFx(() -> view.machineHeading.getText()));
        assertEquals("graphlet.local could not be reached over ssh.\n"
                        + "ssh: connect to host graphlet.local port 22: Operation timed out",
                onFx(() -> view.failure.getText()));
        for (NodeAction action : List.of(NodeAction.INSTALL, NodeAction.INITIALISE, NodeAction.START, NodeAction.STOP)) {
            assertTrue(disabled(action), action.name());
        }
        assertFalse(disabled(NodeAction.REFRESH));
        assertEquals("Install", onFx(() -> view.buttons.get(NodeAction.INSTALL).getText()));
        assertEquals(0, onFx(() -> view.kourierRows.size()));
    }

    @Test
    void theChosenKourierStaysChosenAndItsChainIsShownAgainWhenItChanges() throws Exception {
        onFx(() -> view.machines.getSelectionModel().select(STUDIO));
        settle();
        assertEquals("kec-studio.local: Running, last pass 2026-12-10 10:05:10",
                onFx(() -> view.machineHeading.getText()));
        assertEquals(2, onFx(() -> view.kouriers.getItems().size()));
        assertEquals(7, onFx(() -> view.kouriers.getColumns().size()));

        onFx(() -> view.kouriers.getSelectionModel().select(view.kourierRows.get(0)));
        awaitChain("commit 1\ncommit 2\n");

        standIns.beside(STUDIO, "kouriers.json", StandIns.KOURIERS.replace("\"commits\":5", "\"commits\":6"));
        standIns.beside(STUDIO, "chain-" + StandIns.KOURIER + ".txt", "commit 1\ncommit 2\ncommit 3\n");
        model.poll().get(30, TimeUnit.SECONDS);
        awaitChain("commit 1\ncommit 2\ncommit 3\n");

        KourierRow selected = onFx(() -> view.kouriers.getSelectionModel().getSelectedItem());
        assertEquals(StandIns.KOURIER, selected.kourier(), "the selection is kept across the refresh");
        assertEquals(6, selected.commits());
        assertEquals(StandIns.KOURIER, model.chosenKourier().orElseThrow());
        draw(Path.of("target", "kourier-dashboard.png"));
    }

    /** Draws the window's contents to an image, for a person to look at. */
    private void draw(Path file) throws Exception {
        javafx.scene.image.WritableImage drawn = onFx(() -> {
            view.root().applyCss();
            view.root().layout();
            return view.root().getScene().snapshot(null);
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
        Files.createDirectories(file.toAbsolutePath().getParent());
        assertTrue(javax.imageio.ImageIO.write(image, "png", file.toFile()));
        assertTrue(width > 800 && height > 500, width + " x " + height);
    }

    private void awaitChain(String expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (true) {
            onFx(() -> view.update());
            String shown = onFx(() -> view.chain.getText());
            if (expected.equals(shown)) {
                return;
            }
            assertTrue(System.nanoTime() < deadline, "the chain shown is still: " + shown);
            Thread.sleep(20);
        }
    }

    @Test
    void stopAsksFirstNamingTheMachineAndDoesNothingWhenTheAnswerIsNo() throws Exception {
        standIns.beside(STUDIO, "after-stop.json", StandIns.STOPPED);
        onFx(() -> view.machines.getSelectionModel().select(STUDIO));
        settle();
        assertFalse(disabled(NodeAction.STOP));
        assertTrue(disabled(NodeAction.START));

        answer = false;
        onFx(() -> view.buttons.get(NodeAction.STOP).fire());
        settle();
        assertEquals(1, asked.size());
        assertTrue(asked.get(0).startsWith("Stop the node on kec-studio.local? | "), asked.get(0));
        assertTrue(asked.get(0).endsWith(" | Stop"), asked.get(0));
        assertFalse(standIns.nodeLog(STUDIO).contains("stop"), "nothing was stopped");

        answer = true;
        onFx(() -> view.buttons.get(NodeAction.STOP).fire());
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (model.reading(STUDIO).state() != NodeState.STOPPED) {
            assertTrue(System.nanoTime() < deadline, "the node was not stopped");
            Thread.sleep(20);
        }
        settle();
        assertTrue(standIns.nodeLog(STUDIO).contains("stop"));
        assertEquals("kec-studio.local: Stopped", onFx(() -> view.machineHeading.getText()));
        assertEquals("stand-in node: stop done", onFx(() -> view.answer.getText()));
        assertTrue(disabled(NodeAction.STOP));
        assertFalse(disabled(NodeAction.START));

        onFx(() -> view.buttons.get(NodeAction.START).fire());
        assertEquals(2, asked.size(), "Start is not asked about");
        while (!standIns.nodeLog(STUDIO).contains("start") || model.underWay(STUDIO).isPresent()) {
            assertTrue(System.nanoTime() < deadline + Duration.ofSeconds(20).toNanos(), "the node was not started");
            Thread.sleep(20);
        }
        settle();
    }

    @Test
    void theQuestionsNameTheMachineInPlainWords() {
        assertEquals("Reinstall the node on kec-studio.local?",
                KourierDashboardView.question(NodeAction.INSTALL, STUDIO));
        String words = KourierDashboardView.consequence(NodeAction.INSTALL, STUDIO)
                + KourierDashboardView.consequence(NodeAction.STOP, STUDIO);
        assertTrue(words.contains("kec-studio.local"));
        for (String jargon : List.of("bootstrap", "bootout", "launchd", "daemon", "plist")) {
            assertFalse(words.toLowerCase(java.util.Locale.ROOT).contains(jargon), jargon);
        }
    }
}
