package network.ike.kourier;

import dev.ikm.tinkar.schema.DiTree;
import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.IntToIntMap;
import dev.ikm.tinkar.schema.IntToMultipleIntMap;
import dev.ikm.tinkar.schema.Vertex;
import dev.ikm.tinkar.schema.VertexUUID;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The identities and the launch commit of a mail triage kourier.
 *
 * <p>Every UUID here follows from the Message-ID or from the kourier's UUID, so two nodes that
 * see the same message launch the same kourier and a second launch is a duplicate.
 */
public final class MailKourier {

    private MailKourier() {
    }

    /**
     * The UUID of the kourier for a mail message: derived from the Message identifier in the
     * namespace of the Mail triage kourier concept.
     *
     * @param messageIdentifier the Message identifier field's value
     * @return the kourier's UUID
     */
    public static UUID kourierId(String messageIdentifier) {
        return Ids.t5(KourierTerm.MAIL_TRIAGE_KOURIER.id(), messageIdentifier);
    }

    /**
     * The UUID of a semantic that a kourier has one of, such as its envelope.
     *
     * @param kourier the kourier's UUID
     * @param role    the semantic's role: {@code "envelope"}, {@code "mail-message"},
     *                {@code "mail-store-location"}, {@code "mail-reply-state"} or
     *                {@code "disposition"}
     * @return the semantic's UUID
     */
    public static UUID singleton(UUID kourier, String role) {
        return Ids.t5(kourier, role);
    }

    /**
     * The UUID of a request on a kourier, by its topic.
     *
     * @param kourier the kourier's UUID
     * @param topic   the request topic concept
     * @return the Kourier request semantic's UUID
     */
    public static UUID requestId(UUID kourier, UUID topic) {
        return Ids.t5(kourier, "request|" + topic);
    }

    /**
     * The UUID of the performance that satisfies a request.
     *
     * @param request the Kourier request semantic's UUID
     * @return the Kourier performance semantic's UUID
     */
    public static UUID performanceId(UUID request) {
        return Ids.t5(request, "performance");
    }

    /**
     * The UUID of a recommendation: derived from the station and the idempotence key of the
     * move, which is the target, the move, the operation and the value. A station that makes
     * the same move twice writes the same semantic.
     *
     * @param kourier   the kourier's UUID
     * @param station   the station making the move
     * @param target    the component the move is about
     * @param move      the Dialog move concept
     * @param operation the Recommended operation concept
     * @param value     the Recommended value
     * @return the Recommendation semantic's UUID
     */
    public static UUID recommendationId(UUID kourier, UUID station, UUID target, UUID move, UUID operation,
                                        UUID value) {
        return Ids.t5(kourier, "recommendation|" + station + "|" + target + "|" + move + "|" + operation
                + "|" + value);
    }

    /**
     * The UUID of a station's score of a recommendation.
     *
     * @param recommendation the Recommendation semantic's UUID
     * @param station        the scoring station
     * @param scoreKind      the Score kind concept
     * @return the Recommendation score semantic's UUID
     */
    public static UUID scoreId(UUID recommendation, UUID station, UUID scoreKind) {
        return Ids.t5(recommendation, "score|" + station + "|" + scoreKind);
    }

    /**
     * The UUID of a round's close.
     *
     * @param kourier the kourier's UUID
     * @param round   the round number, from one
     * @return the Round close semantic's UUID
     */
    public static UUID roundCloseId(UUID kourier, long round) {
        return Ids.t5(kourier, "round-close|" + round);
    }

    /**
     * Builds the launch commit of a mail triage kourier: the kourier concept, its envelope, the
     * mail message record, its store location and reply state, and one outstanding request to
     * triage the message. The commit's time is the message's received time.
     *
     * @param fact      the message, as the mail adapter reports it
     * @param policy    the UUID of the turn policy's rule source
     * @param hopBudget the number of further commits the kourier may receive
     * @param key       the mail adapter station's key
     * @return the signed launch commit
     */
    public static Commit launch(MailFact fact, UUID policy, long hopBudget, StationKey key) {
        UUID kourier = kourierId(fact.messageIdentifier());
        UUID message = singleton(kourier, "mail-message");
        UUID topic = KourierTerm.MAIL_TRIAGE.id();
        UUID request = requestId(kourier, topic);
        MailLocation location = fact.location();
        return new CommitBuilder(kourier, key.station(), KourierTerm.KOURIER_MODULE.id(),
                fact.receivedTime().toEpochMilli(), List.of())
                .concept(kourier)
                .semantic(singleton(kourier, "envelope"), KourierPattern.KOURIER_ENVELOPE, kourier,
                        KourierTerm.MAIL_TRIAGE_KOURIER.id(), message, Set.of(topic), policy, hopBudget)
                .semantic(message, KourierPattern.MAIL_MESSAGE, kourier,
                        fact.messageIdentifier(), fact.subjectLine(), fact.sender(), fact.recipients(),
                        fact.copiedRecipients(), fact.sentTime(), fact.receivedTime(), fact.listIdentifier(),
                        fact.authenticationResults(), fact.inReplyTo(), fact.threadReferences(),
                        fact.otherHeaders(), fact.messageSize(), fact.messageDigest())
                .semantic(singleton(kourier, "mail-store-location"), KourierPattern.MAIL_STORE_LOCATION, message,
                        location.account(), location.storeKind(), location.folder(), location.folderValidity(),
                        location.messageNumber(), location.immutableIdentifier())
                .semantic(singleton(kourier, "mail-reply-state"), KourierPattern.MAIL_REPLY_STATE, message,
                        fact.ownerReplied(), fact.replyMessageIdentifiers())
                .semantic(request, KourierPattern.KOURIER_REQUEST, kourier,
                        topic, requestTree(request, topic), KourierTerm.REQUEST_OUTSTANDING.id(), "")
                .seal(key);
    }

    /**
     * A minimal ANF request statement tree: the statement, its context with the topic, and a
     * request circumstance.
     *
     * @param semantic the UUID of the semantic the tree is a field of, the seed of its vertex
     *                 UUIDs
     * @param topic    the topic concept
     * @return the tree
     */
    public static DiTree requestTree(UUID semantic, UUID topic) {
        UUID kind = Ids.foundation("Request circumstance");
        return tree(
                vertex(semantic, 0, Ids.foundation("ANF statement"), Ids.foundation("ANF statement kind"), kind),
                vertex(semantic, 1, Ids.foundation("ANF context"), null, null),
                vertex(semantic, 2, Ids.foundation("ANF topic"), Ids.CONCEPT_REFERENCE, topic),
                vertex(semantic, 3, kind, null, null))
                .addPredecessorMap(edge(1, 0)).addPredecessorMap(edge(2, 1)).addPredecessorMap(edge(3, 0))
                .addSuccessorMap(children(0, 1, 3)).addSuccessorMap(children(1, 2))
                .build();
    }

    /**
     * A minimal ANF performance statement tree: the statement, its context with the topic, and a
     * performance circumstance whose disposition is what became of the request.
     *
     * @param semantic    the UUID of the semantic the tree is a field of
     * @param topic       the topic concept
     * @param disposition the concept that says what became of the request
     * @return the tree
     */
    public static DiTree performanceTree(UUID semantic, UUID topic, UUID disposition) {
        UUID kind = Ids.foundation("Performance circumstance");
        return tree(
                vertex(semantic, 0, Ids.foundation("ANF statement"), Ids.foundation("ANF statement kind"), kind),
                vertex(semantic, 1, Ids.foundation("ANF context"), null, null),
                vertex(semantic, 2, Ids.foundation("ANF topic"), Ids.CONCEPT_REFERENCE, topic),
                vertex(semantic, 3, kind, null, null),
                vertex(semantic, 4, Ids.foundation("ANF disposition"), Ids.CONCEPT_REFERENCE, disposition))
                .addPredecessorMap(edge(1, 0)).addPredecessorMap(edge(2, 1)).addPredecessorMap(edge(3, 0))
                .addPredecessorMap(edge(4, 3))
                .addSuccessorMap(children(0, 1, 3)).addSuccessorMap(children(1, 2))
                .addSuccessorMap(children(3, 4))
                .build();
    }

    private static DiTree.Builder tree(Vertex... vertices) {
        DiTree.Builder tree = DiTree.newBuilder().setRoot(0);
        for (Vertex vertex : vertices) {
            tree.addVertices(vertex);
        }
        return tree;
    }

    private static Vertex vertex(UUID semantic, int index, UUID meaning, UUID propertyKey, UUID propertyValue) {
        UUID id = Ids.t5(semantic, "vertex|" + index);
        Vertex.Builder vertex = Vertex.newBuilder()
                .setVertexUuid(VertexUUID.newBuilder()
                        .setMostSignificantBits(id.getMostSignificantBits())
                        .setLeastSignificantBits(id.getLeastSignificantBits()))
                .setIndex(index)
                .setMeaningPublicId(Ids.pb(meaning));
        if (propertyKey != null) {
            vertex.addProperties(Vertex.Property.newBuilder()
                    .setPublicId(Ids.pb(propertyKey))
                    .setField(Field.newBuilder().setPublicId(Ids.pb(propertyValue))));
        }
        return vertex.build();
    }

    private static IntToIntMap edge(int child, int parent) {
        return IntToIntMap.newBuilder().setSource(child).setTarget(parent).build();
    }

    private static IntToMultipleIntMap children(int parent, int... children) {
        IntToMultipleIntMap.Builder map = IntToMultipleIntMap.newBuilder().setSource(parent);
        for (int child : children) {
            map.addTargets(child);
        }
        return map.build();
    }
}
