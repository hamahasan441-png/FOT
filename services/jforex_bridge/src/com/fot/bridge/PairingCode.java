package com.fot.bridge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;

/** The secret that FOT sends with every question. It opens prices on this device only and is no login of the bank. */
final class PairingCode {
    private PairingCode() {}

    /** Made once, so FOT is paired once. Delete the file to get a new one. */
    static String read(Path file) throws IOException {
        if (Files.exists(file)) {
            String known = Files.readString(file).trim();
            if (known.matches("[a-z2-7]{32}")) return known;
            Files.delete(file);
        }
        SecureRandom random = new SecureRandom();
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 32; i++) code.append("abcdefghijklmnopqrstuvwxyz234567".charAt(random.nextInt(32)));
        Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(file, code);
        return code.toString();
    }
}
