package network.ike.kourier.curator.view;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** JavaFX with no display, for the view's tests: everything that touches a control runs through here. */
final class Fx {

    private Fx() {
    }

    /** Starts JavaFX on a screen that exists only in memory; does nothing when it has started. */
    static void start() throws Exception {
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

    /** Runs work on the JavaFX thread and gives what it returns. */
    static <T> T on(Callable<T> work) throws Exception {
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

    /** Runs work on the JavaFX thread. */
    static void run(Runnable work) throws Exception {
        on(() -> {
            work.run();
            return null;
        });
    }

    /** Waits until something is so, looking on the JavaFX thread. */
    static void await(String what, BooleanSupplier condition) throws Exception {
        Instant until = Instant.now().plus(Duration.ofSeconds(30));
        while (!on(condition::getAsBoolean)) {
            if (Instant.now().isAfter(until)) {
                throw new AssertionError("Timed out waiting for " + what);
            }
            Thread.sleep(50);
        }
    }

    /** Lets the JavaFX thread finish the layout passes that are due. */
    static void settle() throws Exception {
        for (int pulse = 0; pulse < 6; pulse++) {
            CompletableFuture<Void> done = new CompletableFuture<>();
            Platform.runLater(() -> Platform.requestNextPulse());
            Thread.sleep(40);
            Platform.runLater(() -> done.complete(null));
            done.get(30, TimeUnit.SECONDS);
        }
    }

    /** Draws a scene as it stands into a PNG, for a person to look at. */
    static void snapshot(Scene scene, Path file) throws Exception {
        WritableImage drawn = on(() -> {
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            return scene.snapshot(null);
        });
        int width = (int) drawn.getWidth();
        int height = (int) drawn.getHeight();
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, drawn.getPixelReader().getArgb(x, y));
            }
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        assertTrue(javax.imageio.ImageIO.write(image, "png", file.toFile()));
    }
}
