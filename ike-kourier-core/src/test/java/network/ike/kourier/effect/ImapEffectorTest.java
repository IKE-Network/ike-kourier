package network.ike.kourier.effect;

import jakarta.mail.Flags;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.Effector.Effect;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The IMAP effector against an IMAP server inside the test. Each test places three invented
 * messages in INBOX, acts on the second, and checks the whole account afterwards.
 */
class ImapEffectorTest {

    private TestMailbox mailbox;
    private MailFact first;
    private MailFact second;
    private MailFact third;
    private List<TestMailbox.Held> inboxBefore;

    @BeforeEach
    void start() {
        mailbox = new TestMailbox();
        first = mailbox.deliver("one@mail.example.org");
        second = mailbox.deliver("two@mail.example.org", "Dana Example <dana@example.org>",
                "Draft agenda for Thursday, can you confirm?", "<zero@mail.example.org>");
        third = mailbox.deliver("three@mail.example.org");
        inboxBefore = mailbox.held("INBOX");
        assertEquals(3, inboxBefore.size());
    }

    @AfterEach
    void stop() {
        mailbox.close();
    }

    private ImapEffector effector() {
        return new ImapEffector(mailbox.settings(), mailbox.password(), DispositionEffects.conservativeDefault());
    }

    private ImapEffector effector(ImapSettings settings) {
        return new ImapEffector(settings, mailbox.password(), DispositionEffects.conservativeDefault());
    }

    private static ReplyHeaders headers(MailFact fact) {
        return new ReplyHeaders(fact.messageIdentifier(), fact.subjectLine(), fact.sender(),
                fact.threadReferences());
    }

    private List<Effect> carryOut(ImapEffector effector, KourierTerm disposition, MailFact fact) {
        return effector.carryOut(disposition.id(), fact.location(), Optional.of(headers(fact)));
    }

    private void assertNothingChanged() {
        assertEquals(inboxBefore, mailbox.held("INBOX"));
        assertEquals(List.of(), mailbox.held("Archive"));
        assertEquals(List.of(), mailbox.held("Junk"));
        assertEquals(List.of(), mailbox.held("Drafts"));
    }

    private static Effect only(List<Effect> effects) {
        assertEquals(1, effects.size());
        return effects.getFirst();
    }

    private void assertMovedSecondTo(String folder, Effect effect) {
        assertEquals(KourierTerm.MOVE_TO_MAIL_FOLDER.id(), effect.effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effect.outcome(), effect.message());
        List<TestMailbox.Held> moved = mailbox.held(folder);
        assertEquals(1, moved.size());
        assertEquals("<two@mail.example.org>", moved.getFirst().messageIdentifier());
        assertEquals(folder + " UIDVALIDITY " + mailbox.validity(folder) + " UID " + moved.getFirst().uid(),
                effect.reference());
        assertEquals(List.of(inboxBefore.get(0), inboxBefore.get(2)), mailbox.held("INBOX"));
        for (String other : List.of("Archive", "Junk", "Drafts")) {
            if (!other.equals(folder)) {
                assertEquals(List.of(), mailbox.held(other));
            }
        }
    }

    @Test
    void archiveMovesTheMessageWithTheMoveExtensionAndTouchesNoOther() {
        Effect effect = only(carryOut(effector(), KourierTerm.ARCHIVE_MAIL, second));

        assertMovedSecondTo("Archive", effect);
        assertTrue(effect.message().contains("MOVE extension"), effect.message());
    }

    @Test
    void junkMovesTheMessageToTheJunkFolder() {
        Effect effect = only(carryOut(effector(), KourierTerm.MARK_AS_JUNK, second));

        assertMovedSecondTo("Junk", effect);
    }

    @Test
    void withoutMoveTheMessageIsCopiedAndOnlyItsUidIsExpunged() {
        mailbox.setFlag("INBOX", third.location().messageNumber(), Flags.Flag.DELETED);
        inboxBefore = mailbox.held("INBOX");
        assertEquals("\\Deleted", inboxBefore.get(2).flags());

        Effect effect = only(carryOut(effector(mailbox.settings().ignoring(Set.of("move"))),
                KourierTerm.ARCHIVE_MAIL, second));

        assertMovedSecondTo("Archive", effect);
        assertTrue(effect.message().contains("UID EXPUNGE"), effect.message());
        assertEquals("\\Deleted", mailbox.held("INBOX").get(1).flags(),
                "a message another program flagged deleted is still there");
    }

    @Test
    void withMoveAndNoUidPlusTheMessageIsMovedAndTheReferenceIsTheFolder() {
        Effect effect = only(carryOut(effector(mailbox.settings().ignoring(Set.of("UIDPLUS"))),
                KourierTerm.ARCHIVE_MAIL, second));

        assertEquals(MailEffector.ACTION_COMPLETED, effect.outcome(), effect.message());
        assertEquals("Archive", effect.reference());
        assertEquals(1, mailbox.held("Archive").size());
        assertEquals(List.of(inboxBefore.get(0), inboxBefore.get(2)), mailbox.held("INBOX"));
    }

    @Test
    void withNeitherMoveNorUidPlusTheMoveIsRefusedAndNothingChanges() {
        Effect effect = only(carryOut(effector(mailbox.settings().ignoring(Set.of("MOVE", "UIDPLUS"))),
                KourierTerm.ARCHIVE_MAIL, second));

        assertEquals(KourierTerm.MOVE_TO_MAIL_FOLDER.id(), effect.effectKind());
        assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
        assertTrue(effect.message().contains("neither MOVE nor UIDPLUS"), effect.message());
        assertNothingChanged();
    }

    @Test
    void aMoveToAFolderThatDoesNotExistIsRefusedAndNoFolderIsCreated() {
        DispositionEffects table = DispositionEffects.conservativeDefault()
                .with(KourierTerm.ARCHIVE_MAIL, List.of(new MailAction.MoveToFolder("Nowhere")));
        ImapEffector effector = new ImapEffector(mailbox.settings(), mailbox.password(), table);

        Effect effect = only(carryOut(effector, KourierTerm.ARCHIVE_MAIL, second));

        assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
        assertNothingChanged();
        assertThrows(IllegalStateException.class, () -> mailbox.held("Nowhere"));
    }

    @Test
    void aSecondMoveIsRefusedBecauseTheMessageIsNoLongerThere() {
        ImapEffector effector = effector();
        carryOut(effector, KourierTerm.ARCHIVE_MAIL, second);
        List<TestMailbox.Held> archived = mailbox.held("Archive");

        Effect again = only(carryOut(effector, KourierTerm.ARCHIVE_MAIL, second));

        assertEquals(MailEffector.ACTION_REFUSED, again.outcome());
        assertEquals(archived, mailbox.held("Archive"));
        assertEquals(List.of(inboxBefore.get(0), inboxBefore.get(2)), mailbox.held("INBOX"));
    }

    @Test
    void deferSetsAKeywordOnTheMessageAlone() {
        Effect effect = only(carryOut(effector(), KourierTerm.DEFER_MAIL, second));

        assertEquals(KourierTerm.SET_MAIL_FLAG.id(), effect.effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effect.outcome(), effect.message());
        assertEquals("INBOX UIDVALIDITY " + second.location().folderValidity() + " UID "
                + second.location().messageNumber() + " Deferred", effect.reference());
        List<TestMailbox.Held> inbox = mailbox.held("INBOX");
        assertEquals(inboxBefore.get(0), inbox.get(0));
        assertEquals(new TestMailbox.Held(inboxBefore.get(1).uid(), "<two@mail.example.org>", "Deferred"),
                inbox.get(1));
        assertEquals(inboxBefore.get(2), inbox.get(2));
        assertEquals(List.of(), mailbox.held("Archive"));
        assertEquals(List.of(), mailbox.held("Junk"));
        assertEquals(List.of(), mailbox.held("Drafts"));
    }

    @Test
    void replyNeededFlagsTheMessageAndSavesAnEmptyDraftAndSendsNothing() {
        List<Effect> effects = carryOut(effector(), KourierTerm.REPLY_NEEDED, second);

        assertEquals(2, effects.size());
        assertEquals(KourierTerm.SET_MAIL_FLAG.id(), effects.get(0).effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effects.get(0).outcome(), effects.get(0).message());
        assertEquals(KourierTerm.CREATE_REPLY_DRAFT.id(), effects.get(1).effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effects.get(1).outcome(), effects.get(1).message());

        List<TestMailbox.Held> inbox = mailbox.held("INBOX");
        assertEquals(inboxBefore.get(0), inbox.get(0));
        assertEquals(new TestMailbox.Held(inboxBefore.get(1).uid(), "<two@mail.example.org>", "\\Flagged"),
                inbox.get(1));
        assertEquals(inboxBefore.get(2), inbox.get(2));
        assertEquals(List.of(), mailbox.held("Archive"));
        assertEquals(List.of(), mailbox.held("Junk"));

        List<TestMailbox.Held> drafts = mailbox.held("Drafts");
        assertEquals(1, drafts.size());
        assertEquals("\\Draft", drafts.getFirst().flags());
        assertEquals("", drafts.getFirst().messageIdentifier());
        assertEquals("Drafts UIDVALIDITY " + mailbox.validity("Drafts") + " UID " + drafts.getFirst().uid(),
                effects.get(1).reference());
        String draft = mailbox.raw("Drafts").getFirst();
        String[] parts = draft.split("\r\n\r\n", 2);
        assertTrue(parts[0].contains("To: Dana Example <dana@example.org>"), draft);
        assertTrue(parts[0].contains("Subject: Re: Draft agenda for Thursday, can you confirm?"), draft);
        assertTrue(parts[0].contains("In-Reply-To: <two@mail.example.org>"), draft);
        assertTrue(parts[0].contains("References: <zero@mail.example.org> <two@mail.example.org>"), draft);
        assertFalse(parts[0].contains("Message-ID"), draft);
        assertEquals("", parts.length == 1 ? "" : parts[1].strip(), "the draft has no body text");
        assertFalse(mailbox.hasSmtp());
    }

    @Test
    void replyNeededAppliedTwiceLeavesOneDraft() {
        ImapEffector effector = effector();
        carryOut(effector, KourierTerm.REPLY_NEEDED, second);
        List<TestMailbox.Held> drafts = mailbox.held("Drafts");
        List<TestMailbox.Held> inbox = mailbox.held("INBOX");

        List<Effect> again = carryOut(effector, KourierTerm.REPLY_NEEDED, second);

        assertEquals(MailEffector.ACTION_COMPLETED, again.get(0).outcome());
        assertEquals(MailEffector.ACTION_COMPLETED, again.get(1).outcome(), again.get(1).message());
        assertTrue(again.get(1).message().contains("already there"), again.get(1).message());
        assertEquals(drafts, mailbox.held("Drafts"));
        assertEquals(inbox, mailbox.held("INBOX"));
    }

    @Test
    void applyMakesTheDraftFromTheHeadersTheStoreHoldsAndReportsOneEffect() {
        Effect effect = effector().apply(KourierTerm.REPLY_NEEDED.id(), second.location());

        assertEquals(KourierTerm.CREATE_REPLY_DRAFT.id(), effect.effectKind());
        assertEquals(MailEffector.ACTION_COMPLETED, effect.outcome(), effect.message());
        String draft = mailbox.raw("Drafts").getFirst();
        assertTrue(draft.contains("To: Dana Example <dana@example.org>"), draft);
        assertTrue(draft.contains("Subject: Re: Draft agenda for Thursday, can you confirm?"), draft);
        assertTrue(draft.contains("In-Reply-To: <two@mail.example.org>"), draft);
        assertEquals("", mailbox.held("INBOX").get(0).flags(), "reading headers marks no message seen");
        assertEquals("\\Flagged", mailbox.held("INBOX").get(1).flags());
    }

    @Test
    void aSubjectThatIsAlreadyAReplyIsNotPrefixedAgain() {
        MailFact reply = mailbox.deliver("four@mail.example.org", "dana@example.org", "RE: Agenda", "");

        carryOut(effector(), KourierTerm.REPLY_NEEDED, reply);

        String draft = mailbox.raw("Drafts").getFirst();
        assertTrue(draft.contains("Subject: RE: Agenda"), draft);
        assertTrue(draft.contains("References: <four@mail.example.org>"), draft);
    }

    @Test
    void aChangedUidValidityIsRefusedAndNothingChanges() {
        MailLocation at = second.location();
        MailLocation stale = new MailLocation(at.account(), at.storeKind(), at.folder(), at.folderValidity() + 1,
                at.messageNumber(), "");

        for (KourierTerm disposition : List.of(KourierTerm.ARCHIVE_MAIL, KourierTerm.REPLY_NEEDED,
                KourierTerm.DEFER_MAIL)) {
            List<Effect> effects = effector().carryOut(disposition.id(), stale, Optional.of(headers(second)));
            for (Effect effect : effects) {
                assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
                assertTrue(effect.message().contains("UIDVALIDITY"), effect.message());
                assertEquals("", effect.reference());
            }
        }
        assertNothingChanged();
    }

    @Test
    void aUidThatIsGoneIsRefusedAndNothingChanges() {
        MailLocation at = second.location();
        MailLocation gone = new MailLocation(at.account(), at.storeKind(), at.folder(), at.folderValidity(),
                at.messageNumber() + 100, "");

        List<Effect> effects = effector().carryOut(KourierTerm.REPLY_NEEDED.id(), gone,
                Optional.of(headers(second)));

        assertEquals(2, effects.size());
        for (Effect effect : effects) {
            assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
        }
        assertNothingChanged();
    }

    @Test
    void aLocationInAnotherAccountOrAnotherKindOfStoreOrAMissingFolderIsRefused() {
        MailLocation at = second.location();
        List<MailLocation> elsewhere = List.of(
                new MailLocation("other-account", at.storeKind(), at.folder(), at.folderValidity(),
                        at.messageNumber(), ""),
                new MailLocation(at.account(), KourierTerm.MICROSOFT_GRAPH_STORE.id(), at.folder(),
                        at.folderValidity(), at.messageNumber(), ""),
                new MailLocation(at.account(), at.storeKind(), "No such folder", at.folderValidity(),
                        at.messageNumber(), ""));

        for (MailLocation location : elsewhere) {
            Effect effect = effector().apply(KourierTerm.ARCHIVE_MAIL.id(), location);
            assertEquals(MailEffector.ACTION_REFUSED, effect.outcome(), effect.message());
        }
        assertNothingChanged();
    }

    @Test
    void aDisabledEffectorRefusesEveryActionAndNeverAsksForThePassword() {
        AtomicInteger asked = new AtomicInteger();
        ImapEffector disabled = new ImapEffector(mailbox.settings().withEnabled(false), () -> {
            asked.incrementAndGet();
            return mailbox.secret();
        }, DispositionEffects.conservativeDefault());

        for (KourierTerm disposition : List.of(KourierTerm.ARCHIVE_MAIL, KourierTerm.MARK_AS_JUNK,
                KourierTerm.REPLY_NEEDED, KourierTerm.DEFER_MAIL, KourierTerm.KEEP_IN_INBOX,
                KourierTerm.DELEGATE_MAIL, KourierTerm.UNSUBSCRIBE_FROM_LIST)) {
            List<Effect> effects = carryOut(disabled, disposition, second);
            assertFalse(effects.isEmpty());
            for (Effect effect : effects) {
                assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
                assertEquals("The effector is not enabled.", effect.message());
            }
        }
        assertEquals(0, asked.get());
        assertNothingChanged();
    }

    @Test
    void settingsAreNotEnabledUnlessSaidSo() {
        ImapSettings settings = new ImapSettings("example-imap", "imap.example.net", 993,
                ImapSettings.Security.IMPLICIT_TLS, "owner");

        assertFalse(settings.enabled());
        assertTrue(settings.withEnabled(true).enabled());
        assertThrows(IllegalArgumentException.class, () -> new ImapSettings("example-imap", "imap.example.net",
                143, ImapSettings.Security.LOOPBACK_PLAINTEXT, "owner"));
    }

    @Test
    void keepInInboxChangesNothingAndIsCompleted() {
        Effect effect = only(carryOut(effector(), KourierTerm.KEEP_IN_INBOX, second));

        assertEquals(MailEffector.ACTION_COMPLETED, effect.outcome());
        assertEquals(KourierTerm.EFFECT_KIND.id(), effect.effectKind());
        assertTrue(effect.message().contains("changes nothing"), effect.message());
        assertNothingChanged();
    }

    @Test
    void delegateAndUnsubscribeAreRefusedBecauseTheyWouldSendMail() {
        for (KourierTerm disposition : List.of(KourierTerm.DELEGATE_MAIL, KourierTerm.UNSUBSCRIBE_FROM_LIST)) {
            Effect effect = only(carryOut(effector(), disposition, second));
            assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
            assertTrue(effect.message().contains("sending mail"), effect.message());
        }
        assertNothingChanged();
    }

    @Test
    void aConceptThatIsNoMailDispositionIsRefused() {
        Effect effect = effector().apply(KourierTerm.THREAD_SETTLED.id(), second.location());

        assertEquals(MailEffector.ACTION_REFUSED, effect.outcome());
        assertNothingChanged();
    }

    @Test
    void aRefusedSignInIsActionFailedAndThePasswordIsInNoMessage() {
        String wrong = "wrong-" + mailbox.secret();
        ImapEffector effector = new ImapEffector(mailbox.settings(), () -> wrong,
                DispositionEffects.conservativeDefault());

        List<Effect> effects = carryOut(effector, KourierTerm.REPLY_NEEDED, second);

        assertEquals(2, effects.size());
        for (Effect effect : effects) {
            assertEquals(MailEffector.ACTION_FAILED, effect.outcome());
            assertEquals("The mail store refused the sign-in.", effect.message());
            assertFalse(effect.message().contains(wrong));
        }
        assertNothingChanged();
    }

    @Test
    void aPasswordSupplierThatThrowsIsActionFailedWithoutItsText() {
        ImapEffector effector = new ImapEffector(mailbox.settings(), () -> {
            throw new IllegalStateException("vault text that is not repeated");
        }, DispositionEffects.conservativeDefault());

        Effect effect = only(carryOut(effector, KourierTerm.ARCHIVE_MAIL, second));

        assertEquals(MailEffector.ACTION_FAILED, effect.outcome());
        assertEquals("The password could not be obtained.", effect.message());
        assertNothingChanged();
    }

    @Test
    void aStoreThatCannotBeReachedIsActionFailedNotAnException() {
        ImapEffector effector = effector();
        mailbox.close();

        List<Effect> effects = carryOut(effector, KourierTerm.REPLY_NEEDED, second);

        assertEquals(2, effects.size());
        for (Effect effect : effects) {
            assertEquals(MailEffector.ACTION_FAILED, effect.outcome());
            assertTrue(effect.message().startsWith("The mail store reported: "), effect.message());
        }
    }

    @Test
    void theDefaultTableCoversTheSevenDispositionsAndATableRefusesWhatIsUnsafe() {
        DispositionEffects table = DispositionEffects.conservativeDefault();

        int dispositions = 0;
        for (KourierTerm term : KourierTerm.values()) {
            if (term.parentName().equals(KourierTerm.MAIL_DISPOSITION.termName())) {
                dispositions++;
                assertTrue(table.plans().containsKey(term.id()), term.termName());
            }
        }
        assertEquals(7, dispositions);
        assertEquals(7, table.plans().size());
        assertThrows(IllegalArgumentException.class, () -> new MailAction.SetFlag("\\Deleted"));
        assertThrows(IllegalArgumentException.class, () -> new MailAction.SetFlag("two words"));
        assertThrows(IllegalArgumentException.class, () -> table.with(KourierTerm.THREAD_SETTLED,
                List.of(new MailAction.MoveToFolder("Archive"))));
        assertThrows(IllegalArgumentException.class, () -> table.with(KourierTerm.ARCHIVE_MAIL, List.of()));
        assertThrows(IllegalArgumentException.class, () -> table.with(KourierTerm.ARCHIVE_MAIL,
                List.of(new MailAction.MoveToFolder("Archive"), new MailAction.SetFlag("\\Seen"))));
    }
}
