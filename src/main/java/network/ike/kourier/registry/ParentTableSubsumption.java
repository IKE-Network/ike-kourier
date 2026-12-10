package network.ike.kourier.registry;

import network.ike.kourier.api.CapabilityRegistry.Subsumption;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Subsumption over an explicit table of child concept to parent concept, followed transitively.
 * A concept is a kind of itself, of each parent the table gives it, and of every concept those
 * parents are a kind of.
 *
 * <p>The table stands in for the reasoner: it is stated, not inferred. A concept may have more
 * than one parent. A table with a cycle is answered without looping: each concept on the cycle
 * is a kind of every other.
 */
public final class ParentTableSubsumption implements Subsumption {

    private final Map<UUID, Set<UUID>> parents;

    private ParentTableSubsumption(Map<UUID, Set<UUID>> parents) {
        this.parents = parents;
    }

    /**
     * Starts a parent table.
     *
     * @return a builder with no entries
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * A parent table in which each child has one parent.
     *
     * @param parentOfChild the parent concept of each child concept
     * @return the subsumption
     */
    public static ParentTableSubsumption of(Map<UUID, UUID> parentOfChild) {
        Builder builder = builder();
        for (Map.Entry<UUID, UUID> entry : parentOfChild.entrySet()) {
            builder.parent(entry.getKey(), entry.getValue());
        }
        return builder.build();
    }

    /**
     * Tests whether a concept is the same as another, or reaches it by following the table from
     * child to parent any number of times.
     *
     * @param concept the narrower concept
     * @param ofKind  the broader concept
     * @return true when {@code concept} is {@code ofKind} or the table makes it a kind of it
     */
    @Override
    public boolean isKindOf(UUID concept, UUID ofKind) {
        if (concept.equals(ofKind)) {
            return true;
        }
        Set<UUID> seen = new HashSet<>();
        Deque<UUID> pending = new ArrayDeque<>();
        pending.push(concept);
        seen.add(concept);
        while (!pending.isEmpty()) {
            for (UUID parent : parents.getOrDefault(pending.pop(), Set.of())) {
                if (parent.equals(ofKind)) {
                    return true;
                }
                if (seen.add(parent)) {
                    pending.push(parent);
                }
            }
        }
        return false;
    }

    /** Collects the entries of a parent table. */
    public static final class Builder {

        private final Map<UUID, Set<UUID>> parents = new HashMap<>();

        private Builder() {
        }

        /**
         * States that one concept is a kind of another.
         *
         * @param child  the narrower concept
         * @param parent the broader concept
         * @return this builder
         */
        public Builder parent(UUID child, UUID parent) {
            if (child == null || parent == null) {
                throw new NullPointerException("A parent table entry names a child and a parent.");
            }
            parents.computeIfAbsent(child, key -> new HashSet<>()).add(parent);
            return this;
        }

        /**
         * Builds the subsumption. Entries added to the builder afterwards do not change it.
         *
         * @return the subsumption over the entries so far
         */
        public ParentTableSubsumption build() {
            Map<UUID, Set<UUID>> copy = new HashMap<>();
            for (Map.Entry<UUID, Set<UUID>> entry : parents.entrySet()) {
                copy.put(entry.getKey(), Set.copyOf(entry.getValue()));
            }
            return new ParentTableSubsumption(copy);
        }
    }
}
