package app.fastads;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Accepts connections, connects to the real servers, and passes everything on in both directions
 * until one side ends the connection. A list of ads ends its connection, too, before Prime Video has
 * it. There is no Android code in here, so build.sh can test it.
 */
final class Relay {
    /** What gets through to the servers: everything, everything except lists of ads, or nothing. */
    enum Access { ALL, NO_LISTS, NOTHING }

    interface Outside {
        /** Connects to the real server for a connection that came from this address. */
        Socket connect(InetAddress from) throws IOException;

        /** An ad break is left out, because Prime Video doesn't get its list of ads. */
        void onBreak();

        void log(String line);

        /** Something passed through, or a connection failed. */
        void debug(String line);
    }

    private final ServerSocket door;
    private final Outside outside;
    private final Set<Socket> open = new HashSet<>();
    private final Breaks breaks = new Breaks();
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
        Lists lists = new Lists(this::mayGetList);
        Thread answers = new Thread(() -> {
            copy(server, prime, name + " gets ", lists::passAnswers);
            lists.end();
        }, "answers");
        answers.start();
        copy(prime, server, name + " sends ", lists::passRequests);
        answers.join();
    }

    private interface Step {
        /** Passes on what just came. Returns false if it's about a list that mustn't get through. */
        boolean pass(byte[] data, int length, OutputStream out) throws IOException;
    }

    /** Passes on everything that comes from one side. */
    private void copy(Socket from, Socket to, String what, Step step) {
        byte[] data = new byte[16_384];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            for (int length = in.read(data); length >= 0; length = in.read(data)) {
                outside.debug(what + length);
                if (!step.pass(data, length, out)) {
                    hangUp(to); // it hasn't got all of it
                    break;
                }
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
        if (!may && breaks.isNew(System.nanoTime() / 1_000_000)) {
            outside.onBreak();
        }
        return may;
    }

    /**
     * Counts breaks instead of lists. If Prime Video doesn't get one, it asks again, up to 20 times
     * and never more than 5 seconds later. The list for the next break came 26 seconds later at the
     * earliest.
     */
    static final class Breaks {
        private static final long SAME = 15_000; // milliseconds
        private long latest;
        private boolean any;

        synchronized boolean isNew(long now) {
            boolean isNew = !any || now - latest > SAME;
            latest = now;
            any = true;
            return isNew;
        }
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
     * Finds the lists of ads in a connection. It's encrypted, but it comes in pieces, and in front of
     * each one are its type and its size. Each request is one piece, or it starts with one.
     *
     * <p>Prime Video asks for the first list right after it got the movie's data, and for the others
     * 48 seconds before each break, all from the server that it gets everything else from. There are
     * two ways to recognize them:
     *
     * <ul>
     *   <li>In HTTP/1.1, no other request has a similar size, so the server doesn't even get it.
     *   <li>HTTP/2, which Prime Video has used since December 2026, leaves out what an earlier request
     *       on the same connection already had, so the sizes vary more, and other requests can have
     *       the same. But then the answer shows what it is: without ads, it's short. Several requests
     *       can be on their way at once there, so one that may be for a list has to wait until the
     *       others have their answers, and then the next ones wait until it has its own.
     * </ul>
     *
     * All sizes below are from the same TV, in December 2026.
     */
    static final class Lists {
        /**
         * The size of a request for a list in HTTP/1.1. For the start of a movie, it was 1168 or 1170
         * bytes, and for a break 1174. The closest other requests had 1099 and 1219.
         */
        static final int SMALLEST = 1135;
        static final int LARGEST = 1207;

        /**
         * The same in HTTP/2, where it was 678 to 722 bytes. The closest others had 417 and 1027. The
         * first request on a connection has nothing to leave out, so it's larger: 866 to 868 bytes for
         * a list, and the closest others had 601 and 1309.
         */
        static final int SMALLEST_HTTP2 = 550;
        static final int LARGEST_HTTP2 = 870;
        static final int LARGEST_FIRST_HTTP2 = 1250;

        /**
         * The size of the longest answer without ads. It was 523 to 753 bytes, and with ads 3838 to
         * 7703. The longest one for another request with a similar size had 1382.
         */
        static final int WITHOUT_ADS = 2000;

        /** What comes from a server is only an answer if it's at least this long. */
        private static final int SHORTEST_ANSWER = 200;

        /** An answer is complete if nothing more has come for this long, in milliseconds. */
        private static final int PAUSE = 150;

        /** A request doesn't wait longer than this for the answers of others, in milliseconds. */
        private static final int LONGEST_WAIT = 2000;

        /** The type of a piece with encrypted data, and the first part of the version. */
        private static final int DATA = 23;
        private static final int VERSION = 3;

        /**
         * HTTP/2 starts with a piece of 81 bytes, while in HTTP/1.1 the first request comes right away.
         * Before that, there is only the end of the encryption's setup, with 53 or 69 bytes. Every
         * request is longer than this.
         */
        private static final int SHORTEST_START = 75;
        private static final int LONGEST_START = 100;

        private final BooleanSupplier mayGetList;
        private final byte[] front = new byte[5]; // type, version, version, size, size
        private int known; // how much of the front is here
        private int left; // how much of the piece is still to come
        private int pieces; // how many with encrypted data there were
        private boolean http2;

        // Both directions use these, so only one at a time may.
        private int requests; // how many there were in HTTP/2
        private boolean suspicious; // whether the last one may be for a list
        private long answer; // how much has come since the last request
        private long latest; // when that was, in milliseconds
        private boolean ended;

        Lists(BooleanSupplier mayGetList) {
            this.mayGetList = mayGetList;
        }

        /** Passes on what Prime Video sends, and returns false if it asks for a list. */
        boolean passRequests(byte[] data, int length, OutputStream out) throws IOException {
            int passed = 0;
            for (int i = 0; i < length; ) {
                if (left > 0) {
                    int here = Math.min(left, length - i);
                    left -= here;
                    i += here;
                    continue;
                }
                front[known++] = data[i++];
                if (known < front.length) {
                    continue;
                }
                known = 0;
                left = Packets.get16(front, 3);
                if (front[0] != DATA || front[1] != VERSION) {
                    continue;
                }
                if (++pieces <= 2 && left >= SHORTEST_START && left <= LONGEST_START) {
                    http2 = true;
                } else if (!http2) {
                    if (left >= SMALLEST && left <= LARGEST && !mayGetList.getAsBoolean()) {
                        return false;
                    }
                } else if (left > LONGEST_START) {
                    out.write(data, passed, i - passed);
                    passed = i;
                    waitForTurn(left);
                }
            }
            out.write(data, passed, length - passed);
            return true;
        }

        /** Passes on what the server sends, and returns false if it's a list. */
        boolean passAnswers(byte[] data, int length, OutputStream out) throws IOException {
            if (isList(length) && !mayGetList.getAsBoolean()) {
                return false;
            }
            out.write(data, 0, length);
            return true;
        }

        private synchronized boolean isList(int length) {
            answer += length;
            latest = now();
            notifyAll();
            boolean list = suspicious && answer > WITHOUT_ADS;
            suspicious &= !list;
            return list;
        }

        /** Returns when a request with this size may go to the server. */
        private synchronized void waitForTurn(int size) {
            boolean list = size >= SMALLEST_HTTP2
                    && size <= (requests == 0 ? LARGEST_FIRST_HTTP2 : LARGEST_HTTP2);
            if (requests > 0 && (list || suspicious)) {
                long end = now() + LONGEST_WAIT;
                while (!ended) {
                    long wait = (answer < SHORTEST_ANSWER ? end : Math.min(end, latest + PAUSE)) - now();
                    if (wait <= 0) {
                        break;
                    }
                    try {
                        wait(wait);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            requests++;
            suspicious = list || suspicious && answer < SHORTEST_ANSWER; // it may still get a list
            answer = 0;
        }

        /** Nothing more comes from the server, so nobody has to wait anymore. */
        synchronized void end() {
            ended = true;
            notifyAll();
        }

        private static long now() {
            return System.nanoTime() / 1_000_000;
        }
    }
}
