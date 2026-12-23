package network.ike.kourier.station.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * A stand-in for the system's {@code security} command: a small program in a test's folder that
 * answers {@code find-generic-password} from files under that folder, with the command's own exit
 * codes. The code under test runs it as it runs the real command, so no Keychain of the person
 * who runs the tests is read or changed.
 */
final class StandInKeychain {

    private final Path program;
    private final Path items;

    /**
     * Writes the program.
     *
     * @param folder a folder of the test's own
     */
    StandInKeychain(Path folder) throws IOException {
        items = Files.createDirectories(folder.resolve("keychain-items"));
        program = folder.resolve("security");
        // find-generic-password -s <service> -a <account> [-w]: 44 is the command's "item not found".
        Files.writeString(program, """
                #!/bin/sh
                [ "$1" = find-generic-password ] || exit 2
                item="%s/$3/$5"
                if [ -f "$item.refused" ]; then exit 36; fi
                if [ -f "$item.slow" ]; then exec sleep 3; fi
                [ -f "$item" ] || exit 44
                if [ "$6" = "-w" ]; then cat "$item"; echo; else echo "keychain: stand-in"; fi
                """.formatted(items), StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwx------"));
    }

    /** The program's path, to give where the {@code security} executable is asked for. */
    String program() {
        return program.toString();
    }

    /**
     * Puts a password in, replacing the item's earlier one.
     *
     * @param service  the item's service name
     * @param account  the item's account name
     * @param password the password
     */
    void put(String service, String account, String password) throws IOException {
        Files.createDirectories(items.resolve(service));
        Files.writeString(items.resolve(service).resolve(account), password, StandardCharsets.UTF_8);
    }

    /**
     * Makes the stand-in answer for an item as the real command does when it may not ask the person.
     *
     * @param service the item's service name
     * @param account the item's account name
     */
    void refuse(String service, String account) throws IOException {
        Files.createDirectories(items.resolve(service));
        Files.writeString(items.resolve(service).resolve(account + ".refused"), "", StandardCharsets.UTF_8);
    }

    /**
     * Makes the stand-in take three seconds for an item, and then give no password.
     *
     * @param service the item's service name
     * @param account the item's account name
     */
    void slow(String service, String account) throws IOException {
        Files.createDirectories(items.resolve(service));
        Files.writeString(items.resolve(service).resolve(account + ".slow"), "", StandardCharsets.UTF_8);
    }
}
