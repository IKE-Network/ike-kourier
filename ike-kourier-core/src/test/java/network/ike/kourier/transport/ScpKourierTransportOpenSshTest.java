package network.ike.kourier.transport;

import network.ike.kourier.RegistryFile;
import network.ike.kourier.api.KourierStation.Receipt;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.golden.GoldenKouriers;
import network.ike.kourier.station.file.FileKourierStation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The scp transport against a real OpenSSH server, rule D5.
 *
 * <p>Each test starts {@code sshd} as the user who runs the build, listening only on 127.0.0.1
 * at a free port, with a host key and a user key made for the test in the test's temporary
 * folder. The transport runs the real {@code scp} and {@code ssh} through two one-line scripts
 * that add {@code -F} with the test's client configuration, which is where the port, the key
 * and the known-hosts file come from, as {@code ~/.ssh/config} supplies them in real use. The
 * client configuration names no agent, so no key of the person running the build is offered.
 * Nothing leaves the machine, and nothing is written outside the temporary folder.
 *
 * <p>The tests are skipped where {@code sshd}, {@code ssh}, {@code scp} or {@code ssh-keygen}
 * is not installed at its usual path.
 */
class ScpKourierTransportOpenSshTest {

    private static final Path SSHD = Path.of("/usr/sbin/sshd");
    private static final Path SSH = Path.of("/usr/bin/ssh");
    private static final Path SCP = Path.of("/usr/bin/scp");
    private static final Path KEYGEN = Path.of("/usr/bin/ssh-keygen");
    private static final String HOST = "kourier-test-host";

    @TempDir
    Path work;

    private Path spool;
    private Path remote;
    private Path sshdLog;
    private Process sshd;
    private ScpKourierTransport transport;

    private final UUID kourier = Golden.kourier();
    private final byte[] headHash = Golden.headHash(GoldenKouriers.settled());
    private final String finalName = KourierTransport.fileName(kourier, headHash);

    @BeforeEach
    void startTheServer() throws Exception {
        for (Path executable : List.of(SSHD, SSH, SCP, KEYGEN)) {
            assumeTrue(Files.isExecutable(executable), executable + " is not installed");
        }
        spool = Files.createDirectory(work.resolve("spool"));
        remote = Files.createDirectory(work.resolve("kourier in"));
        sshdLog = work.resolve("sshd.log");
        Path hostKey = keyPair("host_key");
        Path userKey = keyPair("user_key");
        Path authorized = Files.copy(Path.of(userKey + ".pub"), work.resolve("authorized_keys"));
        Files.setPosixFilePermissions(authorized, PosixFilePermissions.fromString("rw-------"));
        int port = freePort();

        Path serverConfiguration = Files.writeString(work.resolve("sshd_config"), String.join("\n",
                "Port " + port,
                "ListenAddress 127.0.0.1",
                "HostKey " + hostKey,
                "PidFile " + work.resolve("sshd.pid"),
                "AuthorizedKeysFile " + authorized,
                "StrictModes no",
                "UsePAM no",
                "PubkeyAuthentication yes",
                "PasswordAuthentication no",
                "KbdInteractiveAuthentication no",
                "Subsystem sftp internal-sftp",
                ""));
        Path knownHosts = Files.writeString(work.resolve("known_hosts"),
                "[127.0.0.1]:" + port + " " + Files.readString(Path.of(hostKey + ".pub")));
        writeClientConfiguration(port, userKey, knownHosts);

        sshd = new ProcessBuilder(SSHD.toString(), "-D", "-e", "-f", serverConfiguration.toString())
                .redirectErrorStream(true)
                .redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
                .redirectOutput(sshdLog.toFile())
                .start();
        awaitListening(port);

        transport = new ScpKourierTransport(wrapper("scp", SCP).toString(), wrapper("ssh", SSH).toString(),
                spool, Duration.ofSeconds(30));
    }

    @AfterEach
    void stopTheServer() throws InterruptedException {
        if (sshd != null) {
            sshd.destroy();
            if (!sshd.waitFor(5, TimeUnit.SECONDS)) {
                sshd.destroyForcibly();
            }
        }
    }

    /** Writes the client configuration that the two scripts hand to scp and ssh. */
    private void writeClientConfiguration(int port, Path identity, Path knownHosts) throws IOException {
        Files.writeString(work.resolve("ssh_config"), String.join("\n",
                "Host " + HOST,
                "  HostName 127.0.0.1",
                "  Port " + port,
                "  User " + System.getProperty("user.name"),
                "  IdentityFile " + identity,
                "  IdentitiesOnly yes",
                "  IdentityAgent none",
                "  UserKnownHostsFile " + knownHosts,
                "  GlobalKnownHostsFile /dev/null",
                "  StrictHostKeyChecking yes",
                "  PreferredAuthentications publickey",
                ""));
    }

    /** Makes an Ed25519 key pair with no passphrase in the temporary folder. */
    private Path keyPair(String name) throws Exception {
        Path key = work.resolve(name);
        Process keygen = new ProcessBuilder(KEYGEN.toString(), "-q", "-t", "ed25519", "-N", "", "-C",
                "kourier scp transport test", "-f", key.toString())
                .redirectErrorStream(true)
                .redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
                .redirectOutput(work.resolve(name + ".keygen.out").toFile())
                .start();
        assertTrue(keygen.waitFor(30, TimeUnit.SECONDS), "ssh-keygen finishes");
        assertEquals(0, keygen.exitValue(), "ssh-keygen makes the test key");
        return key;
    }

    /** A script that runs the real executable with the test's client configuration. */
    private Path wrapper(String name, Path executable) throws IOException {
        Path bin = Files.createDirectories(work.resolve("bin"));
        Path script = Files.writeString(bin.resolve(name),
                "#!/bin/sh\nexec " + executable + " -F '" + work.resolve("ssh_config") + "' \"$@\"\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return script;
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private void awaitListening(int port) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            if (!sshd.isAlive()) {
                break;
            }
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 250);
                return;
            } catch (IOException e) {
                TimeUnit.MILLISECONDS.sleep(50);
            }
        }
        throw new IllegalStateException("sshd did not start listening: "
                + Files.readString(sshdLog, StandardCharsets.UTF_8));
    }

    private String locator(Path folder) {
        return HOST + ":" + folder;
    }

    @Test
    void theSettledKourierArrivesByteIdenticalWithNoTemporaryFile() throws IOException {
        byte[] bytes = Golden.settledBytes();

        transport.deliver(locator(remote), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(remote));
        assertArrayEquals(bytes, Files.readAllBytes(remote.resolve(finalName)));
        assertEquals(List.of(), Golden.names(spool), "the spool is empty after a delivery");
    }

    @Test
    void deliveringTheSameFileTwiceLeavesOneFile() throws IOException {
        byte[] bytes = Golden.settledBytes();

        transport.deliver(locator(remote), kourier, headHash, bytes);
        transport.deliver(locator(remote), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(remote));
        assertArrayEquals(bytes, Files.readAllBytes(remote.resolve(finalName)));
    }

    @Test
    void aFolderTheHostLacksIsAFailedDeliveryThatLeavesNothing() throws IOException {
        Path absent = work.resolve("absent");

        IOException failure = assertThrows(IOException.class,
                () -> transport.deliver(locator(absent), kourier, headHash, Golden.settledBytes()));

        assertTrue(failure.getMessage().startsWith("The copy to " + HOST + " failed"), failure.getMessage());
        assertTrue(Files.notExists(absent));
        assertEquals(List.of(), Golden.names(remote));
        assertEquals(List.of(), Golden.names(spool));
    }

    @Test
    void aKeyTheHostDoesNotTrustIsAFailedDeliveryAndNotAPrompt() throws Exception {
        Path stranger = keyPair("stranger_key");
        int port = Integer.parseInt(Files.readAllLines(work.resolve("sshd_config")).getFirst().substring(5));
        writeClientConfiguration(port, stranger, work.resolve("known_hosts"));
        long started = System.nanoTime();

        IOException failure = assertThrows(IOException.class,
                () -> transport.deliver(locator(remote), kourier, headHash, Golden.settledBytes()));

        assertTrue(failure.getMessage().contains("failed with exit code"), failure.getMessage());
        assertTrue(Duration.ofNanos(System.nanoTime() - started).compareTo(Duration.ofSeconds(25)) < 0,
                "batch mode fails at once; it does not wait for a password");
        assertEquals(List.of(), Golden.names(remote));
        assertEquals(List.of(), Golden.names(spool));
    }

    @Test
    void aHostWhoseKeyIsNotKnownIsAFailedDelivery() throws IOException {
        Files.writeString(work.resolve("known_hosts"), "");

        assertThrows(IOException.class,
                () -> transport.deliver(locator(remote), kourier, headHash, Golden.settledBytes()));

        assertEquals(List.of(), Golden.names(remote));
    }

    @Test
    void aFileStationTakesInWhatTheTransportDeliveredToItsDeliveryFolder() throws IOException {
        RegistryFile registry = RegistryFile.read(GoldenKouriers.registry(), UUID::equals);
        FileKourierStation station = FileKourierStation.open(work.resolve("station"), registry);
        Path inbox = station.folder().resolve(FileKourierStation.DELIVERY_FOLDER);

        transport.deliver(locator(inbox), kourier, headHash, Golden.settledBytes());
        List<FileKourierStation.Delivered> taken = station.acceptDelivered();

        assertEquals(1, taken.size());
        assertEquals(finalName, taken.getFirst().fileName());
        assertEquals(Optional.of(Receipt.ACCEPTED), taken.getFirst().receipt());
        assertEquals(GoldenKouriers.settled(), station.commits(kourier).orElseThrow());
    }
}
