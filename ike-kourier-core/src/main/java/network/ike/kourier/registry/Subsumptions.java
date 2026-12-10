package network.ike.kourier.registry;

import network.ike.kourier.api.CapabilityRegistry.Subsumption;

import java.util.UUID;

/**
 * The ways a registry tells that one topic is a kind of another without a reasoner.
 *
 * <p>The knowledge base's reasoner answers subsumption once the proposed concepts are in the
 * starter set. Until then a registry matches by {@link #equality()}, or by a
 * {@link ParentTableSubsumption} the station's owner writes out.
 */
public final class Subsumptions {

    private Subsumptions() {
    }

    /**
     * Subsumption by equality: a concept is a kind of itself and of nothing else.
     *
     * @return the subsumption
     */
    public static Subsumption equality() {
        return UUID::equals;
    }
}
