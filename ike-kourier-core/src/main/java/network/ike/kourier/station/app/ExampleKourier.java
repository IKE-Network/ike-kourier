package network.ike.kourier.station.app;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.mail.imap.MailLaunchService;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.policy.TurnRules;
import network.ike.kourier.registry.LiveRegistry;
import network.ike.kourier.transport.FileKourierTransport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Launches one kourier for an invented message, so a station has something to show before any mail
 * account is read. The message is from an {@code example.org} address and comes from no mail
 * store.
 *
 * <p>The kourier is launched on a scratch station in the spool folder and then delivered to the
 * station's delivery folder as any arriving kourier is, so a running station takes it in on its next
 * pass and the command never writes into the folders the running station owns.
 */
public final class ExampleKourier {

    private ExampleKourier() {
    }

    /**
     * Launches the example and delivers it to the station's delivery folder.
     *
     * @param home the station's home, set up
     * @param now  the time the invented message is received
     * @return the kourier's UUID
     * @throws KourierException if the station is not set up or the kourier cannot be delivered
     */
    public static UUID launch(StationHome home, Instant now) {
        return launch(home, now, TestAgent.APPROVAL);
    }

    /**
     * Launches a standard test agent and delivers it to the station's delivery folder.
     *
     * @param home  the station's home, set up
     * @param now   the time the invented message is received
     * @param agent the test agent
     * @return the kourier's UUID
     * @throws KourierException if the station is not set up or the kourier cannot be delivered
     */
    public static UUID launch(StationHome home, Instant now, TestAgent agent) {
        return launch(home, now, agent, TestMessages.entity(agent));
    }

    /**
     * Launches a test agent's kourier with a body of the caller's own, in place of the agent's.
     *
     * @param home   the station's home
     * @param now    the time of the launch
     * @param agent  the agent, which gives the sender, the subject and what the mail service found
     * @param entity the body, as the lines that follow the MIME-Version header
     * @return the kourier's UUID
     */
    static UUID launch(StationHome home, Instant now, TestAgent agent, List<String> entity) {
        if (!home.initialised()) {
            throw new KourierException("The station at " + home.folder() + " has not been created.");
        }
        StationSettings settings = StationSettings.read(home.settings());
        UUID adapter = settings.services().get(ServiceKind.MAIL_ADAPTER);
        if (adapter == null) {
            throw new KourierException("This station has no mail adapter service to launch a kourier.");
        }
        LiveRegistry registry = new LiveRegistry(home.registry(), UUID::equals);
        if (registry.lastLoadError().isPresent()) {
            throw registry.lastLoadError().get();
        }
        FileKeyVault vault = new FileKeyVault(home.keys());
        Path scratch = home.spool().resolve("example-" + UUID.randomUUID());
        try {
            FileKourierStation station = FileKourierStation.open(scratch, registry);
            MailLaunchService service = new MailLaunchService(since -> List.of(message(now, agent, entity)), registry,
                    vault.serviceKey(adapter), TurnRules.ID, agent.hopBudget(settings.hopBudget()), station);
            List<UUID> launched = service.scan(Instant.EPOCH).launched();
            UUID kourier = launched.getFirst();
            List<Commit> commits = station.commits(kourier).orElseThrow();
            Commit head = KourierFile.heads(commits).getFirst();
            KourierTransport transport = new FileKourierTransport();
            transport.deliver(StationSetup.locator(home), kourier, head.hash(), KourierFile.bytes(commits));
            return kourier;
        } catch (IOException e) {
            throw new KourierException("The example kourier could not be delivered.", e);
        } finally {
            remove(scratch);
        }
    }

    private static MailFact message(Instant now, TestAgent agent, List<String> entity) {
        String identifier = "example-" + UUID.randomUUID() + "@example.org";
        List<String> lines = new ArrayList<>(List.of(
                "Message-ID: <" + identifier + ">",
                "From: " + agent.sender(),
                "To: Owner Example <owner@example.net>",
                "Subject: " + agent.subject(),
                "Date: " + DateTimeFormatter.RFC_1123_DATE_TIME.format(now.minusSeconds(4).atOffset(ZoneOffset.UTC)),
                "MIME-Version: 1.0"));
        if (!agent.listIdentifier().isEmpty()) {
            lines.add(3, "List-Id: <" + agent.listIdentifier() + ">");
        }
        lines.addAll(entity);
        String content = String.join("\r\n", lines);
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
