package network.ike.kourier.registry;

import network.ike.kourier.api.CapabilityRegistry.Subsumption;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Subsumption by equality and over a parent table. */
class SubsumptionTest {

    private static final UUID LEAF = GoldenServices.invented("leaf");
    private static final UUID MIDDLE = GoldenServices.invented("middle");
    private static final UUID ROOT = GoldenServices.invented("root");
    private static final UUID SECOND_ROOT = GoldenServices.invented("second root");
    private static final UUID STRANGER = GoldenServices.invented("stranger");

    @Test
    void equalityKnowsOnlyTheSameConcept() {
        Subsumption equality = Subsumptions.equality();

        assertTrue(equality.isKindOf(LEAF, LEAF));
        assertFalse(equality.isKindOf(LEAF, MIDDLE));
    }

    @Test
    void aParentTableIsFollowedTransitivelyAndOnlyUpward() {
        Subsumption table = ParentTableSubsumption.of(Map.of(LEAF, MIDDLE, MIDDLE, ROOT));

        assertTrue(table.isKindOf(LEAF, LEAF));
        assertTrue(table.isKindOf(STRANGER, STRANGER));
        assertTrue(table.isKindOf(LEAF, MIDDLE));
        assertTrue(table.isKindOf(LEAF, ROOT));
        assertTrue(table.isKindOf(MIDDLE, ROOT));
        assertFalse(table.isKindOf(ROOT, LEAF));
        assertFalse(table.isKindOf(MIDDLE, LEAF));
        assertFalse(table.isKindOf(LEAF, STRANGER));
        assertFalse(table.isKindOf(STRANGER, ROOT));
    }

    @Test
    void aConceptMayHaveTwoParents() {
        Subsumption table = ParentTableSubsumption.builder()
                .parent(LEAF, MIDDLE).parent(MIDDLE, ROOT).parent(LEAF, SECOND_ROOT).build();

        assertTrue(table.isKindOf(LEAF, ROOT));
        assertTrue(table.isKindOf(LEAF, SECOND_ROOT));
        assertFalse(table.isKindOf(MIDDLE, SECOND_ROOT));
    }

    @Test
    void aCycleInTheTableIsAnsweredWithoutLooping() {
        Subsumption table = ParentTableSubsumption.builder()
                .parent(LEAF, MIDDLE).parent(MIDDLE, ROOT).parent(ROOT, LEAF).build();

        assertTrue(table.isKindOf(ROOT, MIDDLE));
        assertFalse(table.isKindOf(LEAF, STRANGER));
    }

    @Test
    void entriesAddedAfterBuildDoNotChangeTheSubsumption() {
        ParentTableSubsumption.Builder builder = ParentTableSubsumption.builder().parent(LEAF, MIDDLE);
        Subsumption table = builder.build();
        builder.parent(MIDDLE, ROOT);

        assertFalse(table.isKindOf(LEAF, ROOT));
        assertTrue(builder.build().isKindOf(LEAF, ROOT));
    }
}
