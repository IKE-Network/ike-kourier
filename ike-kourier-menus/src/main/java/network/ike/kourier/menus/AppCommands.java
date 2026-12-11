package network.ike.kourier.menus;

import java.net.URI;
import java.util.Objects;
import java.util.Optional;

/**
 * What an application's own commands do: those that go in the macOS app menu, About, Settings and
 * Quit, and the page Help opens.
 *
 * @param name           the application's name, such as "Kourier Curator": About and Quit are named after it
 * @param about          what About does
 * @param settings       what Settings… does; empty when the application has no settings, and then no
 *                       Settings… is offered
 * @param quit           what Quit does
 * @param gettingStarted the page Help's Getting started opens
 */
public record AppCommands(String name, Runnable about, Optional<Runnable> settings, Runnable quit, URI gettingStarted) {

    /**
     * Checks that nothing is missing.
     *
     * @param name           the name
     * @param about          About
     * @param settings       Settings…, or empty
     * @param quit           Quit
     * @param gettingStarted the page
     */
    public AppCommands {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(about, "about");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(quit, "quit");
        Objects.requireNonNull(gettingStarted, "gettingStarted");
    }
}
