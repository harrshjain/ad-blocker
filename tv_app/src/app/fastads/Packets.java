package app.fastads;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/**
 * Reads and writes the network packets that {@link Gate} gets from Android. There is no Android code
 * in here, so build.sh can test it.
 *
 * <p>All packets are IPv4. Apps look names up with UDP packets, and Prime Video connects with TCP
 * packets.
 */
final class Packets {
    static final int TCP = 6;
    static final int UDP = 17;

    /** Kinds of lookups: for an IPv4 address, and anything else. */
    private static final int IPV4 = 1;

    /** How long an app may remember the address of a name, in seconds. */
    private static final int REMEMBER = 60;

    /** A name lookup: the packet it came in, and what it asks for. */
    static final class Lookup {
        final byte[] packet;
        final byte[] query;
        final String name;
        final int kind;
        private final int questionEnd;

        private Lookup(byte[] packet, byte[] query, String name, int kind, int questionEnd) {
            this.packet = packet;
            this.query = query;
            this.name = name;
            this.kind = kind;
            this.questionEnd = questionEnd;
        }

        /** Answers with this IPv4 address. For any other kind of lookup, says that there is none. */
        byte[] address(int address) {
            boolean known = kind == IPV4;
            byte[] answer = Arrays.copyOf(query, questionEnd + (known ? 16 : 0));
            status(answer, 0);
            if (known) {
                put16(answer, 6, 1); // one answer
                put16(answer, questionEnd, 0xC00C); // for the name at position 12
                put16(answer, questionEnd + 2, IPV4);
                put16(answer, questionEnd + 4, 1); // on the internet
                put32(answer, questionEnd + 6, REMEMBER);
                put16(answer, questionEnd + 10, 4);
                put32(answer, questionEnd + 12, address);
            }
            return reply(answer);
        }

        /** Answers that the lookup didn't work. */
        byte[] failed() {
            return empty(2);
        }

        /** Answers that there is no such name. */
        byte[] unknown() {
            return empty(3);
        }

        private byte[] empty(int code) {
            byte[] answer = Arrays.copyOf(query, questionEnd);
            status(answer, code);
            return reply(answer);
        }

        private void status(byte[] answer, int code) {
            put16(answer, 2, 0x8180 | code);
            put16(answer, 4, 1); // one question
            Arrays.fill(answer, 6, 12, (byte) 0); // and nothing else
        }

        /** Puts an answer into a packet that goes back to where the lookup came from. */
        byte[] reply(byte[] answer) {
            byte[] out = header(packet, UDP, 28 + answer.length);
            int ports = headerLength(packet);
            put16(out, 20, get16(packet, ports + 2));
            put16(out, 22, get16(packet, ports));
            put16(out, 24, 8 + answer.length); // no checksum after that, which IPv4 allows
            System.arraycopy(answer, 0, out, 28, answer.length);
            out[28] = query[0]; // the number that ties an answer to its question
            out[29] = query[1];
            return out;
        }
    }

    private Packets() {}

    /** The protocol of a packet, or -1 for anything that isn't a whole IPv4 packet. */
    static int protocol(byte[] packet, int length) {
        if (length < 20 || (packet[0] & 0xF0) != 0x40) {
            return -1;
        }
        boolean part = (get16(packet, 6) & 0x3FFF) != 0;
        return part || headerLength(packet) < 20 || headerLength(packet) + 8 > length
                ? -1 : packet[9] & 0xFF;
    }

    /** Reads a UDP packet as a name lookup, or returns null if it isn't one. */
    static Lookup lookup(byte[] packet, int length) {
        int start = headerLength(packet) + 8;
        if (get16(packet, headerLength(packet) + 2) != 53 || length < start + 17
                || get16(packet, start + 4) != 1) {
            return null;
        }
        byte[] query = Arrays.copyOfRange(packet, start, length);
        StringBuilder name = new StringBuilder();
        int at = 12;
        while (query[at] != 0) {
            int part = query[at] & 0xFF;
            if (part > 63 || at + part + 6 > query.length) {
                return null;
            }
            name.append(name.length() == 0 ? "" : ".")
                    .append(new String(query, at + 1, part, StandardCharsets.US_ASCII));
            at += part + 1;
        }
        return new Lookup(Arrays.copyOf(packet, length), query,
                name.toString().toLowerCase(Locale.ROOT), get16(query, at + 1), at + 5);
    }

    /**
     * Turns a TCP packet around, so that Android delivers it to us instead of to the address it was
     * sent to, or the other way round for our answers. Then Android does everything that a connection
     * needs, and we only have to accept it.
     *
     * <p>A packet from Prime Video goes from "me:its port" to "server:443". It becomes a packet from
     * "server:its port" to "me:our port". Our answer goes from "me:our port" to "server:its port",
     * and becomes one from "server:443" to "me:its port", which is what Prime Video waits for.
     *
     * @param ours the port where we accept connections
     * @param theirs the port that Prime Video connects to
     */
    static boolean turnAround(byte[] packet, int length, int ours, int theirs) {
        int tcp = headerLength(packet);
        if (length < tcp + 20) {
            return false;
        }
        int port; // the position of the port that changes
        int number;
        if (get16(packet, tcp) == ours) {
            port = tcp;
            number = theirs;
        } else if (get16(packet, tcp + 2) == theirs) {
            port = tcp + 2;
            number = ours;
        } else {
            return false;
        }
        for (int i = 12; i < 16; i++) { // this doesn't change the checksums, which are only sums
            byte from = packet[i];
            packet[i] = packet[i + 4];
            packet[i + 4] = from;
        }
        int check = (~get16(packet, tcp + 16) & 0xFFFF) + (~get16(packet, port) & 0xFFFF) + number;
        put16(packet, port, number);
        put16(packet, tcp + 16, ~fold(check));
        return true;
    }

    /**
     * If a TCP packet asks for a new connection, returns a number for this connection. It's the same
     * number if the app asks again because it got no answer. For any other packet, returns -1.
     */
    static long opening(byte[] packet, int length) {
        int tcp = headerLength(packet);
        boolean asks = length >= tcp + 20 && (packet[tcp + 13] & 0x12) == 0x02; // SYN without ACK
        return asks ? (long) get16(packet, tcp) << 32 | get32(packet, tcp + 4) & 0xFFFFFFFFL : -1;
    }

    /** The answer to a packet that asks for a new connection: there is nobody here. */
    static byte[] refusal(byte[] packet) {
        int tcp = headerLength(packet);
        byte[] out = header(packet, TCP, 40);
        put16(out, 20, get16(packet, tcp + 2));
        put16(out, 22, get16(packet, tcp));
        put32(out, 28, get32(packet, tcp + 4) + 1);
        out[32] = 0x50; // a header of 20 bytes
        out[33] = 0x14; // RST and ACK
        put16(out, 36, ~fold(sum(out, 12, 40) + TCP + 20));
        return out;
    }

    /** Starts a packet that goes back to where another one came from. */
    private static byte[] header(byte[] packet, int protocol, int length) {
        byte[] out = new byte[length];
        out[0] = 0x45; // IPv4, with a header of 20 bytes
        put16(out, 2, length);
        out[8] = 64; // the most steps it may take
        out[9] = (byte) protocol;
        System.arraycopy(packet, 16, out, 12, 4);
        System.arraycopy(packet, 12, out, 16, 4);
        put16(out, 10, ~sum(out, 0, 20));
        return out;
    }

    /** Turns an address such as "192.0.2.16" into a number. */
    static int address(String text) {
        int address = 0;
        for (String part : text.split("\\.")) {
            address = address << 8 | Integer.parseInt(part);
        }
        return address;
    }

    private static int headerLength(byte[] packet) {
        return (packet[0] & 0x0F) * 4;
    }

    /** The sum that IP checksums are made of. */
    static int sum(byte[] data, int from, int to) {
        int sum = 0;
        for (int i = from; i < to; i += 2) {
            sum += (data[i] & 0xFF) << 8 | (i + 1 < to ? data[i + 1] & 0xFF : 0);
        }
        return fold(sum);
    }

    private static int fold(int sum) {
        while (sum > 0xFFFF) {
            sum = (sum & 0xFFFF) + (sum >>> 16);
        }
        return sum;
    }

    static int get16(byte[] data, int at) {
        return (data[at] & 0xFF) << 8 | data[at + 1] & 0xFF;
    }

    static void put16(byte[] data, int at, int value) {
        data[at] = (byte) (value >>> 8);
        data[at + 1] = (byte) value;
    }

    static int get32(byte[] data, int at) {
        return get16(data, at) << 16 | get16(data, at + 2);
    }

    private static void put32(byte[] data, int at, int value) {
        put16(data, at, value >>> 16);
        put16(data, at + 2, value);
    }
}
