package network.ike.kourier.transport;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierFile;
import network.ike.kourier.golden.GoldenKouriers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * What the transport tests take from the golden kouriers: the settled kourier's committed bytes,
 * its UUID and the commit hash of its head.
 */
final class Golden {

    private Golden() {
    }

    /** The bytes of {@code golden/mail-settled.kourier.pb} as committed. */
    static byte[] settledBytes() throws IOException {
        return Files.readAllBytes(Path.of("golden", "mail-settled.kourier.pb"));
    }

    /** The kourier's UUID. */
    static UUID kourier() {
        return GoldenKouriers.settled().getFirst().kourier();
    }

    /** The commit hash of the last head of a set of commits. */
    static byte[] headHash(List<Commit> commits) {
        return KourierFile.heads(commits).getLast().hash();
    }

    /** The names in a folder, sorted, dot names included. */
    static List<String> names(Path folder) throws IOException {
        List<String> names = new ArrayList<>();
        try (Stream<Path> entries = Files.list(folder)) {
            entries.forEach(entry -> names.add(entry.getFileName().toString()));
        }
        names.sort(null);
        return names;
    }
}
