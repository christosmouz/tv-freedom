package org.tvfreedom.core.tv;

import dadb.AdbConnection;
import dadb.AdbKeyPair;
import dadb.AdbStream;
import java.io.IOException;
import java.net.Socket;

/**
 * Dadb's handshake on a socket of our own, so that a wait for the owner can be
 * ended. In Java because dadb keeps this class for itself in Kotlin.
 */
final class AdbLink {
    private final Socket socket;
    private final AdbConnection adb;

    private AdbLink(Socket socket, AdbConnection adb) {
        this.socket = socket;
        this.adb = adb;
    }

    /** Returns once the TV let us in. Throws when the socket is closed or runs out of time first. */
    static AdbLink over(Socket socket, AdbKeyPair keys) throws IOException {
        return new AdbLink(socket, AdbConnection.Companion.connect(socket, keys));
    }

    AdbStream open(String destination) throws IOException {
        return adb.open(destination);
    }

    boolean supportsFeature(String feature) {
        return adb.supportsFeature(feature);
    }

    void close() {
        try {
            adb.close();
        } catch (Exception ignored) {
        }
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
