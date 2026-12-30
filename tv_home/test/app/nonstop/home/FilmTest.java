package app.nonstop.home;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Checks which films the page shows, with a list like the one on a real TV. */
public final class FilmTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long MINUTE = 60_000;
    private static final long DAY = 24 * 60 * MINUTE;
    private static final Set<String> APPS = Set.of("hotstar", "prime", "liv", "old");

    private static int failures;

    public static void main(String[] args) {
        check("the newest comes first, whatever the order in the list",
                "B A C", film("hotstar", "A", 2 * DAY, 30, 100), film("prime", "B", MINUTE, 30, 100), film("liv", "C", 9 * DAY, 30, 100));
        check("leftovers of an app that nobody opens anymore are left out",
                "A", film("hotstar", "A", DAY, 30, 100), film("old", "B", 700 * DAY, 30, 100), film("old", "C", 20817 * DAY, 1, 100));
        check("almost two months are fine", "A", film("hotstar", "A", 59 * DAY, 30, 100));
        check("when only the credits are left, it's over",
                "B", film("hotstar", "A", DAY, 119, 125), film("hotstar", "B", 2 * DAY, 115, 125));
        check("a series appears once, with its newest episode",
                "A2", episode("prime", "A", 1, 3 * DAY), episode("prime", "A", 2, DAY));
        check("and not with an older one after the newest is over",
                "", film("prime", "A", DAY, 99, 100), film("prime", "A", 2 * DAY, 30, 100));
        check("the same title in another app is another film",
                "A A", film("prime", "A", DAY, 30, 100), film("hotstar", "A", 2 * DAY, 30, 100));
        check("without its app, it can't be opened",
                "B", film("gone", "A", DAY, 30, 100), film("prime", "B", DAY, 30, 100));
        check("an episode that hasn't started yet has no length sometimes",
                "A", film("hotstar", "A", DAY, 0, 0));
        check("a clock that was wrong doesn't matter", "A B", film("hotstar", "A", -DAY, 30, 100), film("prime", "B", DAY, 30, 100));

        Film hidden = film("prime", "A", 3 * DAY, 30, 100);
        Map<String, Long> hide = Map.of(hidden.key(), hidden.seen);
        same("a hidden film stays away", "", titles(Film.choose(List.of(hidden), APPS, hide, NOW)));
        same("until it's watched again", "A", titles(Film.choose(List.of(film("prime", "A", DAY, 40, 100)), APPS, hide, NOW)));

        List<Film> many = new ArrayList<>();
        for (int i = 0; i < 111; i++) {
            many.add(film("prime", "F" + i, i * MINUTE, 30, 100));
        }
        Collections.shuffle(many, new java.util.Random(5));
        List<Film> chosen = Film.choose(many, APPS, Map.of(), NOW);
        same("20 are enough", "20 F0 F19", chosen.size() + " " + chosen.get(0).title + " " + chosen.get(19).title);

        same("progress", "570", "" + film("hotstar", "A", 0, 57, 100).progress());
        same("no length, no progress", "-1", "" + film("hotstar", "A", 0, 57, 0).progress());
        same("a position after the end", "1000", "" + film("hotstar", "A", 0, 130, 100).progress());
        same("a position before the start", "-1", "" + film("hotstar", "A", 0, -1, 100).progress());
        same("minutes left", "67", "" + film("hotstar", "A", 0, 91, 158).minutesLeft());
        same("never zero minutes left", "1", "" + film("hotstar", "A", 0, 100, 100).minutesLeft());

        if (failures > 0) {
            System.out.println(failures + " failed");
            System.exit(1);
        }
        System.out.println("The right films are shown.");
    }

    private static Film film(String app, String title, long ago, long at, long length) {
        return new Film(app, title, null, null, null, "x:", false, NOW - ago, at * MINUTE, length * MINUTE);
    }

    private static Film episode(String app, String title, int episode, long ago) {
        return new Film(app, title, "1", "" + episode, null, "x:", true, NOW - ago, 0, 0);
    }

    private static void check(String what, String expected, Film... list) {
        same(what, expected, titles(Film.choose(List.of(list), APPS, Map.of(), NOW)));
    }

    private static String titles(List<Film> films) {
        StringBuilder text = new StringBuilder();
        for (Film film : films) {
            text.append(' ').append(film.title).append(film.episode == null ? "" : film.episode);
        }
        return text.toString().trim();
    }

    private static void same(String what, String expected, String got) {
        if (!expected.equals(got)) {
            failures++;
            System.out.println("FAILED: " + what + ": expected \"" + expected + "\", got \"" + got + "\"");
        }
    }
}
