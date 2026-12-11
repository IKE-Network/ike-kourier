package network.ike.kourier.curator.view;

import javafx.application.Platform;
import javafx.scene.image.Image;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kourier Curator's window carries its own icon at every size Windows and Linux choose from, each
 * drawn, not missing or empty: the K and the seal of a decision. Loaded headless with Monocle.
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
    void theWindowCarriesTheCuratorsIconAtEachSize() {
        List<Image> icons = CuratorApp.icons();

        assertEquals(List.of(16.0, 32.0, 48.0, 64.0, 128.0, 256.0), icons.stream().map(Image::getWidth).toList());
        for (Image icon : icons) {
            assertFalse(icon.isError());
            assertEquals(icon.getWidth(), icon.getHeight());
        }
        Image large = icons.getLast();
        // The K is Midnight (#282040); this point is on its stem.
        assertEquals(0xFF282040, large.getPixelReader().getArgb(71, 116));
        // The seal is Midnight too, and the check on it white; these points are on the seal below
        // the check, and at the check's lowest corner.
        assertEquals(0xFF282040, large.getPixelReader().getArgb(185, 210));
        int check = large.getPixelReader().getArgb(173, 192);
        assertTrue((check & 0xFF) > 0xF0 && (check >> 8 & 0xFF) > 0xF0 && (check >> 16 & 0xFF) > 0xF0,
                Integer.toHexString(check));
    }
}
