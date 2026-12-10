package network.ike.kourier.dashboard;

/**
 * Where a kourier node lives on every machine of the fleet, relative to the home folder of the
 * person who runs it. Nothing of a node is kept under the synced {@code ~/ike-dev}.
 */
public final class NodeHome {

    /** The node's folder under the home folder: its software, settings, keys and kouriers. */
    public static final String FOLDER = ".ike/kourier";

    /** The node's command under the home folder. */
    public static final String COMMAND = FOLDER + "/bin/kourier";

    private NodeHome() {
    }
}
