package network.ike.kourier.station.app;

import network.ike.kourier.KourierTerm;

import java.util.Optional;

/**
 * A standard test agent: a kourier for an invented message of a known sort, launched into a station
 * to see what the station and its services do with it. Every message is invented, from an
 * {@code example.org} or {@code example.com} address, and comes from no mail store.
 *
 * <p>Each agent names the disposition a person would expect for its message. That is what a
 * test compares against; nothing in the kourier carries it.
 */
public enum TestAgent {

    /**
     * A kourier with a hop budget of one. One service writes, the budget is used up, and the
     * station sets the kourier aside for a person instead of letting it go round.
     */
    FAILSAFE("failsafe", "Failsafe", "Failsafe test: this kourier may take one more commit",
            "Test Harness <harness@example.org>", "", Proof.PASSED, 1L, null),

    /** A request the owner must answer yes or no. */
    APPROVAL("approval", "For approval", "Approval needed: travel request for the March meeting",
            "Dana Example <dana@example.org>", "", Proof.PASSED, 0L, KourierTerm.REPLY_NEEDED),

    /** A message that asks nothing of the owner. */
    INFORMATION("information", "Information only", "FYI: minutes of Tuesday's meeting",
            "Lee Example <lee@example.org>", "minutes.example.org", Proof.PASSED, 0L, KourierTerm.ARCHIVE_MAIL),

    /** An unwanted message from a sender whose mail did not pass authentication. */
    JUNK("junk", "Junk", "You have WON a prize - claim it today!!!",
            "Prize Desk <winner@example.com>", "",
            "mx.example.net; spf=fail smtp.mailfrom=example.com; dkim=none; dmarc=fail", 0L,
            KourierTerm.MARK_AS_JUNK),

    /** A message marked urgent that the owner must see at once. */
    CRITICAL("critical", "Critical information", "URGENT: power failure in the server room",
            "Operations Example <operations@example.org>", "", Proof.PASSED, 0L, KourierTerm.KEEP_IN_INBOX);

    /** What an invented mail service found about an invented sender who is who the message says. */
    private static final class Proof {
        private static final String PASSED = "mx.example.net; dkim=pass header.d=example.org;"
                + " spf=pass smtp.mailfrom=example.org; dmarc=pass header.from=example.org";
    }

    private final String word;
    private final String label;
    private final String subject;
    private final String sender;
    private final String listIdentifier;
    private final String authenticationResults;
    private final long hopBudget;
    private final KourierTerm expected;

    TestAgent(String word, String label, String subject, String sender, String listIdentifier,
              String authenticationResults, long hopBudget, KourierTerm expected) {
        this.word = word;
        this.label = label;
        this.subject = subject;
        this.sender = sender;
        this.listIdentifier = listIdentifier;
        this.authenticationResults = authenticationResults;
        this.hopBudget = hopBudget;
        this.expected = expected;
    }

    /**
     * The agent named by a word of the station's command.
     *
     * @param word the word, such as {@code junk}
     * @return the agent
     * @throws IllegalArgumentException if no agent has the word
     */
    public static TestAgent of(String word) {
        for (TestAgent agent : values()) {
            if (agent.word.equals(word)) {
                return agent;
            }
        }
        throw new IllegalArgumentException(
                "No test agent is called " + word + ". There are: failsafe, approval, information, junk, critical.");
    }

    /**
     * The agent's word in the station's command.
     *
     * @return a lower-case word
     */
    public String word() {
        return word;
    }

    /**
     * The agent's name for a person.
     *
     * @return a short name
     */
    public String label() {
        return label;
    }

    /**
     * The Subject line of the invented message.
     *
     * @return the subject
     */
    public String subject() {
        return subject;
    }

    /**
     * The From header of the invented message.
     *
     * @return the sender
     */
    public String sender() {
        return sender;
    }

    /**
     * The List-Id header of the invented message.
     *
     * @return the list identifier, or empty
     */
    public String listIdentifier() {
        return listIdentifier;
    }

    /**
     * The Authentication-Results header of the invented message.
     *
     * @return the header's value, or empty
     */
    public String authenticationResults() {
        return authenticationResults;
    }

    /**
     * Further headers of the invented message.
     *
     * @return the headers, one per line, or empty
     */
    public String otherHeaders() {
        return this == CRITICAL ? "Importance: high\nX-Priority: 1" : "";
    }

    /**
     * The hop budget the agent's kourier is launched with.
     *
     * @param stationBudget the station's own hop budget
     * @return the agent's budget where it has one, otherwise the station's
     */
    public long hopBudget(long stationBudget) {
        return hopBudget > 0 ? hopBudget : stationBudget;
    }

    /**
     * The disposition a person would expect for the message.
     *
     * @return the disposition, or empty for the failsafe agent, which is to be set aside
     */
    public Optional<KourierTerm> expectedDisposition() {
        return Optional.ofNullable(expected);
    }
}
