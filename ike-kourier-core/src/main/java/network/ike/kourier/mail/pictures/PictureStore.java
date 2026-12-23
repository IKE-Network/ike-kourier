package network.ike.kourier.mail.pictures;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What a station fetched of the pictures of the kouriers that wait for its curator: one folder for
 * each kourier, with a file for each picture that is shown and one record of what asking for each
 * gave. A picture is asked for once; the record is what says it was.
 */
public final class PictureStore {

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9]{0,15}");
    private static final String RECORD = "fetched.txt";

    /**
     * What asking for one picture gave.
     *
     * @param state  what became of it
     * @param type   the format of a picture that is shown; the empty string otherwise
     * @param width  the width in pixels of a picture that is shown; zero otherwise
     * @param height the height in pixels of a picture that is shown; zero otherwise
     * @param why    why a picture was not fetched; the empty string otherwise
     */
    public record Kept(State state, String type, int width, int height, String why) {
    }

    /** What became of a picture that was asked for. */
    public enum State {
        /** It is a picture, and its file is kept. */
        SHOWN,
        /** It turned out to be a speck: it was there to report the reading, and is not kept. */
        TRACKING,
        /** It was not fetched. */
        FAILED
    }

    private final Path folder;

    /**
     * A store in a folder.
     *
     * @param folder the folder, which is made when a picture is first kept
     */
    public PictureStore(Path folder) {
        this.folder = folder;
    }

    /**
     * Whether a kourier's pictures were asked for.
     *
     * @param kourier the kourier
     * @return whether there is a record for it
     */
    public boolean has(UUID kourier) {
        return Files.isRegularFile(folder.resolve(kourier.toString()).resolve(RECORD));
    }

    /**
     * What asking for a kourier's pictures gave.
     *
     * @param kourier the kourier
     * @return what each picture gave, by the picture's name; empty when none was asked for
     */
    public Map<String, Kept> record(UUID kourier) {
        Path record = folder.resolve(kourier.toString()).resolve(RECORD);
        Map<String, Kept> kept = new LinkedHashMap<>();
        if (!Files.isRegularFile(record)) {
            return kept;
        }
        try {
            for (String line : Files.readAllLines(record, StandardCharsets.UTF_8)) {
                String[] words = line.split(" ", 5);
                if (words.length < 2 || !ID.matcher(words[0]).matches()) {
                    continue;
                }
                switch (words[1]) {
                    case "shown" -> {
                        if (words.length == 5) {
                            kept.put(words[0], new Kept(State.SHOWN, words[2], Integer.parseInt(words[3]),
                                    Integer.parseInt(words[4]), ""));
                        }
                    }
                    case "tracking" -> kept.put(words[0], new Kept(State.TRACKING, "", 0, 0, ""));
                    default -> kept.put(words[0], new Kept(State.FAILED, "", 0, 0,
                            line.substring(words[0].length() + words[1].length() + 1).strip()));
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new UncheckedIOException(new IOException("The record of fetched pictures " + record
                    + " could not be read: " + e.getMessage(), e));
        }
        return kept;
    }

    /**
     * The file of a picture that is shown.
     *
     * @param kourier the kourier
     * @param id      the picture's name
     * @return the file's bytes, or empty when no such picture is kept
     */
    public Optional<byte[]> bytes(UUID kourier, String id) {
        Path file = folder.resolve(kourier.toString()).resolve(id + ".picture");
        if (!ID.matcher(id).matches() || !Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new UncheckedIOException("The picture " + file + " could not be read.", e);
        }
    }

    /**
     * Keeps what asking for a kourier's pictures gave, in place of any earlier record.
     *
     * @param kourier the kourier
     * @param results what each picture gave, by the picture's name
     */
    public void keep(UUID kourier, Map<String, PictureFetcher.Result> results) {
        Path home = folder.resolve(kourier.toString());
        List<String> lines = new ArrayList<>();
        try {
            Files.createDirectories(home);
            for (Map.Entry<String, PictureFetcher.Result> one : results.entrySet()) {
                String id = one.getKey();
                if (!ID.matcher(id).matches()) {
                    continue;
                }
                switch (one.getValue()) {
                    case PictureFetcher.Fetched fetched when fetched.file().speck() -> lines.add(id + " tracking");
                    case PictureFetcher.Fetched fetched -> {
                        Files.write(home.resolve(id + ".picture"), fetched.bytes());
                        lines.add(id + " shown " + fetched.file().type() + " " + fetched.file().width() + " "
                                + fetched.file().height());
                    }
                    case PictureFetcher.NotFetched not -> lines.add(id + " failed " + not.why().replace('\n', ' '));
                }
            }
            Path fresh = home.resolve(RECORD + ".new");
            Files.write(fresh, lines, StandardCharsets.UTF_8);
            Files.move(fresh, home.resolve(RECORD), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("The fetched pictures of " + kourier + " could not be kept.", e);
        }
    }

    /**
     * Removes everything kept for a kourier.
     *
     * @param kourier the kourier
     */
    public void forget(UUID kourier) {
        Path home = folder.resolve(kourier.toString());
        if (!Files.isDirectory(home)) {
            return;
        }
        try (Stream<Path> files = Files.walk(home)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The fetched pictures of " + kourier + " could not be removed.", e);
        }
    }

    /**
     * The kouriers something is kept for.
     *
     * @return the kouriers
     */
    public List<UUID> kouriers() {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        List<UUID> kouriers = new ArrayList<>();
        try (Stream<Path> homes = Files.list(folder)) {
            for (Path home : homes.toList()) {
                try {
                    kouriers.add(UUID.fromString(home.getFileName().toString()));
                } catch (IllegalArgumentException e) {
                    // Not a kourier's folder.
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The folder of fetched pictures " + folder + " could not be read.", e);
        }
        return kouriers;
    }
}
