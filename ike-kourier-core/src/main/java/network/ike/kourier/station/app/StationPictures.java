package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierView;
import network.ike.kourier.Commit;
import network.ike.kourier.curator.CuratorDesk;
import network.ike.kourier.curator.WaitingKourier;
import network.ike.kourier.mail.pictures.PictureFetcher;
import network.ike.kourier.mail.pictures.PictureStore;
import network.ike.kourier.mail.pictures.SafeSenders;
import network.ike.kourier.mail.pictures.SenderProof;
import network.ike.kourier.mail.reading.MailReading;
import network.ike.kourier.mail.reading.Picture;
import network.ike.kourier.mail.reading.PictureFile;
import network.ike.kourier.runner.CuratorHold;
import network.ike.kourier.runner.PassReport;
import network.ike.kourier.station.file.FileKourierStation;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The pictures of the messages that wait for a station's curator: what the curator's view is given
 * of them, and when the station asks a server for one.
 *
 * <p>A picture a message carries is given always. A picture on a server is asked for in two cases
 * only. The station asks when the message arrives, if the owner named its sender as safe and the
 * owner's mail service proved that the message is from that sender. And it asks when the person
 * reading the message says to load its pictures. Each picture is asked for once; what came back is
 * kept until the kourier no longer waits.
 */
final class StationPictures {

    /** The most pictures of one message that are asked for. */
    static final int MOST_ASKED = 30;

    /** The most bytes of fetched pictures kept for one message. */
    static final long MOST_BYTES = 20_000_000L;

    private static final Duration WITHIN = Duration.ofSeconds(30);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int LEARN_FROM_AT_LEAST = 3;

    private StationPictures() {
    }

    /**
     * What is known of a message's sender.
     *
     * @param address the mail address the From line names; the empty string when it names none or several
     * @param proven  whether the owner's mail service proved that the message is from that address
     * @param safe    whether the owner named the address, or its domain, as safe
     */
    record Sender(String address, boolean proven, boolean safe) {
    }

    /**
     * The pictures of a waiting kourier's message, as JSON for the curator's view.
     *
     * @param home     the station's home
     * @param kourier  the kourier
     * @param load     whether the person asked for the pictures on servers to be fetched now
     * @param fetchers makes the fetcher, when one is needed
     * @return the answer
     */
    static String answer(StationHome home, UUID kourier, boolean load, Supplier<PictureFetcher> fetchers) {
        FileKourierStation station = StationInspection.open(home);
        CuratorDesk desk = StationCurator.desk(home);
        WaitingKourier waiting = desk.waiting(kourier).orElseThrow(
                () -> new KourierException("The kourier " + kourier + " is not waiting for the curator."));
        MailReading reading = waiting.reading();
        PictureStore store = new PictureStore(home.pictures());
        List<Picture> remote = reading.pictures(Picture.Source.REMOTE);
        if (load && !remote.isEmpty() && !store.has(kourier)) {
            try (PictureFetcher fetcher = fetchers.get()) {
                fetch(store, kourier, remote, fetcher);
            }
        }
        Sender sender = sender(home, station, waiting);
        Map<String, PictureStore.Kept> kept = store.record(kourier);

        ObjectNode root = JSON.createObjectNode();
        root.put("kourier", kourier.toString());
        ObjectNode from = root.putObject("sender");
        from.put("address", sender.address());
        from.put("proven", sender.proven());
        from.put("safe", sender.safe());
        root.put("remote", remote.isEmpty() ? "none" : store.has(kourier) ? "loaded" : "not-loaded");
        int trackers = reading.pictures(Picture.Source.TRACKING).size();
        ArrayNode pictures = root.putArray("pictures");
        for (Picture picture : reading.pictures()) {
            if (picture.source() == Picture.Source.INSIDE) {
                ObjectNode one = pictures.addObject();
                one.put("id", picture.id());
                one.put("source", "inside");
                one.put("state", "shown");
                PictureFile file = PictureFile.of(picture.bytes()).orElseThrow();
                shown(one, file.type(), file.width(), file.height(), picture.bytes());
            } else if (picture.source() == Picture.Source.REMOTE) {
                ObjectNode one = pictures.addObject();
                one.put("id", picture.id());
                one.put("source", "remote");
                PictureStore.Kept was = kept.get(picture.id());
                Optional<byte[]> bytes = was != null && was.state() == PictureStore.State.SHOWN
                        ? store.bytes(kourier, picture.id()) : Optional.empty();
                if (was == null) {
                    one.put("state", "not-loaded");
                } else if (was.state() == PictureStore.State.TRACKING) {
                    one.put("state", "tracking");
                    trackers++;
                } else if (bytes.isPresent()) {
                    one.put("state", "shown");
                    shown(one, was.type(), was.width(), was.height(), bytes.get());
                } else {
                    one.put("state", "failed");
                    one.put("why", was.why().isEmpty() ? "it is no longer kept" : was.why());
                }
            }
        }
        root.put("trackers", trackers);
        return JSON.writeValueAsString(root);
    }

    private static void shown(ObjectNode one, String type, int width, int height, byte[] bytes) {
        one.put("type", type);
        one.put("width", width);
        one.put("height", height);
        one.put("data", Base64.getEncoder().encodeToString(bytes));
    }

    /**
     * Asks for the pictures of one message and keeps what comes back. An address a message names
     * more than once is asked once.
     */
    private static void fetch(PictureStore store, UUID kourier, List<Picture> remote, PictureFetcher fetcher) {
        Map<String, String> firstByAddress = new LinkedHashMap<>();
        for (Picture picture : remote) {
            if (firstByAddress.size() < MOST_ASKED) {
                firstByAddress.putIfAbsent(picture.address(), picture.id());
            }
        }
        Map<String, String> asked = new LinkedHashMap<>();
        for (Map.Entry<String, String> one : firstByAddress.entrySet()) {
            asked.put(one.getValue(), one.getKey());
        }
        Map<String, PictureFetcher.Result> answers = fetcher.fetchAll(asked, WITHIN);
        Map<String, PictureFetcher.Result> results = new LinkedHashMap<>();
        long bytes = 0;
        for (Picture picture : remote) {
            String first = firstByAddress.get(picture.address());
            PictureFetcher.Result result = first == null ? new PictureFetcher.NotFetched("the message has too many pictures")
                    : answers.get(first);
            if (result instanceof PictureFetcher.Fetched fetched && !fetched.file().speck()) {
                bytes += fetched.bytes().length;
                if (bytes > MOST_BYTES) {
                    result = new PictureFetcher.NotFetched("the message's pictures are too large together");
                }
            }
            results.put(picture.id(), result);
        }
        store.keep(kourier, results);
    }

    /** What is known of the sender of a waiting message. */
    private static Sender sender(StationHome home, FileKourierStation station, WaitingKourier waiting) {
        MailReading reading = waiting.reading();
        String address = reading.from().size() == 1 ? reading.from().getFirst().address() : "";
        if (address.isEmpty()) {
            return new Sender("", false, false);
        }
        boolean safe = SafeSenders.read(home.safeSenders()).has(address)
                || SafeSenders.read(home.contactSenders()).has(address);
        Optional<String> signer = signer(home, station);
        boolean proven = signer.isPresent()
                && SenderProof.proven(waiting.authenticationResults(), signer.get(), address);
        return new Sender(address, proven, safe);
    }

    /**
     * The name the owner's mail service writes its findings under. It is read from the station's
     * home; when it is not there, it is learned from the messages the station has: the name the
     * topmost findings of nearly all of them are under. Until then no sender is proven.
     *
     * @param home    the station's home
     * @param station the station's kouriers
     * @return the name, or empty when it is not yet known
     */
    static Optional<String> signer(StationHome home, FileKourierStation station) {
        Path file = home.mailSigner();
        try {
            if (Files.isRegularFile(file)) {
                String name = Files.readString(file, StandardCharsets.UTF_8).strip();
                return name.isEmpty() ? Optional.empty() : Optional.of(name);
            }
            Map<String, Integer> counts = new HashMap<>();
            int counted = 0;
            for (UUID kourier : station.kouriers()) {
                Optional<List<Commit>> commits = station.commits(kourier);
                if (commits.isEmpty()) {
                    continue;
                }
                List<KourierView.Entry> messages = KourierView.of(KourierFile.order(commits.get()))
                        .latest(KourierPattern.MAIL_MESSAGE);
                if (messages.isEmpty()) {
                    continue;
                }
                Optional<String> name = SenderProof.signer(messages.getFirst()
                        .field(KourierPattern.MAIL_MESSAGE, "Authentication results").getStringValue());
                if (name.isPresent()) {
                    counts.merge(name.get(), 1, Integer::sum);
                    counted++;
                }
                if (counted >= 400) {
                    break;
                }
            }
            for (Map.Entry<String, Integer> one : counts.entrySet()) {
                if (counted >= LEARN_FROM_AT_LEAST && one.getValue() * 5 >= counted * 4) {
                    Files.writeString(file, one.getKey() + "\n", StandardCharsets.UTF_8);
                    return Optional.of(one.getKey());
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("The mail service's name could not be read or kept in " + file + ".", e);
        }
    }

    /**
     * The safe-senders command: shows the list, adds to it, takes from it, or takes the address
     * book's addresses.
     *
     * @param home      the station's home
     * @param words     {@code add}, {@code remove} or {@code contacts} and the senders, or nothing to show the list
     * @param input     gives the senders, when the words name none
     * @param osascript the program that asks the address book, or null for the system's
     * @return what to tell the person
     */
    static String senders(StationHome home, List<String> words, Supplier<String> input, String osascript) {
        SafeSenders named = SafeSenders.read(home.safeSenders());
        SafeSenders contacts = SafeSenders.read(home.contactSenders());
        if (words.isEmpty()) {
            StringBuilder said = new StringBuilder();
            for (String entry : named.entries()) {
                said.append(entry).append('\n');
            }
            said.append(count(named.entries().size())).append(" named as safe");
            if (!contacts.entries().isEmpty()) {
                said.append(", and ").append(contacts.entries().size()).append(" taken from the address book");
            }
            return said.append('.').toString();
        }
        String verb = words.getFirst();
        List<String> senders = new ArrayList<>(words.subList(1, words.size()));
        switch (verb) {
            case "add", "remove" -> {
                if (senders.isEmpty()) {
                    senders.addAll(SafeSenders.words(input.get()));
                }
                for (String sender : senders) {
                    if (SafeSenders.entry(sender).isEmpty()) {
                        throw new IllegalArgumentException("\"" + sender
                                + "\" is not a mail address, or @ and a domain.");
                    }
                }
                if (senders.isEmpty()) {
                    throw new IllegalArgumentException(verb + " needs a mail address, or @ and a domain.");
                }
                List<String> changed = verb.equals("add") ? named.add(senders) : named.remove(senders);
                named.write(home.safeSenders());
                String how = verb.equals("add") ? " added to the safe senders" : " taken from the safe senders";
                return changed.isEmpty() ? "Nothing changed: the list " + (verb.equals("add") ? "has" : "does not have")
                        + " " + (senders.size() == 1 ? "that sender." : "those senders.")
                        : count(changed.size()) + how + ".";
            }
            case "contacts" -> {
                if (!senders.isEmpty()) {
                    throw new IllegalArgumentException("contacts takes nothing more.");
                }
                SafeSenders fresh = SafeSenders.read(home.contactSenders().resolveSibling("none"));
                fresh.add(SafeSenders.words(AddressBook.addresses(osascript)));
                fresh.write(home.contactSenders());
                return count(fresh.entries().size()) + " taken from the address book as safe, in place of any taken"
                        + " before.";
            }
            default -> throw new IllegalArgumentException(
                    "safe-senders takes add, remove or contacts, not " + verb + ".");
        }
    }

    private static String count(int senders) {
        return senders == 1 ? "1 sender" : senders + " senders";
    }

    /**
     * The fetching a running station does by itself: for each kourier that comes to wait for the
     * curator, the pictures of its message, when its sender is safe and proven; and the removal of
     * what was kept for a kourier that waits no longer.
     */
    static final class Arrival implements AutoCloseable {
        private final StationHome home;
        private final FileKourierStation station;
        private final Supplier<PictureFetcher> fetchers;
        private final PictureStore store;
        private final Set<UUID> changed = ConcurrentHashMap.newKeySet();
        private final Set<UUID> examined = new HashSet<>();
        private String lists;

        /**
         * Starts watching a station.
         *
         * @param home     the station's home
         * @param station  the station's kouriers
         * @param fetchers makes a fetcher, when one is needed
         */
        Arrival(StationHome home, FileKourierStation station, Supplier<PictureFetcher> fetchers) {
            this.home = home;
            this.station = station;
            this.fetchers = fetchers;
            this.store = new PictureStore(home.pictures());
            station.onChange(changed::add);
        }

        /**
         * Does what a pass left to do.
         *
         * @param report the pass
         * @return what failed, in words; empty when nothing did
         */
        List<String> after(PassReport report) {
            try {
                Set<UUID> candidates = new LinkedHashSet<>();
                String now = listsNow();
                if (!now.equals(lists)) {
                    // The lists changed, or this is the first pass: every kourier is looked at again.
                    lists = now;
                    examined.clear();
                    candidates.addAll(station.kouriers());
                    candidates.addAll(store.kouriers());
                }
                candidates.addAll(report.launched());
                for (PassReport.Contribution contribution : report.contributions()) {
                    candidates.add(contribution.kourier());
                }
                for (UUID kourier : List.copyOf(changed)) {
                    changed.remove(kourier);
                    candidates.add(kourier);
                }
                boolean anySafe = !SafeSenders.read(home.safeSenders()).entries().isEmpty()
                        || !SafeSenders.read(home.contactSenders()).entries().isEmpty();
                CuratorDesk desk = null;
                for (UUID kourier : candidates) {
                    Optional<List<Commit>> commits = station.commits(kourier);
                    boolean waits = commits.isPresent() && !station.isSetAside(kourier)
                            && CuratorHold.waitingOn(commits.get()).isPresent();
                    if (!waits) {
                        store.forget(kourier);
                        examined.remove(kourier);
                        continue;
                    }
                    if (!anySafe || store.has(kourier) || !examined.add(kourier)) {
                        continue;
                    }
                    if (desk == null) {
                        desk = StationCurator.desk(home);
                    }
                    Optional<WaitingKourier> waiting = desk.waiting(kourier);
                    if (waiting.isEmpty()) {
                        continue;
                    }
                    List<Picture> remote = waiting.get().reading().pictures(Picture.Source.REMOTE);
                    Sender sender = sender(home, station, waiting.get());
                    if (!remote.isEmpty() && sender.safe() && sender.proven()) {
                        try (PictureFetcher fetcher = fetchers.get()) {
                            fetch(store, kourier, remote, fetcher);
                        }
                    }
                }
                return List.of();
            } catch (RuntimeException e) {
                return List.of("PICTURES: " + e.getMessage());
            }
        }

        private String listsNow() {
            StringBuilder now = new StringBuilder();
            for (Path file : List.of(home.safeSenders(), home.contactSenders(), home.mailSigner())) {
                try {
                    now.append(Files.isRegularFile(file) ? Files.getLastModifiedTime(file) + " " + Files.size(file)
                            : "none").append(';');
                } catch (IOException e) {
                    now.append("unreadable;");
                }
            }
            return now.toString();
        }

        @Override
        public void close() {
            changed.clear();
        }
    }
}
