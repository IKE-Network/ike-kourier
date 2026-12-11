package network.ike.kourier.plugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Finds the plugins a host shows: those of the host's own modules, and those of the modular jars in
 * a plugins folder, loaded in a module layer of their own above the host's.
 *
 * @param plugins  the plugins, in title order; a plugin of the folder with the same class as one of
 *                 the host's is left out
 * @param problems what kept the folder's plugins from loading, in words a person reads; empty when
 *                 nothing did
 */
public record KourierPlugins(List<KourierPlugin> plugins, List<String> problems) {

    /**
     * Copies the lists.
     *
     * @param plugins  the plugins
     * @param problems the problems
     */
    public KourierPlugins {
        plugins = List.copyOf(plugins);
        problems = List.copyOf(problems);
    }

    /**
     * The plugins of a host's own layer and of a plugins folder.
     *
     * @param host    the layer the host's modules are in, such as the boot layer
     * @param folder  the plugins folder; a folder that does not exist has no plugins
     * @param loader  the class loader the folder's layer is made with, the host's own
     * @return the plugins found, and what kept any from loading
     */
    public static KourierPlugins load(ModuleLayer host, Path folder, ClassLoader loader) {
        Map<String, KourierPlugin> byClass = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        for (KourierPlugin plugin : ServiceLoader.load(host, KourierPlugin.class)) {
            byClass.putIfAbsent(plugin.getClass().getName(), plugin);
        }
        // A host on the class path has its plugins there, not in a named layer.
        for (KourierPlugin plugin : ServiceLoader.load(KourierPlugin.class, loader)) {
            byClass.putIfAbsent(plugin.getClass().getName(), plugin);
        }
        if (Files.isDirectory(folder)) {
            try {
                ModuleLayer layer = layer(host, folder, loader);
                for (KourierPlugin plugin : ServiceLoader.load(layer, KourierPlugin.class)) {
                    byClass.putIfAbsent(plugin.getClass().getName(), plugin);
                }
            } catch (RuntimeException | Error e) {
                problems.add("The plugins in " + folder + " could not be loaded: " + e.getMessage());
            }
        }
        List<KourierPlugin> plugins = new ArrayList<>(byClass.values());
        plugins.sort(Comparator.comparing(KourierPlugin::title));
        return new KourierPlugins(plugins, problems);
    }

    /**
     * The module layer of the plugins folder's modules, above the host's layer.
     *
     * @param host   the host's layer
     * @param folder the plugins folder
     * @param loader the class loader the layer is made with
     * @return the layer
     */
    private static ModuleLayer layer(ModuleLayer host, Path folder, ClassLoader loader) {
        Path[] jars;
        try (Stream<Path> files = Files.list(folder)) {
            jars = files.filter(file -> file.getFileName().toString().endsWith(".jar")).sorted().toArray(Path[]::new);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ModuleFinder finder = ModuleFinder.of(jars);
        Set<String> roots = finder.findAll().stream()
                .map(ModuleReference::descriptor)
                .map(descriptor -> descriptor.name())
                .filter(name -> host.findModule(name).isEmpty())
                .collect(Collectors.toSet());
        Configuration configuration = host.configuration().resolveAndBind(finder, ModuleFinder.of(), roots);
        return host.defineModulesWithOneLoader(configuration, loader);
    }
}
