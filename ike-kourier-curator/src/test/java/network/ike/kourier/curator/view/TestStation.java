package network.ike.kourier.curator.view;

import network.ike.kourier.station.app.KourierRoot;
import network.ike.kourier.station.app.StationCommand;
import network.ike.kourier.station.app.StationProgram;
import network.ike.kourier.station.app.TestAgent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A real station of the core in a test's own folder, with the standard test agents' invented
 * messages brought to its curator. Its command runs in this process, as the view's runner.
 */
final class TestStation {

    private final Path folder;

    TestStation(Path folder) {
        this.folder = folder;
    }

    KourierRoot root() {
        return new KourierRoot(folder.resolve("root"));
    }

    /** Runs the station's command in this process, on the test's own stations. */
    CuratorClient.Answer command(List<String> line, String input) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = StationCommand.run(line.subList(1, line.size()).toArray(String[]::new), root(), null,
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new CuratorClient.Answer(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /**
     * Makes the station {@code desk}, gives it the agents, runs it until they wait for the curator,
     * and reads what waits.
     */
    Desk waiting(TestAgent... agents) throws Exception {
        assertEquals(0, command(List.of("kourier", "--station", "desk", "create", "mail-adapter", "scoring", "kernel",
                "curator"), "").exit());
        for (TestAgent agent : agents) {
            CuratorClient.Answer launched = command(List.of("kourier", "--station", "desk", "launch-test",
                    agent.word()), "");
            assertEquals(0, launched.exit(), launched.err());
        }
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 6; pass++) {
                assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
            }
        }
        CuratorClient.Answer answer = command(List.of("kourier", "--station", "desk", "curator-waiting"), "");
        assertEquals(0, answer.exit(), answer.err());
        return Desk.parse(answer.out());
    }

    /**
     * What the station answers about a waiting kourier's pictures. No server is asked.
     *
     * @param kourier the waiting kourier
     * @return the station's answer, as JSON
     */
    String pictures(Desk.Waiting kourier) {
        CuratorClient.Answer answer = command(List.of("kourier", "--station", "desk", "curator-pictures",
                kourier.kourier()), "");
        assertEquals(0, answer.exit(), answer.err());
        return answer.out();
    }

    /** The waiting kourier whose message has a subject. */
    static Desk.Waiting of(Desk desk, TestAgent agent) {
        return desk.waiting().stream().filter(one -> one.subject().equals(agent.subject())).findFirst().orElseThrow();
    }
}
