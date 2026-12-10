package network.ike.kourier;

import java.util.UUID;

/**
 * The concepts the contract proposes for the starter set. Nothing here is in the starter set
 * yet: each constant is a proposal, and its wording is the architect's to settle.
 *
 * <p>A concept's UUID is derived from its name the way the starter set derives it, so a golden
 * kourier written today names the same concept the starter set will declare, as long as the
 * name is accepted unchanged.
 */
public enum KourierTerm {

    // ── Kourier model ────────────────────────────────────────────────────────────
    KOURIER_MODEL("Kourier model", "IKE base model concept",
            "The parts of a kourier and of the dialog held on it: the envelope, the requests and"
                    + " performances, the recommendations, the round and disposition records, the"
                    + " service records and the seal of each commit."),
    KOURIER("Kourier", "Kourier model",
            "A work item that travels between services with its own history. A mail message"
                    + " awaiting triage is one kourier. A kourier is identified by its envelope,"
                    + " and every other pattern in this model is on an envelope or on something"
                    + " that is."),

    KOURIER_ENVELOPE("Kourier envelope", "Kourier model",
            "What identifies a kourier and what a station reads to route it without reading the"
                    + " rest: the subject, the classification cache, the policy and the hop budget."
                    + " This is the meaning of the Kourier envelope pattern."),
    KOURIER_DISPATCH("Kourier dispatch", "Kourier model",
            "The purpose of choosing the next service for a kourier. This is the purpose of the"
                    + " Kourier envelope pattern and of its fields."),
    KOURIER_KIND("Kourier kind", "Kourier model",
            "What sort of work a kourier is, such as the triage of one mail message. A"
                    + " kourier's envelope is on its kind."),
    MAIL_TRIAGE_KOURIER("Mail triage kourier", "Kourier kind",
            "A kourier kind: the work of deciding what to do with one mail message."),
    KOURIER_SUBJECT("Kourier subject", "Kourier model",
            "The component a kourier is about. For a mail triage kourier it is the mail message"
                    + " record."),
    CLASSIFICATION_CACHE("Classification cache", "Kourier model",
            "The concepts a station matches a kourier's outstanding requests by, copied from the"
                    + " requests so that routing reads the envelope alone. It can always be"
                    + " recomputed from the requests."),
    GOVERNING_POLICY("Governing policy", "Kourier model",
            "The turn policy version in force for a kourier: the rule source the routing of each"
                    + " round is computed with."),
    HOP_BUDGET("Hop budget", "Kourier model",
            "The number of further commits a kourier may receive before it is set aside for a"
                    + " person to look at."),

    KOURIER_REQUEST("Kourier request", "Kourier model",
            "An ANF request statement on a kourier, with its state. A request to triage a mail"
                    + " message is one. This is the meaning of the Kourier request pattern."),
    REQUEST_TRACKING("Request tracking", "Kourier model",
            "The purpose of knowing which requests on a kourier are still outstanding. This is"
                    + " the purpose of the Kourier request pattern and of its fields."),
    REQUEST_TOPIC("Request topic", "Kourier model",
            "The topic concept of a request, repeated outside the statement tree so that a station"
                    + " can match a service to the request by subsumption."),
    REQUEST_STATE("Request state", "Kourier model",
            "Where a request stands: outstanding, satisfied or unsatisfiable."),
    REQUEST_OUTSTANDING("Request outstanding", "Request state",
            "A request state: no performance satisfies the request yet."),
    REQUEST_SATISFIED("Request satisfied", "Request state",
            "A request state: a performance statement is attached to the request."),
    REQUEST_UNSATISFIABLE("Request unsatisfiable", "Request state",
            "A request state: a service or a person recorded that the request cannot be met,"
                    + " with the reason."),
    REQUEST_STATE_REASON("Request state reason", "Kourier model",
            "Why a request has its state, in words. It is empty for an outstanding or satisfied"
                    + " request and required for an unsatisfiable one."),

    KOURIER_PERFORMANCE("Kourier performance", "Kourier model",
            "An ANF performance statement attached to the request it satisfies. This is the"
                    + " meaning of the Kourier performance pattern."),
    REQUEST_SATISFACTION("Request satisfaction", "Kourier model",
            "The purpose of recording what was done about a request. This is the purpose of the"
                    + " Kourier performance pattern and of its field."),

    RECOMMENDATION("Recommendation", "Kourier model",
            "One move by one service in the dialog on a kourier, about a target component. An"
                    + " assertion that a message should be archived is one. This is the meaning of"
                    + " the Recommendation pattern."),
    DIALOG_CONTRIBUTION("Dialog contribution", "Kourier model",
            "The purpose of recording a service's move so the kernel can check it and count it."
                    + " This is the purpose of the Recommendation pattern and of its fields."),
    DIALOG_MOVE("Dialog move", "Kourier model",
            "The kind of step a recommendation is in the dialog."),
    ASSERT_MOVE("Assert move", "Dialog move",
            "A dialog move: the service puts a value forward for the target."),
    CHALLENGE_MOVE("Challenge move", "Dialog move",
            "A dialog move: the service disputes the target recommendation, with grounds. Only"
                    + " the challenger closes a challenge, by retracting it or conceding."),
    DEFEND_MOVE("Defend move", "Dialog move",
            "A dialog move: the service answers a challenge to the target recommendation, with"
                    + " grounds."),
    RETRACT_MOVE("Retract move", "Dialog move",
            "A dialog move: the service withdraws the target recommendation, which was its own."
                    + " A curator service may also withdraw a recommendation of another service."),
    CONCEDE_MOVE("Concede move", "Dialog move",
            "A dialog move: the service accepts the target recommendation. A person's"
                    + " ratification is a concede move."),
    REFINE_MOVE("Refine move", "Dialog move",
            "A dialog move: the service replaces one of its recommendations with a better one, a"
                    + " retraction and an assertion linked in one bundle."),
    CLARIFY_MOVE("Clarify move", "Dialog move",
            "A dialog move: the service asks or answers a question about the target without"
                    + " changing what is asserted."),
    RECOMMENDED_OPERATION("Recommended operation", "Kourier model",
            "What a recommendation would do to its target if cast."),
    CHOOSE_DISPOSITION("Choose disposition", "Recommended operation",
            "A recommended operation: set the disposition of the kourier to the recommended"
                    + " value."),
    ACTIVATE_VERTEX("Activate vertex", "Recommended operation",
            "A recommended operation: make the target vertex or component active."),
    INACTIVATE_VERTEX("Inactivate vertex", "Recommended operation",
            "A recommended operation: make the target vertex or component inactive."),
    CHANGE_PROPERTY_VALUE("Change property value", "Recommended operation",
            "A recommended operation: set one property of the target to the recommended value."),
    FORMAL_SYSTEM("Formal system", "Kourier model",
            "The system of rules a recommendation's value is well formed in. The kernel hands"
                    + " the value to the checker for that system."),
    CONCEPT_SELECTION("Concept selection", "Formal system",
            "A formal system: the value is one concept chosen from a declared list, such as a"
                    + " mail disposition."),
    RECOMMENDED_VALUE("Recommended value", "Kourier model",
            "The component a recommendation puts forward. For a mail disposition it is the"
                    + " disposition concept."),
    GROUND_CLASS("Ground class", "Kourier model",
            "The kind of reason given for a challenge or a defense."),
    GROUND_NOT_APPLICABLE("Ground not applicable", "Ground class",
            "The ground class of a move that needs no grounds, such as an assertion or a"
                    + " concession. The ground class is never left out."),
    SENDER_EVIDENCE("Sender evidence", "Ground class",
            "A ground class: the reason rests on who sent the message, such as a list or a"
                    + " sender the owner always answers."),
    CONTENT_EVIDENCE("Content evidence", "Ground class",
            "A ground class: the reason rests on what the message asks or tells."),
    THREAD_EVIDENCE("Thread evidence", "Ground class",
            "A ground class: the reason rests on the message's thread, such as an earlier reply"
                    + " by the owner."),
    OWNER_INSTRUCTION("Owner instruction", "Ground class",
            "A ground class: the reason is a standing instruction the owner gave."),
    GROUNDS_TEXT("Grounds text", "Kourier model",
            "The reason for a move in words a person can read, encrypted with the content cipher"
                    + " under the kourier's content key. It is empty when the service gives no"
                    + " reason or holds no content grant."),
    READ_BINDING("Read binding", "Kourier model",
            "The commits a recommendation was computed against: the heads of the kourier the"
                    + " service read."),
    SUPERSEDED_RECOMMENDATIONS("Superseded recommendations", "Kourier model",
            "The earlier recommendations a refine move replaces. It is empty for every other"
                    + " move."),

    RECOMMENDATION_SCORE("Recommendation score", "Kourier model",
            "A number a scoring service computed for a recommendation. This is the meaning of"
                    + " the Recommendation score pattern."),
    RECOMMENDATION_RANKING("Recommendation ranking", "Kourier model",
            "The purpose of ordering recommendations for the turn policy. This is the purpose of"
                    + " the Recommendation score pattern and of its fields."),
    SCORE_KIND("Score kind", "Kourier model",
            "What a score measures."),
    CALIBRATED_PROBABILITY("Calibrated probability", "Score kind",
            "A score kind: the chance the owner would accept the recommendation, from zero to"
                    + " one."),
    EXPECTED_VALUE_OF_INFORMATION("Expected value of information", "Score kind",
            "A score kind: how much asking about the recommendation is expected to improve the"
                    + " outcome."),
    SCORE_VALUE("Score value", "Kourier model",
            "The number a score has."),
    SCORE_EVIDENCE_COUNT("Score evidence count", "Kourier model",
            "How many past cases a score rests on. Zero means the score is a prior."),

    ROUND_CLOSE("Round close", "Kourier model",
            "The kernel's record of the end of one round of the dialog on a kourier. This is the"
                    + " meaning of the Round close pattern."),
    ROUND_RECORD("Round record", "Kourier model",
            "The purpose of recording which bundles a round accepted and what comes next. This"
                    + " is the purpose of the Round close pattern and of its fields."),
    ROUND_NUMBER("Round number", "Kourier model",
            "The position of a round in the dialog, counted from one."),
    CAST_BUNDLES("Cast bundles", "Kourier model",
            "The commits a round accepted, each one service's bundle."),
    SIDE_LOGGED_BUNDLES("Side-logged bundles", "Kourier model",
            "The commits a round refused as not legal. They stay on the chain and have no"
                    + " effect."),
    ROUTING_DECISION("Routing decision", "Kourier model",
            "What the turn policy chose at the close of a round."),
    ANOTHER_ROUND("Another round", "Routing decision",
            "A routing decision: the services are asked again."),
    SURFACE_TO_CURATOR("Surface to curator", "Routing decision",
            "A routing decision: the kourier is shown to the person who decides."),
    SETTLE_THREAD("Settle thread", "Routing decision",
            "A routing decision: the dialog is over and the disposition is written."),
    CLOSE_THREAD("Close thread", "Routing decision",
            "A routing decision: the curator withdrew the recommendations and no assertion stands,"
                    + " so the dialog is closed without a settled assertion."),

    KOURIER_DISPOSITION("Kourier disposition", "Kourier model",
            "What the dialog on a kourier came to. This is the meaning of the Kourier"
                    + " disposition pattern."),
    THREAD_SETTLEMENT("Thread settlement", "Kourier model",
            "The purpose of recording the outcome of a dialog. This is the purpose of the"
                    + " Kourier disposition pattern and of its fields."),
    THREAD_OUTCOME("Thread outcome", "Kourier model",
            "How a dialog ended or paused."),
    THREAD_SETTLED("Thread settled", "Thread outcome",
            "A thread outcome: an assertion stands, every challenge on it is closed and the"
                    + " required ratification is present."),
    THREAD_CLOSED_UNSETTLED("Thread closed unsettled", "Thread outcome",
            "A thread outcome: the curator closed the dialog without a settled assertion."),
    THREAD_SUSPENDED("Thread suspended", "Thread outcome",
            "A thread outcome: the dialog waits for the curator."),
    CHOSEN_DISPOSITION("Chosen disposition", "Kourier model",
            "The value the dialog settled on. For mail triage it is a mail disposition."),
    NO_DISPOSITION_CHOSEN("No disposition chosen", "Kourier model",
            "The Chosen disposition of a dialog that was closed without a settled assertion."),
    SETTLED_RECOMMENDATIONS("Settled recommendations", "Kourier model",
            "The recommendations the outcome rests on."),

    EFFECT_RECORD("Effect record", "Kourier model",
            "The record of one change an effector made outside the kourier because of a"
                    + " disposition. Moving a message to the archive folder is one. This is the"
                    + " meaning of the Effect record pattern."),
    EXTERNAL_EFFECT_TRACKING("External effect tracking", "Kourier model",
            "The purpose of knowing which commits changed the outside world, so that none is"
                    + " undone without a person's confirmation. This is the purpose of the Effect"
                    + " record pattern and of its fields."),
    EFFECT_KIND("Effect kind", "Kourier model",
            "What sort of outside change an effect record is about."),
    MOVE_TO_MAIL_FOLDER("Move to mail folder", "Effect kind",
            "An effect kind: the message was moved to another folder of its store."),
    SET_MAIL_FLAG("Set mail flag", "Effect kind",
            "An effect kind: a flag or category was set on the message in its store."),
    CREATE_REPLY_DRAFT("Create reply draft", "Effect kind",
            "An effect kind: a draft reply was saved in the store. Nothing was sent."),
    EFFECT_REFERENCE("Effect reference", "Kourier model",
            "What the effect touched, in the outside system's own terms, such as the folder a"
                    + " message was moved to."),

    KOURIER_SERVICE("Kourier service", "Kourier model",
            "A participant that reads kouriers and writes commits on them. Each service is an"
                    + " author, and its commits have it as the STAMP author."),
    MAIL_ADAPTER_SERVICE("Mail adapter service", "Kourier service",
            "A kourier service that reads a mail store and launches a kourier for each message."),
    LANGUAGE_SERVICE("Language service", "Kourier service",
            "A kourier service that reads a message's text and proposes recommendations from"
                    + " it."),
    SCORING_SERVICE("Scoring service", "Kourier service",
            "A kourier service that scores recommendations and proposes the likeliest."),
    TURN_POLICY_SERVICE("Turn policy service", "Kourier service",
            "A kourier service that orders the proposals of a round and chooses what comes"
                    + " next. It never writes the record."),
    KERNEL_SERVICE("Kernel service", "Kourier service",
            "A kourier service that checks each bundle, closes each round and writes the"
                    + " disposition."),
    CURATOR_SERVICE("Curator service", "Kourier service",
            "A kourier service that is a person: the owner of the mail, who ratifies, directs"
                    + " another round or closes the dialog."),
    EFFECTOR_SERVICE("Effector service", "Kourier service",
            "A kourier service that carries out a disposition in the mail store."),

    SERVICE_CAPABILITY("Service capability", "Kourier model",
            "What one service can be given: its kind, the topic it handles, the moves it may make"
                    + " and how to reach it. This is the meaning of the Service capability"
                    + " pattern."),
    SERVICE_KIND("Service kind", "Kourier model",
            "Which sort of kourier service a service is, such as a scoring service."),
    SERVICE_MATCHING("Service matching", "Kourier model",
            "The purpose of finding the services for a kourier's outstanding requests. This is"
                    + " the purpose of the Service capability pattern and of its fields."),
    HANDLED_TOPIC("Handled topic", "Kourier model",
            "The request topic a service handles. A service that handles a topic also handles"
                    + " every kind of it."),
    ADMISSIBLE_MOVES("Admissible moves", "Kourier model",
            "The dialog moves a service is allowed to make."),
    MATCH_PRIORITY("Match priority", "Kourier model",
            "The order in which services that handle the same topic are preferred. The lower"
                    + " number is preferred."),
    DELIVERY_LOCATOR("Delivery locator", "Kourier model",
            "Where a kourier for a service is delivered, such as a folder on a host."),
    READS_CONTENT("Reads content", "Kourier model",
            "Whether a service is granted the content key of the kouriers it handles."),
    COORDINATE_SIGNATURE("Coordinate signature", "Kourier model",
            "The view a service computes with, written down so that a replay uses the same."),

    SERVICE_KEY("Service key", "Kourier model",
            "The public keys of a service: the key its signatures are checked with and the key"
                    + " content is granted to. This is the meaning of the Service key pattern."),
    SERVICE_AUTHENTICATION("Service authentication", "Kourier model",
            "The purpose of checking that a commit was written by the service named as its"
                    + " author. This is the purpose of the Service key pattern and of its fields."),
    SIGNATURE_ALGORITHM("Signature algorithm", "Kourier model",
            "The method a signature was made with."),
    ED25519_SIGNATURE("Ed25519 signature", "Signature algorithm",
            "A signature algorithm: Ed25519 as RFC 8032 defines it, with a 32 byte public key"
                    + " and a 64 byte signature."),
    PUBLIC_KEY("Public key", "Kourier model",
            "The bytes of a public key in the plain form of its algorithm."),
    KEY_AGREEMENT_ALGORITHM("Key agreement algorithm", "Kourier model",
            "The method two keys are combined with to reach a shared secret."),
    X25519_KEY_AGREEMENT("X25519 key agreement", "Key agreement algorithm",
            "A key agreement algorithm: X25519 as RFC 7748 defines it, with a 32 byte public"
                    + " key."),
    ENCRYPTION_PUBLIC_KEY("Encryption public key", "Kourier model",
            "The bytes of the public key that content keys are granted to, in the plain form of"
                    + " its key agreement algorithm."),
    CONTENT_GRANT("Content grant", "Kourier model",
            "A content key wrapped for one service key, so that its service can read encrypted"
                    + " content. This is the meaning of the Content grant pattern."),
    CONTENT_CONFIDENTIALITY("Content confidentiality", "Kourier model",
            "The purpose of keeping content unreadable except by the services it is granted to."
                    + " This is the purpose of the Content grant pattern and of its fields."),
    GRANTED_SERVICE_KEY("Granted service key", "Kourier model",
            "The service key a content grant is made to."),
    ONE_TIME_PUBLIC_KEY("One-time public key", "Kourier model",
            "The bytes of a public key made for one grant and used for nothing else."),
    WRAPPED_CONTENT_KEY("Wrapped content key", "Kourier model",
            "A content key encrypted for one service key."),
    CONTENT_CIPHER("Content cipher", "Kourier model",
            "The method content was encrypted with."),
    AES_256_GCM_CIPHER("AES-256-GCM cipher", "Content cipher",
            "A content cipher: AES with a 256 bit key in Galois/Counter Mode, written as a 12"
                    + " byte nonce followed by the ciphertext and its 16 byte tag."),
    PRIOR_SERVICE_KEYS("Prior service keys", "Kourier model",
            "The service keys this key replaces. It is empty for a service's first key."),

    COMMIT_SEAL("Commit seal", "Kourier model",
            "The link and signature of one commit on a kourier: the commits before it, the hash"
                    + " of what it wrote and the author service's signature. This is the meaning"
                    + " of the Commit seal pattern."),
    CHAIN_INTEGRITY("Chain integrity", "Kourier model",
            "The purpose of detecting any change to a kourier's history. This is the purpose of"
                    + " the Commit seal pattern and of its fields."),
    SEALED_COMMIT("Sealed commit", "Kourier model",
            "The STAMP of the commit a seal is for."),
    PRIOR_COMMITS("Prior commits", "Kourier model",
            "The STAMPs of the commits a commit was written after. The launch commit has none, a"
                    + " service's bundle has the heads it read, and a round close has the bundles"
                    + " it joins."),
    PRIOR_COMMIT_HASHES("Prior commit hashes", "Kourier model",
            "The commit hashes of the prior commits, joined end to end in the order of the prior"
                    + " commits."),
    HASH_ALGORITHM("Hash algorithm", "Kourier model",
            "The method a hash was computed with."),
    SHA_256_HASH("SHA-256 hash", "Hash algorithm",
            "A hash algorithm: SHA-256 as FIPS 180-4 defines it, with a 32 byte result."),
    CONTENT_HASH("Content hash", "Kourier model",
            "The hash of everything a commit wrote except its seal."),
    COMMIT_HASH("Commit hash", "Kourier model",
            "The hash of a commit's STAMP values, its prior commit hashes and its content hash."
                    + " It is what the next commit links to and what the signature covers."),
    SIGNING_KEY("Signing key", "Kourier model",
            "The service key record a signature is checked with."),
    SIGNATURE("Signature", "Kourier model",
            "The bytes of the author service's signature over the commit hash."),

    KOURIER_MODULE("Kourier module", "Local module",
            "A local module: the module of the commits on kouriers. Kourier content is instance"
                    + " data and stays out of the knowledge modules."),

    // ── Mail model ───────────────────────────────────────────────────────────────
    MAIL_MODEL("Mail model", "IKE base model concept",
            "What is recorded about a mail message for triage: the message as its headers give"
                    + " it, where a store keeps it, and whether the owner replied."),
    MAIL_MESSAGE("Mail message", "Mail model",
            "One mail message as its own headers describe it, the same wherever a copy is kept."
                    + " This is the meaning of the Mail message pattern."),
    MAIL_MESSAGE_RECORD("Mail message record", "Mail model",
            "The purpose of keeping the facts of a message that triage reads. This is the"
                    + " purpose of the Mail message pattern and of its fields."),
    MESSAGE_IDENTIFIER("Message identifier", "Mail model",
            "The value of the Message-ID header, without the angle brackets. When a message has"
                    + " none, it is the word digest, a colon and the message digest in hex."),
    SUBJECT_LINE("Subject line", "Mail model",
            "The value of the Subject header, decoded to text."),
    SENDER("Sender", "Mail model",
            "The value of the From header."),
    RECIPIENTS("Recipients", "Mail model",
            "The value of the To header. It is empty when the header is absent."),
    COPIED_RECIPIENTS("Copied recipients", "Mail model",
            "The value of the Cc header. It is empty when the header is absent."),
    SENT_TIME("Sent time", "Mail model",
            "The time in the Date header."),
    RECEIVED_TIME("Received time", "Mail model",
            "The time the owner's store received the message."),
    LIST_IDENTIFIER("List identifier", "Mail model",
            "The value of the List-Id header. It is empty for a message that came from no"
                    + " list."),
    AUTHENTICATION_RESULTS("Authentication results", "Mail model",
            "The value of the Authentication-Results header the owner's own mail service added."
                    + " It is empty when there is none."),
    IN_REPLY_TO("In reply to", "Mail model",
            "The value of the In-Reply-To header. It is empty for a message that starts a"
                    + " thread."),
    THREAD_REFERENCES("Thread references", "Mail model",
            "The value of the References header: the message identifiers of the thread so far,"
                    + " separated by spaces."),
    OTHER_HEADERS("Other headers", "Mail model",
            "Further headers that triage reads, one per line as the message has them, such as"
                    + " List-Unsubscribe, Reply-To and Auto-Submitted."),
    MESSAGE_SIZE("Message size", "Mail model",
            "The size of the whole message in bytes."),
    MESSAGE_DIGEST("Message digest", "Mail model",
            "The SHA-256 hash of the message content before it was encrypted."),
    MESSAGE_CONTENT("Message content", "Mail model",
            "The whole message as the store returns it, headers, body and attachments, byte for"
                    + " byte, encrypted with the content cipher."),

    MAIL_STORE_LOCATION("Mail store location", "Mail model",
            "Where one store keeps a message now. A new version is written when the message is"
                    + " moved. This is the meaning of the Mail store location pattern."),
    MAIL_RETRIEVAL("Mail retrieval", "Mail model",
            "The purpose of finding a message in its store again. This is the purpose of the"
                    + " Mail store location pattern and of its fields."),
    MAIL_ACCOUNT("Mail account", "Mail model",
            "The name the owner's configuration gives the account, never a password or a token."),
    MAIL_STORE_KIND("Mail store kind", "Mail model",
            "The sort of store a message is kept in, which decides how it is addressed."),
    IMAP_STORE("IMAP store", "Mail store kind",
            "A mail store kind: a message is addressed by folder, folder validity and message"
                    + " number."),
    MICROSOFT_GRAPH_STORE("Microsoft Graph store", "Mail store kind",
            "A mail store kind: a message is addressed by its immutable identifier."),
    MAIL_FOLDER("Mail folder", "Mail model",
            "The folder the message is in, by the store's own name for it."),
    FOLDER_VALIDITY("Folder validity", "Mail model",
            "The UIDVALIDITY value of an IMAP folder. Message numbers mean nothing once it"
                    + " changes. It is zero for a store that has none."),
    MESSAGE_NUMBER_IN_FOLDER("Message number in folder", "Mail model",
            "The UID of the message in its IMAP folder. It is zero for a store that has none."),
    IMMUTABLE_STORE_IDENTIFIER("Immutable store identifier", "Mail model",
            "The identifier a store promises not to change when the message moves, such as a"
                    + " Microsoft Graph immutable id. It is empty for a store that has none."),

    MAIL_REPLY_STATE("Mail reply state", "Mail model",
            "Whether the owner replied to a message. This is the meaning of the Mail reply state"
                    + " pattern."),
    REPLY_TRACKING("Reply tracking", "Mail model",
            "The purpose of knowing which messages the owner answered. This is the purpose of"
                    + " the Mail reply state pattern and of its fields."),
    OWNER_REPLIED("Owner replied", "Mail model",
            "True when a message the owner sent names this message in its In-Reply-To or"
                    + " References header."),
    REPLY_MESSAGE_IDENTIFIERS("Reply message identifiers", "Mail model",
            "The message identifiers of the owner's replies, separated by spaces. It is empty"
                    + " when there are none."),

    MAIL_TRIAGE("Mail triage", "Mail model",
            "The topic of a request to decide what to do with a mail message."),
    MAIL_DISPOSITION("Mail disposition", "Mail model",
            "What is to be done with a mail message."),
    ARCHIVE_MAIL("Archive mail", "Mail disposition",
            "A mail disposition: file the message, nothing more is needed."),
    REPLY_NEEDED("Reply needed", "Mail disposition",
            "A mail disposition: the owner should answer the message."),
    DEFER_MAIL("Defer mail", "Mail disposition",
            "A mail disposition: show the message again later."),
    DELEGATE_MAIL("Delegate mail", "Mail disposition",
            "A mail disposition: someone else should handle the message."),
    UNSUBSCRIBE_FROM_LIST("Unsubscribe from list", "Mail disposition",
            "A mail disposition: the owner no longer wants mail from this list."),
    MARK_AS_JUNK("Mark as junk", "Mail disposition",
            "A mail disposition: the message is unwanted and its sender is not trusted."),
    KEEP_IN_INBOX("Keep in inbox", "Mail disposition",
            "A mail disposition: leave the message where it is for the owner to read.");

    private final String termName;
    private final String parentName;
    private final String definition;

    KourierTerm(String termName, String parentName, String definition) {
        this.termName = termName;
        this.parentName = parentName;
        this.definition = definition;
    }

    /**
     * The concept's everyday name, which is also its synonym.
     *
     * @return the name
     */
    public String termName() {
        return termName;
    }

    /**
     * The name of the concept's parent: another proposed concept, or one the starter set
     * already has.
     *
     * @return the parent's name
     */
    public String parentName() {
        return parentName;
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
     * The fully qualified name the starter set would declare the concept under.
     *
     * @return the name with the set suffix
     */
    public String fqn() {
        return termName + " (IkeFoundation)";
    }

    /**
     * The UUID the starter set would give the concept.
     *
     * @return the UUID derived from the fully qualified name
     */
    public UUID id() {
        return Ids.foundation(termName);
    }
}
