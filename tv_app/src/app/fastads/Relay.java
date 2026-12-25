package app.fastads;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;

/**
 * Accepts connections, connects to the real servers, and passes everything on in both directions
 * until one side ends the connection. A request for a list of ads ends its connection, too, before
 * the server gets it. There is no Android code in here, so build.sh can test it.
 */
final class Relay {
    /** What gets through to the servers: everything, everything except lists of ads, or nothing. */
    enum Access { ALL, NO_LISTS, NOTHING }

    interface Outside {
        /** Connects to the real server for a connection that came from this address. */
        Socket connect(InetAddress from) throws IOException;

        void log(String line);

        /** Something passed through, or a connection failed. */
        void debug(String line);
    }

    private final ServerSocket door;
    private final Outside outside;
    private final Set<Socket> open = new HashSet<>();
    private int count;
    private boolean closed;
    private volatile Access access;

    Relay(ServerSocket door, Access access, Outside outside) {
        this.door = door;
        this.access = access;
        this.outside = outside;
        new Thread(this::accept, "door").start();
    }

    Access access() {
        return access;
    }

    void setAccess(Access now) {
        synchronized (open) {
            access = now;
            if (now == Access.NOTHING) {
                hangUp();
            }
        }
    }

    void close() {
        synchronized (open) {
            closed = true;
            hangUp();
        }
        shut(door);
    }

    private void accept() {
        while (!door.isClosed()) {
            try {
                Socket prime = door.accept();
                new Thread(() -> connect(prime), "connection").start();
            } catch (IOException e) {
                outside.debug("nobody came in: " + e);
                Thread.yield();
            }
        }
    }

    private void connect(Socket prime) {
        Socket server = null;
        try {
            if (remember(prime)) {
                server = outside.connect(prime.getInetAddress());
                if (remember(server)) {
                    pass(prime, server);
                }
            }
        } catch (IOException e) {
            outside.debug("no connection: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            forget(prime);
            forget(server);
        }
    }

    private void pass(Socket prime, Socket server) throws IOException, InterruptedException {
        String name;
        synchronized (open) {
            name = "connection " + ++count + " " + prime.getInetAddress().getHostAddress();
        }
        prime.setTcpNoDelay(true);
        server.setTcpNoDelay(true);
        Thread answers = new Thread(() -> copy(server, prime, name + " gets ", null), "answers");
        answers.start();
        copy(prime, server, name + " sends ", new Requests());
        answers.join();
    }

    /** Passes on what comes from one side. The requests are null if it's the server's side. */
    private void copy(Socket from, Socket to, String what, Requests requests) {
        byte[] data = new byte[16_384];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            for (int length = in.read(data); length >= 0; length = in.read(data)) {
                outside.debug(what + length);
                if (requests != null && requests.askForAds(data, length) && !mayGetList()) {
                    hangUp(to); // it hasn't got the whole request
                    break;
                }
                out.write(data, 0, length);
            }
            shut(to); // the other side still gets everything that is on its way
        } catch (IOException e) {
            hangUp(to);
        }
        hangUp(from);
    }

    private boolean mayGetList() {
        boolean may = access == Access.ALL;
        outside.log(may ? "Prime Video gets a list of ads" : "Prime Video doesn't get a list of ads");
        return may;
    }

    /** Returns false if there may not be a connection now. */
    private boolean remember(Socket end) {
        synchronized (open) {
            open.add(end);
            return access != Access.NOTHING && !closed;
        }
    }

    private void forget(Socket end) {
        if (end != null) {
            synchronized (open) {
                open.remove(end);
            }
            hangUp(end);
        }
    }

    private void hangUp() {
        for (Socket end : open) {
            hangUp(end);
        }
    }

    /** Ends a connection at once, also for the other side. */
    private static void hangUp(Socket end) {
        try {
            if (!end.isClosed()) {
                end.setSoLinger(true, 0);
            }
        } catch (IOException e) {
            // It's gone already.
        }
        shut(end);
    }

    private static void shut(AutoCloseable what) {
        try {
            what.close();
        } catch (Exception e) {
            // It's gone already.
        }
    }

    /**
     * Finds the requests for lists of ads in what Prime Video sends. It's encrypted, but it comes in
     * pieces, and in front of each one are its type and its size. Each request is one piece.
     *
     * <p>Prime Video asks for the first list right after it got the movie's data, and for the others
     * 48 seconds before each break, all from the server that it gets everything else from.
     */
    static final class Requests {
        /**
         * The size of a request for a list. For the start of a movie, it was 1168 or 1170 bytes, and
         * for a break 1174. The closest other requests had 1099 and 1219.
         */
        static final int SMALLEST = 1135;
        static final int LARGEST = 1207;

        /** The type of a piece with encrypted data, and the first part of the version. */
        private static final int DATA = 23;
        private static final int VERSION = 3;

        private final byte[] front = new byte[5]; // type, version, version, size, size
        private int known; // how much of the front is here
        private int left; // how much of the piece is still to come

        /** Whether a request for a list starts in the next part of what Prime Video sends. */
        boolean askForAds(byte[] data, int length) {
            boolean found = false;
            for (int i = 0; i < length; ) {
                if (left > 0) {
                    int here = Math.min(left, length - i);
                    left -= here;
                    i += here;
                    continue;
                }
                front[known++] = data[i++];
                if (known == front.length) {
                    known = 0;
                    left = Packets.get16(front, 3);
                    found |= front[0] == DATA && front[1] == VERSION
                            && left >= SMALLEST && left <= LARGEST;
                }
            }
            return found;
        }
    }
}
