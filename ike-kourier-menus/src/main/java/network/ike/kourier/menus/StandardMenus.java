package network.ike.kourier.menus;

import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The menu bar every window of a Kourier application has, as every Komet window has (komet-desktop's
 * {@code AppMenu}): defined once, so each window offers the same menus in the same order on every
 * platform, in the window on Windows and Linux and in the screen's menu bar on macOS, which the window
 * in front supplies.
 *
 * <p>File has the window's own commands, Close Window, Settings… and Quit; Edit has the text commands;
 * View has what the application shows; Window lists the application's windows; Help has Getting
 * started and About. On macOS, About, Settings and Quit go in the app menu instead, named after the
 * application ({@link MacAppMenu}), and each menu bar drops its own once they are there.
 */
public final class StandardMenus {

    /** The key About, Settings and Quit are marked with: the commands that go in the macOS app menu. */
    static final String APP_COMMAND = "kourier.appCommand";

    /** The key an Edit item keeps its {@link TextCommand} under, for the menu to enable it as it opens. */
    private static final String TEXT_COMMAND = "kourier.textCommand";

    private StandardMenus() {
    }

    /**
     * The menu bar of a window. Call it on the JavaFX thread.
     *
     * @param stage     the window, which Close Window and the window list act on
     * @param app       the application's own commands
     * @param fileItems the window's own commands, first in File; none for a window that has none
     * @param viewItems what View offers; with none there is no View menu
     * @return the menu bar, set to use the system menu bar where the platform has one
     */
    public static MenuBar menuBar(Stage stage, AppCommands app, List<MenuItem> fileItems, List<MenuItem> viewItems) {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(app, "app");
        MenuBar menuBar = new MenuBar(fileMenu(stage, app, fileItems), editMenu(stage));
        if (!viewItems.isEmpty()) {
            Menu view = new Menu("View");
            view.getItems().addAll(viewItems);
            menuBar.getMenus().add(view);
        }
        menuBar.getMenus().addAll(windowMenu(stage), helpMenu(app));
        menuBar.setUseSystemMenuBar(true);
        MacAppMenu.whenInstalled(() -> withoutAppCommands(menuBar));
        MacAppMenu.installWhenShown(stage, app);
        return menuBar;
    }

    /**
     * Quits an application: closes each of its windows, as its close button would, so each does what
     * it does on closing, then ends JavaFX. A window that refuses to close keeps the application running.
     */
    public static void quit() {
        for (Window window : List.copyOf(Window.getWindows())) {
            if (window instanceof Stage stage) {
                WindowEvent request = new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST);
                stage.fireEvent(request);
                if (request.isConsumed()) {
                    return;
                }
                stage.close();
            }
        }
        Platform.exit();
    }

    /**
     * Shows an application's About: its name, its version and what it does.
     *
     * @param owner       the window About belongs to
     * @param name        the application's name
     * @param description what it does, in a sentence
     */
    public static void about(Window owner, String name, String description) {
        Alert about = new Alert(Alert.AlertType.INFORMATION, description, ButtonType.OK);
        about.initOwner(owner);
        about.setTitle("About " + name);
        about.setHeaderText(name + " " + version());
        about.showAndWait();
    }

    /**
     * The application's version: the one jpackage gave its image, or "(development build)" when it does
     * not run from one.
     *
     * @return the version
     */
    public static String version() {
        return System.getProperty("jpackage.app-version", "(development build)");
    }

    /** File: the window's own commands, Close Window, Settings… where there are settings, and Quit. */
    private static Menu fileMenu(Stage stage, AppCommands app, List<MenuItem> fileItems) {
        Menu file = new Menu("File");
        if (!fileItems.isEmpty()) {
            file.getItems().addAll(fileItems);
            file.getItems().add(new SeparatorMenuItem());
        }
        MenuItem closeWindow = new MenuItem("Close Window");
        closeWindow.setAccelerator(new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN));
        // The request the window's close button makes, so the window does what it does then.
        closeWindow.setOnAction(event -> {
            WindowEvent request = new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST);
            stage.fireEvent(request);
            if (!request.isConsumed()) {
                stage.close();
            }
        });
        file.getItems().add(closeWindow);
        app.settings().ifPresent(settings -> {
            MenuItem item = appCommand(new MenuItem("Settings…"));
            item.setAccelerator(new KeyCodeCombination(KeyCode.COMMA, KeyCombination.SHORTCUT_DOWN));
            item.setOnAction(event -> settings.run());
            file.getItems().addAll(new SeparatorMenuItem(), item);
        });
        MenuItem quit = appCommand(new MenuItem("Quit"));
        quit.setAccelerator(new KeyCodeCombination(KeyCode.Q, KeyCombination.SHORTCUT_DOWN));
        quit.setOnAction(event -> app.quit().run());
        file.getItems().addAll(new SeparatorMenuItem(), quit);
        return file;
    }

    /**
     * Edit: Undo, Redo, Cut, Copy, Paste and Select All, done to the text field or area that has the
     * focus, each enabled as the menu opens when it applies to that text. They have no shortcuts, as in
     * Komet: a text field takes its own keys, and on macOS a shortcut in the menu bar would reach the
     * menu first.
     */
    static Menu editMenu(Stage stage) {
        Menu edit = new Menu("Edit");
        edit.getItems().addAll(
                textCommand(stage, "Undo", TextInputControl::isUndoable, TextInputControl::undo),
                textCommand(stage, "Redo", TextInputControl::isRedoable, TextInputControl::redo),
                new SeparatorMenuItem(),
                textCommand(stage, "Cut", text -> text.isEditable() && hasSelection(text), TextInputControl::cut),
                textCommand(stage, "Copy", StandardMenus::hasSelection, TextInputControl::copy),
                textCommand(stage, "Paste", TextInputControl::isEditable, TextInputControl::paste),
                new SeparatorMenuItem(),
                textCommand(stage, "Select All", text -> text.getLength() > 0, TextInputControl::selectAll));
        edit.setOnShowing(event -> enableTextCommands(edit, stage));
        return edit;
    }

    /**
     * Enables each Edit command that applies to the focused text, as the menu does when it opens.
     *
     * @param edit  the Edit menu
     * @param stage its window
     */
    static void enableTextCommands(Menu edit, Stage stage) {
        Optional<TextInputControl> focused = focusedText(stage);
        for (MenuItem item : edit.getItems()) {
            if (item.getProperties().get(TEXT_COMMAND) instanceof TextCommand command) {
                item.setDisable(focused.filter(command.applies()).isEmpty());
            }
        }
    }

    /** An Edit command: when it applies to a text field or area, and what it does to it. */
    private record TextCommand(Predicate<TextInputControl> applies, Consumer<TextInputControl> action) {
    }

    private static MenuItem textCommand(Stage stage, String name, Predicate<TextInputControl> applies,
                                        Consumer<TextInputControl> action) {
        MenuItem item = new MenuItem(name);
        item.getProperties().put(TEXT_COMMAND, new TextCommand(applies, action));
        item.setOnAction(event -> focusedText(stage).filter(applies).ifPresent(action));
        item.setDisable(true);
        return item;
    }

    private static boolean hasSelection(TextInputControl text) {
        return text.getSelection().getLength() > 0;
    }

    /**
     * The text field or area that has the focus in the window in front, or, when no window is, in the
     * menu bar's own window. A menu's popup is not a stage, so it never counts as the window in front.
     */
    private static Optional<TextInputControl> focusedText(Stage stage) {
        Window window = Window.getWindows().stream()
                .filter(candidate -> candidate instanceof Stage && candidate.isFocused())
                .findFirst()
                .orElse(stage);
        if (window == null || window.getScene() == null) {
            return Optional.empty();
        }
        return window.getScene().getFocusOwner() instanceof TextInputControl text ? Optional.of(text) : Optional.empty();
    }

    /**
     * Window: Minimize, then the application's windows, listed afresh each time the menu opens, the one
     * in front checked; choosing one brings it to the front.
     */
    static Menu windowMenu(Stage stage) {
        Menu window = new Menu("Window");
        MenuItem minimize = new MenuItem("Minimize");
        minimize.setAccelerator(new KeyCodeCombination(KeyCode.M, KeyCombination.SHORTCUT_DOWN));
        minimize.setOnAction(event -> stage.setIconified(true));
        window.getItems().addAll(minimize, new SeparatorMenuItem());
        // A menu with no items does not open, so the list starts with this window.
        window.getItems().addAll(windowItems());
        window.setOnShowing(event -> {
            window.getItems().remove(2, window.getItems().size());
            window.getItems().addAll(windowItems());
        });
        return window;
    }

    private static List<MenuItem> windowItems() {
        List<MenuItem> items = new ArrayList<>();
        for (Window open : Window.getWindows()) {
            if (open instanceof Stage each && each.getTitle() != null && !each.getTitle().isBlank()) {
                CheckMenuItem item = new CheckMenuItem(each.getTitle());
                item.setSelected(each.isFocused());
                item.setOnAction(event -> {
                    each.setIconified(false);
                    each.toFront();
                    each.requestFocus();
                });
                items.add(item);
            }
        }
        return items;
    }

    /** Help: Getting started, and About, which on macOS leaves for the app menu. */
    private static Menu helpMenu(AppCommands app) {
        Menu help = new Menu("Help");
        MenuItem gettingStarted = new MenuItem("Getting started");
        gettingStarted.setOnAction(event -> openPage(app));
        MenuItem about = appCommand(new MenuItem("About " + app.name()));
        about.setOnAction(event -> app.about().run());
        help.getItems().addAll(gettingStarted, new SeparatorMenuItem(), about);
        return help;
    }

    /** Opens the getting-started page in the browser, off the JavaFX thread. */
    private static void openPage(AppCommands app) {
        Thread.ofVirtual().start(() -> {
            try {
                new ProcessBuilder(opener(), app.gettingStarted().toString()).start();
            } catch (java.io.IOException e) {
                java.util.logging.Logger.getLogger(StandardMenus.class.getName())
                        .warning("The page " + app.gettingStarted() + " could not be opened: " + e.getMessage());
            }
        });
    }

    private static String opener() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        return os.contains("mac") ? "open" : os.contains("win") ? "explorer" : "xdg-open";
    }

    private static MenuItem appCommand(MenuItem item) {
        item.getProperties().put(APP_COMMAND, true);
        return item;
    }

    /**
     * Takes About, Settings and Quit out of a menu bar, once the macOS app menu has them, with the
     * separators that set them apart.
     *
     * @param menuBar a menu bar from {@link #menuBar}
     */
    static void withoutAppCommands(MenuBar menuBar) {
        for (Menu menu : menuBar.getMenus()) {
            if (menu.getItems().removeIf(item -> item.getProperties().containsKey(APP_COMMAND))) {
                List<MenuItem> items = menu.getItems();
                for (int index = items.size() - 1; index >= 0; index--) {
                    boolean separatesNothing = index == 0 || index == items.size() - 1
                            || items.get(index - 1) instanceof SeparatorMenuItem;
                    if (items.get(index) instanceof SeparatorMenuItem && separatesNothing) {
                        items.remove(index);
                    }
                }
            }
        }
    }
}
