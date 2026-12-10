package network.ike.kourier;

import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.StampChronology;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.api.ServiceKeys;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A kourier as bytes: length-delimited {@code TinkarMsg} messages, commit after commit.
 *
 * <p>The byte stream is exactly the {@code Entities} entry of a format 2 Tinkar change set, so
 * the existing importer reads it. Each commit is a STAMP chronology, then the concept and
 * semantic chronologies written with that STAMP, then the commit's seal. Commits are written in
 * {@link #order(Collection) canonical order}, so one set of commits has one byte form.
 */
public final class KourierFile {

    private KourierFile() {
    }

    /**
     * Reads the commits of a kourier.
     *
     * @param in the kourier's bytes
     * @return the commits, in file order
     * @throws KourierException if the bytes are not whole commits
     */
    public static List<Commit> read(InputStream in) {
        List<Commit> commits = new ArrayList<>();
        StampChronology stamp = null;
        List<TinkarMsg> records = new ArrayList<>();
        try {
            TinkarMsg message;
            while ((message = TinkarMsg.parseDelimitedFrom(in)) != null) {
                switch (message.getValueCase()) {
                    case STAMP_CHRONOLOGY -> {
                        if (stamp != null) {
                            throw new KourierException("A commit ends with its seal.");
                        }
                        stamp = message.getStampChronology();
                    }
                    case CONCEPT_CHRONOLOGY, SEMANTIC_CHRONOLOGY -> {
                        if (stamp == null) {
                            throw new KourierException("A commit starts with its STAMP.");
                        }
                        if (isSeal(message)) {
                            commits.add(new Commit(stamp, records, message.getSemanticChronology()));
                            stamp = null;
                            records = new ArrayList<>();
                        } else {
                            records.add(message);
                        }
                    }
                    default -> throw new KourierException(
                            "A kourier file holds STAMPs, concepts and semantics, not " + message.getValueCase());
                }
            }
        } catch (IOException e) {
            throw new KourierException("The kourier file could not be read.", e);
        }
        if (stamp != null) {
            throw new KourierException("The kourier file ends inside a commit.");
        }
        return commits;
    }

    /**
     * Reads the commits of a kourier from bytes.
     *
     * @param bytes the kourier's bytes
     * @return the commits, in file order
     */
    public static List<Commit> read(byte[] bytes) {
        return read(new ByteArrayInputStream(bytes));
    }

    /**
     * Writes commits as a kourier file, in canonical order.
     *
     * @param commits the commits
     * @param out     where the bytes go
     */
    public static void write(Collection<Commit> commits, OutputStream out) {
        try {
            for (Commit commit : order(commits)) {
                for (TinkarMsg message : commit.messages()) {
                    message.writeDelimitedTo(out);
                }
            }
        } catch (IOException e) {
            throw new KourierException("The kourier file could not be written.", e);
        }
    }

    /**
     * The bytes of commits as a kourier file, in canonical order.
     *
     * @param commits the commits
     * @return the kourier's bytes
     */
    public static byte[] bytes(Collection<Commit> commits) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(commits, out);
        return out.toByteArray();
    }

    /**
     * Puts commits in canonical order: every commit after its prior commits, and among commits
     * that are ready together, the earlier STAMP time first and then the lesser STAMP UUID.
     * A commit that appears twice is kept once.
     *
     * @param commits the commits, in any order
     * @return the commits in canonical order
     * @throws KourierException if a prior commit is missing
     */
    public static List<Commit> order(Collection<Commit> commits) {
        Map<UUID, Commit> pending = new LinkedHashMap<>();
        for (Commit commit : commits) {
            pending.putIfAbsent(commit.id(), commit);
        }
        List<Commit> ordered = new ArrayList<>();
        Set<UUID> placed = new HashSet<>();
        while (!pending.isEmpty()) {
            Commit next = null;
            for (Commit candidate : pending.values()) {
                if (placed.containsAll(candidate.priors()) && (next == null || before(candidate, next))) {
                    next = candidate;
                }
            }
            if (next == null) {
                throw new KourierException("A prior commit is missing from the kourier.");
            }
            pending.remove(next.id());
            placed.add(next.id());
            ordered.add(next);
        }
        return ordered;
    }

    /**
     * Merges two copies of a kourier: the union of their commits, in canonical order. Merging is
     * how a station receives a kourier, and receiving the same bytes twice changes nothing.
     *
     * @param mine   the commits a station already has
     * @param theirs the commits that arrived
     * @return the union, in canonical order
     */
    public static List<Commit> merge(Collection<Commit> mine, Collection<Commit> theirs) {
        List<Commit> all = new ArrayList<>(mine);
        all.addAll(theirs);
        return order(all);
    }

    /**
     * Whether a kourier has used up its hop budget: the number of its commits after the launch
     * commit has reached the Hop budget of the envelope the launch commit wrote (delivery rule
     * D9). A service writes nothing more on such a kourier; it is set aside for a person. The
     * budget is read from the launch commit only, so no later commit can raise it.
     *
     * @param commits the kourier's commits, in any order
     * @return true when no further commit is allowed; false for no commits
     * @throws KourierException if a prior commit is missing or the launch commit writes no
     *                          envelope
     */
    public static boolean hopBudgetReached(Collection<Commit> commits) {
        List<Commit> ordered = order(commits);
        if (ordered.isEmpty()) {
            return false;
        }
        Commit launch = ordered.getFirst();
        UUID kourier = launch.kourier();
        for (KourierView.Entry version : KourierView.of(ordered).history(kourier)) {
            if (version.commit().equals(launch.id())
                    && version.patternId().equals(KourierPattern.KOURIER_ENVELOPE.id())) {
                long budget = version.field(KourierPattern.KOURIER_ENVELOPE, "Hop budget").getLong().getValue();
                return ordered.size() - 1 >= budget;
            }
        }
        throw new KourierException("The launch commit writes the kourier's envelope.");
    }

    /**
     * The heads of a kourier: the commits no other commit names as a prior. One head means the
     * chain is a line; two or more mean services wrote side by side and no round close has
     * joined them yet.
     *
     * @param commits the kourier's commits
     * @return the head commits, in canonical order
     */
    public static List<Commit> heads(Collection<Commit> commits) {
        Set<UUID> named = new HashSet<>();
        for (Commit commit : commits) {
            named.addAll(commit.priors());
        }
        List<Commit> heads = new ArrayList<>();
        for (Commit commit : order(commits)) {
            if (!named.contains(commit.id())) {
                heads.add(commit);
            }
        }
        return heads;
    }

    /**
     * Verifies a kourier from its first commit: one kourier, whole commits, every link, every
     * hash and every signature. A station verifies before it accepts.
     *
     * @param commits the kourier's commits
     * @param keys    the service keys the station trusts
     * @return the kourier's UUID
     * @throws KourierException naming the first commit that fails and why
     */
    public static UUID verify(Collection<Commit> commits, ServiceKeys keys) {
        List<Commit> ordered = order(commits);
        if (ordered.isEmpty()) {
            throw new KourierException("A kourier has at least its launch commit.");
        }
        UUID kourier = ordered.getFirst().kourier();
        if (!writesEnvelope(ordered.getFirst(), kourier)) {
            throw new KourierException("The launch commit writes the kourier's envelope.");
        }
        Map<UUID, Commit> seen = new LinkedHashMap<>();
        for (Commit commit : ordered) {
            String where = "Commit " + commit.id() + ": ";
            if (!commit.kourier().equals(kourier)) {
                throw new KourierException(where + "it is on another kourier.");
            }
            if (!commit.id().equals(Ids.stamp(Ids.uuid(commit.stampVersion().getStatusPublicId()),
                    commit.time(), commit.author(), Ids.uuid(commit.stampVersion().getModulePublicId()),
                    Ids.uuid(commit.stampVersion().getPathPublicId())))) {
                throw new KourierException(where + "its STAMP UUID does not follow from its STAMP values.");
            }
            checkVersions(commit, where);
            List<UUID> priors = commit.priors();
            List<byte[]> priorHashes = commit.priorHashes();
            if (priors.size() != priorHashes.size()) {
                throw new KourierException(where + "it has a prior commit without a hash.");
            }
            if (priors.isEmpty() && !seen.isEmpty()) {
                throw new KourierException(where + "a kourier has one launch commit.");
            }
            for (int i = 0; i < priors.size(); i++) {
                Commit prior = seen.get(priors.get(i));
                if (prior.time() >= commit.time()) {
                    throw new KourierException(where + "it is not later than its prior commit.");
                }
                if (!Arrays.equals(prior.hash(), priorHashes.get(i))) {
                    throw new KourierException(where + "its link to " + prior.id() + " is broken.");
                }
            }
            byte[] contentHash = Canonical.contentHash(commit.records());
            if (!Arrays.equals(contentHash, commit.contentHash())) {
                throw new KourierException(where + "its content does not match its content hash.");
            }
            byte[] commitHash = Canonical.commitHash(kourier, commit.id(), commit.stampVersion(),
                    priors, priorHashes, contentHash);
            if (!Arrays.equals(commitHash, commit.hash())) {
                throw new KourierException(where + "its commit hash is wrong.");
            }
            Optional<ServiceKey> key = keys.key(commit.signingKey());
            if (key.isEmpty()) {
                throw new KourierException(where + "its signing key is not a trusted service key.");
            }
            if (!key.get().service().equals(commit.author())) {
                throw new KourierException(where + "its signing key belongs to another service.");
            }
            if (!key.get().verify(commitHash, commit.signature())) {
                throw new KourierException(where + "its signature does not verify.");
            }
            seen.put(commit.id(), commit);
        }
        return kourier;
    }

    private static void checkVersions(Commit commit, String where) {
        UUID stamp = commit.id();
        SemanticChronology seal = commit.seal();
        if (!CommitBuilder.sealId(commit.kourier(), stamp).equals(Ids.uuid(seal.getPublicId()))) {
            throw new KourierException(where + "its seal has the wrong UUID.");
        }
        int sealed = KourierPattern.COMMIT_SEAL.indexOf("Sealed commit");
        if (seal.getSemanticVersionsCount() != 1
                || !stamp.equals(Ids.uuid(seal.getSemanticVersions(0).getStampChronologyPublicId()))
                || !stamp.equals(Ids.uuid(seal.getSemanticVersions(0).getFields(sealed).getPublicId()))) {
            throw new KourierException(where + "its seal is for another commit.");
        }
        Set<UUID> components = new HashSet<>();
        for (TinkarMsg record : commit.records()) {
            UUID versionStamp;
            UUID component;
            if (record.hasConceptChronology()) {
                if (record.getConceptChronology().getConceptVersionsCount() != 1) {
                    throw new KourierException(where + "a concept record has more than one version.");
                }
                component = Ids.uuid(record.getConceptChronology().getPublicId());
                versionStamp = Ids.uuid(record.getConceptChronology().getConceptVersions(0)
                        .getStampChronologyPublicId());
            } else {
                if (record.getSemanticChronology().getSemanticVersionsCount() != 1) {
                    throw new KourierException(where + "a semantic record has more than one version.");
                }
                component = Ids.uuid(record.getSemanticChronology().getPublicId());
                versionStamp = Ids.uuid(record.getSemanticChronology().getSemanticVersions(0)
                        .getStampChronologyPublicId());
            }
            if (!versionStamp.equals(stamp)) {
                throw new KourierException(where + "a record has another commit's STAMP.");
            }
            if (!components.add(component)) {
                throw new KourierException(where + "it writes a component twice.");
            }
        }
    }

    private static boolean writesEnvelope(Commit launch, UUID kourier) {
        for (TinkarMsg record : launch.records()) {
            if (record.hasSemanticChronology()
                    && kourier.equals(Ids.uuid(record.getSemanticChronology().getPublicId()))
                    && KourierPattern.KOURIER_ENVELOPE.id().equals(
                    Ids.uuid(record.getSemanticChronology().getPatternForSemanticPublicId()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean before(Commit a, Commit b) {
        if (a.time() != b.time()) {
            return a.time() < b.time();
        }
        return Arrays.compareUnsigned(Ids.raw(a.id()), Ids.raw(b.id())) < 0;
    }

    private static boolean isSeal(TinkarMsg message) {
        return message.hasSemanticChronology()
                && KourierPattern.COMMIT_SEAL.id().equals(
                Ids.uuid(message.getSemanticChronology().getPatternForSemanticPublicId()));
    }
}
