package network.ike.kourier.plugin;

import java.nio.file.Path;
import java.util.List;

/** What a host gives a plugin: the stations of the fleet and the user's home. */
public interface KourierPluginContext {

    /**
     * The stations of the fleet, this machine's first. Read each time it is called, so a plugin that
     * reads it again sees a station the person added since.
     *
     * @return the stations
     */
    List<StationAddress> stations();

    /**
     * The user's home folder: the station's command, {@code .ike/kourier/bin/kourier}, and the fleet
     * key, {@code .ssh/id_ed25519_fleet}, are under it on every machine.
     *
     * @return the home folder
     */
    Path home();
}
