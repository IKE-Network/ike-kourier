package network.ike.kourier.mail.pictures;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SenderProofTest {

    private static final String PASSED = "mx.example.net; dkim=pass header.d=example.org;"
            + " spf=pass smtp.mailfrom=example.org; dmarc=pass header.from=example.org";

    @Test
    void theMailServiceIsNamedByItsTopmostFindings() {
        assertEquals(Optional.of("example.net"), SenderProof.signer(PASSED));
        // A service writes under several names of one domain, a header for each check.
        assertEquals(Optional.of("mail.example"), SenderProof.signer(
                "dmarc.mail.example; dmarc=pass header.from=example.org\n"
                        + "dkim-verifier.mail.example; dkim=pass (2048-bit key) header.d=example.org"));
        assertEquals(Optional.of("example.net"), SenderProof.signer("example.net 1; none"));
        assertEquals(Optional.empty(), SenderProof.signer(""));
        assertEquals(Optional.empty(), SenderProof.signer("no semicolon here"));
    }

    @Test
    void aSenderIsProvenByThePolicyOrTheSignatureOfItsOwnDomain() {
        assertTrue(SenderProof.proven(PASSED, "example.net", "lee@example.org"));
        assertTrue(SenderProof.proven("dmarc.mail.example; dmarc=pass header.from=example.org", "mail.example",
                "Lee@Example.ORG"));
        // A signature of the sender's own domain proves it where the domain publishes no policy.
        assertTrue(SenderProof.proven("mx.example.net; dkim=pass (ok; 2048-bit) header.d=example.org; dmarc=none",
                "example.net", "lee@news.example.org"));
    }

    @Test
    void whatDoesNotProveTheSenderDoesNotCount() {
        assertFalse(SenderProof.proven("mx.example.net; spf=fail smtp.mailfrom=example.com; dkim=none; dmarc=fail",
                "example.net", "winner@example.com"));
        // Findings for another domain say nothing of this sender.
        assertFalse(SenderProof.proven(PASSED, "example.net", "lee@example.com"));
        // A signature of a sending service's domain is not the sender's.
        assertFalse(SenderProof.proven("mx.example.net; dkim=pass header.d=bulk.example; dmarc=none", "example.net",
                "lee@example.org"));
        // The sender's mail passing the envelope check alone proves nothing of the From line.
        assertFalse(SenderProof.proven("mx.example.net; spf=pass smtp.mailfrom=example.org", "example.net",
                "lee@example.org"));
        assertFalse(SenderProof.proven(PASSED, "", "lee@example.org"));
        assertFalse(SenderProof.proven(PASSED, "example.net", "not an address"));
    }

    @Test
    void findingsASenderWroteUnderAnotherNameAreNotTheMailServices() {
        String forged = "mx.sender.example; dmarc=pass header.from=bank.example\n"
                + "mx.example.net; dmarc=fail header.from=bank.example";

        assertFalse(SenderProof.proven(forged, "example.net", "alerts@bank.example"));
        // A name that only ends like the service's is another name.
        assertFalse(SenderProof.proven("mx.notexample.net; dmarc=pass header.from=bank.example", "example.net",
                "alerts@bank.example"));
    }
}
