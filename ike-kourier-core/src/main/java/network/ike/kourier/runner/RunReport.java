package network.ike.kourier.runner;

import java.util.ArrayList;
import java.util.List;

/**
 * What {@link StationRunner#runUntilQuiet} did.
 *
 * @param passes the report of each pass, in order
 * @param quiet  true when the last pass was quiet, false when the run stopped because it had
 *               made the most passes it was allowed
 */
public record RunReport(List<PassReport> passes, boolean quiet) {

    /**
     * Makes a report, copying its list.
     */
    public RunReport {
        passes = List.copyOf(passes);
    }

    /**
     * Every failure of every pass, in order.
     *
     * @return the failures
     */
    public List<PassReport.Failure> failures() {
        List<PassReport.Failure> failures = new ArrayList<>();
        for (PassReport pass : passes) {
            failures.addAll(pass.failures());
        }
        return failures;
    }
}
