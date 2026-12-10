package network.ike.kourier.dashboard;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;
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
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The window over a model on stand-in programs, built headless with Monocle and never shown on a
 * display: the fleet's buttons, creating the test fleet, adding a station on another machine through
 * the form, that removing a station asks first, and a picture of the window in
 * {@code target/kourier-dashboard.png}.
 */
class KourierDashboardViewTest {

    @TempDir
    Path work;

    private StandIns standIns;
    private FleetModel model;
    private KourierDashboardView view;
    private Machine local;
    private Machine studio;
    private final List<String> asked = new ArrayList<>();
    private volatile boolean answer = true;
    private volatile AddStationForm.Request toAdd;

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
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\ngraphlet.local\n");
        Fleet fleet = new Fleet(peers, () -> "this-mac");
        local = fleet.local();
        studio = fleet.find("kec-studio.local").orElseThrow();
        standIns.software(local);
        standIns.software(studio);
        standIns.unreachable("graphlet.local", true);
        model = new FleetModel(fleet, new StationClient(standIns.access()), new FleetMembers(standIns.membersFile()));
        view = onFx(() -> {
            KourierDashboardView made = new KourierDashboardView(model, ZoneId.of("America/Los_Angeles"),
                    (heading, text, yes) -> {
                        asked.add(heading + " | " + text + " | " + yes);
                        return answer;
                    },
                    form -> Optional.ofNullable(toAdd));
            Scene scene = new Scene(made.root(), 1200, 760);
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            return made;
        });
        model.poll().get(30, TimeUnit.SECONDS);
        onFx(view::update);
    }

    @AfterEach
    void close() throws Exception {
        onFx(view::dispose);
        model.close();
        readAll();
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

    /** Waits for the model to finish what a button began, then shows it. */
    private void settle(BooleanSupplier done) throws Exception {
        long started = System.nanoTime();
        while (!done.getAsBoolean()) {
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 30, "never settled");
            Thread.sleep(20);
        }
        readAll();
    }

    /** Reads every machine afresh, waiting for any reading under way, then shows it. */
    private void readAll() throws Exception {
        for (Machine machine : model.machines()) {
            if (machine.local() || machine.equals(studio)) {
                model.refresh(machine).get(30, TimeUnit.SECONDS);
            }
        }
        onFx(view::update);
    }

    private List<KourierDashboardView.FleetRow> rows() throws Exception {
        return onFx(() -> List.copyOf(view.rows.getItems()));
    }

    @Test
    void theTestFleetIsCreatedFromItsButtonAndAStationIsAddedOnAnotherMachine() throws Exception {
        assertFalse(onFx(() -> view.fleetButtons.get(FleetAction.CREATE_TEST_FLEET).isDisable()));
        assertTrue(onFx(() -> view.fleetButtons.get(FleetAction.APPLY).isDisable()), "the fleet has no station yet");

        onFx(() -> view.fleetButtons.get(FleetAction.CREATE_TEST_FLEET).fire());
        settle(() -> model.fleetUnderWay().isEmpty() && standIns.running(local, "test-2"));
        List<KourierDashboardView.FleetRow> rows = rows();
        assertTrue(rows.contains(new KourierDashboardView.FleetRow(local, "test-1")), rows.toString());
        assertTrue(rows.contains(new KourierDashboardView.FleetRow(local, "test-2")), rows.toString());
        assertFalse(onFx(() -> view.fleetButtons.get(FleetAction.APPLY).isDisable()));

        toAdd = new AddStationForm.Request(studio, "studio-1", EnumSet.of(ServiceKind.SCORING));
        onFx(() -> view.fleetButtons.get(FleetAction.ADD_STATION).fire());
        settle(() -> model.fleetUnderWay().isEmpty() && standIns.running(studio, "studio-1"));
        assertTrue(rows().contains(new KourierDashboardView.FleetRow(studio, "studio-1")));
        assertEquals(3, new FleetMembers(standIns.membersFile()).read().size());

        KourierDashboardView.FleetRow chosen = new KourierDashboardView.FleetRow(local, "test-1");
        onFx(() -> view.rows.getSelectionModel().select(chosen));
        onFx(view::update);
        assertFalse(onFx(() -> view.testAgents.isDisable()), "test-1 takes mail");
        assertTrue(String.join("\n", onFx(() -> view.rowLines(chosen))).contains("test-1"));

        snapshot(Path.of("target", "kourier-dashboard.png"));
    }

    @Test
    void updatingEveryStationAsksFirstAndTheDashboardOffersNoUpdateWithoutARelease() throws Exception {
        assertFalse(onFx(() -> view.updateDashboard.isVisible()), "no newer dashboard is on offer");
        standIns.station(local, "here", true, ServiceKind.KERNEL);
        standIns.installScript(local, false);
        readAll();
        assertFalse(onFx(() -> view.fleetButtons.get(FleetAction.UPDATE_FLEET).isDisable()));

        answer = false;
        onFx(() -> view.fleetButtons.get(FleetAction.UPDATE_FLEET).fire());
        assertEquals(1, asked.size());
        assertTrue(asked.getFirst().startsWith("Update every station of the fleet?"), asked.getFirst());
        assertTrue(standIns.installLog().isEmpty());

        answer = true;
        onFx(() -> view.fleetButtons.get(FleetAction.UPDATE_FLEET).fire());
        settle(() -> model.fleetUnderWay().isEmpty() && !standIns.installLog().isEmpty());
        assertTrue(standIns.running(local, "here"));
    }

    @Test
    void removingAStationAsksFirstAndNothingHappensOnNo() throws Exception {
        standIns.station(local, "doomed", false, ServiceKind.KERNEL);
        readAll();
        KourierDashboardView.FleetRow row = new KourierDashboardView.FleetRow(local, "doomed");
        onFx(() -> view.rows.getSelectionModel().select(row));
        onFx(view::update);
        assertFalse(onFx(() -> view.buttons.get(StationAction.REMOVE).isDisable()));

        answer = false;
        onFx(() -> view.buttons.get(StationAction.REMOVE).fire());
        assertEquals(1, asked.size());
        assertTrue(asked.getFirst().contains("doomed"), asked.getFirst());
        Thread.sleep(200);
        assertTrue(standIns.exists(local, "doomed"));

        answer = true;
        onFx(() -> view.buttons.get(StationAction.REMOVE).fire());
        settle(() -> !standIns.exists(local, "doomed"));
        assertFalse(rows().contains(row));
    }

    private void snapshot(Path file) throws Exception {
        WritableImage drawn = onFx(() -> {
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
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        assertTrue(javax.imageio.ImageIO.write(image, "png", file.toFile()));
        assertTrue(width > 800 && height > 500, width + " x " + height);
    }
}
