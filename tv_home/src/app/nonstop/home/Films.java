package app.nonstop.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.media.tv.TvContract.WatchNextPrograms;
import android.net.Uri;
import android.util.Log;

import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

/** The TV's own list, in which the apps write down what you've started watching. */
final class Films {
    static final String PERMISSION = "android.permission.READ_TV_LISTINGS";
    static final Uri LIST = WatchNextPrograms.CONTENT_URI;

    private static final String[] COLUMNS = {
            WatchNextPrograms.COLUMN_PACKAGE_NAME,
            WatchNextPrograms.COLUMN_TYPE,
            WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            WatchNextPrograms.COLUMN_BROWSABLE,
            WatchNextPrograms.COLUMN_TITLE,
            WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
            WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
            WatchNextPrograms.COLUMN_POSTER_ART_URI,
            WatchNextPrograms.COLUMN_THUMBNAIL_URI,
            WatchNextPrograms.COLUMN_INTENT_URI,
            WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            WatchNextPrograms.COLUMN_DURATION_MILLIS,
    };

    private Films() {
    }

    static boolean allowed(Context context) {
        return context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    /** All films and episodes in the list that somebody has started, or that come next in a series. */
    static List<Film> read(Context context) {
        List<Film> films = new ArrayList<>();
        // The TV refuses a selection from apps that aren't a part of it, so this reads everything.
        try (Cursor row = context.getContentResolver().query(LIST, COLUMNS, null, null, null)) {
            while (row != null && row.moveToNext()) {
                Film film = film(row);
                if (film != null) {
                    films.add(film);
                }
            }
        } catch (RuntimeException e) { // no such list on this TV
            Log.w("NonstopHome", "Can't read what you've been watching", e);
        }
        return films;
    }

    /** What's in this row of the list, or null if it's something else. */
    private static Film film(Cursor row) {
        try {
            int type = row.getInt(1);
            boolean isFilm = type == WatchNextPrograms.TYPE_MOVIE || type == WatchNextPrograms.TYPE_TV_SERIES
                    || type == WatchNextPrograms.TYPE_TV_SEASON || type == WatchNextPrograms.TYPE_TV_EPISODE;
            int reason = row.getInt(2);
            boolean next = reason == WatchNextPrograms.WATCH_NEXT_TYPE_NEXT;
            boolean started = next || reason == WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE;
            boolean removed = !row.isNull(3) && row.getInt(3) == 0;
            String app = text(row, 0);
            String title = text(row, 4);
            String link = text(row, 9);
            if (!isFilm || !started || removed || app == null || title == null || link == null) {
                return null;
            }
            String picture = text(row, 7);
            return new Film(app, title, text(row, 5), text(row, 6), picture != null ? picture : text(row, 8),
                    link, next, row.getLong(10), row.getLong(11), row.getLong(12));
        } catch (RuntimeException e) { // the app has written something into it that Android can't read
            return null;
        }
    }

    private static String text(Cursor row, int column) {
        String text = row.getString(column);
        text = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * What opens a film, or null if its link doesn't work.
     *
     * <p>The links come from other apps, so each one may only open the app that it belongs to, and it may
     * not pass on what this app is allowed to read.
     */
    static Intent open(Context context, Film film) {
        try {
            Intent intent = Intent.parseUri(film.link, Intent.URI_INTENT_SCHEME);
            intent.setSelector(null);
            ComponentName component = intent.getComponent();
            if (component != null && !component.getPackageName().equals(film.app)) {
                intent.setComponent(null);
            }
            intent.setPackage(film.app);
            intent.removeFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            ResolveInfo found = context.getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            return found != null && found.activityInfo.exported ? intent : null;
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }
}
