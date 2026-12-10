package network.ike.kourier.replay;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.ContentCrypto;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.StationKey;
import network.ike.kourier.api.Station;
import network.ike.kourier.golden.GoldenKouriers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stations that write the golden bundles again from the commits they are shown, signing with the
 * golden test keys. Each is a pure function of the commits it reads and of the values it was
 * made with, so a variant made with one other value changes one field of one commit.
 */
final class ReplayStations {

    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    private static final UUID ASSERT = KourierTerm.ASSERT_MOVE.id();
    private static final UUID CONCEDE = KourierTerm.CONCEDE_MOVE.id();
    private static final UUID CHOOSE = KourierTerm.CHOOSE_DISPOSITION.id();
    private static final UUID SELECTION = KourierTerm.CONCEPT_SELECTION.id();
    private static final UUID NO_GROUND = KourierTerm.GROUND_NOT_APPLICABLE.id();
    private static final UUID CIPHER = KourierTerm.AES_256_GCM_CIPHER.id();
    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;

    private ReplayStations() {
    }

    /**
     * The four stations that reproduce the golden kourier after its launch commit.
     *
     * @return the scoring station, the language station, the kernel and the curator
     */
    static List<Station> reproducing() {
        return List.of(new Scoring(0.41f), new Language(GoldenKouriers.GROUNDS), new Kernel(),
                new Curator(KourierTerm.REPLY_NEEDED.id(), Instant.parse("2026-12-07T16:05:00Z")));
    }

    private static long after(List<Commit> heads) {
        long latest = Long.MIN_VALUE;
        for (Commit head : heads) {
            latest = Math.max(latest, head.time());
        }
        return latest + 1;
    }

    private static List<UUID> ids(List<Commit> commits) {
        List<UUID> ids = new ArrayList<>();
        for (Commit commit : commits) {
            ids.add(commit.id());
        }
        return ids;
    }

    private static UUID concept(KourierView.Entry entry, String meaningName) {
        return Ids.uuid(entry.field(RECOMMENDATION, meaningName).getPublicId());
    }

    /** Recommends archiving the message, with a calibrated probability. */
    static final class Scoring implements Station {

        private final StationKey key = GoldenKouriers.key("Golden scoring station");
        private final float score;

        /**
         * Creates the scoring station.
         *
         * @param score the calibrated probability it gives its recommendation
         */
        Scoring(float score) {
            this.score = score;
        }

        /**
         * The golden scoring station's identity.
         *
         * @return the station concept's UUID
         */
        @Override
        public UUID station() {
            return key.station();
        }

        /**
         * Writes an Assert recommendation to archive the message, and its score, after the heads
         * it reads.
         *
         * @param commits the kourier's commits, in canonical order
         * @return the station's signed commit
         */
        @Override
        public Optional<Commit> contribute(List<Commit> commits) {
            List<Commit> heads = KourierFile.heads(commits);
            UUID kourier = heads.getFirst().kourier();
            UUID archive = KourierTerm.ARCHIVE_MAIL.id();
            UUID kind = KourierTerm.CALIBRATED_PROBABILITY.id();
            UUID recommendation = MailKourier.recommendationId(kourier, station(), kourier, ASSERT, CHOOSE, archive);
            return Optional.of(new CommitBuilder(kourier, station(), MODULE, after(heads), heads)
                    .semantic(recommendation, RECOMMENDATION, kourier,
                            ASSERT, CHOOSE, SELECTION, archive, NO_GROUND, CIPHER, new byte[0],
                            ids(heads), List.of())
                    .semantic(MailKourier.scoreId(recommendation, station(), kind),
                            KourierPattern.RECOMMENDATION_SCORE, recommendation, kind, score, 0L)
                    .seal(key));
        }
    }

    /** Reads the message and recommends that it needs a reply, with encrypted grounds. */
    static final class Language implements Station {

        private final StationKey key = GoldenKouriers.key("Golden language station");
        private final String grounds;

        /**
         * Creates the language station.
         *
         * @param grounds the reason it gives, before encryption
         */
        Language(String grounds) {
            this.grounds = grounds;
        }

        /**
         * The golden language station's identity.
         *
         * @return the station concept's UUID
         */
        @Override
        public UUID station() {
            return key.station();
        }

        /**
         * Opens the message with the station's grant and writes an Assert recommendation that a
         * reply is needed, its grounds encrypted under the kourier's content key.
         *
         * @param commits the kourier's commits, in canonical order
         * @return the station's signed commit
         * @throws KourierException if the commits hold no grant to this station or the message
         *                          does not match its digest
         */
        @Override
        public Optional<Commit> contribute(List<Commit> commits) {
            List<Commit> heads = KourierFile.heads(commits);
            UUID kourier = heads.getFirst().kourier();
            UUID reply = KourierTerm.REPLY_NEEDED.id();
            if (MailKourier.messageContent(commits, key).length == 0) {
                return Optional.empty();
            }
            UUID recommendation = MailKourier.recommendationId(kourier, station(), kourier, ASSERT, CHOOSE, reply);
            byte[] contentKey = MailKourier.contentKey(commits, key);
            return Optional.of(new CommitBuilder(kourier, station(), MODULE, after(heads), heads)
                    .semantic(recommendation, RECOMMENDATION, kourier,
                            ASSERT, CHOOSE, SELECTION, reply, NO_GROUND, CIPHER,
                            ContentCrypto.encryptText(contentKey, kourier, recommendation, grounds),
                            ids(heads), List.of())
                    .seal(key));
        }
    }

    /** Closes rounds: surfaces to the curator, and settles once a head holds a concession. */
    static final class Kernel implements Station {

        private final StationKey key = GoldenKouriers.key("Golden kernel");

        private final long late;

        /**
         * Creates the kernel.
         */
        Kernel() {
            this(0L);
        }

        /**
         * Creates a kernel that writes the same records later than the golden kernel does.
         *
         * @param late the milliseconds added to each commit's STAMP time
         */
        Kernel(long late) {
            this.late = late;
        }

        /**
         * The golden kernel's identity.
         *
         * @return the station concept's UUID
         */
        @Override
        public UUID station() {
            return key.station();
        }

        /**
         * Closes the round whose bundles are the heads. When a head holds a Concede move, the
         * close settles the thread on the conceded value, writes the disposition and satisfies
         * the request. Otherwise it surfaces to the curator.
         *
         * @param commits the kourier's commits, in canonical order
         * @return the kernel's signed Round close commit
         */
        @Override
        public Optional<Commit> contribute(List<Commit> commits) {
            List<Commit> heads = KourierFile.heads(commits);
            UUID kourier = heads.getFirst().kourier();
            KourierView view = KourierView.of(commits);
            long round = view.latest(KourierPattern.ROUND_CLOSE).size() + 1L;
            List<UUID> bundles = ids(heads);
            CommitBuilder builder = new CommitBuilder(kourier, station(), MODULE, after(heads) + late, heads);
            KourierView.Entry concession = null;
            for (KourierView.Entry entry : view.latest(RECOMMENDATION)) {
                if (bundles.contains(entry.commit()) && CONCEDE.equals(concept(entry, "Dialog move"))) {
                    concession = entry;
                }
            }
            if (concession == null) {
                builder.semantic(MailKourier.roundCloseId(kourier, round), KourierPattern.ROUND_CLOSE, kourier,
                        round, bundles, List.of(), KourierTerm.SURFACE_TO_CURATOR.id());
                return Optional.of(builder.seal(key));
            }
            UUID chosen = concept(concession, "Recommended value");
            UUID request = MailKourier.requestId(kourier, TOPIC);
            UUID performance = MailKourier.performanceId(request);
            return Optional.of(builder
                    .semantic(MailKourier.roundCloseId(kourier, round), KourierPattern.ROUND_CLOSE, kourier,
                            round, bundles, List.of(), KourierTerm.SETTLE_THREAD.id())
                    .semantic(MailKourier.singleton(kourier, "disposition"), KourierPattern.KOURIER_DISPOSITION,
                            kourier, KourierTerm.THREAD_SETTLED.id(), chosen,
                            List.of(concession.referencedComponent(), concession.semantic()))
                    .semantic(request, KourierPattern.KOURIER_REQUEST, kourier,
                            TOPIC, MailKourier.requestTree(request, TOPIC), KourierTerm.REQUEST_SATISFIED.id(), "")
                    .semantic(performance, KourierPattern.KOURIER_PERFORMANCE, request,
                            MailKourier.performanceTree(performance, TOPIC, chosen))
                    .seal(key));
        }
    }

    /** Ratifies the recommendation of one disposition, at the time the owner decided. */
    static final class Curator implements Station {

        private final StationKey key = GoldenKouriers.key("Golden curator");
        private final UUID chosen;
        private final Instant decided;

        /**
         * Creates the curator station.
         *
         * @param chosen  the disposition the owner chose
         * @param decided when the owner chose it, an outside event with its own time
         */
        Curator(UUID chosen, Instant decided) {
            this.chosen = chosen;
            this.decided = decided;
        }

        /**
         * The golden curator's identity.
         *
         * @return the station concept's UUID
         */
        @Override
        public UUID station() {
            return key.station();
        }

        /**
         * Writes a Concede move on the Assert recommendation of the chosen disposition.
         *
         * @param commits the kourier's commits, in canonical order
         * @return the curator's signed commit, or empty when no station recommended the chosen
         *         disposition
         */
        @Override
        public Optional<Commit> contribute(List<Commit> commits) {
            List<Commit> heads = KourierFile.heads(commits);
            UUID kourier = heads.getFirst().kourier();
            for (KourierView.Entry entry : KourierView.of(commits).latest(RECOMMENDATION)) {
                if (ASSERT.equals(concept(entry, "Dialog move")) && chosen.equals(concept(entry, "Recommended value"))) {
                    UUID ratification = MailKourier.recommendationId(kourier, station(), entry.semantic(), CONCEDE,
                            CHOOSE, chosen);
                    return Optional.of(new CommitBuilder(kourier, station(), MODULE, decided.toEpochMilli(), heads)
                            .semantic(ratification, RECOMMENDATION, entry.semantic(),
                                    CONCEDE, CHOOSE, SELECTION, chosen, NO_GROUND, CIPHER, new byte[0],
                                    ids(heads), List.of())
                            .seal(key));
                }
            }
            return Optional.empty();
        }
    }

    /** Passes every call to another station and keeps what that station was shown. */
    static final class Recording implements Station {

        private final Station station;
        private final List<List<Commit>> shown = new ArrayList<>();

        /**
         * Wraps a station.
         *
         * @param station the station that does the work
         */
        Recording(Station station) {
            this.station = station;
        }

        /**
         * The wrapped station's identity.
         *
         * @return the station concept's UUID
         */
        @Override
        public UUID station() {
            return station.station();
        }

        /**
         * Keeps the commits shown, then asks the wrapped station.
         *
         * @param commits the kourier's commits, in canonical order
         * @return what the wrapped station returns
         */
        @Override
        public Optional<Commit> contribute(List<Commit> commits) {
            shown.add(List.copyOf(commits));
            return station.contribute(commits);
        }

        /**
         * What the station was shown, one list of commits for each call, in call order.
         *
         * @return the commits of each call
         */
        List<List<Commit>> shown() {
            return shown;
        }
    }
}
