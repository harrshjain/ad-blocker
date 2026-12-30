package app.fastads;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/** Tests what Nonstop does with other apps' packets, and with Prime Video's connections. */
public final class PrimeTest {
    private static final int PRIME_PORT = 443;
    private static final int OUR_PORT = 40_123;
    private static final int SETTINGS = 71; // bytes that a server sends in HTTP/2 before it answers
    private static final Random random = new Random(1);
    private static final AtomicInteger breaksLeftOut = new AtomicInteger();

    public static void main(String[] args) throws Exception {
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            error.printStackTrace();
            System.exit(1); // because other threads may still be waiting for something
        });
        for (int i = 0; i < 20_000; i++) {
            testLookup();
            testConnectionPackets();
            testBrokenPacket();
        }
        testRealEvening();
        testFailures();
        for (int i = 0; i < 20_000; i++) {
            testRandomStates(new Random(i));
        }
        testRequests();
        testBreaks();
        testRefusedLists();
        testRealConnections();
        testEnd();
        testRelay();
        System.out.println("Prime Video: packets, timing and connections are right");
    }

    // Packets

    private static void testLookup() {
        String[] names = {"QGMG.api.amazonvideo.com", "a.b", "x", "pubads.g.doubleclick.net"};
        String name = names[random.nextInt(names.length)];
        int kind = random.nextBoolean() ? 1 : random.nextBoolean() ? 28 : 65;
        byte[] query = query(name, kind);
        byte[] packet = packet(17, 8 + query.length);
        int udp = packet.length - 8 - query.length;
        Packets.put16(packet, udp + 2, 53);
        Packets.put16(packet, udp + 4, 8 + query.length);
        System.arraycopy(query, 0, packet, udp + 8, query.length);

        byte[] read = Arrays.copyOf(packet, 1500); // longer, like the one that packets are read into
        check(Packets.protocol(read, packet.length) == Packets.UDP);
        Packets.Lookup lookup = Packets.lookup(read, packet.length);
        check(lookup.name.equals(name.toLowerCase()) && lookup.kind == kind);
        check(Arrays.equals(lookup.query, query));

        int question = 12 + name.length() + 2 + 4;
        int address = random.nextInt();
        byte[] answer = answer(packet, lookup.address(address));
        check(answer[0] == query[0] && answer[1] == query[1]);
        check(Packets.get16(answer, 2) == 0x8180 && Packets.get16(answer, 4) == 1);
        check(Arrays.equals(Arrays.copyOfRange(answer, 12, question),
                Arrays.copyOfRange(query, 12, question)));
        check(Packets.get16(answer, 6) == (kind == 1 ? 1 : 0));
        check(Packets.get16(answer, 8) == 0 && Packets.get16(answer, 10) == 0);
        check(answer.length == question + (kind == 1 ? 16 : 0));
        if (kind == 1) {
            check(Packets.get16(answer, question) == 0xC00C); // the name in the question
            check(Packets.get16(answer, question + 2) == 1 && Packets.get16(answer, question + 4) == 1);
            check(Packets.get16(answer, question + 10) == 4);
            check(Packets.get32(answer, question + 12) == address);
        }
        byte[] failed = answer(packet, lookup.failed());
        check(Packets.get16(failed, 2) == 0x8182 && failed.length == question);
        byte[] unknown = answer(packet, lookup.unknown());
        check(Packets.get16(unknown, 2) == 0x8183); // the only thing that is different
        check(Arrays.equals(Arrays.copyOfRange(unknown, 4, question),
                Arrays.copyOfRange(failed, 4, question)) && unknown.length == question);
        check(unknown[0] == query[0] && unknown[1] == query[1]);

        byte[] other = new byte[12 + random.nextInt(1000)];
        random.nextBytes(other);
        byte[] passedOn = answer(packet, lookup.reply(other));
        check(passedOn[0] == query[0] && passedOn[1] == query[1]);
        check(Arrays.equals(Arrays.copyOfRange(passedOn, 2, passedOn.length),
                Arrays.copyOfRange(other, 2, other.length)));
    }

    private static byte[] query(String name, int kind) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(random.nextInt(256));
        out.write(random.nextInt(256));
        // One question, and one more record at the end, as Android sends it.
        out.writeBytes(new byte[] {1, 0, 0, 1, 0, 0, 0, 0, 0, 1});
        for (String part : name.split("\\.")) {
            out.write(part.length());
            out.writeBytes(part.getBytes(StandardCharsets.US_ASCII));
        }
        out.writeBytes(new byte[] {0, 0, (byte) kind, 0, 1});
        out.writeBytes(new byte[] {0, 0, 41, 16, 0, 0, 0, 0, 0, 0, 0});
        return out.toByteArray();
    }

    /** Checks the outside of an answer packet, and returns what is in it. */
    private static byte[] answer(byte[] question, byte[] packet) {
        int udp = (question[0] & 15) * 4;
        check(Packets.protocol(packet, packet.length) == Packets.UDP);
        check(Packets.get16(packet, 2) == packet.length && Packets.sum(packet, 0, 20) == 0xFFFF);
        check(Packets.get32(packet, 12) == Packets.get32(question, 16));
        check(Packets.get32(packet, 16) == Packets.get32(question, 12));
        check(Packets.get16(packet, 20) == Packets.get16(question, udp + 2));
        check(Packets.get16(packet, 22) == Packets.get16(question, udp));
        check(Packets.get16(packet, 24) == packet.length - 20 && Packets.get16(packet, 26) == 0);
        return Arrays.copyOfRange(packet, 28, packet.length);
    }

    private static void testConnectionPackets() {
        byte[] packet = packet(6, 20 + random.nextInt(100));
        int tcp = (packet[0] & 15) * 4;
        boolean fromPrime = random.nextBoolean();
        int prime = 1024 + random.nextInt(30_000);
        Packets.put16(packet, tcp, fromPrime ? prime : OUR_PORT);
        Packets.put16(packet, tcp + 2, fromPrime ? PRIME_PORT : prime);
        Packets.put16(packet, tcp + 16, 0);
        Packets.put16(packet, tcp + 16, ~tcpSum(packet));
        check(tcpSum(packet) == 0xFFFF);

        byte[] turned = Arrays.copyOf(packet, 1500);
        check(Packets.turnAround(turned, packet.length, OUR_PORT, PRIME_PORT));
        turned = Arrays.copyOf(turned, packet.length);
        check(Packets.sum(turned, 0, tcp) == 0xFFFF && tcpSum(turned) == 0xFFFF);
        check(Packets.get32(turned, 12) == Packets.get32(packet, 16));
        check(Packets.get32(turned, 16) == Packets.get32(packet, 12));
        check(Packets.get16(turned, tcp) == (fromPrime ? prime : PRIME_PORT));
        check(Packets.get16(turned, tcp + 2) == (fromPrime ? OUR_PORT : prime));

        packet[tcp + 13] = 2; // SYN
        long opening = Packets.opening(packet, packet.length);
        check(opening == Packets.opening(packet.clone(), packet.length) && opening >= 0);
        byte[] refusal = Packets.refusal(packet);
        check(refusal.length == 40 && refusal[33] == 0x14);
        check(Packets.sum(refusal, 0, 20) == 0xFFFF && tcpSum(refusal) == 0xFFFF);
        check(Packets.get32(refusal, 28) == Packets.get32(packet, tcp + 4) + 1);
        check(Packets.get16(refusal, 20) == Packets.get16(packet, tcp + 2));
        check(Packets.get16(refusal, 22) == Packets.get16(packet, tcp));
        packet[tcp + 5]++;
        check(opening != Packets.opening(packet, packet.length));
        packet[tcp + 13] = 0x12; // SYN and ACK
        check(Packets.opening(packet, packet.length) < 0);
        Packets.put16(packet, tcp, 1);
        Packets.put16(packet, tcp + 2, 2);
        check(!Packets.turnAround(packet, packet.length, OUR_PORT, PRIME_PORT));
    }

    /** Nothing that comes in may stop the thread that reads the packets. */
    private static void testBrokenPacket() {
        byte[] packet = new byte[1500];
        random.nextBytes(packet);
        int length = random.nextInt(random.nextBoolean() ? 80 : 1501);
        if (random.nextInt(10) > 0) {
            packet[0] = (byte) (0x45 + random.nextInt(2));
            packet[6] = packet[7] = 0;
            packet[9] = (byte) (random.nextBoolean() ? 6 : 17);
            int inside = (packet[0] & 15) * 4;
            Packets.put16(packet, inside + 2, random.nextBoolean() ? 53 : PRIME_PORT);
            Packets.put16(packet, inside + 12, 1);
            for (int i = inside + 20; i < 1500; i += 1 + random.nextInt(9)) {
                packet[i] = (byte) random.nextInt(9);
            }
        }
        int protocol = Packets.protocol(packet, length);
        if (protocol == Packets.UDP) {
            Packets.Lookup lookup = Packets.lookup(packet, length);
            if (lookup != null) {
                check(lookup.address(1).length <= length + 40 && lookup.failed().length <= length + 20);
            }
        } else if (protocol == Packets.TCP) {
            if (Packets.opening(packet, length) >= 0) {
                Packets.refusal(packet);
            }
            Packets.turnAround(packet, length, OUR_PORT, PRIME_PORT);
        }
    }

    /** A packet with random contents and right checksums. */
    private static byte[] packet(int protocol, int size) {
        int header = random.nextBoolean() ? 20 : 24;
        byte[] packet = new byte[header + size];
        random.nextBytes(packet);
        packet[0] = (byte) (0x40 | header / 4);
        Packets.put16(packet, 2, packet.length);
        packet[6] = 0x40; // may not be split
        packet[7] = 0;
        packet[9] = (byte) protocol;
        Packets.put16(packet, 10, 0);
        Packets.put16(packet, 10, ~Packets.sum(packet, 0, header));
        return packet;
    }

    private static int tcpSum(byte[] packet) {
        int tcp = (packet[0] & 15) * 4;
        int length = packet.length - tcp;
        int sum = Packets.sum(packet, 12, 20) + 6 + length + Packets.sum(packet, tcp, packet.length);
        sum = (sum & 0xFFFF) + (sum >>> 16);
        return (sum & 0xFFFF) + (sum >>> 16);
    }

    // Timing

    /** Runs the logic with its own clock. */
    private static final class Clock implements PrimeLogic.Outside {
        final PrimeLogic logic = new PrimeLogic(this);
        final List<String> changes = new ArrayList<>(); // when it got which access
        long now;
        long wake = Long.MAX_VALUE;
        int ads; // how often it said that there were ads in the middle of a movie
        Relay.Access access = Relay.Access.NO_LISTS;

        void runTo(long time) {
            while (wake <= time) {
                now = wake;
                wake = Long.MAX_VALUE;
                logic.onTime();
            }
            now = time;
        }

        @Override
        public void setAccess(Relay.Access nowAccess) {
            check(access != nowAccess);
            access = nowAccess;
            changes.add(now + " " + access);
        }

        @Override
        public void onAds() {
            ads++;
        }

        @Override
        public void wakeIn(long delay) {
            wake = now + delay;
        }

        @Override
        public void dontWake() {
            wake = Long.MAX_VALUE;
        }

        @Override
        public void log(String line) {}
    }

    /** What Prime Video's player said on December 25: time, state, position and speed. */
    private static void testRealEvening() {
        long[][] states = {
            {6102941, 6, 0, 0}, {6105051, 3, 0, 0}, {6164601, 3, 0, 1}, // ads, then the movie
            {6321209, 2, 163747, 0}, {6327124, 6, 163748, 0}, {6328360, 2, 1410952, 0}, // a jump
            {6329127, 3, 1411240, 1}, {6331251, 6, 1422986, 0}, {6331667, 2, 1421921, 0},
            {6339204, 6, 1421952, 0}, {6340922, 3, 1691278, 1},
            {7188321, 6, 2545252, 0}, {7188856, 2, 2545252, 0}, {7211280, 6, 2545280, 0},
            {7213108, 3, 3817085, 1}, {7422694, 0, 0, 0}, // back to the menu
            {7460321, 7, 0, 1}, {7520410, 0, 0, 0}, // an error, because it was still cut off
            {7523436, 6, 0, 0}, {7527445, 3, 0, 0}, {7543341, 3, 0, 1}, {7555820, 2, 12529, 0},
            {7571620, 6, 12702, 0}, {7573264, 3, 2357743, 1}, {8026323, 0, 0, 0},
            {8069736, 6, 0, 0}, {8071919, 3, 0, 0}, {8087924, 3, 0, 1},
            {8351211, 6, 273175, 0}, {8351905, 2, 271959, 0}, {8359621, 6, 271968, 0},
            {8360939, 2, 1567125, 0}, {8362540, 6, 1568383, 0}, {8363294, 2, 1577125, 0},
            {8368009, 6, 1728709, 0}, {8369227, 3, 1728982, 1},
            {8511668, 3, 1871110, 0}, {8600819, 3, 1871250, 1}, // an ad break came through
            {9000000, 6, 0, 0}, // the next episode
        };
        Clock clock = new Clock();
        for (long[] state : states) {
            clock.runTo(state[0]);
            clock.logic.onState(PrimeLogic.read((int) state[1], state[2], state[3]));
        }
        check(clock.changes.equals(List.of(8511668 + PrimeLogic.STUCK + " ALL",
                8600819 + PrimeLogic.START + " NOTHING", "9000000 NO_LISTS")));
        check(clock.ads == 1);
    }

    /** Movies that don't start: with an error, without a movie before the user leaves, or both. */
    private static void testFailures() {
        PrimeLogic.State over = PrimeLogic.State.OVER;
        PrimeLogic.State failed = PrimeLogic.State.FAILED;
        PrimeLogic.State fresh = PrimeLogic.State.NEW;
        PrimeLogic.State ad = PrimeLogic.State.AD;
        PrimeLogic.State movie = PrimeLogic.State.MOVIE;
        PrimeLogic.State[][] starts = {{fresh, failed, over}, {failed, over}, {fresh, over},
                {fresh, ad, over}, {fresh, failed, fresh, over}};
        for (int i = 0; i < 1000; i++) {
            Clock clock = new Clock();
            for (int movies = 0; movies < 3; movies++) {
                int failures = 0;
                while (failures < random.nextInt(6)) {
                    PrimeLogic.State[] start = starts[random.nextInt(starts.length)];
                    failures += start.length == 4 ? 2 : 1;
                    for (PrimeLogic.State state : start) {
                        clock.logic.onState(state);
                        clock.runTo(clock.now + random.nextInt(30_000));
                    }
                    check(clock.access == (failures < PrimeLogic.FAILURES ? Relay.Access.NO_LISTS
                            : Relay.Access.ALL));
                }
                clock.logic.onState(fresh);
                clock.logic.onState(movie);
                clock.runTo(clock.now + PrimeLogic.START - 1);
                check(failures < PrimeLogic.FAILURES || clock.access == Relay.Access.ALL);
                clock.runTo(clock.now + 1);
                check(clock.access == Relay.Access.NO_LISTS);
                clock.logic.onState(random.nextBoolean() ? over : failed); // it did start before that
                check(clock.access == Relay.Access.NO_LISTS);
                clock.logic.onState(over);
            }
            check(clock.ads == 0);
        }
    }

    private static void testRandomStates(Random random) {
        Clock clock = new Clock();
        PrimeLogic.State[] all = PrimeLogic.State.values();
        PrimeLogic.State state = PrimeLogic.State.OVER;
        long since = 0; // how long it has been in this state
        long waiting = -1; // since when the movie doesn't move on
        long firstMovie = -1; // when the movie first ran
        int starts = 0; // since a movie ran for long enough
        boolean ads = false; // whether there may have been ads in the middle of a movie
        for (int i = 0; i < 60; i++) {
            PrimeLogic.State next = all[random.nextInt(all.length)];
            clock.logic.onState(next);
            since = next == state ? since : clock.now;
            state = next;
            if (state != PrimeLogic.State.AD && state != PrimeLogic.State.LOADING) {
                waiting = -1;
            } else if (waiting < 0) {
                waiting = clock.now;
            }
            if (state == PrimeLogic.State.OVER || state == PrimeLogic.State.FAILED
                    || state == PrimeLogic.State.NEW) {
                firstMovie = -1;
                starts++;
                check(clock.access == Relay.Access.NO_LISTS
                        || clock.access == Relay.Access.ALL && starts > PrimeLogic.FAILURES);
            } else if (state == PrimeLogic.State.MOVIE && firstMovie < 0) {
                firstMovie = clock.now;
            }
            clock.runTo(clock.now + random.nextInt(random.nextBoolean() ? 1000 : 30_000));
            ads |= firstMovie >= 0 && state == PrimeLogic.State.AD
                    && clock.now - waiting >= PrimeLogic.STUCK;
            if (state == PrimeLogic.State.MOVIE && clock.now - since >= PrimeLogic.START) {
                starts = 0;
                check(clock.access != Relay.Access.ALL);
            }
            if (clock.access == Relay.Access.NOTHING) {
                check(ads && firstMovie >= 0 && clock.now >= firstMovie + PrimeLogic.START);
                check(waiting < 0 || clock.now - waiting < PrimeLogic.STUCK);
            }
        }
    }

    // Requests for lists of ads

    /**
     * Encrypted pieces of random sizes, which arrive in random parts. Prime Video's connections start
     * with 517 or 535 bytes, then 6 and 58 or 74, and with HTTP/2 also 86.
     */
    private static void testRequests() throws IOException {
        for (int i = 0; i < 20_000; i++) {
            ByteArrayOutputStream sent = new ByteArrayOutputStream();
            boolean http2 = random.nextInt(4) == 0;
            if (http2 || random.nextBoolean()) {
                sent.writeBytes(piece(22, random.nextBoolean() ? 512 : 530));
                sent.writeBytes(piece(20, 1));
                sent.writeBytes(piece(23, random.nextBoolean() ? 53 : 69));
            }
            if (http2) {
                sent.writeBytes(piece(23, 81));
            }
            int list = Integer.MAX_VALUE; // where the front of the first request for a list ends
            for (int pieces = http2 ? 0 : random.nextInt(6); pieces >= 0; pieces--) {
                int type = 20 + random.nextInt(4);
                int size = random.nextInt(4) == 0 ? 400 + random.nextInt(16_000)
                        : Relay.Lists.SMALLEST - 3 + random.nextInt(
                                Relay.Lists.LARGEST - Relay.Lists.SMALLEST + 7);
                sent.writeBytes(piece(type, size));
                if (!http2 && type == 23 && size >= Relay.Lists.SMALLEST
                        && size <= Relay.Lists.LARGEST) {
                    list = Math.min(list, sent.size() - size);
                }
            }
            boolean may = random.nextInt(4) == 0;
            Relay.Lists lists = new Relay.Lists(() -> may);
            ByteArrayOutputStream passed = new ByteArrayOutputStream();
            byte[] all = sent.toByteArray();
            int most = 1 + random.nextInt(random.nextBoolean() ? 10 : 5000);
            boolean gone = false;
            for (int at = 0; at < all.length && !gone; ) {
                int length = Math.min(1 + random.nextInt(most), all.length - at);
                gone = !lists.passRequests(Arrays.copyOfRange(all, at, at + length), length, passed);
                at += length;
                check(gone == (!may && at >= list));
                check(passed.size() == at || gone && passed.size() < list);
            }
            check(Arrays.equals(passed.toByteArray(), Arrays.copyOf(all, passed.size())));
        }
    }

    /** A piece as in an encrypted connection: 20 changes the keys, 22 starts, 23 has data. */
    private static byte[] piece(int type, int size) {
        byte[] piece = new byte[5 + size];
        random.nextBytes(piece);
        piece[0] = (byte) type;
        piece[1] = 3;
        Packets.put16(piece, 3, size);
        return piece;
    }

    /** When Prime Video asked for its lists on December 29, and a random evening. */
    private static void testBreaks() {
        Relay.Breaks breaks = new Relay.Breaks();
        long[] times = {0, 308, 1187, 5206, 6089, 6349, 32_268, 33_191}; // before a movie, and in it
        int count = 0;
        for (long time : times) {
            count += breaks.isNew(time) ? 1 : 0;
        }
        check(count == 2);
        long now = 0;
        for (int i = 0; i < 1000; i++) {
            now += 20_000 + random.nextInt(1_000_000);
            check(breaks.isNew(now));
            for (int again = random.nextInt(20); again > 0; again--) {
                now += random.nextInt(5000);
                check(!breaks.isNew(now));
            }
        }
    }

    private static void testRefusedLists() throws Exception {
        breaksLeftOut.set(0);
        InetAddress here = InetAddress.getLoopbackAddress();
        ServerSocket real = new ServerSocket(0, 100, here);
        ServerSocket door = new ServerSocket(0, 100, here);
        List<String> log = Collections.synchronizedList(new ArrayList<>());
        Relay relay = relay(door, real, log);
        int[] others = {831, 1099, 1219, 1647, 2467, 6806, 16_401};
        for (int i = 0; i < 50; i++) {
            check(!getsThrough(door, real, 2467, i % 2 == 0 ? 1168 : 1174)); // for a movie or a break
            check(getsThrough(door, real, 2467, others[i % others.length]));
            check(getsThrough(door, real, 81, i % 2 == 0 ? 708 : 1174)); // the answer tells, in HTTP/2
        }
        check(log.equals(Collections.nCopies(50, "Prime Video doesn't get a list of ads")));
        relay.setAccess(Relay.Access.ALL);
        check(getsThrough(door, real, 2467, 1168));
        check(log.size() == 51);
        relay.setAccess(Relay.Access.NO_LISTS);
        check(!getsThrough(door, real, 2467, 1168));
        check(breaksLeftOut.get() == 1); // all within a few seconds
        relay.close();
        real.close();
    }

    private static Relay relay(ServerSocket door, ServerSocket real, List<String> log) {
        return new Relay(door, Relay.Access.NO_LISTS, new Relay.Outside() {
            @Override
            public Socket connect(InetAddress from) throws IOException {
                return new Socket(door.getInetAddress(), real.getLocalPort());
            }

            @Override
            public void onBreak() {
                breaksLeftOut.incrementAndGet();
            }

            @Override
            public void log(String line) {
                log.add(line);
            }

            @Override
            public void debug(String line) {}
        });
    }

    /** Sends one request after something else, and returns whether the server got it. */
    private static boolean getsThrough(ServerSocket door, ServerSocket real, int before, int size)
            throws Exception {
        try (Socket prime = new Socket(door.getInetAddress(), door.getLocalPort());
                Socket server = real.accept()) {
            byte[] first = piece(23, before);
            prime.getOutputStream().write(first);
            check(Arrays.equals(first, server.getInputStream().readNBytes(first.length)));
            server.getOutputStream().write(1);
            check(prime.getInputStream().read() == 1);
            byte[] second = piece(23, size);
            prime.getOutputStream().write(second);
            if (isEnded(() -> server.getInputStream().readNBytes(second.length).length
                    < second.length ? -1 : 0)) {
                check(isEnded(() -> prime.getInputStream().read()));
                return false;
            }
            return true;
        }
    }

    /**
     * What Prime Video and its server did on December 29, in HTTP/2. For each request: when it was
     * sent, its size, how long the answer took, and the answer's size. The last number says which
     * request gets no answer, because that's a list with ads, or -1.
     */
    private static void testRealConnections() throws Exception {
        Object[][] connections = {
            // The start of a movie: with an ad of 20 seconds, and twice without one
            {new int[][] {{0, 1880, 160, 855}, {300, 6455, 160, 35_046}, {740, 698, 273, 3958}}, 2},
            {new int[][] {{0, 1581, 250, 797}, {300, 6541, 200, 35_319}, {800, 678, 625, 524},
                    {1650, 6241, 230, 1528}}, -1},
            {new int[][] {{0, 1831, 200, 7835}, {250, 6069, 90, 21_308}, {630, 698, 626, 523},
                    {1550, 1662, 210, 1769}, {1551, 1690, 480, 27_155}}, -1},
            // The same while something else is on its way, too, first with an ad of 20 seconds
            {new int[][] {{0, 1911, 444, 28_339}, {340, 705, 208, 5068}}, 1},
            {new int[][] {{0, 1885, 340, 17_197}, {1061, 701, 220, 5681}}, 1},
            {new int[][] {{0, 1912, 475, 28_356}, {150, 706, 608, 580}, {1225, 7832, 213, 1526}}, -1},
            {new int[][] {{0, 1910, 450, 28_639}, {441, 707, 623, 603}, {1600, 5624, 220, 1525}}, -1},
            // If it had been a list with ads, and if that had been faster than the rest
            {new int[][] {{0, 1912, 475, 28_356}, {150, 706, 608, 4102}}, 1},
            {new int[][] {{0, 1912, 475, 28_356}, {150, 706, 100, 4102}}, 1},
            // Before a break: with an ad, and without one
            {new int[][] {{0, 599, 180, 1382}, {400, 708, 446, 4102}}, 1},
            {new int[][] {{0, 1378, 177, 889}, {500, 722, 396, 584}, {1200, 1095, 14, 1229}}, -1},
            // On a new connection, after a jump past a break: with two ads, and without any
            {new int[][] {{0, 868, 493, 5930}}, 0},
            {new int[][] {{0, 866, 549, 7703}}, 0},
            {new int[][] {{0, 868, 493, 750}, {900, 1095, 14, 1229}}, -1},
            // The same with something else before the answer, and with a larger request
            {new int[][] {{0, 868, 493, 5930}, {250, 1095, 14, 1229}}, 0},
            {new int[][] {{0, 1200, 493, 5930}}, 0},
            // An answer that takes so long that the next request doesn't wait for it anymore
            {new int[][] {{0, 1445, 247, 835}, {370, 703, 2300, 3838}, {450, 1597, 1000, 7590}}, 1},
            // A break with many ads
            {new int[][] {{0, 599, 180, 1382}, {400, 708, 446, 20_000}}, 1},
            // Something else right after a request for a list
            {new int[][] {{0, 1445, 247, 835}, {370, 6679, 310, 8246}, {750, 703, 222, 603},
                    {783, 1597, 190, 7590}}, -1},
            {new int[][] {{0, 1445, 247, 835}, {370, 6679, 310, 8246}, {750, 703, 222, 3838},
                    {783, 1597, 190, 7590}}, 2},
            // Something else that's as large as a list, and gets a short answer
            {new int[][] {{0, 601, 180, 1302}, {546, 1206, 15, 242}}, -1},
            // Prime Video asks every two minutes whether anything is new
            {new int[][] {{0, 1396, 10, 305}}, -1},
            {new int[][] {{0, 2454, 500, 17_028}, {700, 1650, 200, 7495}, {1000, 4664, 250, 5001}}, -1},
        };
        InetAddress here = InetAddress.getLoopbackAddress();
        ExecutorService threads = Executors.newCachedThreadPool();
        List<Future<?>> all = new ArrayList<>();
        for (Object[] one : connections) {
            for (Relay.Access access : List.of(Relay.Access.NO_LISTS, Relay.Access.ALL)) {
                all.add(threads.submit(() -> {
                    ServerSocket real = new ServerSocket(0, 100, here);
                    ServerSocket door = new ServerSocket(0, 100, here);
                    List<String> log = Collections.synchronizedList(new ArrayList<>());
                    Relay relay = relay(door, real, log);
                    if (access == Relay.Access.ALL) {
                        relay.setAccess(access);
                    }
                    replay(door, real, (int[][]) one[0], access == Relay.Access.ALL ? -1 : (int) one[1]);
                    check(log.equals((int) one[1] < 0 ? List.of() : List.of(access == Relay.Access.ALL
                            ? "Prime Video gets a list of ads" : "Prime Video doesn't get a list of ads")));
                    relay.close();
                    real.close();
                    return null;
                }));
            }
        }
        for (Future<?> one : all) {
            one.get();
        }
        threads.shutdown();
    }

    /** When a connection ends, its requests don't wait for answers anymore. */
    private static void testEnd() throws Exception {
        Relay.Lists lists = new Relay.Lists(() -> false);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int size : new int[] {53, 81, 868, 1597}) {
            data.writeBytes(piece(23, size));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long begin = System.nanoTime();
        Thread ending = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            lists.end();
        });
        ending.start();
        check(lists.passRequests(data.toByteArray(), data.size(), out));
        long millis = (System.nanoTime() - begin) / 1_000_000;
        check(millis >= 190 && millis < 1500);
        check(Arrays.equals(data.toByteArray(), out.toByteArray()));
        ending.join();
    }

    /** Plays one connection, and checks that everything arrives, except for the list. */
    private static void replay(ServerSocket door, ServerSocket real, int[][] requests, int list)
            throws Exception {
        ExecutorService threads = Executors.newCachedThreadPool();
        try (Socket prime = new Socket(door.getInetAddress(), door.getLocalPort());
                Socket server = real.accept()) {
            List<byte[]> pieces = new ArrayList<>();
            ByteArrayOutputStream start = new ByteArrayOutputStream();
            start.writeBytes(piece(22, 512));
            start.writeBytes(piece(20, 1));
            start.writeBytes(piece(23, 53));
            start.writeBytes(piece(23, 81));
            pieces.add(start.toByteArray());
            for (int[] request : requests) {
                pieces.add(piece(23, request[1]));
            }
            ByteArrayOutputStream answers = new ByteArrayOutputStream(); // in the order they were sent
            int[] ends = new int[requests.length]; // where each answer ends in there
            Future<?> serving = threads.submit(() -> {
                try {
                    serve(server, pieces, requests, list, answers, ends, threads);
                } finally {
                    server.shutdownOutput(); // so that nobody waits if something went wrong
                }
                return null;
            });
            Future<byte[]> got = threads.submit(() -> {
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                int total = SETTINGS + Arrays.stream(requests).mapToInt(request -> request[3]).sum();
                isEnded(() -> {
                    while (all.size() < total) {
                        int one = prime.getInputStream().read();
                        if (one < 0) {
                            return -1;
                        }
                        all.write(one);
                    }
                    return 0;
                });
                return all.toByteArray();
            });
            long begin = System.nanoTime();
            boolean ended = isEnded(() -> {
                prime.getOutputStream().write(pieces.get(0));
                for (int i = 0; i < requests.length; i++) {
                    Thread.sleep(Math.max(0, requests[i][0] - (System.nanoTime() - begin) / 1_000_000));
                    prime.getOutputStream().write(pieces.get(i + 1));
                }
                return 0;
            });
            check(!ended || list >= 0);
            byte[] all = got.get();
            if (list < 0) {
                serving.get();
                check(Arrays.equals(all, answers.toByteArray()));
                int last = Arrays.stream(requests).mapToInt(request -> request[0] + request[2]).max().getAsInt();
                check((System.nanoTime() - begin) / 1_000_000 < last + 1500); // nobody waited for long
            } else {
                byte[] full;
                synchronized (answers) {
                    full = answers.toByteArray();
                }
                int before = SETTINGS; // where the list starts
                for (int i = 0; i < requests.length; i++) {
                    if (i != list && ends[i] > 0 && ends[i] < ends[list]) {
                        before = Math.max(before, ends[i]);
                    }
                }
                check(ends[list] - before == requests[list][3]);
                check(all.length >= before && all.length <= before + Relay.Lists.WITHOUT_ADS);
                check(Arrays.equals(all, Arrays.copyOf(full, all.length)));
                for (int i = 0; i < list; i++) {
                    check(ends[i] <= before && ends[i] > 0); // all the others came first
                }
            }
        } finally {
            threads.shutdown();
        }
    }

    /** Reads what Prime Video sends, and answers it after the time that the real server took. */
    private static void serve(Socket server, List<byte[]> pieces, int[][] requests, int list,
            ByteArrayOutputStream answers, int[] ends, ExecutorService threads) throws Exception {
        InputStream in = server.getInputStream();
        check(Arrays.equals(pieces.get(0), in.readNBytes(pieces.get(0).length)));
        List<Future<?>> answering = new ArrayList<>();
        for (int i = 0; i < requests.length; i++) {
            byte[] request = pieces.get(i + 1);
            if (!Arrays.equals(request, in.readNBytes(request.length))) {
                check(i > list && list >= 0); // the connection ended before that
                break;
            }
            if (i == 0) {
                synchronized (answers) {
                    answers.writeBytes(new byte[SETTINGS]);
                    server.getOutputStream().write(new byte[SETTINGS]);
                }
            }
            int number = i;
            answering.add(threads.submit(() -> {
                Thread.sleep(requests[number][2]);
                byte[] answer = new byte[requests[number][3]];
                new Random(number).nextBytes(answer);
                synchronized (answers) {
                    answers.writeBytes(answer);
                    ends[number] = answers.size();
                    int half = Math.min(1368, answer.length);
                    server.getOutputStream().write(answer, 0, half);
                    server.getOutputStream().write(answer, half, answer.length - half);
                }
                return null;
            }));
        }
        for (Future<?> one : answering) {
            one.get();
        }
    }

    // Connections

    private static void testRelay() throws Exception {
        InetAddress here = InetAddress.getLoopbackAddress();
        ServerSocket real = new ServerSocket(0, 100, here);
        ServerSocket door = new ServerSocket(0, 100, here);
        ExecutorService threads = Executors.newCachedThreadPool();
        Relay relay = relay(door, real, new ArrayList<>());
        InetSocketAddress address = new InetSocketAddress(here, door.getLocalPort());

        // Many connections at once, with lots of data in both directions.
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            int size = random.nextInt(2_000_000);
            all.add(threads.submit(() -> serve(real.accept())));
            all.add(threads.submit(() -> use(address, size)));
        }
        for (Future<?> one : all) {
            one.get();
        }

        // The server ends the connection, then Prime Video does.
        try (Socket prime = new Socket(here, address.getPort()); Socket server = real.accept()) {
            server.getOutputStream().write(new byte[100_000]);
            server.close();
            check(prime.getInputStream().readAllBytes().length == 100_000);
        }
        try (Socket prime = new Socket(here, address.getPort()); Socket server = real.accept()) {
            prime.getOutputStream().write(new byte[100_000]);
            prime.close();
            check(server.getInputStream().readAllBytes().length == 100_000);
        }

        // As long as anything gets through, nothing happens to the connections.
        try (Socket prime = new Socket(here, address.getPort()); Socket server = real.accept()) {
            relay.setAccess(Relay.Access.ALL);
            server.getOutputStream().write(7);
            check(prime.getInputStream().read() == 7);
        }

        // Nothing may get through: ends all connections at once, and there are no new ones.
        try (Socket quiet = new Socket(here, address.getPort()); Socket server1 = real.accept();
                Socket busy = new Socket(here, address.getPort()); Socket server2 = real.accept()) {
            Future<Boolean> sending = threads.submit(() -> isEnded(() -> {
                while (true) {
                    server2.getOutputStream().write(new byte[1000]);
                    check(busy.getInputStream().read() >= 0);
                }
            }));
            Thread.sleep(50);
            check(!sending.isDone());
            long start = System.nanoTime();
            relay.setAccess(Relay.Access.NOTHING);
            check(isEnded(() -> quiet.getInputStream().read()));
            check(isEnded(() -> server1.getInputStream().read()));
            check(sending.get());
            check(System.nanoTime() - start < 500_000_000L);
        }
        try (Socket prime = new Socket(here, address.getPort())) {
            check(isEnded(() -> prime.getInputStream().read()));
        }

        // And back again.
        relay.setAccess(Relay.Access.NO_LISTS);
        Future<?> server = threads.submit(() -> serve(real.accept()));
        use(address, 1000);
        server.get();

        // Closed: ends everything.
        Socket last = new Socket(here, address.getPort());
        real.accept();
        relay.close();
        check(isEnded(() -> last.getInputStream().read()));
        check(isEnded(() -> new Socket(here, address.getPort())));
        threads.shutdown();
        Thread.sleep(100);
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            check(!List.of("door", "connection", "answers").contains(thread.getName()));
        }
    }

    /** Sends back everything it gets, but changed. */
    private static Void serve(Socket prime) throws IOException {
        try (prime) {
            byte[] data = new byte[5000];
            InputStream in = prime.getInputStream();
            for (int length = in.read(data); length >= 0; length = in.read(data)) {
                for (int i = 0; i < length; i++) {
                    data[i] ^= 0x55;
                }
                prime.getOutputStream().write(data, 0, length);
            }
        }
        return null;
    }

    private static Void use(InetSocketAddress address, int size) throws Exception {
        byte[] data = new byte[size];
        new Random(size).nextBytes(data);
        try (Socket server = new Socket(address.getAddress(), address.getPort())) {
            Thread sender = new Thread(() -> {
                try {
                    server.getOutputStream().write(data);
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            });
            sender.start();
            byte[] back = server.getInputStream().readNBytes(size);
            sender.join();
            check(back.length == size);
            for (int i = 0; i < size; i++) {
                check(back[i] == (byte) (data[i] ^ 0x55));
            }
        }
        return null;
    }

    private static boolean isEnded(Callable<?> use) throws Exception {
        try {
            return Integer.valueOf(-1).equals(use.call());
        } catch (SocketException e) {
            return true;
        }
    }

    private static void check(boolean right) {
        if (!right) {
            throw new AssertionError();
        }
    }
}
