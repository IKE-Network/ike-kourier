package network.ike.kourier.dashboard;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.layout.Region;
import network.ike.kourier.plugin.KourierPlugin;
import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.KourierPlugins;
import network.ike.kourier.plugin.StationAddress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The dashboard's tabs, built headless with Monocle: the fleet first and a tab for each plugin, a
 * plugin's region built only when its tab is chosen and closed with the window, what kept plugins
 * from loading shown, and the stations the plugins are given, this machine's first.
 */
class PluginTabsTest {

    @TempDir
    Path work;

    private StandIns standIns;
    private FleetModel model;
    private final Recording plugin = new Recording();

    /** A plugin that records what the host asks of it. */
    private static final class Recording implements KourierPlugin {
        private final List<Region> created = new ArrayList<>();
        private final List<Region> closed = new ArrayList<>();
        private KourierPluginContext context;

        @Override
        public String title() {
            return "Recording";
        }

        @Override
        public Region create(KourierPluginContext given) {
            context = given;
            Label made = new Label("recording");
            created.add(made);
            return made;
        }

        @Override
        public void close(Region region) {
            closed.add(region);
        }
    }

    @BeforeAll
    static void startHeadless() throws Exception {
        System.setProperty("glass.platform", "Monocle");
        System.setProperty("monocle.platform", "Headless");
        System.setProperty("prism.order", "sw");
        CompletableFuture<Void> started = new CompletableFuture<>();
        try {
            Platform.startup(() -> started.complete(null));
        } catch (IllegalStateException alreadyStarted) {
            started.complete(null);
        }
        started.get(30, TimeUnit.SECONDS);
    }

    @BeforeEach
    void build() throws Exception {
        standIns = new StandIns(work);
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\n");
        Fleet fleet = new Fleet(peers, () -> "this-mac");
        FleetMembers members = new FleetMembers(standIns.membersFile());
        members.add(new StationRef(fleet.find("kec-studio.local").orElseThrow(), "studio-1"));
        members.add(new StationRef(fleet.local(), "macbook-1"));
        model = new FleetModel(fleet, new StationClient(standIns.access()), members);
        model.poll().get(30, TimeUnit.SECONDS);
    }

    @AfterEach
    void close() {
        model.close();
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> done = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                done.complete(work.call());
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        return done.get(30, TimeUnit.SECONDS);
    }

    @Test
    void thePluginHasATabBuiltWhenChosenAndClosedWithTheWindow() throws Exception {
        PluginTabs tabs = onFx(() -> {
            PluginTabs made = new PluginTabs(new Label("fleet"), model, work,
                    new KourierPlugins(List.of(plugin), List.of()));
            new Scene(made.root(), 800, 600);
            return made;
        });
        List<String> titles = onFx(() -> tabs.root().getTabs().stream().map(Tab::getText).toList());
        assertEquals(List.of("Fleet", "Recording"), titles);
        Tab recording = onFx(() -> tabs.root().getTabs().get(1));
        assertNull(onFx(recording::getContent), "nothing is built before the tab is chosen");
        assertTrue(plugin.created.isEmpty());

        onFx(() -> {
            tabs.root().getSelectionModel().select(recording);
            return null;
        });
        assertEquals(1, plugin.created.size());
        assertSame(plugin.created.getFirst(), onFx(recording::getContent));
        assertEquals(work, plugin.context.home());

        onFx(() -> {
            tabs.root().getSelectionModel().selectFirst();
            tabs.root().getSelectionModel().select(recording);
            return null;
        });
        assertEquals(1, plugin.created.size(), "choosing the tab again builds nothing more");

        onFx(() -> {
            tabs.close();
            return null;
        });
        assertEquals(plugin.created, plugin.closed);
    }

    @Test
    void viewChoosesEachTabWithItsNumber() throws Exception {
        PluginTabs tabs = onFx(() -> new PluginTabs(new Label("fleet"), model, work,
                new KourierPlugins(List.of(plugin), List.of())));
        List<javafx.scene.control.MenuItem> items = onFx(tabs::viewItems);
        assertEquals(List.of("Fleet", "Recording"), items.stream().map(javafx.scene.control.MenuItem::getText).toList());
        assertEquals("Shortcut+2", items.get(1).getAccelerator().getName());
        onFx(() -> {
            items.get(1).fire();
            return null;
        });
        assertEquals("Recording", onFx(() -> tabs.root().getSelectionModel().getSelectedItem().getText()));
        assertEquals(1, plugin.created.size(), "choosing the tab from View builds the plugin");
    }

    @Test
    void thePluginsAreGivenTheFleetsStationsThisMachinesFirst() {
        List<StationAddress> stations = PluginTabs.context(model, work).stations();
        assertEquals(List.of(new StationAddress("this-mac", "macbook-1", true),
                new StationAddress("kec-studio.local", "studio-1", false)), stations);
    }

    @Test
    void whatKeptPluginsFromLoadingIsShownInATab() throws Exception {
        List<String> titles = onFx(() -> new PluginTabs(new Label("fleet"), model, work,
                new KourierPlugins(List.of(), List.of("The plugins in /x could not be loaded: broken")))
                .root().getTabs().stream().map(Tab::getText).toList());
        assertEquals(List.of("Fleet", "Plugins"), titles);
    }

    @Test
    void theDashboardFindsTheCuratorItCarries() {
        KourierPlugins found = PluginTabs.load(work);
        assertEquals(List.of("Curator"), found.plugins().stream().map(KourierPlugin::title).toList());
        assertEquals(List.of(), found.problems());
    }
}
