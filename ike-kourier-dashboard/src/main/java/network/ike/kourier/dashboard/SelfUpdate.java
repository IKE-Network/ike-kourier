package network.ike.kourier.dashboard;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The dashboard updates itself from the GitHub releases of {@value #REPOSITORY}. Each release
 * carries the signed, notarized and stapled application as a zip, with a {@code .sha256} beside
 * it. The dashboard reads the latest release, and when its version is newer than its own,
 * downloads the zip, checks its SHA-256, unpacks it with {@code ditto}, and installs nothing that
 * is not the Kourier Dashboard of that version or that {@code codesign} or Gatekeeper refuses.
 *
 * <p>A running application should not replace itself. A helper waits for the dashboard to quit,
 * moves the old application aside and the new one in, and opens it. The old one is kept in
 * {@value #WORK_FOLDER}{@code /previous}, beside the new one, until the next update.
 *
 * <p>The new application goes where the running one is when that folder can be written, and to
 * {@code ~/Applications} when it cannot, such as an administrator's {@code /Applications}. One
 * that runs translocated, from the randomized read-only copy macOS makes of an application opened
 * where it was downloaded, goes to {@code ~/Applications} too. A dashboard run from its source,
 * not as an installed application, offers no update.
 */
public final class SelfUpdate {

    /** The GitHub repository whose releases carry the dashboard. */
    public static final String REPOSITORY = "IKE-Network/ike-kourier";

    /** Where GitHub answers which release is the latest. */
    public static final URI LATEST = URI.create("https://api.github.com/repos/" + REPOSITORY + "/releases/latest");

    /** The application's bundle identifier, as jpackage writes it. */
    public static final String BUNDLE_IDENTIFIER = "network.ike.kourier.dashboard";

    /** The application's folder name. */
    public static final String BUNDLE_NAME = "Kourier Dashboard.app";

    /** The folder beside the application that an update is staged in, and the previous one kept in. */
    public static final String WORK_FOLDER = ".kourier-dashboard-update";

    /** The system property jpackage's launcher sets to its own path. */
    static final String APP_PATH_PROPERTY = "jpackage.app-path";

    private static final Pattern VERSION = Pattern.compile("[0-9]+(\\.[0-9]+)+");
    private static final Pattern PLIST_STRING =
            Pattern.compile("<key>([^<]+)</key>\\s*<string>([^<]*)</string>");
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Duration TIMEOUT = Duration.ofMinutes(5);
    private static final String QUARANTINE = "com.apple.quarantine";

    private static final String SWAP_SCRIPT = """
            #!/bin/sh
            # Written by the Kourier Dashboard's self-update: replaces the dashboard once it has quit.
            pid="$1"; staged="$2"; target="$3"; previous="$4"
            shift 4
            waited=0
            while kill -0 "$pid" 2>/dev/null; do
                sleep 0.2
                waited=$((waited + 1))
                if [ "$waited" -gt 3000 ]; then
                    echo "The dashboard (process $pid) did not quit in ten minutes; nothing was replaced."
                    exit 1
                fi
            done
            rm -rf "$previous"
            mkdir -p "$(dirname "$previous")"
            mkdir -p "$(dirname "$target")"
            if [ -e "$target" ] && ! mv "$target" "$previous"; then
                echo "Could not move $target aside; nothing was replaced."
                exit 1
            fi
            if ! mv "$staged" "$target"; then
                echo "Could not move $staged to $target; putting the previous one back."
                if [ -e "$previous" ]; then
                    mv "$previous" "$target"
                fi
                exit 1
            fi
            echo "Replaced $target"
            exec "$@"
            """;

    private SelfUpdate() {
    }

    /**
     * An installed Kourier Dashboard.
     *
     * @param bundle  the application's folder
     * @param version its version, as its {@code Info.plist} gives it
     */
    public record Running(Path bundle, String version) {
    }

    /**
     * A release of the dashboard on GitHub that carries the application as a zip.
     *
     * @param version  the dashboard's version, from the release's tag without its {@code v}
     * @param page     the release's page
     * @param zip      where the zip is downloaded from
     * @param checksum where the zip's {@code .sha256} is downloaded from
     */
    public record Release(String version, URI page, URI zip, URI checksum) {
    }

    /** Where an update puts the new application. */
    public enum Location {
        /** Where the running one is, which can be written. */
        IN_PLACE,
        /** In {@code ~/Applications}, since the running one's folder cannot be written. */
        APPLICATIONS,
        /** In {@code ~/Applications}, since the running one is a translocated copy. */
        TRANSLOCATED
    }

    /**
     * Where an update of a running dashboard goes.
     *
     * @param running  the running dashboard
     * @param location why the new one goes where it goes
     * @param target   the folder the new application will be
     */
    public record Placement(Running running, Location location, Path target) {

        /**
         * The folder an update is staged in, beside the target.
         *
         * @return the folder
         */
        public Path work() {
            return target.toAbsolutePath().getParent().resolve(WORK_FOLDER);
        }

        /**
         * Where the application an update replaces is kept.
         *
         * @return the folder the previous application is moved to
         */
        public Path previous() {
            return work().resolve("previous").resolve(BUNDLE_NAME);
        }
    }

    /** Refuses an application macOS would not run: by default, {@code codesign} and Gatekeeper. */
    @FunctionalInterface
    public interface Gatekeeper {

        /**
         * Checks an application.
         *
         * @param app the application's folder
         * @throws IOException if it is refused, saying why
         */
        void check(Path app) throws IOException;

        /**
         * The checks macOS makes: {@code codesign --verify --deep --strict} and
         * {@code spctl --assess --type execute}.
         *
         * @return the checks
         */
        static Gatekeeper macOS() {
            return app -> {
                tool(List.of("/usr/bin/codesign", "--verify", "--deep", "--strict", app.toString()), "codesign");
                tool(List.of("/usr/sbin/spctl", "--assess", "--type", "execute", app.toString()), "Gatekeeper");
            };
        }
    }

    /**
     * The name of the zip a release carries for this Mac.
     *
     * @return such as {@code Kourier-Dashboard-osx-aarch64.zip}
     */
    public static String asset() {
        String arch = System.getProperty("os.arch", "aarch64").toLowerCase(Locale.ROOT);
        return "Kourier-Dashboard-osx-" + (arch.equals("arm64") ? "aarch64" : arch) + ".zip";
    }

    /**
     * Compares two versions part by part as numbers, so that 26.1210.1644 is older than
     * 26.1211.902; a version with more parts is newer when the parts both have are equal.
     *
     * @param first  a version of digits and dots
     * @param second another
     * @return negative, zero or positive as the first is older than, the same as or newer than the second
     */
    public static int compare(String first, String second) {
        String[] a = first.split("\\.");
        String[] b = second.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            if (i >= a.length) {
                return -1;
            }
            if (i >= b.length) {
                return 1;
            }
            int order = Comparator.<String>comparingInt(String::length).thenComparing(Comparator.naturalOrder())
                    .compare(strip(a[i]), strip(b[i]));
            if (order != 0) {
                return order;
            }
        }
        return 0;
    }

    private static String strip(String part) {
        String stripped = part.replaceFirst("^0+(?=.)", "");
        return stripped.isEmpty() ? "0" : stripped;
    }

    /**
     * Whether a version is a dashboard version: digits separated by dots.
     *
     * @param version the text; may be null
     * @return whether it is one
     */
    public static boolean isVersion(String version) {
        return version != null && VERSION.matcher(version).matches();
    }

    /**
     * The installed dashboard this process runs as, found from the path jpackage's launcher gives.
     *
     * @return the dashboard, empty when this process is not an installed Kourier Dashboard
     */
    public static Optional<Running> running() {
        String launcher = System.getProperty(APP_PATH_PROPERTY);
        if (launcher == null || launcher.isBlank()) {
            return Optional.empty();
        }
        // <bundle>/Contents/MacOS/<launcher>
        Path bundle = Path.of(launcher).toAbsolutePath();
        for (int i = 0; i < 3 && bundle != null; i++) {
            bundle = bundle.getParent();
        }
        return bundle == null ? Optional.empty() : read(bundle);
    }

    /**
     * Reads an application's folder.
     *
     * @param bundle the folder
     * @return the dashboard it holds, empty when it is not a Kourier Dashboard with a version
     */
    public static Optional<Running> read(Path bundle) {
        Path plist = bundle.resolve("Contents").resolve("Info.plist");
        String text;
        try {
            text = Files.readString(plist, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        String identifier = null;
        String version = null;
        Matcher matcher = PLIST_STRING.matcher(text);
        while (matcher.find()) {
            switch (matcher.group(1)) {
                case "CFBundleIdentifier" -> identifier = matcher.group(2).strip();
                case "CFBundleShortVersionString" -> version = matcher.group(2).strip();
                default -> {
                }
            }
        }
        return BUNDLE_IDENTIFIER.equals(identifier) && isVersion(version)
                ? Optional.of(new Running(bundle, version)) : Optional.empty();
    }

    /**
     * The latest release of the dashboard that carries the application for this Mac.
     *
     * @param http asks GitHub; it must follow redirects
     * @param api  where the latest release is asked for, {@link #LATEST} but for tests
     * @return the release, empty when there is none or it carries no zip for this Mac
     * @throws IOException          if GitHub cannot be asked or its answer cannot be read
     * @throws InterruptedException if the thread is interrupted while waiting
     */
    public static Optional<Release> latest(HttpClient http, URI api) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(api).timeout(Duration.ofSeconds(20))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "kourier-dashboard").GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() != 200) {
            throw new IOException("GitHub answered " + response.statusCode() + " when asked for the latest release of "
                    + REPOSITORY + ".");
        }
        JsonNode release;
        try {
            release = Json.parse(response.body(), "the latest release of " + REPOSITORY);
        } catch (StationException e) {
            throw new IOException(e.getMessage(), e);
        }
        String tag = Json.textOrEmpty(release, "tag_name");
        String version = tag.startsWith("v") ? tag.substring(1) : tag;
        if (!isVersion(version)) {
            return Optional.empty();
        }
        String wanted = asset();
        URI zip = null;
        URI checksum = null;
        JsonNode assets = release.get("assets");
        if (assets != null && assets.isArray()) {
            for (JsonNode asset : assets) {
                String name = Json.textOrEmpty(asset, "name");
                String url = Json.textOrEmpty(asset, "browser_download_url");
                if (url.isEmpty()) {
                    continue;
                }
                if (name.equals(wanted)) {
                    zip = api.resolve(url);
                } else if (name.equals(wanted + ".sha256")) {
                    checksum = api.resolve(url);
                }
            }
        }
        if (zip == null || checksum == null) {
            return Optional.empty();
        }
        String page = Json.textOrEmpty(release, "html_url");
        return Optional.of(new Release(version, page.isEmpty() ? api : api.resolve(page), zip, checksum));
    }

    /**
     * Where an update of a running dashboard goes.
     *
     * @param running the running dashboard
     * @param home    the person's home folder
     * @return the placement
     */
    public static Placement place(Running running, Path home) {
        Path applications = home.resolve("Applications").resolve(BUNDLE_NAME);
        Path bundle = running.bundle().toAbsolutePath();
        for (Path name : bundle) {
            if (name.toString().equals("AppTranslocation")) {
                return new Placement(running, Location.TRANSLOCATED, applications);
            }
        }
        Path folder = bundle.getParent();
        if (folder != null && Files.isWritable(folder) && Files.isWritable(bundle)) {
            return new Placement(running, Location.IN_PLACE, bundle);
        }
        return new Placement(running, Location.APPLICATIONS, applications);
    }

    /**
     * Downloads a release and makes it ready to be moved in: checks the zip's SHA-256 against the
     * release's {@code .sha256}, unpacks it, and checks that it holds the Kourier Dashboard of the
     * release's version and that the gatekeeper accepts it.
     *
     * @param http       downloads; it must follow redirects
     * @param release    the release
     * @param placement  where the update goes
     * @param gatekeeper what must accept the application
     * @param progress   told what is being done, in plain words
     * @return the new application's folder, in the staging folder
     * @throws IOException          if anything is missing, does not match or is refused; nothing staged is left
     * @throws InterruptedException if the thread is interrupted while waiting
     */
    public static Path stage(HttpClient http, Release release, Placement placement, Gatekeeper gatekeeper,
                             Consumer<String> progress) throws IOException, InterruptedException {
        Path staging = placement.work().resolve("new");
        deleteTree(staging);
        Files.createDirectories(staging);
        try {
            progress.accept("Downloading the Kourier Dashboard " + release.version() + " …");
            String expected = checksum(http, release);
            Path zip = staging.resolve(asset());
            HttpResponse<Path> response = http.send(HttpRequest.newBuilder(release.zip()).timeout(TIMEOUT)
                    .header("User-Agent", "kourier-dashboard").GET().build(), HttpResponse.BodyHandlers.ofFile(zip));
            if (response.statusCode() != 200) {
                throw new IOException("The download of " + release.zip() + " answered " + response.statusCode() + ".");
            }
            String found = sha256(zip);
            if (!found.equalsIgnoreCase(expected)) {
                throw new IOException("The download of the Kourier Dashboard " + release.version()
                        + " does not match its SHA-256: expected " + expected + ", found " + found + ".");
            }
            progress.accept("Unpacking the Kourier Dashboard " + release.version() + " …");
            Path unpacked = Files.createDirectories(staging.resolve("unpacked"));
            tool(List.of("/usr/bin/ditto", "-x", "-k", zip.toString(), unpacked.toString()), "ditto");
            Path app = onlyApplication(unpacked);
            Running inside = read(app).orElseThrow(() -> new IOException("The download of the Kourier Dashboard "
                    + release.version() + " holds no Kourier Dashboard."));
            if (!inside.version().equals(release.version())) {
                throw new IOException("The download of the Kourier Dashboard " + release.version()
                        + " holds version " + inside.version() + ".");
            }
            progress.accept("Checking the Kourier Dashboard " + release.version() + " with Gatekeeper …");
            gatekeeper.check(app);
            unquarantine(app);
            Files.delete(zip);
            return app;
        } catch (IOException | InterruptedException | RuntimeException e) {
            deleteTree(staging);
            throw e;
        }
    }

    private static String checksum(HttpClient http, Release release) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(release.checksum()).timeout(TIMEOUT)
                .header("User-Agent", "kourier-dashboard").GET().build(), HttpResponse.BodyHandlers.ofString());
        String text = response.body() == null ? "" : response.body().strip();
        String first = text.isEmpty() ? "" : text.split("\\s+")[0];
        if (response.statusCode() != 200 || !SHA_256.matcher(first).matches()) {
            throw new IOException("The SHA-256 of the Kourier Dashboard " + release.version()
                    + " could not be read from " + release.checksum() + ".");
        }
        return first;
    }

    /**
     * The SHA-256 of a file, in lower-case hexadecimal.
     *
     * @param file the file
     * @return its digest
     * @throws IOException if it cannot be read
     */
    static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static Path onlyApplication(Path folder) throws IOException {
        List<Path> found = new ArrayList<>();
        try (Stream<Path> children = Files.list(folder)) {
            children.filter(child -> Files.isDirectory(child) && child.getFileName().toString().endsWith(".app"))
                    .forEach(found::add);
        }
        if (found.size() != 1) {
            throw new IOException("The download holds " + found.size() + " applications, not one.");
        }
        return found.getFirst();
    }

    /**
     * Starts the helper that replaces the dashboard once it has quit: it moves the running
     * application aside, the staged one in, and then runs a command, such as one that opens the
     * new dashboard.
     *
     * @param placement where the update goes
     * @param staged    the new application, from {@link #stage}
     * @param waitFor   the process to wait for, this one
     * @param then      the command to run once the new application is in place; empty for none
     * @param log       the file the helper writes what it did to
     * @return the helper
     * @throws IOException if it cannot be started
     */
    public static Process swap(Placement placement, Path staged, long waitFor, List<String> then, Path log)
            throws IOException {
        Files.createDirectories(log.toAbsolutePath().getParent());
        Path script = Files.writeString(Files.createDirectories(placement.work()).resolve("swap.sh"), SWAP_SCRIPT);
        List<String> command = new ArrayList<>(List.of("/bin/sh", script.toString(), Long.toString(waitFor),
                staged.toString(), placement.target().toString(), placement.previous().toString()));
        command.addAll(then);
        return new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
    }

    /**
     * The command that opens a dashboard.
     *
     * @param app the application's folder
     * @return {@code open} with the folder
     */
    public static List<String> relaunch(Path app) {
        return List.of("/usr/bin/open", app.toString());
    }

    private static void tool(List<String> command, String name) throws IOException {
        ProcessResult result = ProcessRunner.run(command, TIMEOUT, null, null);
        if (!result.succeeded()) {
            String errors = result.lastErrorLines();
            throw new IOException(name + " refused " + command.getLast()
                    + (errors.isEmpty() ? "" : ": " + errors.strip().replace('\n', ' ')) + ".");
        }
    }

    private static void unquarantine(Path app) throws IOException {
        java.nio.file.attribute.UserDefinedFileAttributeView attributes = Files.getFileAttributeView(app,
                java.nio.file.attribute.UserDefinedFileAttributeView.class);
        if (attributes != null && attributes.list().contains(QUARANTINE)) {
            attributes.delete(QUARANTINE);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            List<Path> all = paths.sorted(Comparator.reverseOrder()).toList();
            for (Path path : all) {
                Files.deleteIfExists(path);
            }
        }
    }
}
