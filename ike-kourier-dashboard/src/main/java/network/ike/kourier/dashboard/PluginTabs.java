package network.ike.kourier.dashboard;

import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.Region;
import org.kordamp.ikonli.unicons.UniconsLine;
import network.ike.desktop.Glyph;
import network.ike.kourier.plugin.KourierPlugin;
import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.KourierPlugins;
import network.ike.kourier.plugin.StationAddress;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The dashboard's window as tabs: the fleet first, then one tab for each plugin that views the
 * kouriers at the fleet's stations. A plugin's region is built when its tab is first chosen, and
 * closed with the window.
 */
public final class PluginTabs {

    /** The folder the dashboard loads plugins from, under the user's home. */
    public static final String PLUGINS_FOLDER = ".ike/kourier/plugins";

    /** The title of the tab that names the plugins that could not be loaded. */
    static final String PROBLEMS_TITLE = "Plugins";

    /** View's glyphs: the fleet's, a plugin's, and the problems'. */
    private static final Glyph FLEET = Glyph.of("fleet", UniconsLine.SERVER_NETWORK);
    private static final Glyph PLUGIN = Glyph.of("plugin", UniconsLine.APPS);
    private static final Glyph PROBLEMS = Glyph.of("plugin problems", UniconsLine.EXCLAMATION_TRIANGLE);

    private final TabPane tabs = new TabPane();
    private final Map<KourierPlugin, Region> built = new LinkedHashMap<>();

    /**
     * Builds the tabs. Call it on the JavaFX thread.
     *
     * @param fleet   the fleet's own view, the first tab
     * @param model   the fleet's model, whose stations the plugins are given
     * @param home    the user's home folder
     * @param plugins the plugins, and what kept any from loading
     */
    public PluginTabs(Parent fleet, FleetModel model, Path home, KourierPlugins plugins) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(home, "home");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().add(new Tab("Fleet", fleet));
        KourierPluginContext context = context(model, home);
        for (KourierPlugin plugin : plugins.plugins()) {
            Tab tab = new Tab(plugin.title());
            tab.setUserData(plugin);
            tab.setOnSelectionChanged(event -> {
                if (tab.isSelected() && tab.getContent() == null) {
                    tab.setContent(build(plugin, context));
                }
            });
            tabs.getTabs().add(tab);
        }
        if (!plugins.problems().isEmpty()) {
            Label problems = new Label(String.join("\n\n", plugins.problems()));
            problems.setWrapText(true);
            tabs.getTabs().add(new Tab(PROBLEMS_TITLE, problems));
        }
    }

    /**
     * The plugins of the dashboard's own modules and of its plugins folder.
     *
     * @param home the user's home folder
     * @return the plugins
     */
    public static KourierPlugins load(Path home) {
        return KourierPlugins.load(ModuleLayer.boot(), home.resolve(PLUGINS_FOLDER), PluginTabs.class.getClassLoader());
    }

    /**
     * What the dashboard gives its plugins: the stations of the fleet, this machine's first, read from
     * the model each time a plugin asks.
     *
     * @param model the fleet's model
     * @param home  the user's home folder
     * @return the context
     */
    static KourierPluginContext context(FleetModel model, Path home) {
        return new KourierPluginContext() {
            @Override
            public List<StationAddress> stations() {
                String here = model.local().host();
                List<StationAddress> local = new ArrayList<>();
                List<StationAddress> other = new ArrayList<>();
                for (FleetMembers.Member member : model.members()) {
                    if (!StationAddress.isName(member.host()) || !StationAddress.isName(member.station())) {
                        continue;
                    }
                    boolean isLocal = member.host().equalsIgnoreCase(here);
                    (isLocal ? local : other).add(new StationAddress(member.host(), member.station(), isLocal));
                }
                local.addAll(other);
                return List.copyOf(local);
            }

            @Override
            public Path home() {
                return home;
            }
        };
    }

    private Region build(KourierPlugin plugin, KourierPluginContext context) {
        try {
            Region region = plugin.create(context);
            built.put(plugin, region);
            return region;
        } catch (RuntimeException e) {
            Label failed = new Label("The " + plugin.title() + " plugin could not be shown: " + e.getMessage());
            failed.setWrapText(true);
            return failed;
        }
    }

    /**
     * The tabs.
     *
     * @return the tab pane, the window's root
     */
    public TabPane root() {
        return tabs;
    }

    /**
     * View's items: one for each tab, in the tabs' order, each choosing its tab, the first nine with
     * Shortcut and the tab's number. The fleet's glyph is a network of stations, a plugin's a set of
     * views, and the problems' a warning.
     *
     * @return the items
     */
    public List<MenuItem> viewItems() {
        List<MenuItem> items = new ArrayList<>();
        for (int index = 0; index < tabs.getTabs().size(); index++) {
            Tab tab = tabs.getTabs().get(index);
            MenuItem item = glyphOf(index, tab).on(new MenuItem(tab.getText()));
            if (index < 9) {
                item.setAccelerator(new KeyCodeCombination(KeyCode.getKeyCode(String.valueOf(index + 1)),
                        KeyCombination.SHORTCUT_DOWN));
            }
            item.setOnAction(event -> tabs.getSelectionModel().select(tab));
            items.add(item);
        }
        return items;
    }

    private static Glyph glyphOf(int index, Tab tab) {
        if (index == 0) {
            return FLEET;
        }
        return PROBLEMS_TITLE.equals(tab.getText()) ? PROBLEMS : PLUGIN;
    }

    /** Closes every plugin region that was built. */
    public void close() {
        for (Map.Entry<KourierPlugin, Region> one : built.entrySet()) {
            try {
                one.getKey().close(one.getValue());
            } catch (RuntimeException ignored) {
                // A plugin that fails to close does not keep the others from closing.
            }
        }
        built.clear();
    }
}
