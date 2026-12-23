package network.ike.kourier.mail.pictures;

import network.ike.kourier.mail.reading.PictureFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PictureStoreTest {

    @TempDir
    Path folder;

    @Test
    void whatWasFetchedIsKeptUntilItIsForgotten() {
        PictureStore store = new PictureStore(folder.resolve("pictures"));
        UUID kourier = UUID.randomUUID();
        byte[] chart = Png.of(320, 120, 0x336699);
        byte[] speck = Png.of(1, 1, 0xFFFFFF);
        assertFalse(store.has(kourier));
        assertEquals(Map.of(), store.record(kourier));
        assertEquals(List.of(), store.kouriers());

        Map<String, PictureFetcher.Result> results = new LinkedHashMap<>();
        results.put("p1", new PictureFetcher.Fetched(chart, PictureFile.of(chart).orElseThrow()));
        results.put("p2", new PictureFetcher.Fetched(speck, PictureFile.of(speck).orElseThrow()));
        results.put("p3", new PictureFetcher.NotFetched("its server answered 404"));
        store.keep(kourier, results);

        assertTrue(store.has(kourier));
        Map<String, PictureStore.Kept> kept = store.record(kourier);
        assertEquals(new PictureStore.Kept(PictureStore.State.SHOWN, "image/png", 320, 120, ""), kept.get("p1"));
        // A speck is known for what it is, and its file is not kept.
        assertEquals(PictureStore.State.TRACKING, kept.get("p2").state());
        assertEquals(new PictureStore.Kept(PictureStore.State.FAILED, "", 0, 0, "its server answered 404"),
                kept.get("p3"));
        assertArrayEquals(chart, store.bytes(kourier, "p1").orElseThrow());
        assertEquals(Optional.empty(), store.bytes(kourier, "p2"));
        assertEquals(Optional.empty(), store.bytes(kourier, "../p1"));
        assertEquals(List.of(kourier), store.kouriers());

        store.forget(kourier);

        assertFalse(store.has(kourier));
        assertFalse(Files.exists(folder.resolve("pictures").resolve(kourier.toString())));
    }
}
