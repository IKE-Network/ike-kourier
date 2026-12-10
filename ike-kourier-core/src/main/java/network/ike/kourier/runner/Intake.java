package network.ike.kourier.runner;

import java.util.List;

/**
 * How a station takes in the kourier files that transports left for it. A
 * {@link network.ike.kourier.station.file.FileKourierStation} does it with
 * {@link network.ike.kourier.station.file.FileKourierStation#acceptDelivered()}.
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
