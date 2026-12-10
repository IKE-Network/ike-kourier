package network.ike.kourier;

import java.util.List;
import java.util.UUID;

import static network.ike.kourier.FieldType.BOOLEAN;
import static network.ike.kourier.FieldType.BYTE_ARRAY;
import static network.ike.kourier.FieldType.COMPONENT;
import static network.ike.kourier.FieldType.CONCEPT;
import static network.ike.kourier.FieldType.DITREE;
import static network.ike.kourier.FieldType.FLOAT;
import static network.ike.kourier.FieldType.ID_LIST;
import static network.ike.kourier.FieldType.ID_SET;
import static network.ike.kourier.FieldType.INSTANT;
import static network.ike.kourier.FieldType.LONG;
import static network.ike.kourier.FieldType.STRING;

/**
 * The patterns the contract proposes for the starter set. Each names the meaning of its
 * referenced component, one purpose shared by the pattern and its fields, and its fields in
 * order. A field's meaning is a concept, by name: a proposed {@link KourierTerm} or one the
 * starter set already has.
 */
public enum KourierPattern {

    /** On a kourier kind: one kourier, and what a station reads to route it. */
    KOURIER_ENVELOPE("Kourier envelope pattern", "Kourier envelope", "Kourier dispatch",
            "the kourier kind concept, such as Mail triage kourier",
            "On a kourier kind: one kourier of that kind. The semantic's identifier is the"
                    + " kourier's identifier. Its fields are the component the kourier is about,"
                    + " the concepts its outstanding requests are matched by, the turn policy in"
                    + " force and the hop budget.",
            f("Kourier subject", COMPONENT),
            f("Classification cache", ID_SET), f("Governing policy", COMPONENT),
            f("Hop budget", LONG)),

    /** On a kourier: one ANF request and its state. */
    KOURIER_REQUEST("Kourier request pattern", "Kourier request", "Request tracking",
            "the kourier's envelope",
            "On a kourier: one ANF request statement, its topic for matching, its state and the"
                    + " reason for the state.",
            f("Request topic", CONCEPT), f("ANF statement tree", DITREE),
            f("Request state", CONCEPT), f("Request state reason", STRING)),

    /** On a request: the ANF performance that satisfies it. */
    KOURIER_PERFORMANCE("Kourier performance pattern", "Kourier performance", "Request satisfaction",
            "the Kourier request semantic it satisfies",
            "On a kourier request: the ANF performance statement that satisfies it.",
            f("ANF statement tree", DITREE)),

    /** On a target component: one dialog move by one service. */
    RECOMMENDATION("Recommendation pattern", "Recommendation", "Dialog contribution",
            "the target: the kourier's envelope for an assertion, the recommendation semantic for a"
                    + " move about another move",
            "On the target of a move: the move, the operation and its formal system, the value"
                    + " put forward, the grounds, the commits the service read and the"
                    + " recommendations a refinement replaces.",
            f("Dialog move", CONCEPT), f("Recommended operation", CONCEPT),
            f("Formal system", CONCEPT), f("Recommended value", COMPONENT),
            f("Ground class", CONCEPT), f("Content cipher", CONCEPT),
            f("Grounds text", BYTE_ARRAY),
            f("Read binding", ID_LIST), f("Superseded recommendations", ID_LIST)),

    /** On a recommendation: a score. */
    RECOMMENDATION_SCORE("Recommendation score pattern", "Recommendation score", "Recommendation ranking",
            "the Recommendation semantic it scores",
            "On a recommendation: what a score measures, its value and the number of past cases"
                    + " it rests on.",
            f("Score kind", CONCEPT), f("Score value", FLOAT), f("Score evidence count", LONG)),

    /** On a kourier: the close of one round. */
    ROUND_CLOSE("Round close pattern", "Round close", "Round record",
            "the kourier's envelope",
            "On a kourier: the number of a round, the bundles it accepted, the bundles it"
                    + " refused and what the turn policy chose next.",
            f("Round number", LONG), f("Cast bundles", ID_LIST),
            f("Side-logged bundles", ID_LIST), f("Routing decision", CONCEPT)),

    /** On a kourier: the outcome of its dialog. */
    KOURIER_DISPOSITION("Kourier disposition pattern", "Kourier disposition", "Thread settlement",
            "the kourier's envelope",
            "On a kourier: how its dialog ended, the value it settled on and the recommendations"
                    + " that outcome rests on.",
            f("Thread outcome", CONCEPT), f("Chosen disposition", CONCEPT),
            f("Settled recommendations", ID_LIST)),

    /** On a disposition: one outside change made because of it. */
    EFFECT_RECORD("Effect record pattern", "Effect record", "External effect tracking",
            "the Kourier disposition semantic the effect carries out",
            "On a kourier disposition: the kind of outside change made, how it went, what it"
                    + " touched and a message about the outcome.",
            f("Effect kind", CONCEPT), f("Action outcome", CONCEPT),
            f("Effect reference", STRING), f("Outcome message", STRING)),

    /** On a service: what it can be given. */
    SERVICE_CAPABILITY("Service capability pattern", "Service capability", "Service matching",
            "the service concept",
            "On a service: its kind, the topic it handles, the moves it may make, its order of"
                    + " preference, where kouriers for it are delivered, whether it reads content"
                    + " and the view it computes with.",
            f("Service kind", CONCEPT), f("Handled topic", CONCEPT), f("Admissible moves", ID_SET),
            f("Match priority", LONG), f("Delivery locator", STRING),
            f("Reads content", BOOLEAN), f("Coordinate signature", STRING)),

    /** On a service: its public keys. */
    SERVICE_KEY("Service key pattern", "Service key", "Service authentication",
            "the service concept",
            "On a service: the algorithm of its signatures and its public key, the algorithm of"
                    + " its key agreement and its encryption public key, and the keys these"
                    + " replace.",
            f("Signature algorithm", CONCEPT), f("Public key", BYTE_ARRAY),
            f("Key agreement algorithm", CONCEPT), f("Encryption public key", BYTE_ARRAY),
            f("Prior service keys", ID_LIST)),

    /** On a semantic with encrypted content: the content key, wrapped for one service key. */
    CONTENT_GRANT("Content grant pattern", "Content grant", "Content confidentiality",
            "the semantic that holds the encrypted content",
            "On a semantic with encrypted content: the service key the content key is wrapped"
                    + " for, the key agreement used, the one-time public key and the wrapped"
                    + " content key.",
            f("Granted service key", COMPONENT), f("Key agreement algorithm", CONCEPT),
            f("One-time public key", BYTE_ARRAY), f("Wrapped content key", BYTE_ARRAY)),

    /** On a kourier: the link and signature of one commit. */
    COMMIT_SEAL("Commit seal pattern", "Commit seal", "Chain integrity",
            "the kourier's envelope",
            "On a kourier: for one commit, its STAMP, the commits before it and their hashes,"
                    + " the hash of what it wrote, its commit hash and the author service's"
                    + " signature.",
            f("Sealed commit", COMPONENT), f("Prior commits", ID_LIST),
            f("Prior commit hashes", BYTE_ARRAY), f("Hash algorithm", CONCEPT),
            f("Content hash", BYTE_ARRAY), f("Commit hash", BYTE_ARRAY),
            f("Signature algorithm", CONCEPT), f("Signing key", COMPONENT),
            f("Signature", BYTE_ARRAY)),

    /** On a kourier: the mail message it is about. */
    MAIL_MESSAGE("Mail message pattern", "Mail message", "Mail message record",
            "the kourier's envelope",
            "On a mail triage kourier: the message as its headers give it, with its size, its"
                    + " digest and its whole content, encrypted.",
            f("Message identifier", STRING), f("Subject line", STRING), f("Sender", STRING),
            f("Recipients", STRING), f("Copied recipients", STRING), f("Sent time", INSTANT),
            f("Received time", INSTANT), f("List identifier", STRING),
            f("Authentication results", STRING), f("In reply to", STRING),
            f("Thread references", STRING), f("Other headers", STRING),
            f("Message size", LONG), f("Message digest", BYTE_ARRAY),
            f("Content cipher", CONCEPT), f("Message content", BYTE_ARRAY)),

    /** On a mail message: where a store keeps it. */
    MAIL_STORE_LOCATION("Mail store location pattern", "Mail store location", "Mail retrieval",
            "the Mail message semantic",
            "On a mail message record: the account, the kind of store, the folder, and the"
                    + " message's address in that store.",
            f("Mail account", STRING), f("Mail store kind", CONCEPT), f("Mail folder", STRING),
            f("Folder validity", LONG), f("Message number in folder", LONG),
            f("Immutable store identifier", STRING)),

    /** On a mail message: whether the owner replied. */
    MAIL_REPLY_STATE("Mail reply state pattern", "Mail reply state", "Reply tracking",
            "the Mail message semantic",
            "On a mail message record: whether the owner replied, and the identifiers of the"
                    + " replies.",
            f("Owner replied", BOOLEAN), f("Reply message identifiers", STRING));

    /**
     * One field of a proposed pattern.
     *
     * @param meaningName the name of the concept that is the field's meaning
     * @param type        the field's data type
     */
    public record FieldSpec(String meaningName, FieldType type) {

        /**
         * The UUID of the field's meaning concept.
         *
         * @return the UUID derived from the meaning's name
         */
        public UUID meaningId() {
            return Ids.foundation(meaningName);
        }
    }

    private final String patternName;
    private final String meaningName;
    private final String purposeName;
    private final String referencedComponent;
    private final String definition;
    private final List<FieldSpec> fields;

    KourierPattern(String patternName, String meaningName, String purposeName,
                   String referencedComponent, String definition, FieldSpec... fields) {
        this.patternName = patternName;
        this.meaningName = meaningName;
        this.purposeName = purposeName;
        this.referencedComponent = referencedComponent;
        this.definition = definition;
        this.fields = List.of(fields);
    }

    private static FieldSpec f(String meaningName, FieldType type) {
        return new FieldSpec(meaningName, type);
    }

    /**
     * The pattern's everyday name.
     *
     * @return the name
     */
    public String patternName() {
        return patternName;
    }

    /**
     * The name of the concept that is the meaning of the referenced component.
     *
     * @return the meaning's name
     */
    public String meaningName() {
        return meaningName;
    }

    /**
     * The name of the concept that is the purpose of the pattern and of each of its fields.
     *
     * @return the purpose's name
     */
    public String purposeName() {
        return purposeName;
    }

    /**
     * What a semantic of this pattern is on, in words.
     *
     * @return the referenced component's description
     */
    public String referencedComponent() {
        return referencedComponent;
    }

    /**
     * The proposed definition.
     *
     * @return the definition text
     */
    public String definition() {
        return definition;
    }

    /**
     * The pattern's fields, in order.
     *
     * @return the field specifications
     */
    public List<FieldSpec> fields() {
        return fields;
    }

    /**
     * The index of a field by the name of its meaning.
     *
     * @param meaningName the meaning's name
     * @return the field's index, from zero
     * @throws IllegalArgumentException if the pattern has no such field
     */
    public int indexOf(String meaningName) {
        for (int i = 0; i < fields.size(); i++) {
            if (fields.get(i).meaningName().equals(meaningName)) {
                return i;
            }
        }
        throw new IllegalArgumentException(patternName + " has no field " + meaningName);
    }

    /**
     * The UUID the starter set would give the pattern.
     *
     * @return the UUID derived from the pattern's fully qualified name
     */
    public UUID id() {
        return Ids.foundation(patternName);
    }

    /**
     * Finds the proposed pattern with a UUID.
     *
     * @param id a pattern UUID
     * @return the pattern, or {@code null} when the UUID is not one of the proposed patterns
     */
    public static KourierPattern of(UUID id) {
        for (KourierPattern pattern : values()) {
            if (pattern.id().equals(id)) {
                return pattern;
            }
        }
        return null;
    }
}
