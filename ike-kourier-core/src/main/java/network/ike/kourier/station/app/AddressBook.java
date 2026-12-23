package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The mail addresses of the people in the owner's address book, asked of the Contacts application
 * of macOS.
 *
 * <p>The system asks the owner, the first time, whether the program that runs this may use
 * Contacts. It asks on the screen, so this is run by a person at the machine, and not by a station
 * that runs in the background, which has no one to ask.
 */
final class AddressBook {

    private static final String ASK = "tell application \"Contacts\" to get value of every email of every person";

    private AddressBook() {
    }

    /**
     * Asks for every mail address in the address book.
     *
     * @param osascript the program to ask with, or null for the system's
     * @return what the program wrote: the addresses, with commas or lines between them
     */
    static String addresses(String osascript) {
        String program = osascript == null ? "/usr/bin/osascript" : osascript;
        try {
            Process process = new ProcessBuilder(List.of(program, "-e", ASK)).redirectErrorStream(false).start();
            process.getOutputStream().close();
            byte[] out = process.getInputStream().readAllBytes();
            String err = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (!process.waitFor(2, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new KourierException("The address book did not answer in two minutes.");
            }
            if (process.exitValue() != 0) {
                throw new KourierException("The address book could not be read. Run this on the Mac that has the"
                        + " address book, and allow the use of Contacts when the system asks."
                        + (err.isEmpty() ? "" : " The system said: " + err));
            }
            return new String(out, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new KourierException("The address book could not be asked: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KourierException("Reading the address book was interrupted.", e);
        }
    }
}
