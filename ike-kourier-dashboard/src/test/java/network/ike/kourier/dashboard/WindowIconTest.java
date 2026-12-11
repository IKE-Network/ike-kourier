package network.ike.kourier.dashboard;

import javafx.application.Platform;
import javafx.scene.image.Image;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The window carries the Kourier Dashboard's icon at every size Windows and Linux choose from, each
 * drawn, not missing or empty. Loaded headless with Monocle.
 */
class WindowIconTest {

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

    @Test
    void theWindowCarriesTheIconAtEachSize() {
        List<Image> icons = KourierDashboardApp.icons();

        assertEquals(List.of(16.0, 32.0, 48.0, 64.0, 128.0, 256.0), icons.stream().map(Image::getWidth).toList());
        for (Image icon : icons) {
            assertFalse(icon.isError());
            assertEquals(icon.getWidth(), icon.getHeight());
        }
        // The K is Midnight (#282040), the brand's deep Horizon shade; this point is on its stem.
        Image large = icons.getLast();
        assertEquals(0xFF282040, large.getPixelReader().getArgb(118, 128));
        // The tile is not Midnight: that is the IKE Dashboard's, and the two must tell apart.
        int tile = large.getPixelReader().getArgb(128, 30);
        assertFalse(tile == 0xFF282040);
        assertEquals(0xFF, tile >>> 24);
    }
}
