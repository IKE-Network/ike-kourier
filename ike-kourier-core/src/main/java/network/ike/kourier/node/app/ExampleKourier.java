package network.ike.kourier.node.app;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.mail.imap.MailLaunchStation;
import network.ike.kourier.node.app.NodeSettings.Role;
import network.ike.kourier.node.file.FileKourierNode;
import network.ike.kourier.policy.TurnRules;
import network.ike.kourier.registry.LiveRegistry;
import network.ike.kourier.transport.FileKourierTransport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Launches one kourier for an invented message, so a node has something to show before any mail
 * account is read. The message is from an {@code example.org} address and comes from no mail
 * store.
 *
 * <p>The kourier is launched on a scratch node in the spool folder and then delivered to the
 * node's delivery folder as any arriving kourier is, so a running node takes it in on its next
 * pass and the command never writes into the folders the running node owns.
 */
public final class ExampleKourier {

    private ExampleKourier() {
    }

    /**
     * Launches the example and delivers it to the node's delivery folder.
     *
     * @param home the node's home, set up
     * @param now  the time the invented message is received
     * @return the kourier's UUID
     * @throws KourierException if the node is not set up or the kourier cannot be delivered
     */
    public static UUID launch(NodeHome home, Instant now) {
        return launch(home, now, TestAgent.APPROVAL);
    }

    /**
     * Launches a standard test agent and delivers it to the node's delivery folder.
     *
     * @param home  the node's home, set up
     * @param now   the time the invented message is received
     * @param agent the test agent
     * @return the kourier's UUID
     * @throws KourierException if the node is not set up or the kourier cannot be delivered
     */
    public static UUID launch(NodeHome home, Instant now, TestAgent agent) {
        if (!home.initialised()) {
            throw new KourierException("The node at " + home.folder() + " is not set up. Run: kourier init");
        }
        NodeSettings settings = NodeSettings.read(home.settings());
        UUID adapter = settings.stations().get(Role.MAIL_ADAPTER);
        if (adapter == null) {
            throw new KourierException("This node has no mail adapter station to launch a kourier.");
        }
        LiveRegistry registry = new LiveRegistry(home.registry(), UUID::equals);
        if (registry.lastLoadError().isPresent()) {
            throw registry.lastLoadError().get();
        }
        FileKeyVault vault = new FileKeyVault(home.keys());
        Path scratch = home.spool().resolve("example-" + UUID.randomUUID());
        try {
            FileKourierNode node = FileKourierNode.open(scratch, registry);
            MailLaunchStation station = new MailLaunchStation(since -> List.of(message(now, agent)), registry,
                    vault.stationKey(adapter), TurnRules.ID, agent.hopBudget(settings.hopBudget()), node);
            List<UUID> launched = station.scan(Instant.EPOCH).launched();
            UUID kourier = launched.getFirst();
            List<Commit> commits = node.commits(kourier).orElseThrow();
            Commit head = KourierFile.heads(commits).getFirst();
            KourierTransport transport = new FileKourierTransport();
            transport.deliver(NodeSetup.locator(home), kourier, head.hash(), KourierFile.bytes(commits));
            return kourier;
        } catch (IOException e) {
            throw new KourierException("The example kourier could not be delivered.", e);
        } finally {
            remove(scratch);
        }
    }

    private static MailFact message(Instant now, TestAgent agent) {
        String identifier = "example-" + UUID.randomUUID() + "@example.org";
        String content = String.join("\r\n",
                "Message-ID: <" + identifier + ">",
                "From: " + agent.sender(),
                "To: Owner Example <owner@example.net>",
                "Subject: " + agent.subject(),
                "MIME-Version: 1.0",
                "Content-Type: text/plain; charset=utf-8",
                "",
                "An invented message, written by the kourier node to try itself out.",
                "");
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        return new MailFact(identifier, agent.subject(), agent.sender(),
                "Owner Example <owner@example.net>", "", now.minusSeconds(4), now, agent.listIdentifier(),
                agent.authenticationResults(), "", "", agent.otherHeaders(),
                bytes.length, Ids.digest("SHA-256").digest(bytes), bytes,
                new MailLocation("example", KourierTerm.IMAP_STORE.id(), "INBOX", 1L, now.toEpochMilli(), ""),
                false, "");
    }

    private static void remove(Path folder) {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            // A scratch folder left in the spool does no harm.
        }
    }
}
