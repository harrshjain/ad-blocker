package app.fastads;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.DnsResolver;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;
import android.widget.Toast;
import java.io.FileDescriptor;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stands between Prime Video, Sony LIV and ZEE5 and the servers that they get their ads from.
 *
 * <p>This uses Android's VPN feature, but there is no VPN server, and nothing takes a detour. Android
 * only sends the name lookups of these apps here, and connections to the addresses below. All other
 * lookups get their normal answer, and everything else, such as the movies, doesn't come past here
 * at all.
 *
 * <p>For each video, Sony LIV and ZEE5 ask the same server of Google for the ads. Here, they hear
 * that there is no such server, and go on without ads.
 *
 * <p>Prime Video gets its lists of ads from the servers that it needs for everything else, too. A
 * lookup for one of them gets one of the addresses below as an answer. So Prime Video connects to our
 * {@link Relay}, which connects to the real server and passes everything on. It's encrypted, so we
 * can't read it, but we see how large each request and its answer is, and we can end a connection at
 * any moment. Just blocking the names isn't enough: Prime Video keeps using a connection that it
 * already has, and it remembers for a minute that a name was blocked, so the next movie wouldn't
 * start.
 */
public final class Gate extends VpnService implements Relay.Outside {
    private static final String TAG = AdService.TAG;

    /** Setting: why ads may get through in an app that you turned on, or nothing. */
    static final String TROUBLE = "primeTrouble"; // from when this was only for Prime Video

    enum Trouble {
        /** Another VPN app has taken over. */
        VPN(R.string.vpn, R.string.vpn_more),
        /** Android wants to ask you again. */
        DENIED(R.string.denied, R.string.denied_more),
        /** It only works after a restart of the TV. */
        RESTART(R.string.restart, R.string.restart_more),
        /** There were ads in the middle of a movie in Prime Video. */
        ADS(R.string.ads, R.string.ads_more);

        final int text;
        final int more;

        Trouble(int text, int more) {
            this.text = text;
            this.more = more;
        }

        /** Whether this stays off until you turn an app back on. We never take over by ourselves. */
        boolean isOff() {
            return this == VPN || this == DENIED;
        }

        boolean concerns(App app) {
            return this == ADS ? app == App.PRIME : app.usesGate();
        }
    }

    /** Google's server for the ads in videos. Sony LIV and ZEE5 use it through the same library. */
    private static final String GOOGLE_ADS = "pubads.g.doubleclick.net";

    /** The names of Prime Video's servers with the lists end like this. There are at least eight. */
    private static final String PRIME_SERVERS = ".api.amazonvideo.com";

    /** They only take encrypted connections, on this port. */
    private static final int HTTPS = 443;

    /** Addresses that are reserved for examples in books, so nobody else uses them. */
    private static final String NET = "192.0.2.";
    private static final String ME = NET + 1;
    private static final String NAMES = NET + 2;
    private static final int FIRST_SERVER = 16;

    /** The size of the largest packet. */
    private static final int LARGEST = 1500;

    private static Relay.Access access = Relay.Access.NO_LISTS;
    private static Gate running;

    /** Prime Video's servers. The first one has the address NET + FIRST_SERVER, and so on. */
    private final String[] servers = new String[200];
    private int newest = -1;

    private final Map<App, Relay.Breaks> videos = new EnumMap<>(App.class);
    private App open; // Sony LIV or ZEE5, whichever looked up a server of its own last

    private Map<String, Integer> apps; // the ones that Android leads past here, with their numbers
    private List<String> order; // in which Android got them
    private ParcelFileDescriptor tunnel; // null while this isn't working
    private FileDescriptor stop; // the end of a pipe: closing it ends the thread
    private Thread thread;
    private Relay relay;

    /** Makes sure that this works for the apps that you turned on, and only for them. */
    static void start(Context context) {
        try {
            context.startService(new Intent(context, Gate.class));
        } catch (IllegalStateException e) {
            Log.w(TAG, "Android doesn't let us start now", e);
        }
    }

    static synchronized void end() {
        Gate gate = running;
        if (gate != null) {
            gate.close();
            gate.stopSelf();
        }
    }

    static synchronized void setAccess(Relay.Access now) {
        access = now;
        if (running != null) {
            running.relay.setAccess(now);
        }
    }

    /** What's wrong, or null. */
    static Trouble trouble(Context context) {
        String name = AdService.settings(context).getString(TROUBLE, null);
        return name == null ? null : Trouble.valueOf(name);
    }

    /** Remembers what's wrong, or with null that all is well, for the app's screen. */
    static void setTrouble(Context context, Trouble trouble) {
        AdService.settings(context).edit()
                .putString(TROUBLE, trouble == null ? null : trouble.name()).apply();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        // Android starts this by itself, too, if it's the TV's "always-on VPN".
        Map<String, Integer> now = wanted();
        Trouble trouble = trouble(this);
        if (now.isEmpty() || trouble != null && trouble.isOff()) {
            close();
            stopSelf();
        } else if (tunnel == null || !now.equals(apps)) {
            if (prepare(this) == null) {
                open(now);
            } else {
                turnOff("Android doesn't allow us to use its VPN feature", Trouble.DENIED);
            }
        }
        return START_STICKY;
    }

    /**
     * The apps that you turned on, with their numbers in Android. An app that was installed again has
     * a new number, and Android doesn't lead it past here until we ask for it once more.
     */
    private Map<String, Integer> wanted() {
        Map<String, Integer> all = new HashMap<>();
        for (App app : App.values()) {
            if (app.usesGate() && app.isOn(AdService.settings(this))) {
                try {
                    all.put(app.id, getPackageManager().getPackageUid(app.id, 0));
                } catch (PackageManager.NameNotFoundException e) {
                    // It isn't on this TV.
                }
            }
        }
        return all;
    }

    /** Another VPN app takes over. Android only allows one at a time. */
    @Override
    public void onRevoke() {
        getMainExecutor().execute(() -> { // because this comes on another thread
            turnOff("another VPN app took over", Trouble.VPN);
            Toast.makeText(this, R.string.other_vpn, Toast.LENGTH_LONG).show();
        });
    }

    @Override
    public void onDestroy() {
        close();
        super.onDestroy();
    }

    private void turnOff(String reason, Trouble trouble) {
        Log.w(TAG, reason);
        setTrouble(this, trouble);
        close();
        stopSelf();
    }

    private void open(Map<String, Integer> now) {
        List<String> names = new ArrayList<>(now.keySet());
        names.add(getPackageName()); // for our side of the connections
        if (names.equals(order)) {
            // Only the number of an app has changed. If Android gets the same list as before, it just
            // goes on with the old numbers.
            Collections.reverse(names);
        }
        order = names;
        try {
            Builder builder = new Builder()
                    .setSession(getString(R.string.name))
                    .addAddress(ME, 32)
                    .addRoute(NET + 0, 24)
                    .addDnsServer(NAMES)
                    .allowFamily(OsConstants.AF_INET6)
                    .setMtu(LARGEST)
                    .setMetered(false)
                    .setBlocking(true);
            for (String app : names) {
                builder.addAllowedApplication(app);
            }
            ParcelFileDescriptor next = builder.establish();
            close(); // the one before. Android replaced it in one step, so nothing got past.
            if (next == null) {
                Log.w(TAG, "Android didn't let us stand between the apps and their servers");
                setTrouble(this, Trouble.RESTART);
                return;
            }
            tunnel = next;
            apps = now;
            ServerSocket door = new ServerSocket();
            door.bind(new InetSocketAddress(InetAddress.getByName(ME), 0));
            synchronized (Gate.class) {
                relay = new Relay(door, access, this);
                running = this;
            }
            FileDescriptor[] pipe = Os.pipe();
            stop = pipe[1];
            thread = new Thread(() -> pass(pipe[0], door.getLocalPort()), "packets");
            thread.start();
            setTrouble(this, null);
            Log.i(TAG, "standing between these apps and their servers: " + now.keySet());
        } catch (PackageManager.NameNotFoundException | IOException | ErrnoException
                | RuntimeException e) {
            // After an update from a version that couldn't use the network, Android 10 only allows it
            // once the TV has restarted. Everything else that can go wrong here is worth a try, too.
            Log.w(TAG, "can't stand between the apps and their servers", e);
            close();
            setTrouble(this, Trouble.RESTART);
            Toast.makeText(this, R.string.restart_message, Toast.LENGTH_LONG).show();
        }
    }

    private void close() {
        synchronized (Gate.class) {
            if (running == this) {
                running = null;
            }
        }
        if (thread != null) {
            shut(stop);
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            thread = null;
        }
        if (relay != null) {
            relay.close();
            relay = null;
        }
        if (tunnel != null) {
            synchronized (this) { // so nothing is being written
                try {
                    tunnel.close();
                } catch (IOException e) {
                    Log.w(TAG, e);
                }
                tunnel = null;
            }
            Log.i(TAG, "not between the apps and their servers anymore");
        }
    }

    /** Handles the packets from the apps, and from our side of Prime Video's connections. */
    private void pass(FileDescriptor stopped, int port) {
        FileDescriptor packets = tunnel.getFileDescriptor();
        StructPollfd[] wait = {new StructPollfd(), new StructPollfd()};
        wait[0].fd = packets;
        wait[1].fd = stopped;
        wait[0].events = wait[1].events = (short) OsConstants.POLLIN;
        byte[] packet = new byte[LARGEST];
        Set<Long> refused = new HashSet<>();
        try {
            while (true) {
                Os.poll(wait, -1);
                if (wait[1].revents != 0) {
                    break;
                }
                int length = Os.read(packets, packet, 0, packet.length);
                int protocol = Packets.protocol(packet, length);
                if (protocol == Packets.UDP) {
                    Packets.Lookup lookup = Packets.lookup(packet, length);
                    if (lookup != null) {
                        answer(lookup);
                    }
                } else if (protocol == Packets.TCP) {
                    long opening = Packets.opening(packet, length);
                    boolean cutOff = relay.access() == Relay.Access.NOTHING;
                    if (opening >= 0 && cutOff) {
                        // The first time, don't answer. Then Prime Video asks again a second later,
                        // and if the movie is over by then, it gets its connection.
                        if (!refused.add(opening)) {
                            write(Packets.refusal(packet), 40);
                        }
                    } else if (Packets.turnAround(packet, length, port, HTTPS)) {
                        write(packet, length);
                    } else if (opening >= 0) {
                        write(Packets.refusal(packet), 40);
                    }
                    if (!cutOff) {
                        refused.clear();
                    }
                }
            }
        } catch (ErrnoException | IOException e) {
            Log.w(TAG, "lost the packets from the apps", e);
            Thread lost = Thread.currentThread();
            getMainExecutor().execute(() -> {
                if (thread == lost) {
                    close(); // so the apps get their answers from elsewhere
                }
            });
        }
        shut(stopped);
    }

    private synchronized void write(byte[] packet, int length) {
        if (tunnel != null) {
            try {
                Os.write(tunnel.getFileDescriptor(), packet, 0, length);
            } catch (ErrnoException | IOException e) {
                Log.w(TAG, "a packet got lost: " + e); // the app asks again
            }
        }
    }

    private void answer(Packets.Lookup lookup) {
        if (lookup.name.equals(GOOGLE_ADS)) {
            reply(lookup.unknown());
            onVideo();
            return;
        }
        if (lookup.name.endsWith(PRIME_SERVERS)) {
            reply(lookup.address(Packets.address(NET + number(lookup.name))));
            return;
        }
        if (lookup.name.contains("sonyliv")) {
            open = App.SONY;
        } else if (lookup.name.contains("zee5")) {
            open = App.ZEE;
        }
        // The first part of the name can be different for each movie, so it stays out of the log.
        debug("an app looks up " + lookup.name.substring(lookup.name.indexOf('.') + 1));
        Network network = network();
        if (network == null) {
            reply(lookup.failed());
            return;
        }
        DnsResolver.getInstance().rawQuery(network, lookup.query, DnsResolver.FLAG_EMPTY,
                Runnable::run, null, new DnsResolver.Callback<byte[]>() {
                    @Override
                    public void onAnswer(byte[] answer, int code) {
                        reply(lookup.reply(answer));
                    }

                    @Override
                    public void onError(DnsResolver.DnsException e) {
                        reply(lookup.failed());
                    }
                });
    }

    private void reply(byte[] packet) {
        write(packet, packet.length);
    }

    /**
     * Sony LIV or ZEE5 wanted the ads for a video. Android doesn't tell us which one, but both always
     * look up a server of their own right before that, never more than 2 seconds earlier.
     */
    private void onVideo() {
        if (open != null && videos.computeIfAbsent(open, app -> new Relay.Breaks())
                .isNew(System.nanoTime() / 1_000_000)) {
            Log.i(TAG, "left out the ads for a video in " + getString(open.title));
            AdService.count(this, open.count, 1);
        }
    }

    /** The last part of the address that a server has here. */
    private int number(String name) {
        synchronized (servers) {
            for (int i = 0; i < servers.length; i++) {
                if (name.equals(servers[i])) {
                    return FIRST_SERVER + i;
                }
            }
            newest = (newest + 1) % servers.length;
            servers[newest] = name;
            Log.i(TAG, "a server of Prime Video: " + name + " is " + NET + (FIRST_SERVER + newest));
            return FIRST_SERVER + newest;
        }
    }

    @Override
    public Socket connect(InetAddress from) throws IOException {
        int index = (from.getAddress()[3] & 0xFF) - FIRST_SERVER;
        String name;
        synchronized (servers) {
            name = index >= 0 && index < servers.length ? servers[index] : null;
        }
        Network network = network();
        if (name == null || network == null) {
            throw new UnknownHostException(name == null ? from.toString() : "no network");
        }
        return network.getSocketFactory().createSocket(name, HTTPS);
    }

    /**
     * The TV's own way to the internet, not the one through here. A TV can have a second one that
     * Android only keeps in reserve, and doesn't let us use. If we asked for a lookup there, Android
     * would send it back to us without a word, again and again.
     */
    private Network network() {
        ConnectivityManager all = getSystemService(ConnectivityManager.class);
        Network found = null;
        for (Network one : all.getAllNetworks()) {
            NetworkCapabilities can = all.getNetworkCapabilities(one);
            if (can != null && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                    && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_FOREGROUND)) {
                found = one;
                if (can.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    break; // this one works
                }
            }
        }
        return found;
    }

    @Override
    public void onBreak() {
        AdService.count(this, App.PRIME.count, 1);
        if (trouble(this) == Trouble.ADS) {
            setTrouble(this, null); // because it works again
        }
    }

    @Override
    public void log(String line) {
        Log.i(TAG, line);
    }

    @Override
    public void debug(String line) {
        if (Log.isLoggable(TAG, Log.DEBUG)) { // adb shell setprop log.tag.Nonstop DEBUG
            Log.d(TAG, line);
        }
    }

    private static void shut(FileDescriptor what) {
        try {
            Os.close(what);
        } catch (ErrnoException e) {
            Log.w(TAG, e);
        }
    }
}
