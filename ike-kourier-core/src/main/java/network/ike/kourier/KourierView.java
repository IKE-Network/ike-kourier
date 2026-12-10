package network.ike.kourier;

import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.TinkarMsg;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The state of a kourier as its commits leave it: for each semantic, its versions in canonical
 * commit order, the last one being the latest. Replaying the same commits gives the same view.
 */
public final class KourierView {

    /**
     * One version of one semantic.
     *
     * @param semantic            the semantic's UUID
     * @param patternId           the UUID of the semantic's pattern
     * @param referencedComponent the UUID of the component the semantic is on
     * @param commit              the STAMP UUID of the commit that wrote the version
     * @param author              the service that wrote it
     * @param time                the commit's time, in epoch milliseconds
     * @param fields              the version's field values, in pattern order
     */
    public record Entry(UUID semantic, UUID patternId, UUID referencedComponent, UUID commit, UUID author,
                        long time, List<Field> fields) {

        /**
         * The value of a field, by the name of its meaning.
         *
         * @param pattern     the entry's pattern
         * @param meaningName the field meaning's name
         * @return the protobuf field
         */
        public Field field(KourierPattern pattern, String meaningName) {
            return fields.get(pattern.indexOf(meaningName));
        }
    }

    private final Map<UUID, List<Entry>> history = new LinkedHashMap<>();

    private KourierView() {
    }

    /**
     * Builds the view of a kourier.
     *
     * @param commits the kourier's commits, in any order
     * @return the view
     */
    public static KourierView of(Collection<Commit> commits) {
        KourierView view = new KourierView();
        for (Commit commit : KourierFile.order(commits)) {
            for (TinkarMsg record : commit.records()) {
                if (record.hasSemanticChronology()) {
                    SemanticChronology semantic = record.getSemanticChronology();
                    UUID id = Ids.uuid(semantic.getPublicId());
                    view.history.computeIfAbsent(id, key -> new ArrayList<>()).add(new Entry(id,
                            Ids.uuid(semantic.getPatternForSemanticPublicId()),
                            Ids.uuid(semantic.getReferencedComponentPublicId()),
                            commit.id(), commit.author(), commit.time(),
                            semantic.getSemanticVersions(0).getFieldsList()));
                }
            }
        }
        return view;
    }

    /**
     * The latest version of every semantic of a pattern, in the order the semantics were first
     * written.
     *
     * @param pattern the pattern
     * @return the latest entries
     */
    public List<Entry> latest(KourierPattern pattern) {
        List<Entry> result = new ArrayList<>();
        for (List<Entry> versions : history.values()) {
            if (versions.getLast().patternId().equals(pattern.id())) {
                result.add(versions.getLast());
            }
        }
        return result;
    }

    /**
     * Every version of one semantic, oldest first.
     *
     * @param semantic the semantic's UUID
     * @return its versions, empty when the kourier has no such semantic
     */
    public List<Entry> history(UUID semantic) {
        return history.getOrDefault(semantic, List.of());
    }

    /**
     * The requests whose latest state is Request outstanding. A kourier with none is at rest.
     *
     * @return the outstanding Kourier request entries
     */
    public List<Entry> outstandingRequests() {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : latest(KourierPattern.KOURIER_REQUEST)) {
            UUID state = Ids.uuid(entry.field(KourierPattern.KOURIER_REQUEST, "Request state").getPublicId());
            if (state.equals(KourierTerm.REQUEST_OUTSTANDING.id())) {
                result.add(entry);
            }
        }
        return result;
    }
}
