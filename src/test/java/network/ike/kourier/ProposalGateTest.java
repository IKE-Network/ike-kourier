package network.ike.kourier;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Holds the proposed concepts and patterns to the gates the starter set's fidelity test applies,
 * and to the plain-language rules that can be checked by machine.
 */
class ProposalGateTest {

    private static final Set<String> EXISTING_PARENTS = Set.of("IKE base model concept", "Local module");
    private static final Set<String> EXISTING_MEANINGS = Set.of("ANF statement tree", "Action outcome",
            "Outcome message");

    private static Set<String> termNames() {
        Set<String> names = new HashSet<>();
        for (KourierTerm term : KourierTerm.values()) {
            assertTrue(names.add(term.termName()), "Two proposed concepts are named " + term.termName());
        }
        return names;
    }

    @Test
    void everyParentIsAProposedConceptOrAnExistingOne() {
        Set<String> names = termNames();
        for (KourierTerm term : KourierTerm.values()) {
            assertTrue(names.contains(term.parentName()) || EXISTING_PARENTS.contains(term.parentName()),
                    term.termName() + " has the unknown parent " + term.parentName());
        }
    }

    @Test
    void everyDefinitionIsRealAndPlain() {
        for (KourierTerm term : KourierTerm.values()) {
            String definition = term.definition();
            assertFalse(definition.isBlank(), term.termName());
            assertNotEquals(term.termName().toLowerCase(), definition.toLowerCase().replace(".", ""), term.termName());
            assertFalse(definition.contains("—"), term.termName() + " uses a dash");
            assertFalse(definition.contains("("), term.termName() + " uses a parenthetical");
            assertTrue(definition.endsWith("."), term.termName() + " does not end its last sentence");
        }
    }

    @Test
    void everyPatternMeetsTheMeaningAndPurposeGates() {
        Set<String> names = termNames();
        Set<String> patternNames = new HashSet<>();
        for (KourierPattern pattern : KourierPattern.values()) {
            assertTrue(patternNames.add(pattern.patternName()), pattern.patternName());
            assertFalse(names.contains(pattern.patternName()), pattern.patternName() + " is also a concept name");
            assertTrue(names.contains(pattern.meaningName()), pattern.patternName() + " meaning");
            assertTrue(names.contains(pattern.purposeName()), pattern.patternName() + " purpose");
            assertNotEquals(pattern.meaningName(), pattern.purposeName(), pattern.patternName());
            Set<String> fieldMeanings = new HashSet<>();
            for (KourierPattern.FieldSpec field : pattern.fields()) {
                String where = pattern.patternName() + " field " + field.meaningName();
                assertTrue(names.contains(field.meaningName()) || EXISTING_MEANINGS.contains(field.meaningName()),
                        where + " has no concept");
                assertNotEquals(pattern.meaningName(), field.meaningName(), where);
                assertNotEquals(pattern.purposeName(), field.meaningName(), where);
                assertTrue(fieldMeanings.add(field.meaningName()), where + " appears twice");
            }
        }
    }
}
