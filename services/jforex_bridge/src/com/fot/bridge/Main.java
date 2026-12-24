package com.fot.bridge;

import java.awt.image.BufferedImage;
import java.io.Console;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import javax.imageio.ImageIO;

/** Asks for the login, connects, and serves prices to FOT on this device until it is stopped. */
public final class Main {
    static final int PORT = 47_615;

    public static void main(String[] args) throws Exception {
        boolean live = List.of(args).contains("live");
        if (args.length > 1 || (args.length == 1 && !live && !args[0].equals("demo"))) {
            System.err.println("Use: run.sh [demo|live]");
            System.exit(2);
        }
        Console console = System.console();
        if (console == null) {
            System.err.println("Start the bridge in a terminal, so that the password can be typed without being shown.");
            System.exit(2);
        }
        Path home = home();
        String code = PairingCode.read(home.resolve("pairing-code"));
        System.out.println(live ? "LIVE account. The bridge only reads prices and cannot send orders." : "DEMO account.");
        String user = console.readLine("Login: ").trim();
        String password = new String(console.readPassword("Password (not shown): "));

        JForexMarket market = new JForexMarket(!live);
        try {
            market.login(user, password, live ? pin(market, console, home) : null);
        } catch (Exception e) {
            System.err.println("The login failed: " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            System.err.println("Warnings of the SDK are in " + System.getProperty("fot.bridge.log"));
            market.close();
            System.exit(1);
        }
        BridgeServer server = new BridgeServer(market, code, PORT);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { server.close(); market.close(); }));
        System.out.println();
        System.out.println("The bridge runs. In FOT open Settings > Market data > Dukascopy and enter this pairing code:");
        System.out.println();
        System.out.println("    " + code);
        System.out.println();
        System.out.println("Keep this window open. Ctrl+C stops the bridge.");
        new CountDownLatch(1).await();
    }

    /** The bank shows a picture, and the owner reads the PIN for it from the code card. Empty when the account has no PIN. */
    private static String pin(JForexMarket market, Console console, Path home) throws Exception {
        BufferedImage picture = market.pinPicture();
        if (picture == null) return null;
        File file = home.resolve("pin-picture.png").toFile();
        ImageIO.write(picture, "png", file);
        System.out.println("The picture for the PIN: " + file);
        try {
            new ProcessBuilder("termux-open", file.getPath()).start();
        } catch (IOException e) {
            System.out.println("Open it with a picture viewer.");
        }
        String pin = console.readLine("PIN for this picture (empty if your account has none): ").trim();
        Files.deleteIfExists(file.toPath());
        return pin.isEmpty() ? null : pin;
    }

    private static Path home() throws IOException {
        Path dir = Path.of(System.getProperty("user.home"), ".fot-jforex-bridge");
        Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        return dir;
    }
}
