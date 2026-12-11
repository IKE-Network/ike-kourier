package network.ike.kourier.menus;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The standard menu bar, built headless with Monocle: the menus in Komet's order and their commands,
 * the Edit commands enabled for the focused text, Close Window asking the window to close, the window
 * list, and About, Settings and Quit leaving for the macOS app menu, which Monocle never has.
 */
class StandardMenusTest {

    private final List<String> done = new ArrayList<>();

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
        // The tests close the windows they show; JavaFX must outlive the last of them.
        Platform.setImplicitExit(false);
    }

    private static <T> T onFx(Callable<T> work) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(work.call());
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        });
        return result.get(30, TimeUnit.SECONDS);
    }

    private AppCommands app(boolean withSettings) {
        return new AppCommands("Example App", () -> done.add("about"),
                withSettings ? Optional.of(() -> done.add("settings")) : Optional.empty(),
                () -> done.add("quit"), URI.create("https://example.org/start"));
    }

    private static List<String> titles(Menu menu) {
        return menu.getItems().stream().map(item -> item instanceof SeparatorMenuItem ? "—" : item.getText()).toList();
    }

    private static Menu menu(MenuBar bar, String title) {
        return bar.getMenus().stream().filter(menu -> menu.getText().equals(title)).findFirst().orElseThrow();
    }

    @Test
    void theMenusAreKometsInKometsOrder() throws Exception {
        MenuItem refresh = new MenuItem("Refresh");
        MenuItem open = new MenuItem("Open Something");
        MenuBar bar = onFx(() -> StandardMenus.menuBar(new Stage(), app(true), List.of(open), List.of(refresh)));

        assertEquals(List.of("File", "Edit", "View", "Window", "Help"), bar.getMenus().stream().map(Menu::getText).toList());
        assertTrue(bar.isUseSystemMenuBar());
        assertEquals(List.of("Open Something", "—", "Close Window", "—", "Settings…", "—", "Quit"), titles(menu(bar, "File")));
        assertEquals(List.of("Undo", "Redo", "—", "Cut", "Copy", "Paste", "—", "Select All"), titles(menu(bar, "Edit")));
        assertEquals(List.of("Refresh"), titles(menu(bar, "View")));
        assertEquals(List.of("Getting started", "—", "About Example App"), titles(menu(bar, "Help")));
        assertEquals("Shortcut+W", menu(bar, "File").getItems().get(2).getAccelerator().getName());
        assertEquals("Shortcut+Q", menu(bar, "File").getItems().getLast().getAccelerator().getName());
    }

    @Test
    void withNoSettingsAndNoViewThereIsNeither() throws Exception {
        MenuBar bar = onFx(() -> StandardMenus.menuBar(new Stage(), app(false), List.of(), List.of()));
        assertEquals(List.of("File", "Edit", "Window", "Help"), bar.getMenus().stream().map(Menu::getText).toList());
        assertEquals(List.of("Close Window", "—", "Quit"), titles(menu(bar, "File")));
    }

    @Test
    void theAppsCommandsDoWhatTheAppSays() throws Exception {
        MenuBar bar = onFx(() -> StandardMenus.menuBar(new Stage(), app(true), List.of(), List.of()));
        onFx(() -> {
            menu(bar, "File").getItems().stream().filter(item -> "Settings…".equals(item.getText())).findFirst().orElseThrow().fire();
            menu(bar, "File").getItems().getLast().fire();
            menu(bar, "Help").getItems().getLast().fire();
            return null;
        });
        assertEquals(List.of("settings", "quit", "about"), done);
    }

    @Test
    void theEditCommandsApplyToTheFocusedText() throws Exception {
        TextField field = new TextField();
        Stage stage = onFx(() -> {
            Stage made = new Stage();
            made.setScene(new Scene(new BorderPane(field), 300, 100));
            made.show();
            field.requestFocus();
            return made;
        });
        Menu edit = onFx(() -> StandardMenus.editMenu(stage));
        onFx(() -> {
            StandardMenus.enableTextCommands(edit, stage);
            return null;
        });
        assertTrue(onFx(() -> item(edit, "Copy").isDisable()), "nothing is selected in an empty field");
        assertFalse(onFx(() -> item(edit, "Paste").isDisable()), "an editable field takes a paste");

        onFx(() -> {
            field.setText("travel request");
            StandardMenus.enableTextCommands(edit, stage);
            item(edit, "Select All").fire();
            StandardMenus.enableTextCommands(edit, stage);
            return null;
        });
        assertEquals("travel request", onFx(field::getSelectedText));
        assertFalse(onFx(() -> item(edit, "Copy").isDisable()));
        assertFalse(onFx(() -> item(edit, "Cut").isDisable()));
        onFx(() -> {
            stage.close();
            return null;
        });
    }

    private static MenuItem item(Menu menu, String text) {
        return menu.getItems().stream().filter(item -> text.equals(item.getText())).findFirst().orElseThrow();
    }

    @Test
    void closeWindowAsksTheWindowToCloseAsItsButtonWould() throws Exception {
        List<String> asked = new ArrayList<>();
        Stage stage = onFx(() -> {
            Stage made = new Stage();
            made.setTitle("Asked");
            made.setScene(new Scene(new BorderPane(), 200, 100));
            made.setOnCloseRequest(event -> {
                asked.add("close");
                event.consume();
            });
            made.show();
            return made;
        });
        MenuBar bar = onFx(() -> StandardMenus.menuBar(stage, app(false), List.of(), List.of()));
        onFx(() -> {
            menu(bar, "File").getItems().getFirst().fire();
            return null;
        });
        assertEquals(List.of("close"), asked);
        assertTrue(onFx(stage::isShowing), "a window that refuses to close stays open");
        onFx(() -> {
            stage.setOnCloseRequest(null);
            menu(bar, "File").getItems().getFirst().fire();
            return null;
        });
        assertFalse(onFx(stage::isShowing));
    }

    @Test
    void theWindowMenuListsTheOpenWindows() throws Exception {
        Stage stage = onFx(() -> {
            Stage made = new Stage();
            made.setTitle("Kourier Example");
            made.setScene(new Scene(new BorderPane(), 200, 100));
            made.show();
            return made;
        });
        Menu window = onFx(() -> StandardMenus.windowMenu(stage));
        List<String> titles = onFx(() -> titles(window));
        assertEquals("Minimize", titles.getFirst());
        assertTrue(titles.contains("Kourier Example"), titles.toString());
        onFx(() -> {
            stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
            stage.close();
            return null;
        });
    }

    @Test
    void aboutSettingsAndQuitLeaveForTheAppMenuOnlyWhereThereIsOne() throws Exception {
        assertEquals(MacAppMenu.State.UNAVAILABLE, MacAppMenu.state(), "Monocle has no app menu");
        MenuBar bar = onFx(() -> StandardMenus.menuBar(new Stage(), app(true), List.of(), List.of()));
        assertTrue(titles(menu(bar, "Help")).contains("About Example App"), "without an app menu About stays");

        onFx(() -> {
            StandardMenus.withoutAppCommands(bar);
            return null;
        });
        assertEquals(List.of("Close Window"), titles(menu(bar, "File")));
        assertEquals(List.of("Getting started"), titles(menu(bar, "Help")));
    }
}
