package network.ike.kourier.transport;

import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The scp transport against rule D5, with no network. The {@code scp} and {@code ssh} it runs
 * are two shell scripts written into the test's temporary folder. The scp script copies its
 * source to the path after the colon of its destination. The ssh script runs its last argument
 * as a local shell command. Each records its arguments, and each fails when a marker file is
 * beside it. No real host is ever named or reached.
 */
class ScpKourierTransportTest {

    private static final String HOST = "kourier@stand-in.invalid";

    private static final String SCP_SCRIPT = """
            #!/bin/sh
            here=$(dirname "$0")
            for argument in "$@"; do
              printf '%s\\n' "$argument" >> "$here/scp.log"
              source=$destination
              destination=$argument
            done
            destination=${destination#*:}
            if [ -f "$here/hang-scp" ]; then
              exec sleep 30
            fi
            if [ -f "$here/fail-scp" ]; then
              head -c 100 "$source" > "$destination"
              echo "stand-in scp: connection lost" >&2
              exit 1
            fi
            cp "$source" "$destination"
            """;

    private static final String SSH_SCRIPT = """
            #!/bin/sh
            here=$(dirname "$0")
            for argument in "$@"; do
              printf '%s\\n' "$argument" >> "$here/ssh.log"
              command=$argument
            done
            case "$command" in
              mv*)
                if [ -f "$here/fail-ssh" ]; then
                  echo "stand-in ssh: rename refused" >&2
                  exit 255
                fi
                ;;
            esac
            exec /bin/sh -c "$command"
            """;

    @TempDir
    Path work;

    private Path bin;
    private Path spool;
    private Path remote;
    private ScpKourierTransport transport;

    private final UUID kourier = Golden.kourier();
    private final byte[] headHash = Golden.headHash(GoldenKouriers.settled());
    private final String finalName = KourierTransport.fileName(kourier, headHash);
    private final String temporaryName = KourierTransport.temporaryName(finalName);

    @BeforeEach
    void writeTheStandIns() throws IOException {
        bin = Files.createDirectory(work.resolve("bin"));
        spool = Files.createDirectory(work.resolve("spool"));
        remote = Files.createDirectory(work.resolve("remote folder"));
        Path scp = script("scp", SCP_SCRIPT);
        Path ssh = script("ssh", SSH_SCRIPT);
        transport = new ScpKourierTransport(scp.toString(), ssh.toString(), spool, Duration.ofSeconds(20));
    }

    private Path script(String name, String text) throws IOException {
        Path script = Files.writeString(bin.resolve(name), text);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return script;
    }

    private String locator() {
        return HOST + ":" + remote;
    }

    @Test
    void theSettledKourierArrivesByteIdenticalWithNoTemporaryFile() throws IOException {
        byte[] bytes = Golden.settledBytes();

        transport.deliver(locator(), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(remote));
        assertArrayEquals(bytes, Files.readAllBytes(remote.resolve(finalName)));
        assertEquals(List.of(), Golden.names(spool), "the spool is empty after a delivery");
    }

    @Test
    void theCopyGoesToTheTemporaryNameAndBothCommandsRunInBatchMode() throws IOException {
        transport.deliver(locator(), kourier, headHash, Golden.settledBytes());

        List<String> scp = Files.readAllLines(bin.resolve("scp.log"));
        assertEquals(List.of("-B", "-q", "-o", "BatchMode=yes", "--"), scp.subList(0, 5));
        assertTrue(scp.get(5).startsWith(spool.toString()), scp.get(5));
        assertEquals(HOST + ":" + remote + "/" + temporaryName, scp.get(6));
        assertEquals(7, scp.size());

        assertEquals(List.of("-o", "BatchMode=yes", "--", HOST,
                        "mv -f -- '" + remote + "/" + temporaryName + "' '" + remote + "/" + finalName + "'"),
                Files.readAllLines(bin.resolve("ssh.log")));
    }

    @Test
    void theOptionsGoBeforeTheHostInTheCopyAndTheRename() throws IOException {
        List<String> options = List.of("-i", "/keys/fleet", "-o", "IdentityAgent=none");
        ScpKourierTransport keyed = new ScpKourierTransport(bin.resolve("scp").toString(),
                bin.resolve("ssh").toString(), spool, Duration.ofSeconds(20), options);
        keyed.deliver(locator(), kourier, headHash, Golden.settledBytes());

        List<String> scp = Files.readAllLines(bin.resolve("scp.log"));
        assertEquals(List.of("-B", "-q", "-o", "BatchMode=yes", "-i", "/keys/fleet", "-o", "IdentityAgent=none",
                "--"), scp.subList(0, 9));
        assertEquals(HOST + ":" + remote + "/" + temporaryName, scp.get(10));
        assertEquals(List.of("-o", "BatchMode=yes", "-i", "/keys/fleet", "-o", "IdentityAgent=none", "--", HOST,
                        "mv -f -- '" + remote + "/" + temporaryName + "' '" + remote + "/" + finalName + "'"),
                Files.readAllLines(bin.resolve("ssh.log")));
        assertArrayEquals(Golden.settledBytes(), Files.readAllBytes(remote.resolve(finalName)));
    }

    @Test
    void deliveringTheSameFileTwiceLeavesOneFile() throws IOException {
        byte[] bytes = Golden.settledBytes();

        transport.deliver(locator(), kourier, headHash, bytes);
        transport.deliver(locator(), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(remote));
        assertArrayEquals(bytes, Files.readAllBytes(remote.resolve(finalName)));
    }

    @Test
    void aFailedCopyLeavesNothing() throws IOException {
        Files.createFile(bin.resolve("fail-scp"));

        IOException failure = assertThrows(IOException.class,
                () -> transport.deliver(locator(), kourier, headHash, Golden.settledBytes()));

        assertTrue(failure.getMessage().contains("connection lost"), failure.getMessage());
        assertEquals(List.of(), Golden.names(remote));
        assertEquals(List.of(), Golden.names(spool));
        assertTrue(Files.readString(bin.resolve("ssh.log")).contains("rm -f -- "),
                "the partial temporary file was removed on the host");
    }

    @Test
    void aFailedRenameLeavesOnlyTheTemporaryFileAndARetrySucceeds() throws IOException {
        byte[] bytes = Golden.settledBytes();
        Path marker = Files.createFile(bin.resolve("fail-ssh"));

        IOException failure = assertThrows(IOException.class,
                () -> transport.deliver(locator(), kourier, headHash, bytes));

        assertTrue(failure.getMessage().contains("rename refused"), failure.getMessage());
        assertEquals(List.of(temporaryName), Golden.names(remote));
        assertArrayEquals(bytes, Files.readAllBytes(remote.resolve(temporaryName)));

        Files.delete(marker);
        transport.deliver(locator(), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(remote));
        assertArrayEquals(bytes, Files.readAllBytes(remote.resolve(finalName)));
    }

    @Test
    void aCopyThatHangsIsStoppedAtTheTimeout() throws IOException {
        Files.createFile(bin.resolve("hang-scp"));
        ScpKourierTransport impatient = new ScpKourierTransport(bin.resolve("scp").toString(),
                bin.resolve("ssh").toString(), spool, Duration.ofMillis(300));

        IOException failure = assertThrows(IOException.class,
                () -> impatient.deliver(locator(), kourier, headHash, Golden.settledBytes()));

        assertTrue(failure.getMessage().contains("did not finish"), failure.getMessage());
        assertEquals(List.of(), Golden.names(remote));
    }

    @Test
    void aFolderUnderIkeDevIsRefusedBeforeAnyCommandRuns() {
        for (String locator : List.of("stand-in.invalid:/Users/someone/ike-dev",
                "stand-in.invalid:/Users/someone/ike-dev/kouriers/",
                "kourier@stand-in.invalid:/home/someone/ike-dev/a/b")) {
            assertThrows(IllegalArgumentException.class,
                    () -> transport.deliver(locator, kourier, headHash, Golden.settledBytes()), locator);
        }
        assertFalse(Files.exists(bin.resolve("scp.log")));
        assertFalse(Files.exists(bin.resolve("ssh.log")));
    }

    @Test
    void aMalformedLocatorIsRefusedBeforeAnyCommandRuns() {
        for (String locator : List.of("/no/host", "host:relative/folder", "host:~/folder", "-oProxyCommand=x:/tmp",
                "ho st:/tmp", "host:/tmp/it's", "host:/tmp/../etc", ":/tmp", "a@b@c:/tmp", "-u@host:/tmp")) {
            assertThrows(IllegalArgumentException.class,
                    () -> transport.deliver(locator, kourier, headHash, Golden.settledBytes()), locator);
        }
        assertFalse(Files.exists(bin.resolve("scp.log")));
        assertFalse(Files.exists(bin.resolve("ssh.log")));
    }

    @Test
    void aLocatorIsParsedIntoHostAndFolder() {
        ScpKourierTransport.Target target = ScpKourierTransport.Target.parse("kec@studio.local:/srv/kouriers/in/");

        assertEquals("kec@studio.local", target.host());
        assertEquals("/srv/kouriers/in", target.folder());
        assertEquals("/srv/kouriers/in/x.kourier.pb", target.path("x.kourier.pb"));
        assertEquals("/x", ScpKourierTransport.Target.parse("h:/").path("x"));
    }
}
