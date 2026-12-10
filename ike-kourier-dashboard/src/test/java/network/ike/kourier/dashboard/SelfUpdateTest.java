package network.ike.kourier.dashboard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The dashboard's self-update against a local HTTP server that answers as GitHub does, with
 * application folders made in a temporary folder and zipped with {@code ditto}: reading a
 * release, versions, staging with every check, the helper that swaps the application, and the
 * update the window offers. GitHub is never asked and nothing outside the temporary folder is
 * touched.
 */
class SelfUpdateTest {

    @TempDir
    Path work;

    private ServerSocket server;
    private URI base;
    private final Map<String, byte[]> answers = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();

    /**
     * Serves {@link #answers} over HTTP/1.1, one request on each connection: a path under
     * {@code /redirect/} is redirected to the rest of the path, as GitHub redirects a download, and
     * a path with no answer is 404.
     */
    @BeforeEach
    void serve() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    Thread.ofVirtual().start(() -> answer(socket));
                } catch (IOException closed) {
                    return;
                }
            }
        });
        base = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/");
    }

    private void answer(Socket socket) {
        try (socket) {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.ISO_8859_1));
            String request = in.readLine();
            String line;
            while ((line = in.readLine()) != null && !line.isEmpty()) {
                // The headers are not needed.
            }
            String path = request == null ? "/" : URI.create(request.split(" ")[1]).getPath();
            OutputStream out = socket.getOutputStream();
            byte[] body = answers.get(path);
            String head;
            if (path.startsWith("/redirect/")) {
                head = "HTTP/1.1 302 Found\r\nLocation: " + path.substring("/redirect".length())
                        + "\r\nContent-Length: 0\r\n";
                body = new byte[0];
            } else if (body == null) {
                head = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n";
                body = new byte[0];
            } else {
                head = "HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\n";
            }
            out.write((head + "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(body);
            out.flush();
        } catch (IOException | RuntimeException e) {
            // The client went away; the test that asked will say so.
        }
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    /** Makes an application folder of the dashboard, or of another bundle, of a version. */
    private Path app(Path folder, String identifier, String version) throws IOException {
        Path bundle = folder.resolve(SelfUpdate.BUNDLE_NAME);
        Files.createDirectories(bundle.resolve("Contents").resolve("MacOS"));
        Files.writeString(bundle.resolve("Contents").resolve("Info.plist"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <plist version="1.0">
                <dict>
                  <key>CFBundleIdentifier</key>
                  <string>%s</string>
                  <key>CFBundleShortVersionString</key>
                  <string>%s</string>
                </dict>
                </plist>
                """.formatted(identifier, version));
        Files.writeString(bundle.resolve("Contents").resolve("MacOS").resolve("Kourier Dashboard"), version);
        return bundle;
    }

    /** Publishes a release whose zip holds the given application, with the given checksum file. */
    private void release(String tag, Path app, String checksum) throws Exception {
        Path zip = work.resolve("zips").resolve(tag + ".zip");
        Files.createDirectories(zip.getParent());
        ProcessResult zipped = ProcessRunner.run(List.of("/usr/bin/ditto", "-c", "-k", "--keepParent",
                app.toString(), zip.toString()), Duration.ofSeconds(30), null, null);
        assertTrue(zipped.succeeded(), zipped.errors());
        String asset = SelfUpdate.asset();
        answers.put("/download/" + tag + "/" + asset, Files.readAllBytes(zip));
        String sum = checksum != null ? checksum : SelfUpdate.sha256(zip) + "  " + asset + "\n";
        answers.put("/download/" + tag + "/" + asset + ".sha256", sum.getBytes(StandardCharsets.UTF_8));
        answers.put("/releases/latest", ("""
                {"tag_name":"%s","html_url":"https://github.com/IKE-Network/ike-kourier/releases/tag/%s",
                 "assets":[{"name":"Kourier-Dashboard-osx-aarch64.pkg","browser_download_url":"%sdownload/%s/x.pkg"},
                           {"name":"%s","browser_download_url":"%sredirect/download/%s/%s"},
                           {"name":"%s.sha256","browser_download_url":"%sdownload/%s/%s.sha256"}]}
                """).formatted(tag, tag, base, tag, asset, base, tag, asset, asset, base, tag, asset)
                .getBytes(StandardCharsets.UTF_8));
    }

    private URI api() {
        return base.resolve("releases/latest");
    }

    private SelfUpdate.Placement inPlace(String version) throws IOException {
        Path installed = app(Files.createDirectories(work.resolve("Applications")), SelfUpdate.BUNDLE_IDENTIFIER, version);
        SelfUpdate.Running running = SelfUpdate.read(installed).orElseThrow();
        SelfUpdate.Placement placement = SelfUpdate.place(running, work.resolve("home"));
        assertEquals(SelfUpdate.Location.IN_PLACE, placement.location());
        return placement;
    }

    @Test
    void versionsCompareAsNumbersPartByPart() {
        assertTrue(SelfUpdate.compare("26.1211.902", "26.1210.1644") > 0);
        assertTrue(SelfUpdate.compare("26.1210.1644", "26.1210.1700") < 0);
        assertEquals(0, SelfUpdate.compare("26.1210.0905", "26.1210.905"));
        assertTrue(SelfUpdate.compare("26.1210.1644.1", "26.1210.1644") > 0);
        assertTrue(SelfUpdate.compare("27.1.1", "26.1231.2359") > 0);
        assertTrue(SelfUpdate.isVersion("26.1210.1644"));
        assertFalse(SelfUpdate.isVersion("1"));
        assertFalse(SelfUpdate.isVersion("26.1210.1644-SNAPSHOT"));
    }

    @Test
    void onlyTheKourierDashboardWithAVersionIsRead() throws IOException {
        Path ours = app(Files.createDirectories(work.resolve("a")), SelfUpdate.BUNDLE_IDENTIFIER, "26.1210.1644");
        assertEquals("26.1210.1644", SelfUpdate.read(ours).orElseThrow().version());
        Path other = app(Files.createDirectories(work.resolve("b")), "network.ike.dashboard", "26.1210.1644");
        assertTrue(SelfUpdate.read(other).isEmpty());
        assertTrue(SelfUpdate.read(work.resolve("nowhere")).isEmpty());
    }

    @Test
    void anApplicationInAFolderThatCannotBeWrittenOrTranslocatedIsUpdatedIntoTheHomeApplications() {
        Path home = work.resolve("home");
        SelfUpdate.Running locked = new SelfUpdate.Running(Path.of("/Applications/Kourier Dashboard.app"), "26.1.1");
        SelfUpdate.Placement placement = SelfUpdate.place(locked, home);
        assertEquals(SelfUpdate.Location.APPLICATIONS, placement.location());
        assertEquals(home.resolve("Applications").resolve(SelfUpdate.BUNDLE_NAME), placement.target());
        SelfUpdate.Running moved = new SelfUpdate.Running(
                Path.of("/private/var/folders/x/AppTranslocation/ABC/d/Kourier Dashboard.app"), "26.1.1");
        assertEquals(SelfUpdate.Location.TRANSLOCATED, SelfUpdate.place(moved, home).location());
    }

    @Test
    void theLatestReleaseIsReadWithItsZipAndChecksumAndOneWithoutAZipIsNoUpdate() throws Exception {
        assertTrue(SelfUpdate.latest(http, api()).isEmpty(), "no release yet: GitHub answers 404");
        release("v26.1211.902", app(Files.createDirectories(work.resolve("new")), SelfUpdate.BUNDLE_IDENTIFIER,
                "26.1211.902"), null);
        SelfUpdate.Release latest = SelfUpdate.latest(http, api()).orElseThrow();
        assertEquals("26.1211.902", latest.version());
        assertTrue(latest.zip().toString().endsWith(SelfUpdate.asset()));
        assertTrue(latest.checksum().toString().endsWith(".sha256"));

        answers.put("/releases/latest", """
                {"tag_name":"v26.1210.1644","assets":[{"name":"Kourier-Dashboard-osx-aarch64.pkg",
                 "browser_download_url":"https://example.org/x.pkg"}]}""".getBytes(StandardCharsets.UTF_8));
        assertTrue(SelfUpdate.latest(http, api()).isEmpty(), "a release with only the .pkg offers no update");
    }

    @Test
    void aReleaseIsStagedWhenItsChecksumVersionAndGatekeeperAllAgree() throws Exception {
        SelfUpdate.Placement placement = inPlace("26.1210.1644");
        release("v26.1211.902", app(Files.createDirectories(work.resolve("new")), SelfUpdate.BUNDLE_IDENTIFIER,
                "26.1211.902"), null);
        SelfUpdate.Release release = SelfUpdate.latest(http, api()).orElseThrow();
        List<String> said = new ArrayList<>();
        List<Path> checked = new ArrayList<>();
        Path staged = SelfUpdate.stage(http, release, placement, checked::add, said::add);
        assertEquals("26.1211.902", SelfUpdate.read(staged).orElseThrow().version());
        assertEquals(List.of(staged), checked);
        assertTrue(staged.startsWith(placement.work()));
        assertEquals(3, said.size(), said.toString());
        assertFalse(Files.exists(placement.work().resolve("new").resolve(SelfUpdate.asset())), "the zip is deleted");
    }

    @Test
    void aWrongChecksumAWrongVersionOrARefusalStagesNothing() throws Exception {
        SelfUpdate.Placement placement = inPlace("26.1210.1644");
        Path newer = app(Files.createDirectories(work.resolve("new")), SelfUpdate.BUNDLE_IDENTIFIER, "26.1211.902");

        release("v26.1211.902", newer, "0".repeat(64) + "  " + SelfUpdate.asset() + "\n");
        SelfUpdate.Release wrongSum = SelfUpdate.latest(http, api()).orElseThrow();
        IOException sum = assertThrows(IOException.class,
                () -> SelfUpdate.stage(http, wrongSum, placement, app -> { }, words -> { }));
        assertTrue(sum.getMessage().contains("does not match its SHA-256"), sum.getMessage());
        assertFalse(Files.exists(placement.work().resolve("new")));

        release("v26.1212.100", newer, null);
        SelfUpdate.Release wrongVersion = SelfUpdate.latest(http, api()).orElseThrow();
        IOException version = assertThrows(IOException.class,
                () -> SelfUpdate.stage(http, wrongVersion, placement, app -> { }, words -> { }));
        assertTrue(version.getMessage().contains("holds version 26.1211.902"), version.getMessage());

        release("v26.1211.902", newer, null);
        SelfUpdate.Release fine = SelfUpdate.latest(http, api()).orElseThrow();
        IOException refused = assertThrows(IOException.class, () -> SelfUpdate.stage(http, fine, placement,
                app -> {
                    throw new IOException("Gatekeeper refused " + app.getFileName());
                }, words -> { }));
        assertTrue(refused.getMessage().contains("Gatekeeper refused"), refused.getMessage());
        assertFalse(Files.exists(placement.work().resolve("new")));
        assertEquals("26.1210.1644", SelfUpdate.read(placement.target()).orElseThrow().version(),
                "the installed dashboard is untouched");
    }

    @Test
    void theHelperWaitsForTheDashboardToQuitThenSwapsTheApplicationsAndKeepsThePreviousOne() throws Exception {
        SelfUpdate.Placement placement = inPlace("26.1210.1644");
        Path staged = app(Files.createDirectories(placement.work().resolve("new")), SelfUpdate.BUNDLE_IDENTIFIER,
                "26.1211.902");
        Process dashboard = new ProcessBuilder("/bin/sleep", "1").start();
        Path ran = work.resolve("opened");
        Path log = placement.work().resolve("update.log");
        Process helper = SelfUpdate.swap(placement, staged, dashboard.pid(),
                List.of("/usr/bin/touch", ran.toString()), log);
        assertTrue(helper.waitFor(30, TimeUnit.SECONDS));
        assertEquals(0, helper.exitValue(), Files.readString(log));
        assertFalse(dashboard.isAlive(), "the helper waited for the dashboard to quit");
        assertEquals("26.1211.902", SelfUpdate.read(placement.target()).orElseThrow().version());
        assertEquals("26.1210.1644", SelfUpdate.read(placement.previous()).orElseThrow().version());
        assertTrue(Files.exists(ran), "the new dashboard is opened");
        assertEquals(List.of("/usr/bin/open", placement.target().toString()), SelfUpdate.relaunch(placement.target()));
    }

    @Test
    void theWindowsUpdateIsOfferedOnlyForANewerReleaseAndRestartsIntoIt() throws Exception {
        SelfUpdate.Placement placement = inPlace("26.1210.1644");
        release("v26.1210.1644", app(Files.createDirectories(work.resolve("same")), SelfUpdate.BUNDLE_IDENTIFIER,
                "26.1210.1644"), null);
        List<Path> restarted = new ArrayList<>();
        DashboardUpdate update = new DashboardUpdate(Optional.of(placement.running()), http, api(), work.resolve("home"),
                app -> { }, (where, staged) -> restarted.add(staged));
        assertTrue(update.check().get(30, TimeUnit.SECONDS).isEmpty(), "the same version is not offered");
        assertFalse(update.update().get(30, TimeUnit.SECONDS));

        release("v26.1211.902", app(Files.createDirectories(work.resolve("new")), SelfUpdate.BUNDLE_IDENTIFIER,
                "26.1211.902"), null);
        assertEquals("26.1211.902", update.check().get(30, TimeUnit.SECONDS).orElseThrow().version());
        assertTrue(update.update().get(60, TimeUnit.SECONDS), update.failure());
        assertEquals(1, restarted.size());
        assertEquals("26.1211.902", SelfUpdate.read(restarted.getFirst()).orElseThrow().version());

        DashboardUpdate fromSource = new DashboardUpdate(Optional.empty(), http, api(), work.resolve("home"),
                app -> { }, (where, staged) -> restarted.add(staged));
        assertTrue(fromSource.check().get(30, TimeUnit.SECONDS).isEmpty(), "a dashboard run from source is not offered");
    }

    @Test
    void theHeadlessCheckSaysWhetherANewerDashboardIsReleased() throws Exception {
        SelfUpdate.Placement placement = inPlace("26.1210.1644");
        release("v26.1211.902", app(Files.createDirectories(work.resolve("new")), SelfUpdate.BUNDLE_IDENTIFIER,
                "26.1211.902"), null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = KourierDashboardCommand.checkForUpdate(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), Optional.of(placement.running()), http, api());
        String said = out.toString(StandardCharsets.UTF_8);
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        assertTrue(said.contains("This dashboard: 26.1210.1644"), said);
        assertTrue(said.contains("Latest release: 26.1211.902"), said);
        assertTrue(said.contains("A newer dashboard is released"), said);

        server.close();
        out.reset();
        assertEquals(1, KourierDashboardCommand.checkForUpdate(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), Optional.empty(), http, api()));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("not an installed application"));
    }
}
