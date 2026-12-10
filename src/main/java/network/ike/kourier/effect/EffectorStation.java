package network.ike.kourier.effect;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.StationKey;
import network.ike.kourier.api.Effector.Effect;
import network.ike.kourier.api.MailAdapter.MailLocation;
import network.ike.kourier.api.Station;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The station that carries out a settled disposition and records what was done.
 *
 * <h2>When it acts</h2>
 *
 * <p>It acts when the kourier's Kourier disposition, in its latest version written by a
 * settling station, has the thread outcome Thread settled, and the kourier has no Effect
 * record on that disposition yet. Otherwise it returns nothing and touches nothing. An Effect
 * record by any station counts, so a resend, a replay or a second delivery never repeats an
 * effect (delivery rule D10). A disposition that is settled again after its effects were
 * recorded is not acted on again: undoing or redoing an effect needs a person's confirmation
 * and is not designed.
 *
 * <h2>The hop budget</h2>
 *
 * <p>The station does nothing, in the mail store or in the kourier, when the number of commits
 * after the launch commit has reached the envelope's hop budget (delivery rule D9). Such a
 * kourier is set aside for a person, and the effect commit would be one commit more than the
 * budget allows. The budget is read from the launch commit only, as the kernel reads it. The
 * check comes before the mail store is reached, so a kourier over its budget changes no mail.
 *
 * <h2>Whose records it believes</h2>
 *
 * <p>A signature proves which station wrote a commit, not that the station may settle. So the
 * station reads the disposition only from commits by the settling stations it was given, the
 * kernels, and reads the Mail store location and the Mail message header fields only from
 * commits by the station that wrote the launch commit, the mail adapter. A recommending
 * station that writes a disposition or a store location of its own moves no mail.
 *
 * <h2>What it reads</h2>
 *
 * <p>It holds no content grant. It reads the disposition, the store location, and of the Mail
 * message the Message identifier, Subject line, Sender and Thread references fields, which are
 * in the clear. It reads no message content and no grounds text.
 *
 * <h2>What it writes</h2>
 *
 * <p>One commit with one Effect record on the disposition for each action the effector
 * reports: the effect kind, the outcome, the reference and the outcome message. An exception
 * from the effector becomes one Effect record with the outcome Action failed. The commit's
 * prior commits are the heads the station was shown, in canonical order, and its time is one
 * millisecond after the latest of them, so the commit follows from the commits shown and from
 * what the store returned.
 */
public final class EffectorStation implements Station {

    private static final KourierPattern DISPOSITION = KourierPattern.KOURIER_DISPOSITION;
    private static final KourierPattern EFFECT = KourierPattern.EFFECT_RECORD;
    private static final KourierPattern LOCATION = KourierPattern.MAIL_STORE_LOCATION;
    private static final KourierPattern MESSAGE = KourierPattern.MAIL_MESSAGE;
    private static final KourierPattern ENVELOPE = KourierPattern.KOURIER_ENVELOPE;

    private final StationKey key;
    private final MailEffector effector;
    private final Set<UUID> settlingStations;

    /**
     * Creates an effector station.
     *
     * @param key              the effector station's key, with its private half
     * @param effector         the effector that changes the mail store
     * @param settlingStations the stations whose Kourier disposition is acted on: the kernels
     *                         of the node
     */
    public EffectorStation(StationKey key, MailEffector effector, Set<UUID> settlingStations) {
        this.key = Objects.requireNonNull(key, "key");
        this.effector = Objects.requireNonNull(effector, "effector");
        this.settlingStations = Set.copyOf(settlingStations);
    }

    /**
     * The UUID of an Effect record: derived from the disposition, the effector station and the
     * action's position among the disposition's actions, so that every node computes the same.
     *
     * @param disposition the Kourier disposition semantic's UUID
     * @param station     the effector station
     * @param action      the action's position, from zero
     * @return the Effect record semantic's UUID
     */
    public static UUID effectRecordId(UUID disposition, UUID station, int action) {
        return Ids.t5(disposition, "effect-record|" + station + "|" + action);
    }

    /**
     * The station's identity.
     *
     * @return the effector station concept's UUID, the STAMP author of its commits
     */
    @Override
    public UUID station() {
        return key.station();
    }

    /**
     * Carries out the kourier's settled disposition, once, and records each action. The class
     * description gives the rules.
     *
     * @param commits the kourier's commits, in any order
     * @return the station's signed commit with the Effect records, or empty when the kourier
     *         has no settled disposition by a settling station, already has an Effect record
     *         on it, or has used up its hop budget
     * @throws KourierException if the launch commit writes no envelope
     */
    @Override
    public Optional<Commit> contribute(List<Commit> commits) {
        List<Commit> ordered = KourierFile.order(commits);
        if (ordered.isEmpty()) {
            return Optional.empty();
        }
        Commit launch = ordered.getFirst();
        UUID kourier = launch.kourier();
        KourierView view = KourierView.of(ordered);

        KourierView.Entry disposition = null;
        for (KourierView.Entry latest : view.latest(DISPOSITION)) {
            for (KourierView.Entry version : view.history(latest.semantic())) {
                if (version.patternId().equals(DISPOSITION.id()) && version.referencedComponent().equals(kourier)
                        && settlingStations.contains(version.author())) {
                    disposition = version;
                }
            }
        }
        if (disposition == null || !KourierTerm.THREAD_SETTLED.id().equals(
                Ids.uuid(disposition.field(DISPOSITION, "Thread outcome").getPublicId()))) {
            return Optional.empty();
        }
        for (KourierView.Entry record : view.latest(EFFECT)) {
            if (record.referencedComponent().equals(disposition.semantic())) {
                return Optional.empty();
            }
        }
        if (ordered.size() - 1 >= hopBudget(view, launch)) {
            return Optional.empty();
        }
        UUID chosen = Ids.uuid(disposition.field(DISPOSITION, "Chosen disposition").getPublicId());

        List<Effect> effects = effects(chosen, view, launch);

        List<Commit> heads = KourierFile.heads(ordered);
        long latest = Long.MIN_VALUE;
        for (Commit head : heads) {
            latest = Math.max(latest, head.time());
        }
        CommitBuilder builder = new CommitBuilder(kourier, station(), KourierTerm.KOURIER_MODULE.id(),
                latest + 1, heads);
        for (int i = 0; i < effects.size(); i++) {
            Effect effect = effects.get(i);
            builder.semantic(effectRecordId(disposition.semantic(), station(), i), EFFECT, disposition.semantic(),
                    effect.effectKind(), effect.outcome(), effect.reference(), effect.message());
        }
        return Optional.of(builder.seal(key));
    }

    private List<Effect> effects(UUID chosen, KourierView view, Commit launch) {
        KourierView.Entry location = byLauncher(view, LOCATION, launch);
        if (location == null) {
            return List.of(new Effect(KourierTerm.EFFECT_KIND.id(), MailEffector.ACTION_REFUSED, "",
                    "The kourier has no mail store location from the station that launched it."));
        }
        MailLocation where = new MailLocation(
                location.field(LOCATION, "Mail account").getStringValue(),
                Ids.uuid(location.field(LOCATION, "Mail store kind").getPublicId()),
                location.field(LOCATION, "Mail folder").getStringValue(),
                location.field(LOCATION, "Folder validity").getLong().getValue(),
                location.field(LOCATION, "Message number in folder").getLong().getValue(),
                location.field(LOCATION, "Immutable store identifier").getStringValue());
        KourierView.Entry message = byLauncher(view, MESSAGE, launch);
        Optional<ReplyHeaders> headers = message == null ? Optional.empty() : Optional.of(new ReplyHeaders(
                message.field(MESSAGE, "Message identifier").getStringValue(),
                message.field(MESSAGE, "Subject line").getStringValue(),
                message.field(MESSAGE, "Sender").getStringValue(),
                message.field(MESSAGE, "Thread references").getStringValue()));
        try {
            List<Effect> effects = effector.carryOut(chosen, where, headers);
            if (effects == null || effects.isEmpty()) {
                return List.of(new Effect(KourierTerm.EFFECT_KIND.id(), MailEffector.ACTION_REFUSED, "",
                        "The effector reported no action."));
            }
            return effects;
        } catch (RuntimeException e) {
            return List.of(new Effect(KourierTerm.EFFECT_KIND.id(), MailEffector.ACTION_FAILED, "",
                    "The effector failed: " + (e.getMessage() == null ? e.getClass().getSimpleName()
                            : e.getMessage())));
        }
    }

    /** The latest version of a pattern's semantic that the launching station wrote, or null. */
    private static KourierView.Entry byLauncher(KourierView view, KourierPattern pattern, Commit launch) {
        KourierView.Entry found = null;
        for (KourierView.Entry latest : view.latest(pattern)) {
            for (KourierView.Entry version : view.history(latest.semantic())) {
                if (version.patternId().equals(pattern.id()) && version.author().equals(launch.author())) {
                    found = version;
                }
            }
        }
        return found;
    }

    /** The hop budget the launch commit's envelope gives the kourier. */
    private static long hopBudget(KourierView view, Commit launch) {
        for (KourierView.Entry version : view.history(launch.kourier())) {
            if (version.commit().equals(launch.id()) && version.patternId().equals(ENVELOPE.id())) {
                return version.field(ENVELOPE, "Hop budget").getLong().getValue();
            }
        }
        throw new KourierException("The launch commit writes the kourier's envelope.");
    }
}
