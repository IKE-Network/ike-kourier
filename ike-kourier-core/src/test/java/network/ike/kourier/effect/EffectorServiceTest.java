package network.ike.kourier.effect;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.api.Effector.Effect;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The effector service against settled kouriers about messages in an IMAP server inside the
 * test, and against the golden settled kourier.
 */
class EffectorServiceTest {

    private static final KourierPattern EFFECT = KourierPattern.EFFECT_RECORD;

    private TestMailbox mailbox;
    private MailFact first;
    private MailFact second;
    private List<TestMailbox.Held> inboxBefore;

    @BeforeEach
    void start() {
        mailbox = new TestMailbox();
        first = mailbox.deliver("one@mail.example.org");
        second = mailbox.deliver("two@mail.example.org", "Dana Example <dana@example.org>",
                "Draft agenda for Thursday, can you confirm?", "");
        inboxBefore = mailbox.held("INBOX");
    }

    @AfterEach
    void stop() {
        mailbox.close();
    }

    private EffectorService service(ImapSettings settings) {
        return new EffectorService(EffectKouriers.EFFECTOR_KEY,
                new ImapEffector(settings, mailbox.password(), DispositionEffects.conservativeDefault()),
                Set.of(EffectKouriers.KERNEL));
    }

    private EffectorService service() {
        return service(mailbox.settings());
    }

    private void assertNothingChanged() {
        assertEquals(inboxBefore, mailbox.held("INBOX"));
        assertEquals(List.of(), mailbox.held("Archive"));
        assertEquals(List.of(), mailbox.held("Junk"));
        assertEquals(List.of(), mailbox.held("Drafts"));
    }

    /** The Effect records of a kourier as effects, in the order of their actions. */
    private static List<Effect> records(List<Commit> kourier) {
        UUID disposition = MailKourier.singleton(kourier.getFirst().kourier(), "disposition");
        List<KourierView.Entry> entries = KourierView.of(kourier).latest(EFFECT);
        List<Effect> effects = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            for (KourierView.Entry entry : entries) {
                if (entry.semantic().equals(EffectorService.effectRecordId(disposition, EffectKouriers.EFFECTOR, i))) {
                    assertEquals(disposition, entry.referencedComponent());
                    assertEquals(EffectKouriers.EFFECTOR, entry.author());
                    effects.add(new Effect(Ids.uuid(entry.field(EFFECT, "Effect kind").getPublicId()),
                            Ids.uuid(entry.field(EFFECT, "Action outcome").getPublicId()),
                            entry.field(EFFECT, "Effect reference").getStringValue(),
                            entry.field(EFFECT, "Outcome message").getStringValue()));
                }
            }
        }
        assertEquals(entries.size(), effects.size());
        return effects;
    }

    /** Checks the shape of the service's commit and that the kourier with it verifies. */
    private static List<Commit> accepted(List<Commit> kourier, Commit commit) {
        List<Commit> heads = KourierFile.heads(kourier);
        List<UUID> headIds = new ArrayList<>();
        long latest = Long.MIN_VALUE;
        for (Commit head : heads) {
            headIds.add(head.id());
            latest = Math.max(latest, head.time());
        }
        assertEquals(EffectKouriers.EFFECTOR, commit.author());
        assertEquals(headIds, commit.priors());
        assertEquals(latest + 1, commit.time());
        for (dev.ikm.tinkar.schema.TinkarMsg record : commit.records()) {
            assertEquals(EFFECT.id(), Ids.uuid(record.getSemanticChronology().getPatternForSemanticPublicId()),
                    "the service writes Effect records and nothing else");
        }
        List<Commit> with = EffectKouriers.with(kourier, commit);
        assertEquals(kourier.getFirst().kourier(), KourierFile.verify(with, EffectKouriers.registry()));
        assertEquals(List.of(commit), KourierFile.heads(with));
        return with;
    }

    @Test
    void aSettledArchiveMovesTheMessageAndWritesOneEffectRecord() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.ARCHIVE_MAIL);
        KourierFile.verify(kourier, EffectKouriers.registry());

        Optional<Commit> commit = service().contribute(kourier);

        assertTrue(commit.isPresent());
        List<Effect> effects = records(accepted(kourier, commit.get()));
        assertEquals(1, effects.size());
        assertEquals(KourierTerm.MOVE_TO_MAIL_FOLDER.id(), effects.getFirst().effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effects.getFirst().outcome(), effects.getFirst().message());
        List<TestMailbox.Held> archived = mailbox.held("Archive");
        assertEquals(1, archived.size());
        assertEquals("<two@mail.example.org>", archived.getFirst().messageIdentifier());
        assertEquals("Archive UIDVALIDITY " + mailbox.validity("Archive") + " UID " + archived.getFirst().uid(),
                effects.getFirst().reference());
        assertEquals(List.of(inboxBefore.getFirst()), mailbox.held("INBOX"));
        assertEquals(List.of(), mailbox.held("Junk"));
        assertEquals(List.of(), mailbox.held("Drafts"));
    }

    @Test
    void aKourierThatHasUsedUpItsHopBudgetIsNotActedOn() {
        List<Commit> atBudget = EffectKouriers.ended(second, KourierTerm.ARCHIVE_MAIL,
                KourierTerm.THREAD_SETTLED, "Golden kernel", 4L);
        KourierFile.verify(atBudget, EffectKouriers.registry());

        assertTrue(service().contribute(atBudget).isEmpty());
        assertNothingChanged();

        List<Commit> oneLeft = EffectKouriers.ended(second, KourierTerm.ARCHIVE_MAIL,
                KourierTerm.THREAD_SETTLED, "Golden kernel", 5L);
        assertTrue(service().contribute(oneLeft).isPresent());
        assertEquals(1, mailbox.held("Archive").size());
    }

    @Test
    void runTwiceTheServiceWritesOneEffectRecordAndActsOnce() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.ARCHIVE_MAIL);
        EffectorService service = service();
        List<Commit> recorded = accepted(kourier, service.contribute(kourier).orElseThrow());
        List<TestMailbox.Held> archived = mailbox.held("Archive");
        List<TestMailbox.Held> inbox = mailbox.held("INBOX");

        Optional<Commit> again = service.contribute(recorded);

        assertTrue(again.isEmpty());
        assertEquals(1, KourierView.of(recorded).latest(EFFECT).size());
        assertEquals(archived, mailbox.held("Archive"));
        assertEquals(inbox, mailbox.held("INBOX"));
    }

    @Test
    void aSettledReplyNeededWritesOneEffectRecordForEachActionFromTheClearHeaderFields() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.REPLY_NEEDED);
        EffectorService service = service();

        List<Commit> recorded = accepted(kourier, service.contribute(kourier).orElseThrow());

        List<Effect> effects = records(recorded);
        assertEquals(2, effects.size());
        assertEquals(KourierTerm.SET_MAIL_FLAG.id(), effects.get(0).effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effects.get(0).outcome(), effects.get(0).message());
        assertEquals(KourierTerm.CREATE_REPLY_DRAFT.id(), effects.get(1).effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effects.get(1).outcome(), effects.get(1).message());
        assertEquals("\\Flagged", mailbox.held("INBOX").get(1).flags());
        assertEquals(inboxBefore.getFirst(), mailbox.held("INBOX").getFirst());
        assertEquals(1, mailbox.held("Drafts").size());
        String draft = mailbox.raw("Drafts").getFirst();
        assertTrue(draft.contains("To: Dana Example <dana@example.org>"), draft);
        assertTrue(draft.contains("Subject: Re: Draft agenda for Thursday, can you confirm?"), draft);
        assertTrue(draft.contains("In-Reply-To: <two@mail.example.org>"), draft);
        assertFalse(draft.contains("invented message body"), draft);

        assertTrue(service.contribute(recorded).isEmpty());
        assertEquals(1, mailbox.held("Drafts").size());
        assertFalse(mailbox.hasSmtp());
    }

    @Test
    void aDispositionThatIsNotThreadSettledCausesNoAction() {
        for (KourierTerm outcome : List.of(KourierTerm.THREAD_SUSPENDED, KourierTerm.THREAD_CLOSED_UNSETTLED)) {
            List<Commit> kourier = EffectKouriers.ended(second, KourierTerm.ARCHIVE_MAIL, outcome, "Golden kernel");
            assertTrue(service().contribute(kourier).isEmpty());
        }
        assertNothingChanged();
    }

    @Test
    void aKourierWithNoDispositionCausesNoAction() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.ARCHIVE_MAIL);

        assertTrue(service().contribute(kourier.subList(0, 4)).isEmpty());
        assertTrue(service().contribute(List.of()).isEmpty());
        assertNothingChanged();
    }

    @Test
    void aDispositionByAServiceThatIsNoKernelCausesNoAction() {
        List<Commit> kourier = EffectKouriers.ended(second, KourierTerm.ARCHIVE_MAIL, KourierTerm.THREAD_SETTLED,
                "Golden language service");
        KourierFile.verify(kourier, EffectKouriers.registry());

        assertTrue(service().contribute(kourier).isEmpty());
        assertNothingChanged();
    }

    @Test
    void aDisabledEffectorChangesNothingAndTheRefusalIsRecordedOnce() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.REPLY_NEEDED);
        EffectorService service = service(mailbox.settings().withEnabled(false));

        List<Commit> recorded = accepted(kourier, service.contribute(kourier).orElseThrow());

        List<Effect> effects = records(recorded);
        assertEquals(2, effects.size());
        for (Effect effect : effects) {
            assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
            assertEquals("The effector is not enabled.", effect.message());
        }
        assertNothingChanged();
        assertTrue(service.contribute(recorded).isEmpty());
    }

    @Test
    void aStaleUidValidityIsRecordedAsRefusedAndNothingChanges() {
        MailLocation at = second.location();
        MailFact moved = new MailFact(second.messageIdentifier(), second.subjectLine(), second.sender(),
                second.recipients(), second.copiedRecipients(), second.sentTime(), second.receivedTime(),
                second.listIdentifier(), second.authenticationResults(), second.inReplyTo(),
                second.threadReferences(), second.otherHeaders(), second.messageSize(), second.messageDigest(),
                second.messageContent(),
                new MailLocation(at.account(), at.storeKind(), at.folder(), at.folderValidity() + 7,
                        at.messageNumber(), ""),
                false, "");
        List<Commit> kourier = EffectKouriers.settled(moved, KourierTerm.ARCHIVE_MAIL);

        List<Effect> effects = records(accepted(kourier, service().contribute(kourier).orElseThrow()));

        assertEquals(1, effects.size());
        assertEquals(MailEffector.ACTION_REFUSED, effects.getFirst().outcome());
        assertTrue(effects.getFirst().message().contains("UIDVALIDITY"), effects.getFirst().message());
        assertNothingChanged();
    }

    @Test
    void theGoldenSettledKourierIsRecordedAsRefusedBecauseItsMessageIsNotInThisStore() throws IOException {
        List<Commit> golden = KourierFile.read(Files.readAllBytes(Path.of("golden", "mail-settled.kourier.pb")));

        List<Commit> recorded = accepted(golden, service().contribute(golden).orElseThrow());

        List<Effect> effects = records(recorded);
        assertEquals(2, effects.size(), "Reply needed has two actions");
        assertEquals(KourierTerm.SET_MAIL_FLAG.id(), effects.get(0).effectKind());
        assertEquals(KourierTerm.CREATE_REPLY_DRAFT.id(), effects.get(1).effectKind());
        for (Effect effect : effects) {
            assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
        }
        assertNothingChanged();
        assertTrue(service().contribute(recorded).isEmpty());
    }

    @Test
    void anExceptionFromTheMailStoreBecomesActionFailed() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.ARCHIVE_MAIL);
        EffectorService service = service();
        mailbox.close();

        List<Effect> effects = records(accepted(kourier, service.contribute(kourier).orElseThrow()));

        assertEquals(1, effects.size());
        assertEquals(KourierTerm.MOVE_TO_MAIL_FOLDER.id(), effects.getFirst().effectKind());
        assertEquals(MailEffector.ACTION_FAILED, effects.getFirst().outcome());
        assertTrue(effects.getFirst().message().startsWith("The mail store reported: "),
                effects.getFirst().message());
    }

    @Test
    void anEffectorThatThrowsBecomesOneActionFailedRecord() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.ARCHIVE_MAIL);
        EffectorService service = new EffectorService(EffectKouriers.EFFECTOR_KEY, new BrokenEffector(),
                Set.of(EffectKouriers.KERNEL));

        List<Effect> effects = records(accepted(kourier, service.contribute(kourier).orElseThrow()));

        assertEquals(1, effects.size());
        assertEquals(MailEffector.ACTION_FAILED, effects.getFirst().outcome());
        assertEquals("The effector failed: the store went away", effects.getFirst().message());
        assertNothingChanged();
    }

    @Test
    void theCommitFollowsFromTheCommitsShownAndWhatTheStoreReturned() {
        List<Commit> kourier = EffectKouriers.settled(first, KourierTerm.KEEP_IN_INBOX);

        Commit once = service().contribute(kourier).orElseThrow();
        Commit twice = service().contribute(kourier).orElseThrow();

        assertEquals(once.id(), twice.id());
        assertArrayEquals(once.contentHash(), twice.contentHash());
        assertTrue(Arrays.equals(once.hash(), twice.hash()));
        List<Effect> effects = records(accepted(kourier, once));
        assertEquals(1, effects.size());
        assertEquals(MailEffector.ACTION_COMPLETED, effects.getFirst().outcome());
        assertNothingChanged();
    }

    @Test
    void theServiceOpensNoContentAndHoldsNoGrant() {
        List<Commit> kourier = EffectKouriers.settled(second, KourierTerm.ARCHIVE_MAIL);
        boolean granted = false;
        for (KourierView.Entry grant : KourierView.of(kourier).latest(KourierPattern.CONTENT_GRANT)) {
            granted |= EffectKouriers.EFFECTOR_KEY.keySemantic().equals(Ids.uuid(
                    grant.field(KourierPattern.CONTENT_GRANT, "Granted service key").getPublicId()));
        }

        assertFalse(granted, "the registry declares the effector service as not reading content");
        assertTrue(EffectKouriers.registry().readersFor(KourierTerm.MAIL_TRIAGE.id()).stream()
                .noneMatch(key -> key.service().equals(EffectKouriers.EFFECTOR)));
        assertTrue(service().contribute(kourier).isPresent());
    }

    /** An effector whose store fails in a way it does not catch. */
    private static final class BrokenEffector implements MailEffector {

        @Override
        public Effect apply(UUID chosenDisposition, MailLocation location) {
            throw new IllegalStateException("the store went away");
        }

        @Override
        public List<Effect> carryOut(UUID chosenDisposition, MailLocation location,
                                     Optional<ReplyHeaders> replyHeaders) {
            throw new IllegalStateException("the store went away");
        }
    }
}
