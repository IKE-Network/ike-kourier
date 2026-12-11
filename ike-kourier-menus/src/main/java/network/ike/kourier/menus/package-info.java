/**
 * The standard menus of Komet's windows (komet-desktop's {@code AppMenu}, {@code MacAppMenu} and
 * {@code WindowMenuManager}), for the Kourier applications: one menu bar per window, defined once, with
 * File, Edit, View, Window and Help, in the screen's menu bar on macOS. There About, Settings and Quit
 * go in the app menu named after the application, which needs the launcher flags
 * {@code --add-exports javafx.graphics/com.sun.glass.ui=network.ike.kourier.menus} and
 * {@code --add-opens javafx.graphics/com.sun.glass.ui.mac=network.ike.kourier.menus}.
 */
package network.ike.kourier.menus;
