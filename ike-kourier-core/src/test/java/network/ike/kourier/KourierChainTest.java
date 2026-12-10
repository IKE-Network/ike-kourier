package network.ike.kourier;

import com.google.protobuf.ByteString;
import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.api.CapabilityRegistry;
import network.ike.kourier.api.ServiceKeys;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the chain on the golden kouriers: verification, the two-headed round, merging, and
 * the refusals a station must make.
 */
class KourierChainTest {

    private static final RegistryFile REGISTRY = RegistryFile.read(GoldenKouriers.registry(), UUID::equals);

    private static KourierException refused(List<Commit> commits, ServiceKeys keys) {
        return assertThrows(KourierException.class, () -> KourierFile.verify(commits, keys));
    }

    /** Rebuilds a commit with one record's first text or bytes field changed, leaving the seal as it was. */
    private static Commit withChangedText(Commit commit) {
        List<TinkarMsg> records = new ArrayList<>();
        boolean changed = false;
        for (TinkarMsg record : commit.records()) {
            if (!changed && record.hasSemanticChronology()) {
                SemanticChronology semantic = record.getSemanticChronology();
                SemanticVersion.Builder version = semantic.getSemanticVersions(0).toBuilder();
                for (int i = 0; i < version.getFieldsCount() && !changed; i++) {
                    if (version.getFields(i).hasStringValue()) {
                        version.setFields(i, Field.newBuilder().setStringValue("changed"));
                        changed = true;
                    } else if (version.getFields(i).hasBytesValue()) {
                        version.setFields(i, Field.newBuilder().setBytesValue(ByteString.copyFromUtf8("changed")));
                        changed = true;
                    }
                }
                record = TinkarMsg.newBuilder()
                        .setSemanticChronology(semantic.toBuilder().setSemanticVersions(0, version)).build();
            }
            records.add(record);
        }
        assertTrue(changed);
        return new Commit(commit.stamp(), records, commit.seal());
    }

    @Test
    void everyGoldenKourierVerifies() {
        UUID kourier = MailKourier.kourierId(GoldenKouriers.message().messageIdentifier());
        assertEquals(kourier, KourierFile.verify(GoldenKouriers.fresh(), REGISTRY));
        assertEquals(kourier, KourierFile.verify(GoldenKouriers.midRound(), REGISTRY));
        assertEquals(kourier, KourierFile.verify(GoldenKouriers.settled(), REGISTRY));
    }

    @Test
    void aKourierReadBackFromItsBytesIsTheSameKourier() {
        byte[] bytes = KourierFile.bytes(GoldenKouriers.settled());
        List<Commit> read = KourierFile.read(bytes);
        assertEquals(6, read.size());
        KourierFile.verify(read, REGISTRY);
        assertArrayEquals(bytes, KourierFile.bytes(read));
    }

    @Test
    void theMiddleOfARoundHasTwoHeadsAndTheCloseJoinsThem() {
        assertEquals(1, KourierFile.heads(GoldenKouriers.fresh()).size());
        List<Commit> heads = KourierFile.heads(GoldenKouriers.midRound());
        assertEquals(2, heads.size());
        Commit launch = GoldenKouriers.fresh().getFirst();
        for (Commit head : heads) {
            assertEquals(List.of(launch.id()), head.priors());
        }
        List<Commit> settled = GoldenKouriers.settled();
        assertEquals(1, KourierFile.heads(settled).size());
        assertEquals(List.of(heads.get(0).id(), heads.get(1).id()), settled.get(3).priors());
    }

    @Test
    void anEarlierKourierFileIsTheStartOfALaterOne() {
        byte[] fresh = KourierFile.bytes(GoldenKouriers.fresh());
        byte[] mid = KourierFile.bytes(GoldenKouriers.midRound());
        byte[] settled = KourierFile.bytes(GoldenKouriers.settled());
        assertArrayEquals(fresh, Arrays.copyOf(mid, fresh.length));
        assertArrayEquals(mid, Arrays.copyOf(settled, mid.length));
    }

    @Test
    void mergingIsAUnionAndReceivingTwiceChangesNothing() {
        List<Commit> settled = GoldenKouriers.settled();
        List<Commit> onlyScoring = List.of(settled.get(0), settled.get(1));
        List<Commit> onlyLanguage = List.of(settled.get(0), settled.get(2));
        List<Commit> merged = KourierFile.merge(onlyLanguage, onlyScoring);
        assertArrayEquals(KourierFile.bytes(GoldenKouriers.midRound()), KourierFile.bytes(merged));
        assertArrayEquals(KourierFile.bytes(merged), KourierFile.bytes(KourierFile.merge(merged, onlyScoring)));
        assertArrayEquals(KourierFile.bytes(settled), KourierFile.bytes(KourierFile.merge(settled, merged)));
    }

    @Test
    void theRequestIsOutstandingUntilThePerformanceIsAttached() {
        assertEquals(1, KourierView.of(GoldenKouriers.fresh()).outstandingRequests().size());
        assertEquals(1, KourierView.of(GoldenKouriers.midRound()).outstandingRequests().size());
        KourierView settled = KourierView.of(GoldenKouriers.settled());
        assertEquals(0, settled.outstandingRequests().size());
        assertEquals(1, settled.latest(KourierPattern.KOURIER_PERFORMANCE).size());
        assertEquals(1, settled.latest(KourierPattern.KOURIER_DISPOSITION).size());
        assertEquals(3, settled.latest(KourierPattern.RECOMMENDATION).size());
    }

    @Test
    void changedContentIsRefused() {
        List<Commit> commits = new ArrayList<>(GoldenKouriers.settled());
        commits.set(2, withChangedText(commits.get(2)));
        assertTrue(refused(commits, REGISTRY).getMessage().contains("content hash"));
    }

    @Test
    void aMissingPriorCommitIsRefused() {
        List<Commit> commits = new ArrayList<>(GoldenKouriers.settled());
        commits.remove(1);
        assertTrue(refused(commits, REGISTRY).getMessage().contains("prior commit is missing"));
    }

    @Test
    void aChangedSignatureIsRefused() {
        List<Commit> commits = new ArrayList<>(GoldenKouriers.fresh());
        Commit launch = commits.getFirst();
        int index = KourierPattern.COMMIT_SEAL.indexOf("Signature");
        byte[] signature = launch.signature();
        signature[0] ^= 1;
        SemanticVersion.Builder version = launch.seal().getSemanticVersions(0).toBuilder()
                .setFields(index, Field.newBuilder().setBytesValue(ByteString.copyFrom(signature)));
        commits.set(0, new Commit(launch.stamp(), launch.records(),
                launch.seal().toBuilder().setSemanticVersions(0, version).build()));
        assertTrue(refused(commits, REGISTRY).getMessage().contains("signature does not verify"));
    }

    @Test
    void anUntrustedKeyAndAnotherServicesKeyAreRefused() {
        ServiceKeys none = keySemantic -> Optional.empty();
        assertTrue(refused(GoldenKouriers.fresh(), none).getMessage().contains("not a trusted service key"));
        ServiceKey kernel = GoldenKouriers.key("Golden kernel");
        ServiceKeys wrong = keySemantic -> Optional.of(kernel);
        assertTrue(refused(GoldenKouriers.fresh(), wrong).getMessage().contains("another service"));
    }

    @Test
    void aLaunchCommitWithoutTheEnvelopeIsRefused() {
        ServiceKey adapter = GoldenKouriers.key("Golden mail adapter");
        UUID kourier = MailKourier.kourierId("no-envelope@mail.example.org");
        UUID topic = KourierTerm.MAIL_TRIAGE.id();
        UUID request = MailKourier.requestId(kourier, topic);
        Commit launch = new CommitBuilder(kourier, adapter.service(), KourierTerm.KOURIER_MODULE.id(), 1L, List.of())
                .semantic(request, KourierPattern.KOURIER_REQUEST, kourier, topic,
                        MailKourier.requestTree(request, topic), KourierTerm.REQUEST_OUTSTANDING.id(), "")
                .seal(adapter);
        assertTrue(refused(List.of(launch), REGISTRY).getMessage().contains("envelope"));
    }

    @Test
    void aGrantedServiceReadsTheWholeMessage() {
        List<Commit> fresh = GoldenKouriers.fresh();
        byte[] content = GoldenKouriers.message().messageContent();
        assertArrayEquals(content, MailKourier.messageContent(fresh, GoldenKouriers.key("Golden language service")));
        assertArrayEquals(content, MailKourier.messageContent(fresh, GoldenKouriers.key("Golden curator")));
    }

    @Test
    void aServiceWithoutAGrantCannotReadTheMessage() {
        List<Commit> fresh = GoldenKouriers.fresh();
        assertThrows(KourierException.class,
                () -> MailKourier.messageContent(fresh, GoldenKouriers.key("Golden scoring service")));
        String file = new String(KourierFile.bytes(fresh), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(file.contains("Draft agenda for Thursday"), "the subject line is a header field, in the clear");
        assertTrue(!file.contains("Open items from last week"), "the body is not in the file in the clear");
    }

    @Test
    void groundsTextIsEncryptedAndRepeatable() {
        List<Commit> settled = GoldenKouriers.settled();
        KourierView.Entry byLanguage = null;
        for (KourierView.Entry entry : KourierView.of(settled).latest(KourierPattern.RECOMMENDATION)) {
            if (entry.author().equals(GoldenKouriers.service("Golden language service"))) {
                byLanguage = entry;
            }
        }
        UUID recommendation = byLanguage.semantic();
        assertEquals(GoldenKouriers.GROUNDS,
                MailKourier.groundsText(settled, recommendation, GoldenKouriers.key("Golden curator")));
        assertThrows(KourierException.class,
                () -> MailKourier.groundsText(settled, recommendation, GoldenKouriers.key("Golden kernel")));
        String file = new String(KourierFile.bytes(settled), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(!file.contains("confirm an agenda"), "grounds text is not in the file in the clear");
        byte[] contentKey = MailKourier.contentKey(settled, GoldenKouriers.key("Golden curator"));
        UUID kourier = settled.getFirst().kourier();
        assertArrayEquals(ContentCrypto.encryptText(contentKey, kourier, recommendation, "a reason"),
                ContentCrypto.encryptText(contentKey, kourier, recommendation, "a reason"));
        assertThrows(KourierException.class, () -> ContentCrypto.decryptText(contentKey, kourier, UUID.randomUUID(),
                ContentCrypto.encryptText(contentKey, kourier, recommendation, "a reason")));
    }

    @Test
    void theRegistryNamesTheReaders() {
        List<ServiceKey> readers = REGISTRY.readersFor(KourierTerm.MAIL_TRIAGE.id());
        assertEquals(2, readers.size());
        assertTrue(readers.stream().noneMatch(k -> k.service().equals(GoldenKouriers.service("Golden scoring service"))));
    }

    /** The golden registry with further Service key semantics for the language service appended. */
    private static RegistryFile registryWith(Object[]... keysAndPriors) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.writeBytes(GoldenKouriers.registry());
        for (Object[] entry : keysAndPriors) {
            ServiceKey key = (ServiceKey) entry[0];
            List<?> priors = (List<?>) entry[1];
            SemanticVersion.Builder version = SemanticVersion.newBuilder()
                    .setStampChronologyPublicId(Ids.pb(UUID.nameUUIDFromBytes(new byte[] {1})))
                    .addFields(CommitBuilder.field(FieldType.CONCEPT, KourierTerm.ED25519_SIGNATURE.id()))
                    .addFields(CommitBuilder.field(FieldType.BYTE_ARRAY, key.publicKey()))
                    .addFields(CommitBuilder.field(FieldType.CONCEPT, KourierTerm.X25519_KEY_AGREEMENT.id()))
                    .addFields(CommitBuilder.field(FieldType.BYTE_ARRAY, key.encryptionPublicKey()))
                    .addFields(CommitBuilder.field(FieldType.ID_LIST, priors));
            try {
                TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                        .setPublicId(Ids.pb(key.keySemantic()))
                        .setReferencedComponentPublicId(Ids.pb(key.service()))
                        .setPatternForSemanticPublicId(Ids.pb(KourierPattern.SERVICE_KEY.id()))
                        .addSemanticVersions(version)).build().writeDelimitedTo(out);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return RegistryFile.read(out.toByteArray(), UUID::equals);
    }

    @Test
    void theCurrentKeyIsTheOneNoOtherKeyReplaces() {
        UUID language = GoldenKouriers.service("Golden language service");
        UUID keyOne = ServiceKey.keySemanticId(language, 1);
        ServiceKey keyTwo = ServiceKey.testKeyFromSeed(language, 2, "rotation test 2");
        ServiceKey keyThree = ServiceKey.testKeyFromSeed(language, 3, "rotation test 3");
        assertEquals(keyOne, REGISTRY.currentKey(language).orElseThrow().keySemantic());

        RegistryFile rotated = registryWith(new Object[] {keyTwo, List.of(keyOne)});
        assertEquals(keyTwo.keySemantic(), rotated.currentKey(language).orElseThrow().keySemantic());
        assertTrue(rotated.readersFor(KourierTerm.MAIL_TRIAGE.id()).stream()
                .anyMatch(k -> k.keySemantic().equals(keyTwo.keySemantic())));
        assertTrue(rotated.key(keyOne).isPresent(), "the replaced key still verifies old commits");

        RegistryFile pruned = registryWith(new Object[] {keyThree, List.of(keyTwo.keySemantic())},
                new Object[] {keyTwo, List.of(keyOne)});
        assertEquals(keyThree.keySemantic(), pruned.currentKey(language).orElseThrow().keySemantic());

        RegistryFile ambiguous = registryWith(new Object[] {keyTwo, List.of()});
        assertThrows(KourierException.class, () -> ambiguous.currentKey(language));
        assertTrue(REGISTRY.currentKey(UUID.randomUUID()).isEmpty());
    }

    @Test
    void aGrantOpensOnlyForItsServiceAndKourier() {
        ServiceKey language = GoldenKouriers.key("Golden language service");
        ServiceKey scoring = GoldenKouriers.key("Golden scoring service");
        UUID kourier = GoldenKouriers.fresh().getFirst().kourier();
        java.security.SecureRandom random = ServiceKey.testRandom("grant test");
        byte[] contentKey = ContentCrypto.newContentKey(random);
        ContentCrypto.Grant grant = ContentCrypto.grant(contentKey, kourier, language, random);
        assertArrayEquals(contentKey, ContentCrypto.open(grant, kourier, language));
        assertThrows(KourierException.class, () -> ContentCrypto.open(grant, kourier, scoring));
        assertThrows(KourierException.class, () -> ContentCrypto.open(grant, UUID.randomUUID(), language));
        byte[] encrypted = ContentCrypto.encrypt(contentKey, kourier, new byte[] {1, 2, 3}, random);
        assertThrows(KourierException.class, () -> ContentCrypto.decrypt(contentKey, UUID.randomUUID(), encrypted));
    }

    @Test
    void aServiceThatReadsCanGrantAnotherService() {
        List<Commit> fresh = GoldenKouriers.fresh();
        ServiceKey curator = GoldenKouriers.key("Golden curator");
        ServiceKey scoring = GoldenKouriers.key("Golden scoring service");
        UUID kourier = fresh.getFirst().kourier();
        UUID message = MailKourier.singleton(kourier, "mail-message");
        CommitBuilder builder = new CommitBuilder(kourier, curator.service(), KourierTerm.KOURIER_MODULE.id(),
                fresh.getFirst().time() + 5, fresh);
        MailKourier.grant(builder, kourier, message, MailKourier.contentKey(fresh, curator),
                REGISTRY.key(scoring.keySemantic()).orElseThrow(), ServiceKey.testRandom("regrant"));
        List<Commit> granted = KourierFile.order(List.of(fresh.getFirst(), builder.seal(curator)));
        KourierFile.verify(granted, REGISTRY);
        assertArrayEquals(GoldenKouriers.message().messageContent(), MailKourier.messageContent(granted, scoring));
    }

    @Test
    void aServiceCannotSignAnotherServicesCommit() {
        Commit launch = GoldenKouriers.fresh().getFirst();
        CommitBuilder builder = new CommitBuilder(launch.kourier(), GoldenKouriers.service("Golden kernel"),
                KourierTerm.KOURIER_MODULE.id(), launch.time() + 5, List.of(launch));
        assertThrows(KourierException.class, () -> builder.seal(GoldenKouriers.key("Golden curator")));
    }

    @Test
    void theHashDoesNotDependOnHowAPublicIdIsWritten() {
        TinkarMsg record = GoldenKouriers.fresh().getFirst().records().getFirst();
        TinkarMsg asText;
        if (record.hasConceptChronology()) {
            asText = TinkarMsg.newBuilder().setConceptChronology(record.getConceptChronology().toBuilder()
                    .setPublicId(text(record.getConceptChronology().getPublicId()))).build();
        } else {
            asText = TinkarMsg.newBuilder().setSemanticChronology(record.getSemanticChronology().toBuilder()
                    .setPublicId(text(record.getSemanticChronology().getPublicId()))).build();
        }
        assertArrayEquals(Canonical.record(record), Canonical.record(asText));
    }

    @Test
    void theRegistryMatchesServicesToTheTopicInOrderOfPreference() {
        List<CapabilityRegistry.Capability> services = REGISTRY.servicesFor(KourierTerm.MAIL_TRIAGE.id());
        assertEquals(5, services.size());
        assertEquals(GoldenKouriers.service("Golden mail adapter"), services.getFirst().service());
        assertEquals(0, REGISTRY.servicesFor(KourierTerm.MAIL_DISPOSITION.id()).size());
    }

    private static PublicId text(PublicId id) {
        return PublicId.newBuilder().addUuids(Ids.uuid(id).toString()).build();
    }
}
