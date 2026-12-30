package app.nonstop.home;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A film or an episode that you've started in one of the apps, as this app describes it to the TV. */
final class Film {
    /** Older ones are left over from apps that nobody opens anymore, and they stay in the TV's list for years. */
    private static final long TOO_OLD = 60L * 24 * 60 * 60 * 1000;

    /** From here on, only the credits are left. In thousandths. */
    private static final int OVER = 950;

    private static final int MOST = 20;

    final String app; // its package name
    final String title;
    final String season; // null if there's none, like the next two
    final String episode;
    final String picture; // a link
    final String link; // opens it in its app
    final boolean next; // whether it's the episode after one that you've finished
    final long seen; // when you last watched it, in milliseconds since 1970
    final long at; // how far you've got, in milliseconds
    final long length; // 0 if the app doesn't say

    Film(String app, String title, String season, String episode, String picture, String link,
            boolean next, long seen, long at, long length) {
        this.app = app;
        this.title = title;
        this.season = season;
        this.episode = episode;
        this.picture = picture;
        this.link = link;
        this.next = next;
        this.seen = seen;
        this.at = at;
        this.length = length;
    }

    /** Tells it apart from the others, and stays the same while you go on watching. */
    String key() {
        return app + " " + title;
    }

    /** How much of it you've seen, in thousandths, or -1 if the app doesn't say. */
    int progress() {
        return length <= 0 || at < 0 ? -1 : (int) (Math.min(at, length) * 1000 / length);
    }

    /** At least one, because it isn't over yet. */
    long minutesLeft() {
        return Math.max(1, Math.round((length - at) / 60000.0));
    }

    /**
     * What the page shows: the newest first, and of a series only the newest episode.
     *
     * @param apps the package names of the apps that can be opened
     * @param hidden the keys of those that you've hidden, and when you had last watched them then
     */
    static List<Film> choose(List<Film> all, Set<String> apps, Map<String, Long> hidden, long now) {
        List<Film> newestFirst = new ArrayList<>(all);
        newestFirst.sort((a, b) -> Long.compare(b.seen, a.seen));
        List<Film> chosen = new ArrayList<>();
        Set<String> known = new HashSet<>();
        for (Film film : newestFirst) {
            Long hiddenAt = hidden.get(film.key());
            boolean fits = apps.contains(film.app)
                    && now - film.seen < TOO_OLD
                    && film.progress() < OVER
                    && (hiddenAt == null || film.seen > hiddenAt); // watched again since then
            if (known.add(film.key()) && fits && chosen.size() < MOST) {
                chosen.add(film);
            }
        }
        return chosen;
    }
}
