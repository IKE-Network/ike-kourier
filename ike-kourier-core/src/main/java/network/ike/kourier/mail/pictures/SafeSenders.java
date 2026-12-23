package network.ike.kourier.mail.pictures;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The senders a station's owner has named as safe: for a message that proves it is from one of
 * them, the station fetches the pictures without being asked. An entry is a mail address, or
 * {@code @} and a domain for every address of that domain.
 *
 * <p>The list is a text file in the station's home, an entry to a line, which a person may also
 * edit. A name on the list says nothing by itself: the From line of a message is whatever its
 * sender wrote, so the list counts only for a message whose sender is proven.
 */
public final class SafeSenders {

    private static final Pattern ADDRESS = Pattern.compile("[^@\\s<>,;\"'()]+@[a-z0-9-]+(?:\\.[a-z0-9-]+)+");
    private static final Pattern DOMAIN = Pattern.compile("@[a-z0-9-]+(?:\\.[a-z0-9-]+)+");

    private final TreeSet<String> entries = new TreeSet<>();

    private SafeSenders() {
    }

    /**
     * Reads the list.
     *
     * @param file the list's file
     * @return the list; empty when there is no file
     */
    public static SafeSenders read(Path file) {
        SafeSenders senders = new SafeSenders();
        if (!Files.isRegularFile(file)) {
            return senders;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                entry(line).ifPresent(senders.entries::add);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The list of safe senders " + file + " could not be read.", e);
        }
        return senders;
    }

    /**
     * Writes the list.
     *
     * @param file the list's file
     */
    public void write(Path file) {
        try {
            Path fresh = file.resolveSibling(file.getFileName() + ".new");
            Files.write(fresh, entries, StandardCharsets.UTF_8);
            Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("The list of safe senders " + file + " could not be written.", e);
        }
    }

    /**
     * Whether a sender is on the list, by address or by domain.
     *
     * @param address the sender's mail address
     * @return whether the sender is safe
     */
    public boolean has(String address) {
        String lower = address.strip().toLowerCase(Locale.ROOT);
        int at = lower.lastIndexOf('@');
        return at > 0 && (entries.contains(lower) || entries.contains(lower.substring(at)));
    }

    /**
     * The entries.
     *
     * @return the entries, in order
     */
    public List<String> entries() {
        return List.copyOf(entries);
    }

    /**
     * Adds senders.
     *
     * @param words addresses, or {@code @} and a domain
     * @return the entries that were not on the list before
     */
    public List<String> add(Collection<String> words) {
        List<String> added = new ArrayList<>();
        for (String word : words) {
            Optional<String> entry = entry(word);
            if (entry.isPresent() && entries.add(entry.get())) {
                added.add(entry.get());
            }
        }
        return added;
    }

    /**
     * Removes senders.
     *
     * @param words addresses, or {@code @} and a domain
     * @return the entries that were on the list
     */
    public List<String> remove(Collection<String> words) {
        List<String> removed = new ArrayList<>();
        for (String word : words) {
            Optional<String> entry = entry(word);
            if (entry.isPresent() && entries.remove(entry.get())) {
                removed.add(entry.get());
            }
        }
        return removed;
    }

    /**
     * The words of a text that are entries: a text may be lines, or addresses with commas, spaces or
     * angle brackets between them, as an address book writes them out.
     *
     * @param text the text
     * @return the words that are a mail address or a domain entry
     */
    public static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        for (String word : text.split("[\\s,;<>\"']+")) {
            if (entry(word).isPresent()) {
                words.add(word);
            }
        }
        return words;
    }

    /**
     * A word as an entry.
     *
     * @param word a mail address, or {@code @} and a domain
     * @return the entry in lower case, or empty when the word is neither
     */
    public static Optional<String> entry(String word) {
        String lower = word.strip().toLowerCase(Locale.ROOT);
        return ADDRESS.matcher(lower).matches() || DOMAIN.matcher(lower).matches() ? Optional.of(lower)
                : Optional.empty();
    }
}
