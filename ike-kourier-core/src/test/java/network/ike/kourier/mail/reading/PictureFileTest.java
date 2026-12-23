package network.ike.kourier.mail.reading;

import network.ike.kourier.mail.pictures.Png;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PictureFileTest {

    @Test
    void aPicturesFormatAndSizeAreReadFromItsFirstBytes() {
        assertEquals(Optional.of(new PictureFile("image/png", 320, 120)), PictureFile.of(Png.of(320, 120, 0)));
        // A GIF says its size in its seventh to tenth bytes, low byte first.
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 0x2C, 0x01, 0x64, 0x00, 0, 0, 0};
        assertEquals(Optional.of(new PictureFile("image/gif", 300, 100)), PictureFile.of(gif));
        // A JPEG says it in its first frame segment, after the segments that come before.
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 4, 1, 2,
                (byte) 0xFF, (byte) 0xC0, 0, 17, 8, 0x01, 0x2C, 0x02, 0x58, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1};
        assertEquals(Optional.of(new PictureFile("image/jpeg", 600, 300)), PictureFile.of(jpeg));
    }

    @Test
    void whatIsNotOneOfTheThreeFormatsIsNoPicture() {
        assertEquals(Optional.empty(), PictureFile.of(new byte[0]));
        assertEquals(Optional.empty(), PictureFile.of("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(
                StandardCharsets.UTF_8)));
        assertEquals(Optional.empty(), PictureFile.of("<html>".getBytes(StandardCharsets.UTF_8)));
        assertEquals(Optional.empty(), PictureFile.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9}));
        assertEquals(Optional.empty(), PictureFile.of(new byte[300]));
    }

    @Test
    void aSpeckAndAGiantAreKnownBySizeAlone() {
        assertTrue(PictureFile.of(Png.of(1, 1, 0)).orElseThrow().speck());
        assertTrue(PictureFile.of(Png.of(2, 2, 0)).orElseThrow().speck());
        assertFalse(PictureFile.of(Png.of(3, 1, 0)).orElseThrow().speck());
        assertTrue(new PictureFile("image/png", 4000, 3000).drawable());
        assertFalse(new PictureFile("image/png", 60_000, 10).drawable());
        assertFalse(new PictureFile("image/png", 10_000, 10_000).drawable());
    }
}
