package network.ike.kourier.transport;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierFile;
import network.ike.kourier.api.Failsafe;
import network.ike.kourier.api.KourierTransport;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A service's sending side: delivers a kourier through a transport, keeps the bytes it sent,
 * and sends those same bytes again when the failsafe says a head has gone unanswered. Rules D2
 * and D7.
 *
 * <p>A resend is the file first sent, byte for byte. The sender never writes a commit. It reads
 * the time from the clock it is given, so a test steps time without sleeping.
 */
public final class FailsafeSender {

    private record Key(UUID kourier, String locator) {
    }

    private record Sent(UUID head, byte[] headHash, byte[] bytes) {
    }

    private final UUID service;
    private final KourierTransport transport;
    private final ResendFailsafe failsafe;
    private final Clock clock;
    private final Map<Key, Sent> kept = new HashMap<>();

    /**
     * Creates the sender.
     *
     * @param service   the service that sends, whose own heads are watched
     * @param transport how a file is delivered
     * @param failsafe  what remembers the deliveries
     * @param clock     the time source
     */
    public FailsafeSender(UUID service, KourierTransport transport, ResendFailsafe failsafe, Clock clock) {
        this.service = Objects.requireNonNull(service, "service");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.failsafe = Objects.requireNonNull(failsafe, "failsafe");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Delivers the whole kourier file for a set of commits. When one of the heads is the
     * service's own commit, the head is recorded with the failsafe and the bytes are kept for a
     * resend before the delivery is tried. A first delivery that fails is therefore sent again
     * on the failsafe's schedule, like one that was delivered and never answered.
     *
     * @param locator the Delivery locator of the receiving service
     * @param commits every commit the service has for the kourier
     * @return the bytes that were delivered
     * @throws IOException if the file could not be delivered; a head of the service's own is
     *                     still recorded and will be sent again when due
     */
    public synchronized byte[] send(String locator, Collection<Commit> commits) throws IOException {
        List<Commit> heads = KourierFile.heads(commits);
        if (heads.isEmpty()) {
            throw new IllegalArgumentException("A kourier has at least its launch commit.");
        }
        UUID kourier = heads.getFirst().kourier();
        byte[] headHash = heads.getLast().hash();
        byte[] bytes = KourierFile.bytes(commits);
        Commit own = null;
        for (Commit head : heads) {
            if (head.author().equals(service)) {
                own = head;
            }
        }
        if (own != null) {
            kept.put(new Key(kourier, locator), new Sent(own.id(), headHash, bytes));
            failsafe.sent(kourier, own.id(), locator, clock.instant());
        }
        transport.deliver(locator, kourier, headHash, bytes);
        return bytes.clone();
    }

    /**
     * Passes the commits a kourier now has to the failsafe, and forgets the bytes of every
     * delivery that no longer waits for an answer.
     *
     * @param commits the kourier's commits
     */
    public synchronized void observed(Collection<Commit> commits) {
        failsafe.observed(commits);
        kept.entrySet().removeIf(entry -> !failsafe.waiting(entry.getKey().kourier(),
                entry.getValue().head(), entry.getKey().locator()));
    }

    /**
     * Sends again every delivery that is due at the clock's time, with the bytes first sent.
     * Every due delivery is tried. One that fails is tried again at its next wait.
     *
     * @return the deliveries that were sent again
     * @throws IOException if a resend could not be delivered; the others were still tried
     */
    public synchronized List<Failsafe.Resend> resendDue() throws IOException {
        List<Failsafe.Resend> resent = new ArrayList<>();
        IOException failure = null;
        for (Failsafe.Resend resend : failsafe.due(clock.instant())) {
            Sent sent = kept.get(new Key(resend.kourier(), resend.locator()));
            if (sent == null || !sent.head().equals(resend.head())) {
                continue;
            }
            try {
                transport.deliver(resend.locator(), resend.kourier(), sent.headHash(), sent.bytes());
                resent.add(resend);
            } catch (IOException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
        return resent;
    }
}
