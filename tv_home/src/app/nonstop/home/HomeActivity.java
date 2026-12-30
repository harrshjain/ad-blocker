package app.nonstop.home;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The TV's home page: what you've been watching, and your apps. */
public class HomeActivity extends Activity {
    /** Also the size in which pictures are kept: the one that a tile has while it's the large one. */
    private static final int FILM_WIDTH = 428;
    private static final int FILM_HEIGHT = 241;
    private static final int APP_WIDTH = 282;
    private static final int APP_HEIGHT = 156;

    private static final String ASK = "ask"; // the tile that asks for the permission

    /** After that much time in an app, or with the TV off, the page starts at its top again. */
    private static final long LONG_AGO = 10 * 60 * 1000;

    private static final String STARTS = "starts"; // that haven't gone well yet

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService lists = Executors.newSingleThreadExecutor();
    private final ExecutorService painters = Executors.newFixedThreadPool(2);
    private final Map<String, Tile> tiles = new HashMap<>();

    private SharedPreferences settings;
    private SharedPreferences hidden;
    private Apps apps;
    private Pictures pictures;

    private Page page;
    private Backdrop backdrop;
    private Row buttons;
    private Row films;
    private Row mainApps;
    private LinearLayout otherApps;
    private RoundButton inputs;
    private RoundButton network;
    private TextView greeting;
    private TextView title;
    private TextView details;
    private TextView nothing;
    private TextView hint;

    private boolean starting; // the lists haven't been read since then
    private boolean careful; // leaves the films out, because the page has broken down twice. Only for the thread of the lists
    private boolean fromTheTop = true; // the focus goes to the newest film as soon as that's known
    private long stopped; // when the page was last covered by something else, in milliseconds since the TV started
    private boolean refused; // the permission, before the question that's open now
    private Choice choice; // the open menu
    private Tile moving; // the app that the arrow keys are moving
    private Tile filmInBackdrop;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        settings = getSharedPreferences("settings", MODE_PRIVATE);
        hidden = getSharedPreferences("hidden", MODE_PRIVATE);
        apps = new Apps(this, settings);
        pictures = new Pictures(this);

        setContentView(R.layout.home);
        page = findViewById(R.id.page);
        backdrop = findViewById(R.id.backdrop);
        greeting = findViewById(R.id.greeting);
        title = findViewById(R.id.title);
        details = findViewById(R.id.details);
        nothing = findViewById(R.id.nothing);
        hint = findViewById(R.id.hint);
        otherApps = findViewById(R.id.other_apps);
        buttons = this.<Row>findViewById(R.id.buttons).shape(Row.RIGHT, 39, 10, 48, 0.08f);
        films = this.<Row>findViewById(R.id.films).shape(Row.MOVING, 200, 15, 48, 0.07f);
        mainApps = this.<Row>findViewById(R.id.main_apps).shape(Row.COLUMNS, 129.5f, 14, 16, 0.09f);
        page.rows.addAll(Arrays.asList(buttons, films, mainApps));
        page.onFocus = this::focusMoved;
        addButtons();
        backdrop.show(Pictures.quietBackdrop());
    }

    /**
     * What's in the TV's list comes from other apps. If it ever breaks this page, you'd have no home page
     * at all, so the third start in a row leaves it out. This has to be on the disk before the list is read.
     */
    private void countStart() {
        int starts = settings.getInt(STARTS, 0);
        careful = starts >= 2;
        settings.edit().putInt(STARTS, starts + 1).commit();
        handler.postDelayed(startedWell, 10_000);
    }

    private final Runnable startedWell = () -> settings.edit().remove(STARTS).apply();

    @Override
    protected void onStart() {
        super.onStart();
        if (stopped == 0 || SystemClock.elapsedRealtime() - stopped > LONG_AGO) {
            fromTheTop = true;
            starting = true;
        }
        IntentFilter clock = new IntentFilter(Intent.ACTION_TIME_TICK);
        clock.addAction(Intent.ACTION_TIME_CHANGED);
        clock.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(clockChanged, clock);
        IntentFilter packages = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        registerReceiver(appsChanged, packages);
        try {
            getContentResolver().registerContentObserver(Films.LIST, true, filmsChanged);
        } catch (SecurityException e) {
            Log.w("NonstopHome", "This TV has no list of what you've been watching");
        }
        ConnectivityManager connections = getSystemService(ConnectivityManager.class);
        connections.registerDefaultNetworkCallback(networkChanged, handler);
        showNetwork(connections.getNetworkCapabilities(connections.getActiveNetwork()));
        greet();
        load();
    }

    @Override
    protected void onStop() {
        stopped = SystemClock.elapsedRealtime();
        unregisterReceiver(clockChanged);
        unregisterReceiver(appsChanged);
        getContentResolver().unregisterContentObserver(filmsChanged);
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networkChanged);
        handler.removeCallbacks(reload);
        handler.removeCallbacks(startedWell);
        startedWell.run();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        lists.shutdownNow();
        painters.shutdownNow();
        super.onDestroy();
    }

    /** The Home button was pressed, here or in another app. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        closeChoice();
        stopMoving();
        goToTop();
    }

    @Override
    public void onBackPressed() {
        if (choice != null) {
            closeChoice();
        } else if (page.findFocus() != null && page.findFocus() != first()) {
            goToTop();
        } else {
            leave();
        }
    }

    /** There's nothing behind the home page. */
    void leave() {
    }

    // The lists

    private final BroadcastReceiver clockChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            greet();
        }
    };

    private final BroadcastReceiver appsChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadSoon();
        }
    };

    private final ContentObserver filmsChanged = new ContentObserver(handler) {
        @Override
        public void onChange(boolean selfChange) {
            loadSoon();
        }
    };

    private final Runnable reload = this::load;

    /** Apps often change many entries one after another. */
    private void loadSoon() {
        handler.removeCallbacks(reload);
        handler.postDelayed(reload, 700);
    }

    /** Reads both lists again, and shows what has changed. */
    private void load() {
        boolean first = starting;
        starting = false;
        lists.execute(() -> {
            if (first) {
                countStart();
            }
            List<Apps.App> all = apps.all();
            List<Apps.App> inMainRow = apps.inMainRow(all);
            for (Apps.App app : inMainRow) {
                apps.loadName(app);
            }
            Map<String, String> names = new HashMap<>();
            Set<String> packageNames = new HashSet<>();
            for (Apps.App app : all) {
                packageNames.add(app.info.packageName);
            }
            boolean allowed = Films.allowed(this);
            List<Film> chosen = allowed && !careful
                    ? Film.choose(Films.read(this), packageNames, hiddenFilms(), System.currentTimeMillis())
                    : new ArrayList<>();
            for (Apps.App app : all) {
                for (Film film : chosen) {
                    if (film.app.equals(app.info.packageName)) {
                        apps.loadName(app);
                        names.putIfAbsent(film.app, app.name);
                    }
                }
            }
            show(() -> {
                showFilms(chosen, names, allowed);
                showMainApps(inMainRow);
                if (fromTheTop || page.findFocus() == null) {
                    goToTop();
                }
            });
            loadPictures(inMainRow);
            for (Apps.App app : all) {
                apps.loadName(app);
            }
            List<Apps.App> others = Apps.others(all, inMainRow);
            show(() -> showOtherApps(others));
            loadPictures(others);
            List<String> links = new ArrayList<>();
            for (Film film : chosen) {
                if (film.picture != null) {
                    links.add(film.picture);
                }
            }
            pictures.keepOnly(links);
        });
    }

    /** Changes something on the page, from another thread. */
    private void show(Runnable change) {
        handler.post(() -> {
            if (!isDestroyed()) {
                change.run();
            }
        });
    }

    private Map<String, Long> hiddenFilms() {
        Map<String, Long> films = new HashMap<>();
        for (Map.Entry<String, ?> film : hidden.getAll().entrySet()) {
            films.put(film.getKey(), (Long) film.getValue());
        }
        return films;
    }

    private void loadPictures(List<Apps.App> some) {
        for (Apps.App app : some) {
            if (app.picture == null) {
                app.picture = Pictures.ofApp(app.info, getPackageManager(), APP_WIDTH, APP_HEIGHT);
                show(() -> {
                    Tile tile = tiles.get(app.key);
                    if (tile != null) {
                        tile.setPicture(app.picture);
                    }
                });
            }
        }
    }

    private void showFilms(List<Film> chosen, Map<String, String> names, boolean allowed) {
        List<Tile> shown = new ArrayList<>();
        if (!allowed) {
            Tile ask = tile(ASK, true);
            ask.setName(getString(R.string.ask_button));
            ask.title = getString(R.string.ask_title);
            ask.details = getString(R.string.ask_text);
            ask.setOnClickListener(view -> {
                refused = shouldShowRequestPermissionRationale(Films.PERMISSION);
                requestPermissions(new String[] {Films.PERMISSION}, 1);
            });
            shown.add(ask);
        }
        for (Film film : chosen) {
            Tile tile = tile(film.key(), true);
            tile.subject = film;
            tile.title = film.title;
            tile.details = describe(film, names.get(film.app));
            tile.setName(film.title);
            tile.setContentDescription(tile.title + ", " + tile.details);
            tile.setProgress(film.next ? -1 : film.progress());
            tile.setOnClickListener(view -> open((Film) tile.subject));
            tile.setOnLongClickListener(view -> showFilmChoice(tile));
            if (tile.getPicture() == null || !Objects.equals(film.picture, tile.link)) {
                tile.link = film.picture;
                painters.execute(() -> loadPicture(tile, film.picture));
            }
            shown.add(tile);
        }
        if (shown.isEmpty() && films.hasFocus()) {
            mainApps.requestFocus();
        }
        films.show(shown);
        if (!films.hasFocus()) {
            films.toStart(); // otherwise a film that's new here would be out of sight
        }
        nothing.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        showFilmText();
        showBackdropSoon();
        forgetOldTiles();
    }

    private String describe(Film film, String app) {
        StringBuilder text = new StringBuilder(app);
        if (film.season != null && film.episode != null) {
            text.append(" · ").append(getString(R.string.season_and_episode, film.season, film.episode));
        }
        if (film.next) {
            text.append(" · ").append(getString(R.string.next_episode));
        } else if (film.progress() >= 0) {
            long minutes = film.minutesLeft();
            text.append(" · ").append(minutes < 60 ? getString(R.string.minutes_left, minutes)
                    : getString(R.string.hours_left, minutes / 60, minutes % 60));
        }
        return text.toString();
    }

    private void loadPicture(Tile tile, String link) {
        Bitmap picture = pictures.ofFilm(link, FILM_WIDTH, FILM_HEIGHT);
        show(() -> {
            if (picture != null && link.equals(tile.link)) { // and not yet the picture of another episode
                tile.setPicture(picture);
                if (tile == films.chosen()) {
                    filmInBackdrop = null;
                    showBackdropSoon();
                }
            }
        });
    }

    private void showMainApps(List<Apps.App> some) {
        if (moving == null) {
            mainApps.show(appTiles(some, false));
        }
    }

    private void showOtherApps(List<Apps.App> others) {
        List<Tile> all = appTiles(others, true);
        int lines = (all.size() + Apps.IN_MAIN_ROW - 1) / Apps.IN_MAIN_ROW;
        while (otherApps.getChildCount() < lines) {
            Row row = new Row(this).shape(Row.COLUMNS, 129.5f, 14, 56, 0.09f);
            otherApps.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    getResources().getDimensionPixelSize(R.dimen.app_height)));
            ((LinearLayout.LayoutParams) row.getLayoutParams()).bottomMargin =
                    getResources().getDimensionPixelSize(R.dimen.app_space);
            page.rows.add(row);
        }
        for (int i = 0; i < otherApps.getChildCount(); i++) {
            int start = Math.min(all.size(), i * Apps.IN_MAIN_ROW);
            Row row = (Row) otherApps.getChildAt(i);
            row.show(all.subList(start, Math.min(all.size(), start + Apps.IN_MAIN_ROW)));
            row.setVisibility(row.isEmpty() ? View.GONE : View.VISIBLE);
        }
        forgetOldTiles();
    }

    private List<Tile> appTiles(List<Apps.App> some, boolean named) {
        List<Tile> shown = new ArrayList<>();
        for (Apps.App app : some) {
            Tile tile = tile(app.key, false);
            tile.subject = app;
            tile.setName(app.name);
            tile.showNameBelow(named);
            tile.setContentDescription(app.name);
            if (tile.getPicture() != app.picture) {
                tile.setPicture(app.picture);
            }
            tile.setOnClickListener(view -> start(((Apps.App) tile.subject).open(), app.name));
            tile.setOnLongClickListener(view -> showAppChoice(tile, !named));
            shown.add(tile);
        }
        return shown;
    }

    private Tile tile(String key, boolean isFilm) {
        return tiles.computeIfAbsent(key, k -> new Tile(this, k, isFilm));
    }

    private void forgetOldTiles() {
        tiles.values().removeIf(tile -> tile.getParent() == null);
    }

    // The focus

    private Cell first() {
        return films.isEmpty() ? mainApps.isEmpty() ? null : mainApps.cells().get(0) : films.cells().get(0);
    }

    private void goToTop() {
        fromTheTop = true;
        if (first() != null) {
            first().requestFocus();
        }
        for (Row row : page.rows) {
            if (!row.hasFocus()) {
                row.toStart();
            }
        }
    }

    private void focusMoved(View now) {
        if (!(now.getParent() instanceof Row)) {
            return;
        }
        Row line = (Row) now.getParent();
        for (Row row : page.rows) {
            if (row == line) {
                row.choose((Cell) now);
            } else {
                row.rest();
            }
        }
        page.reveal(line);
        float strong = line == films ? 1 : 0.6f;
        title.animate().alpha(strong).setDuration(180);
        details.animate().alpha(strong).setDuration(180);
        otherApps.animate().alpha(line.getParent() == otherApps ? 1 : 0.62f).setDuration(180);
        if (line == films) {
            showFilmText();
            showBackdropSoon();
        }
    }

    private void showFilmText() {
        Tile film = (Tile) films.chosen();
        title.setText(film == null ? "" : film.title);
        details.setText(film == null ? "" : film.details);
    }

    private final Runnable showBackdrop = () -> {
        Tile tile = (Tile) films.chosen();
        if (tile == filmInBackdrop || tile != null && tile.subject != null && tile.getPicture() == null) {
            return; // it's there already, or it comes with the picture
        }
        filmInBackdrop = tile;
        Bitmap picture = tile == null ? null : tile.getPicture();
        painters.execute(() -> {
            Bitmap next = picture == null ? Pictures.quietBackdrop() : Pictures.asBackdrop(picture);
            show(() -> {
                if (tile == films.chosen()) {
                    backdrop.show(next);
                }
            });
        });
    };

    /** Not for every film that you only pass by. */
    private void showBackdropSoon() {
        handler.removeCallbacks(showBackdrop);
        handler.postDelayed(showBackdrop, 200);
    }

    // The buttons and the greeting

    private void addButtons() {
        inputs = new RoundButton(this, "inputs");
        inputs.show(R.drawable.inputs, R.string.inputs);
        network = new RoundButton(this, "network");
        network.show(R.drawable.no_network, R.string.network);
        network.setOnClickListener(view -> start(new Intent(Settings.ACTION_WIFI_SETTINGS), getString(R.string.network)));
        RoundButton all = new RoundButton(this, "settings");
        all.show(R.drawable.settings, R.string.settings);
        all.setOnClickListener(view -> start(new Intent(Settings.ACTION_SETTINGS), getString(R.string.settings)));
        Intent list = apps.inputs();
        inputs.setOnClickListener(view -> start(apps.inputs(), getString(R.string.inputs)));
        buttons.show(list == null ? Arrays.asList(network, all) : Arrays.asList(inputs, network, all));
    }

    private final ConnectivityManager.NetworkCallback networkChanged = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onCapabilitiesChanged(Network changed, NetworkCapabilities now) {
            showNetwork(now);
        }

        @Override
        public void onAvailable(Network available) {
            for (Cell film : films.cells()) {
                if (((Tile) film).getPicture() == null) { // it couldn't be loaded without a network
                    loadSoon();
                }
            }
        }

        @Override
        public void onLost(Network lost) {
            showNetwork(null);
        }
    };

    private void showNetwork(NetworkCapabilities now) {
        if (now == null) {
            network.show(R.drawable.no_network, R.string.no_network);
        } else if (now.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            network.show(R.drawable.cable, R.string.network);
        } else {
            network.show(R.drawable.wifi, R.string.wifi);
        }
    }

    private void greet() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        greeting.setText(hour >= 5 && hour < 12 ? R.string.good_morning
                : hour >= 12 && hour < 17 ? R.string.good_afternoon : R.string.good_evening);
    }

    // Opening things

    private void open(Film film) {
        Intent intent = Films.open(this, film);
        if (intent == null || !started(intent)) { // then at least its app
            start(getPackageManager().getLeanbackLaunchIntentForPackage(film.app), film.title);
        }
    }

    private void start(Intent intent, String name) {
        if (intent == null || !started(intent)) {
            Toast.makeText(this, getString(R.string.did_not_open, name), Toast.LENGTH_LONG).show();
        }
    }

    private boolean started(Intent intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException e) { // the app is gone, or it doesn't let others open this
            Log.w("NonstopHome", "Can't open it: " + e.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (!Films.allowed(this) && results.length > 0
                && !refused && !shouldShowRequestPermissionRationale(Films.PERMISSION)) {
            openAppInfo(getPackageName()); // Android didn't even ask, but it can be allowed there
        }
        load();
    }

    private void openAppInfo(String packageName) {
        start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                getString(R.string.app_info));
    }

    // The menu

    private boolean showFilmChoice(Tile tile) {
        Film film = (Film) tile.subject;
        openChoice(tile, film.title);
        choice.add(R.string.go_on, () -> {
            closeChoice();
            open(film);
        });
        choice.add(R.string.hide, () -> {
            closeChoice();
            hidden.edit().putLong(film.key(), film.seen).apply();
            load();
        });
        choice.takeFocus();
        return true;
    }

    private boolean showAppChoice(Tile tile, boolean inMainRow) {
        Apps.App app = (Apps.App) tile.subject;
        openChoice(tile, app.name);
        choice.add(R.string.open, () -> {
            closeChoice();
            start(app.open(), app.name);
        });
        if (inMainRow) {
            choice.add(R.string.move, () -> {
                closeChoice();
                startMoving(tile);
            });
        } else {
            choice.add(R.string.to_main_row, () -> {
                closeChoice();
                putInMainRow(tile);
            });
        }
        choice.add(R.string.app_info, () -> {
            closeChoice();
            openAppInfo(app.info.packageName);
        });
        choice.takeFocus();
        return true;
    }

    /** Some remotes have a menu button. It does the same as holding OK. */
    private void toggleChoice() {
        View focused = page.findFocus();
        if (choice != null) {
            closeChoice();
        } else if (focused instanceof Tile) {
            focused.performLongClick();
        }
    }

    private void openChoice(Tile tile, String name) {
        choice = new Choice(this, tile.getPicture(), name);
        choice.setTag(tile);
        page.addView(choice);
    }

    private void closeChoice() {
        if (choice != null) {
            View tile = (View) choice.getTag();
            Choice closing = choice;
            choice = null;
            if (tile.getParent() != null) {
                tile.requestFocus();
            } else {
                goToTop();
            }
            page.removeView(closing);
        }
    }

    private void putInMainRow(Tile tile) {
        List<String> keys = mainRowKeys();
        while (keys.size() >= Apps.IN_MAIN_ROW) {
            keys.remove(keys.size() - 1);
        }
        keys.add(tile.key);
        apps.saveMainRow(keys);
        load();
    }

    private List<String> mainRowKeys() {
        List<String> keys = new ArrayList<>();
        for (Cell cell : mainApps.cells()) {
            keys.add(cell.key);
        }
        return keys;
    }

    private void startMoving(Tile tile) {
        moving = tile;
        hint.setVisibility(View.VISIBLE);
    }

    private void stopMoving() {
        if (moving != null) {
            moving = null;
            hint.setVisibility(View.GONE);
            apps.saveMainRow(mainRowKeys());
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            fromTheTop = false;
        }
        boolean menu = event.getKeyCode() == KeyEvent.KEYCODE_MENU;
        if (menu && moving == null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                toggleChoice();
            }
            return true; // otherwise Android opens a menu of its own, which is empty and catches all keys
        }
        if (moving == null || event.isSystem() && !menu && event.getKeyCode() != KeyEvent.KEYCODE_BACK) {
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
                mainApps.move(moving, -1);
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT) {
                mainApps.move(moving, 1);
            } else if (event.getRepeatCount() == 0) {
                stopMoving();
            }
        }
        return true;
    }
}
