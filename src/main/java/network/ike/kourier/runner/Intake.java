package network.ike.kourier.runner;

import java.util.List;

/**
 * How a node takes in the kourier files that transports left for it. A
 * {@link network.ike.kourier.node.file.FileKourierNode} does it with
 * {@link network.ike.kourier.node.file.FileKourierNode#acceptDelivered()}.
 */
@FunctionalInterface
public interface Intake {

    /**
     * Accepts every delivery that is waiting.
     *
     * @return what was done with each delivery
     */
    List<PassReport.TakenIn> take();
}
