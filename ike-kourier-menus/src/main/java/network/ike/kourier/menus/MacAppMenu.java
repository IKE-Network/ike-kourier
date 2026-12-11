package network.ike.kourier.menus;

import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The application menu on macOS, the one beside the Apple menu that is named after the application:
 * About and Settings… go there, and its Quit is the application's, as on every Mac app. As Komet's
 * ({@code MacAppMenu} in komet-desktop): JavaFX makes that menu itself, with Hide, Hide Others, Show
 * All and a Quit that asks each window to close in turn, and has no public API for it, so this reaches
 * it through JavaFX's internal glass classes, which each launcher makes reachable:
 * <pre>
 * --add-exports javafx.graphics/com.sun.glass.ui=network.ike.kourier.menus
 * --add-opens javafx.graphics/com.sun.glass.ui.mac=network.ike.kourier.menus
 * </pre>
 *
 * <p>JavaFX makes the app menu with the first window it shows, and keeps it when the window in front
 * changes. So the items go in once, after the first window is shown, and stay. Until then, and on every
 * other platform, About stays in Help and Settings and Quit in File; so they do when the app menu cannot
 * be reached, which is logged as a warning on macOS.
 */
final class MacAppMenu {

    private static final Logger LOG = Logger.getLogger(MacAppMenu.class.getName());

    /** The glass package of {@code Application}, {@code Menu} and {@code MenuItem}. */
    private static final String GLASS = "com.sun.glass.ui";

    /** The glass package of {@code MacApplication}, whose {@code getAppleMenu()} gives the app menu. */
    private static final String GLASS_MAC = "com.sun.glass.ui.mac";

    /** Glass's ⌘ modifier, {@code com.sun.glass.events.KeyEvent.MODIFIER_COMMAND}. */
    private static final int COMMAND = 16;

    /** Where the app menu is: not reached yet, holding the application's commands, or out of reach. */
    enum State { PENDING, INSTALLED, UNAVAILABLE }

    private static State state;

    /** What the menu bars built before the app menu got the commands do once it has them. */
    private static final List<Runnable> whenInstalled = new ArrayList<>();

    private MacAppMenu() {
    }

    /**
     * Runs {@code action} once the app menu holds About, Settings and Quit: now if it does, later if it
     * may, never if it cannot.
     *
     * @param action what to do, on the JavaFX application thread
     */
    static void whenInstalled(Runnable action) {
        switch (state()) {
            case INSTALLED -> action.run();
            case PENDING -> whenInstalled.add(action);
            case UNAVAILABLE -> {
            }
        }
    }

    /**
     * Puts About, Settings and Quit in the app menu once {@code stage} is showing, if they are not there
     * yet and can be.
     *
     * @param stage a window that is or will be shown
     * @param app   the application's commands
     */
    static void installWhenShown(Stage stage, AppCommands app) {
        if (state() != State.PENDING) {
            return;
        }
        if (stage.isShowing()) {
            Platform.runLater(() -> install(app));
            return;
        }
        stage.showingProperty().addListener(new ChangeListener<>() {
            @Override
            public void changed(ObservableValue<? extends Boolean> showing, Boolean was, Boolean now) {
                if (now) {
                    showing.removeListener(this);
                    Platform.runLater(() -> install(app));
                }
            }
        });
    }

    /**
     * Where the app menu is now.
     *
     * @return pending, installed or out of reach
     */
    static State state() {
        if (state == null) {
            state = reachable() ? State.PENDING : State.UNAVAILABLE;
            if (state == State.UNAVAILABLE && macGlass()) {
                LOG.warning("The macOS app menu cannot be reached: the application was started without "
                        + "--add-exports javafx.graphics/" + GLASS + "=network.ike.kourier.menus and --add-opens "
                        + "javafx.graphics/" + GLASS_MAC + "=network.ike.kourier.menus, so About stays in Help "
                        + "and Settings and Quit in File");
            }
        }
        return state;
    }

    /**
     * Whether the app menu may be reached: on macOS, with JavaFX's glass packages made reachable.
     *
     * @return whether the app menu may take About, Settings and Quit
     */
    static boolean reachable() {
        Module graphics = Window.class.getModule();
        Module menus = MacAppMenu.class.getModule();
        return macGlass() && graphics.isExported(GLASS, menus) && graphics.isOpen(GLASS_MAC, menus);
    }

    /**
     * Whether JavaFX draws with its macOS glass, which makes the app menu. The headless toolkit the tests
     * run on, Monocle, has none.
     */
    private static boolean macGlass() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac")
                && !"Monocle".equalsIgnoreCase(System.getProperty("glass.platform"));
    }

    private static void install(AppCommands app) {
        if (state() != State.PENDING) {
            return;
        }
        try {
            if (!Glass.install(app)) {
                // JavaFX had not made the app menu yet; the next window shown tries again.
                return;
            }
            state = State.INSTALLED;
            whenInstalled.forEach(Runnable::run);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            state = State.UNAVAILABLE;
            LOG.log(Level.WARNING, "The macOS app menu could not take About, Settings and Quit; "
                    + "they stay in Help and File", failure);
        } finally {
            if (state != State.PENDING) {
                whenInstalled.clear();
            }
        }
    }

    /** The calls into glass, in a class of their own so that nothing loads them where they cannot run. */
    private static final class Glass {

        /**
         * Puts About and Settings… at the top of the app menu and makes its Quit the application's.
         *
         * @return whether it did; {@code false} when JavaFX has not made the app menu yet
         * @throws ReflectiveOperationException when this JavaFX hands out the app menu differently
         */
        static boolean install(AppCommands app) throws ReflectiveOperationException {
            com.sun.glass.ui.Application application = com.sun.glass.ui.Application.GetApplication();
            Method appleMenu = application.getClass().getMethod("getAppleMenu");
            appleMenu.setAccessible(true);
            if (!(appleMenu.invoke(application) instanceof com.sun.glass.ui.Menu menu)) {
                return false;
            }
            com.sun.glass.ui.MenuItem javaFxQuit = commandItem(menu, 'q');
            com.sun.glass.ui.MenuItem javaFxHide = commandItem(menu, 'h');
            javaFxQuit.setCallback(new Action(app.quit()));
            // JavaFX names them after the bundle, which is "java" in a run without one.
            javaFxQuit.setTitle("Quit " + app.name());
            javaFxHide.setTitle("Hide " + app.name());
            int at = 0;
            menu.insert(application.createMenuItem("About " + app.name(), new Action(app.about())), at++);
            menu.insert(com.sun.glass.ui.MenuItem.Separator, at++);
            if (app.settings().isPresent()) {
                menu.insert(application.createMenuItem("Settings…", new Action(app.settings().get()), ',', COMMAND), at++);
                menu.insert(com.sun.glass.ui.MenuItem.Separator, at);
            }
            return true;
        }

        /** The app menu's item with the shortcut ⌘ and {@code key}: JavaFX's Quit (⌘Q) or Hide (⌘H). */
        private static com.sun.glass.ui.MenuItem commandItem(com.sun.glass.ui.Menu menu, char key) {
            return menu.getItems().stream()
                    .filter(item -> item instanceof com.sun.glass.ui.MenuItem candidate
                            && candidate.getShortcutKey() == key && candidate.getShortcutModifiers() == COMMAND)
                    .map(com.sun.glass.ui.MenuItem.class::cast)
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(
                            "The app menu has no ⌘" + Character.toUpperCase(key) + " item"));
        }

        /** A glass menu item's action: glass asks it to validate before the menu opens, and these need not. */
        private record Action(Runnable run) implements com.sun.glass.ui.MenuItem.Callback {
            @Override
            public void action() {
                run.run();
            }

            @Override
            public void validate() {
            }
        }
    }
}
