package network.ike.kourier.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Finding plugins: a modular jar in the plugins folder is loaded in a layer of its own and its
 * plugin found; a folder that does not exist has none; a jar that cannot be resolved is reported in
 * words, never thrown. The plugin jar is compiled here, from source, against this module.
 */
class KourierPluginsTest {

    @TempDir
    Path work;

    @Test
    void aPluginInThePluginsFolderIsFound() throws Exception {
        Path plugins = Files.createDirectories(work.resolve("plugins"));
        pluginJar(plugins.resolve("example-plugin.jar"));
        KourierPlugins found = KourierPlugins.load(ModuleLayer.boot(), plugins, getClass().getClassLoader());
        assertEquals(List.of(), found.problems());
        assertEquals(List.of("Example"), found.plugins().stream().map(KourierPlugin::title).toList());
        assertEquals("example.plugin", found.plugins().getFirst().getClass().getModule().getName());
    }

    @Test
    void aMissingFolderHasNoPlugins() {
        KourierPlugins found = KourierPlugins.load(ModuleLayer.boot(), work.resolve("missing"),
                getClass().getClassLoader());
        assertEquals(List.of(), found.plugins());
        assertEquals(List.of(), found.problems());
    }

    @Test
    void aJarThatCannotBeResolvedIsReportedNotThrown() throws Exception {
        Path plugins = Files.createDirectories(work.resolve("plugins"));
        Path source = Files.createDirectories(work.resolve("needy-src"));
        Path needy = Files.createDirectories(source.resolve("needy"));
        Path wanted = Files.createDirectories(source.resolve("wanted"));
        Files.writeString(needy.resolve("module-info.java"), "module needy { requires wanted; }");
        Files.writeString(wanted.resolve("module-info.java"), "module wanted { }");
        Path classes = work.resolve("needy-classes");
        compile(List.of("--module-source-path", source.toString(), "--module", "needy,wanted", "-d", classes.toString()));
        // Only the module that needs the other goes into the plugins folder.
        jar(classes.resolve("needy"), plugins.resolve("needy.jar"));
        KourierPlugins found = KourierPlugins.load(ModuleLayer.boot(), plugins, getClass().getClassLoader());
        assertEquals(List.of(), found.plugins());
        assertEquals(1, found.problems().size());
        assertTrue(found.problems().getFirst().contains("wanted"), found.problems().getFirst());
    }

    @Test
    void aStationAddressRefusesWhatIsNotAName() {
        assertEquals("studio-1 on kec-studio.local", new StationAddress("kec-studio.local", "studio-1", false).label());
        assertEquals("desk (this Mac)", new StationAddress("this-mac", "desk", true).label());
        for (String bad : List.of("", "-x", "a b", "a;b", "$HOME", "a'b")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new StationAddress(bad, "desk", false), bad);
            assertThrows(IllegalArgumentException.class,
                    () -> new StationAddress("host", bad, false), bad);
        }
    }

    /** Compiles a module that provides one plugin, titled Example, and puts it in a jar. */
    private void pluginJar(Path jar) throws Exception {
        Path source = Files.createDirectories(work.resolve("example-src"));
        Files.writeString(source.resolve("module-info.java"), """
                module example.plugin {
                    requires network.ike.kourier.plugin;
                    provides network.ike.kourier.plugin.KourierPlugin with example.ExamplePlugin;
                }
                """);
        Path pkg = Files.createDirectories(source.resolve("example"));
        Files.writeString(pkg.resolve("ExamplePlugin.java"), """
                package example;

                import javafx.scene.control.Label;
                import javafx.scene.layout.Region;
                import network.ike.kourier.plugin.KourierPlugin;
                import network.ike.kourier.plugin.KourierPluginContext;

                public final class ExamplePlugin implements KourierPlugin {
                    public String title() { return "Example"; }
                    public Region create(KourierPluginContext context) { return new Label("example"); }
                }
                """);
        jar(compile(source, work.resolve("example-classes")), jar);
    }

    private static Path compile(Path source, Path classes) throws IOException, URISyntaxException {
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "--module-path", modulePath()));
        try (Stream<Path> walk = Files.walk(source)) {
            args.addAll(walk.filter(file -> file.toString().endsWith(".java")).map(Path::toString).toList());
        }
        compile(args);
        return classes;
    }

    private static void compile(List<String> args) {
        java.util.spi.ToolProvider javac = java.util.spi.ToolProvider.findFirst("javac").orElseThrow();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errors);
        int exit = javac.run(err, err, args.toArray(String[]::new));
        if (exit != 0) {
            throw new IllegalStateException(errors.toString());
        }
    }

    /** This module and what the tests run with, JavaFX among it, for the compiler's module path. */
    private static String modulePath() throws URISyntaxException {
        Path self = Path.of(KourierPlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String running = System.getProperty("jdk.module.path", "") + java.io.File.pathSeparator
                + System.getProperty("java.class.path", "");
        return Stream.concat(Stream.of(self.toString()), Stream.of(running.split(java.io.File.pathSeparator)))
                .filter(entry -> !entry.isBlank() && !entry.contains("test-classes"))
                .distinct()
                .collect(Collectors.joining(java.io.File.pathSeparator));
    }

    private static void jar(Path classes, Path jar) throws IOException {
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar)); Stream<Path> walk = Files.walk(classes)) {
            for (Path file : walk.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new JarEntry(classes.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, out);
                out.closeEntry();
            }
        }
    }
}
