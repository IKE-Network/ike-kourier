package network.ike.kourier.station.app;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.curator.CuratorDesk;
import network.ike.kourier.curator.Decision;
import network.ike.kourier.curator.Suggestion;
import network.ike.kourier.curator.WaitingKourier;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.transport.FileKourierTransport;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The curator's verbs of the station command: the kouriers that wait for the station's curator
 * service, and a person's decision about one of them.
 *
 * <p>A decision is signed here, with the curator's key from the station's vault, so the key never
 * leaves the machine. It reaches the station through the station's delivery folder, the way a
 * kourier from another station does, and the running station takes it up on its next pass.
 */
public final class StationCurator {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private StationCurator() {
    }

    /**
     * The kouriers that wait for the station's curator, as JSON: the station, its curator service,
     * the dispositions a person may choose, and each waiting kourier with its message opened. The
     * message is given twice: as {@code text}, the headers and plain text the services read, and as
     * {@code message}, the reading a view draws for a person.
     *
     * @param home the station's home
     * @return the JSON text
     * @throws KourierException if the station has no curator service
     */
    public static String waiting(StationHome home) {
        CuratorDesk desk = desk(home);
        ObjectNode root = JSON.createObjectNode();
        root.put("station", home.name());
        root.put("curator", curator(home).toString());
        ArrayNode dispositions = root.putArray("dispositions");
        for (KourierTerm term : CuratorDesk.DISPOSITIONS) {
            ObjectNode one = dispositions.addObject();
            one.put("key", key(term));
            one.put("name", term.termName());
            one.put("definition", term.definition());
        }
        ArrayNode kouriers = root.putArray("waiting");
        for (WaitingKourier waiting : desk.waiting()) {
            ObjectNode one = kouriers.addObject();
            one.put("kourier", waiting.kourier().toString());
            one.put("subject", waiting.subject());
            one.put("sender", waiting.sender());
            one.put("received", waiting.received().toString());
            one.put("text", waiting.text());
            one.put("truncated", waiting.truncated());
            ReadingJson.write(waiting.reading(), one.putObject("message"));
            one.put("round", waiting.round());
            one.put("commits", waiting.commits());
            ArrayNode suggestions = one.putArray("suggestions");
            for (Suggestion suggestion : waiting.suggestions()) {
                ObjectNode s = suggestions.addObject();
                s.put("recommendation", suggestion.recommendation().toString());
                s.put("service", suggestion.service().toString());
                s.put("serviceName", suggestion.serviceName());
                s.put("byCurator", suggestion.byCurator());
                s.put("disposition", key(suggestion.disposition()));
                s.put("dispositionName", suggestion.dispositionName());
                if (suggestion.probability().isPresent()) {
                    s.put("probability", suggestion.probability().getAsDouble());
                } else {
                    s.putNull("probability");
                }
                s.put("grounds", suggestion.grounds());
            }
        }
        return JSON.writeValueAsString(root);
    }

    /**
     * Records a person's decision about a waiting kourier: signs the curator's bundle and delivers
     * the kourier with it to the station.
     *
     * @param home    the station's home
     * @param kourier the kourier's UUID
     * @param words   {@code accept <recommendation>}, {@code choose <disposition>}, {@code dismiss},
     *                or {@code ask-again <recommendation>}
     * @param reason  the person's reason, for {@code ask-again}; ignored otherwise
     * @param now     the time of the decision
     * @return what was done, in a sentence
     * @throws KourierException         if the station has no curator service, does not hold the
     *                                  kourier, or the kourier is not waiting for the curator
     * @throws IllegalArgumentException if the words are not a decision
     */
    public static String decide(StationHome home, UUID kourier, List<String> words, String reason, Instant now) {
        Decision decision = decision(words, reason);
        CuratorDesk desk = desk(home);
        Commit commit = desk.decide(kourier, decision, now);
        List<Commit> commits = desk.withDecision(commit);
        try {
            new FileKourierTransport().deliver(
                    home.station().resolve(FileKourierStation.DELIVERY_FOLDER).toString(), kourier,
                    KourierFile.heads(commits).getLast().hash(), KourierFile.bytes(commits));
        } catch (IOException e) {
            throw new UncheckedIOException("The decision could not be delivered to station " + home.name() + ".", e);
        }
        return "The curator's decision on " + kourier + " (" + words.getFirst() + ") was delivered to station "
                + home.name() + ". The station takes it up on its next pass.";
    }

    /**
     * Reads a decision from the command's words.
     *
     * @param words  the words after the kourier
     * @param reason the reason, for {@code ask-again}
     * @return the decision
     * @throws IllegalArgumentException if the words are not a decision
     */
    static Decision decision(List<String> words, String reason) {
        if (words.isEmpty()) {
            throw new IllegalArgumentException("A decision is accept, choose, dismiss or ask-again.");
        }
        String verb = words.getFirst();
        return switch (verb) {
            case "accept" -> new Decision.Accept(UUID.fromString(one(words, verb)));
            case "choose" -> new Decision.Choose(disposition(one(words, verb)));
            case "dismiss" -> {
                if (words.size() != 1) {
                    throw new IllegalArgumentException("dismiss takes nothing more.");
                }
                yield new Decision.Dismiss();
            }
            case "ask-again" -> {
                if (reason == null || reason.isBlank()) {
                    throw new IllegalArgumentException("ask-again needs a reason, given on standard input.");
                }
                yield new Decision.AskAgain(UUID.fromString(one(words, verb)), reason.strip());
            }
            default -> throw new IllegalArgumentException(
                    "No decision is called " + verb + ". There are: accept, choose, dismiss, ask-again.");
        };
    }

    /**
     * The word a person types for a disposition: its name in lower case, with hyphens.
     *
     * @param term the disposition
     * @return such as {@code reply-needed}
     */
    static String key(KourierTerm term) {
        return term.termName().toLowerCase(Locale.ROOT).replace(' ', '-');
    }

    private static String key(UUID disposition) {
        for (KourierTerm term : KourierTerm.values()) {
            if (term.id().equals(disposition)) {
                return key(term);
            }
        }
        return disposition.toString();
    }

    private static UUID disposition(String word) {
        for (KourierTerm term : CuratorDesk.DISPOSITIONS) {
            if (key(term).equals(word)) {
                return term.id();
            }
        }
        throw new IllegalArgumentException("No disposition a person may choose is called " + word + ".");
    }

    private static String one(List<String> words, String verb) {
        if (words.size() != 2) {
            throw new IllegalArgumentException(verb + " takes one word more.");
        }
        return words.get(1);
    }

    static UUID curator(StationHome home) {
        UUID curator = StationSettings.read(home.settings()).services().get(ServiceKind.CURATOR);
        if (curator == null) {
            throw new KourierException("Station " + home.name() + " has no curator service.");
        }
        return curator;
    }

    static CuratorDesk desk(StationHome home) {
        ServiceKey key = new FileKeyVault(home.keys()).serviceKey(curator(home));
        return new CuratorDesk(StationInspection.open(home), key, StationInspection.serviceNames(home));
    }
}
