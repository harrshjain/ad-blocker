# Development

How Nonstop and Nonstop Home work, how to build and test them, and what else is in this repository. If you only want to use them, their READMEs are all you need: [Nonstop](README.md), [Nonstop Home](tv_home/README.md).

- `tv_app` is Nonstop, the app for the TV. Until version 3.6, it was called Fast Ads, and its package still is `app.fastads`. Android only takes it for an update if that stays the same.
- `tv_home` is [Nonstop Home](#nonstop-home), a home page for the TV. It's a separate app.
- `tv_test.py` and `tv_helper` check whether an app lets ads be sped up or skipped from outside. That decides which apps Nonstop could support next.
- `dns_blocker.py` and `rules.txt` stop apps from reaching ad servers, for all your devices and from a computer that is always on. Nonstop doesn't need them.

## Build Nonstop

You need a JDK (17 or newer) and the Android SDK with platform 34 and build tools 34.0.0.

```sh
ANDROID_HOME=/path/to/android/sdk ./tv_app/build.sh
adb install -r tv_app/nonstop.apk
```

The first build downloads the libraries and the build tool in `tv_app/libs.txt` (about 23 MB). It also creates `tv_app/signing.ks`, the key that your app is signed with. A TV only accepts an update with the same key. So keep that file, and before you install your own build over the one from the releases, run `adb uninstall app.fastads`.

`tv_app/build.sh` first tests the app without a TV. Among other things, it plays thousands of ad breaks against a simulated Hotstar, and stops if a movie would be disturbed for long.

The apps are listed in `App.java`, with their switches and texts. The rest of the app goes through that list.

To see what the app does on the TV, run `adb logcat -s Nonstop`. For all the details, run `adb shell setprop log.tag.Nonstop DEBUG` first. That lasts until the TV restarts.

## How it works

### JioHotstar

The app doesn't change the Hotstar app. It connects to its player, Google's media3, and switches the ads' sound and picture off. With nothing left to decode, the player can run them at any speed. This is in `AdRunner.java`.

- Every ad still plays to its end, only much sooner. The last 1.5 seconds of a break run normally, so the movie has time to load. On a Sony TV from 2019, two breaks with 70 seconds of ads took 10 and 5.5.
- Meanwhile the picture stands still, so a small note says that the ads are being skipped (`Note.java`).
- If the TV reacts late, the movie can start at high speed for a moment. Then the app jumps back to where it stopped. On the Sony, it was once 0.7 seconds ahead.
- If Hotstar refuses the connection, for example after an update, the app mutes the ads and plays them at up to 8x with Android's media controls. On the Sony that is about 5x: a break of 80 seconds took 19. This is in `AdLogic.java`.
- If a movie ever races after an ad, the app notices, mostly within 10 seconds, and puts it back. If it can't, it pauses the movie and shows a message.

### Prime Video

Before a movie and shortly before every break, Prime Video asks one of Amazon's servers for a list of ads. If it can't get one, it plays on without them. Nonstop recognizes the lists by their size and stops them. Everything else gets through, because Prime Video needs the same server to start a movie and to remember where you stopped.

The app uses Android's VPN feature for this, without a VPN server. It only gets the name lookups of the apps that are turned on, and Prime Video's encrypted connections to those servers. `Gate.java` and `Relay.java` pass them on, and `PrimeLogic.java` decides what gets through:

- If there is a break in the middle of a movie, its list wasn't recognized. Then Nonstop cuts Prime Video off from these servers completely while a movie runs, until the TV restarts. The movie itself comes from others. That removes the breaks as well, but then Prime Video can't remember where you stopped.
- If three movies in a row don't start, Nonstop lets the next one have its ads, in case Prime Video can't start without them anymore.

How it recognizes a list depends on the connection. These are the sizes with Prime Video 6.24.15 on the Sony:

- **HTTP/2**, since the end of December 2026: the request has 683 to 727 bytes, or 863 to 873 if it's the first one on a connection. Others can have a similar size, so the answer decides. Without ads it had up to 753 bytes, with ads at least 3,838. When it gets longer than 2,000 bytes, Nonstop ends the connection. Many requests share such a connection, so one that may be for a list travels alone: it waits until the others have their answers, and the next ones wait for its own.
- **HTTP/1.1**, a few days earlier: the request had 1,173 to 1,179 bytes, and the closest others 1,104 and 1,224. Nonstop refuses everything from 1,140 to 1,212 bytes, so the server never gets it.

If a TV still shows ads, these sizes are the first thing to look at. With the log set to `DEBUG`, `connection 14 192.0.2.18 sends 705` and then `connection 14 192.0.2.18 gets 4995` is a list with ads. The limits are at the end of `Relay.java`, without the 5 bytes in front of each request.

What this did on the Sony:

- On December 30, 2026, versions 4.0 and 4.1 each left out the ads before a movie and in a break. Prime Video asked seven times and twice for the first lists, and twice and three times for the one of the break. Both movies ran on without a stop.
- On December 29, version 3.6 left out the ads before three episodes and in a break. Prime Video asked three times for each first list and twice for the one of the break, and then played on.
- On December 25, version 3.2 did the same over HTTP/1.1. The movie started after 7 seconds instead of 18 to 27, and it continued where it had stopped, give or take three minutes. An earlier version that always cut Prime Video off completely left out the breaks in two more movies, but then one of them started from the beginning again.
- Still open: whether the next episode starts by itself.

What doesn't work:

- **Blocking the ads themselves:** Prime Video first tries a backup server, and if that one is blocked too, the movie stops with an error after about 45 seconds.
- **Blocking `ters-….aiv-delivery.net`:** these servers only get reports about the ads that were played.
- **Letting a lookup fail:** Prime Video then finds the address in another way, and goes around Nonstop for all its servers until it's closed completely.

### Sony LIV and ZEE5

Both use Google's library for ads in videos (IMA). For each video, it asks `pubads.g.doubleclick.net` for all the ads, also the ones for later breaks. Nonstop answers this one lookup with "there is no such name" (`Gate.java`), and the library tells the app that it has no ads. Every other lookup gets its normal answer.

- **ZEE5's live channels in HD** come from the same server of Google, with the ads already in them. If that fails, ZEE5 plays the channel from its own servers, without these ads.
- **Sony LIV's live sport** has its ads from Amazon's MediaTailor. They come as a part of the match, from the same server, so no lookup can keep them away.
- **An app that is already open** remembers the server's address for a while, and gets the ads for the next video without a lookup. Seen with Sony LIV. That's why Nonstop asks you to close the app once after you've turned it on.
- **Which app it was**, Android doesn't say. But both look up a server of their own right before, at most 2 seconds earlier in all tests, so the cards can count.

What this did with Sony LIV 6.29.13 and ZEE5 5.93.1 on a simulated device with Android 10, on December 30, 2026, without an account:

- Two shows in Sony LIV started without an ad and had no breaks up to minute 56. Without Nonstop, they had an ad first and a break of 2 minutes.
- A film in ZEE5 started without the ad of 20 seconds, and had no break in 20 minutes. Without Nonstop, one had 4 ads. A live channel started after 2 to 4 seconds, without ads.

On the Sony TV, with the same versions of both apps and Nonstop 4.1, three videos in Sony LIV and two in ZEE5 played without a stop, most of them also after a jump of several minutes. ZEE5's library gave up within 0.1 seconds after Nonstop's answer ("FAILED_TO_REQUEST_ADS").

Others report that both apps hang if this server is blocked. That happened once with Sony LIV, after jumping ahead extremely fast, because one of its lookups never returned. It didn't happen again in 186 more jumps, with and without Nonstop.

### The screen

- The line at the top is the logo and a time line in one (`LineView.java`). It runs on without a gap while the ads are gone in all apps, and is broken from the middle on if that's only true for half of them. `MainActivity.java` decides that from the switches and from the trouble that `Gate` has last seen, such as another VPN app.
- The cards for JioHotstar and Prime Video count breaks, not ads. If Prime Video doesn't get a list, it asks again, so lists that follow within 15 seconds belong to the same break. For Hotstar, the saved time is how long the ads are minus how long they took. The cards for Sony LIV and ZEE5 count videos, because these apps ask for the ads of all breaks at once.
- On a TV, the setup opens Android's settings for apps and shows the way from there. If an app opens the page for notification access directly, the remote is stuck there, at least on the simulated Google TV with Android 14.
- All sizes are for 960 x 540 dp, because every TV has that.

## Nonstop Home

This is a separate app, `app.nonstop.home`. It needs no libraries, and the same tools as Nonstop:

```sh
ANDROID_HOME=/path/to/android/sdk ./tv_home/build.sh
adb install -r tv_home/nonstop-home.apk
```

`tv_home/build.sh` first tests which films the page would show. It signs the app with the same key as Nonstop, `tv_app/signing.ks`, and creates that key if it isn't there. Before you install your own build over the one from the releases, [switch the old home page on again](tv_home/README.md#go-back) and run `adb uninstall app.nonstop.home`.

### How the page works

- **The films** come from the TV's own list, in which the apps write down what you've started ("watch next"). With the permission `READ_TV_LISTINGS`, an app may read it, but Android refuses any filter, so `Films.java` reads all of it. `Film.java` decides what's shown: at most 20 films and episodes from the last 60 days that aren't finished or hidden. On the Sony, the list still had entries from apps that nobody had opened for years.
- **The links to the films** come from other apps, too. So each one may only open the app that it belongs to, and it can't pass on what Nonstop Home is allowed to read. If a link doesn't work, the page opens the app itself.
- **The background** is the film's picture, far out of focus. `Pictures.java` computes it at 240 x 135, and Android enlarges it.
- **If the page crashed at every start**, the TV wouldn't have a home page anymore. So it counts the starts that break off within 10 seconds, and after two in a row, it leaves the films out. When you come back after 10 minutes, it tries them again.
- **There are two entrances:** `HomeActivity` for the Home button and `PreviewActivity` for the list of apps. If Android opens a home page like any other app, it stays one. The Home button would then only bring it up behind the app that you're using.

On the Sony, the page opened in 0.9 to 1.0 seconds on December 30, 2026, and took 82 to 92 MB of memory.

### Traps in Android

- **Internet:** if an app only asks for `INTERNET` in an update, it stays offline on Android 10 until the TV restarts.
- **Pictures:** if `ImageDecoder` scales and crops a picture at once, a part of it stays empty on Android 10.
- **The menu button:** when it's pressed for the second time, Android 10 opens a menu of its own for the app. It's empty, so you don't see it, but it catches all other buttons. Nonstop Home uses this button for its own menu, and Nonstop tells Android that it has none (`Page.java` in `tv_app`).
- **The focus:** Android's listener for it (`OnGlobalFocusChangeListener`) is silent until the page is on the screen. The first film gets the focus before that, so `Page.java` in `tv_home` finds out in another way.

## DNS blocker

This stops the apps on all your devices from reaching ad servers. It needs a computer that is always on. It doesn't remove Prime Video's ads (see [above](#prime-video)).

The names for Prime Video in `rules.txt` come from [another project's tests](https://github.com/atish23/android-tv-adblock). On the Sony, blocking them wasn't enough. The blocker itself hasn't been used with a TV yet.

**Don't use it for JioHotstar.** Its ads could be blocked this way, but [paying users report](https://github.com/uBlockOrigin/uAssets/issues/35246) that Hotstar then locks their account for about a day ("Unusual activity", error NM-1001_429). That's why `rules.txt` lets Hotstar's ads through.

```sh
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/python dns_blocker.py
```

This runs on your own computer only, so you can try it safely. In another terminal, look up an ad server. The answer should be `0.0.0.0`, which means blocked:

```sh
dig @127.0.0.1 -p 5399 +short vod-dash-pv.amazon.fastly-edge.com
```

The names to block for each app are in `rules.txt`. Everything else comes from [AdGuard's public list](https://github.com/AdguardTeam/AdGuardSDNSFilter), downloaded at every start.

### Use it on the TV

Run it on a device that is always on. If that device is off or asleep, the TV can't load anything.

1. Install Tailscale on the device and on the TV.
2. On the device, run `sudo tailscale set --accept-dns=false`, so it doesn't use itself for lookups.
3. Start the blocker for the whole network:
   ```sh
   sudo .venv/bin/python dns_blocker.py --listen 0.0.0.0 --port 53
   ```
4. In the Tailscale admin console, open **DNS**, choose **Add nameserver**, then **Custom**, and enter the device's Tailscale address. Turn on **Override DNS servers**. This affects every device on your Tailscale network.
5. On the TV, open Tailscale, select your avatar, then **App split tunneling**, and tick JioHotstar. Then none of its lookups are filtered.

Tailscale is a VPN app, so it can't run on the TV together with Nonstop, unless only JioHotstar is turned on there.

If Prime Video stops playing, start the blocker with `--lists` and nothing after it. Then it only uses `rules.txt`, without AdGuard's list.

It only answers private networks and Tailscale. Each lookup is printed as `ok` or `BLOCKED`, which helps to find the server behind an ad that got through.

## TV test

You need `adb` on your computer and debugging turned on in the TV's developer options (see [steps 1 and 2 of the setup](README.md#1-get-the-computer-ready)), and Python 3.

Turn JioHotstar off in Nonstop before testing it, because both change its speed. Then play a movie or show and run:

```sh
python3 tv_test.py TV_ADDRESS movie
```

The first time, the TV asks whether to allow your computer. Tick **Always allow** and confirm. Then run it again as soon as an ad starts:

```sh
python3 tv_test.py TV_ADDRESS ad
```

It uses Android's media controls, not the direct connection that Nonstop has to Hotstar. It asks the app for 8x speed for up to 3 seconds, then goes back to normal and times the picture to make sure. If the app refuses during an ad, it also tries to jump 10 seconds ahead. The result is printed, and the details are added to `tv-results.jsonl` on your computer.

If the picture ever keeps racing, press **Back** on the remote and open the video again.

Nothing is installed on the TV. A small helper is copied there, gets notification access so it can see playback controls, and is removed after each test. Its source is `tv_helper/TvTest.java`.

Turn debugging off again when you're done.

### Results so far

| App | Speed-up during ads | How to spot an ad |
|---|---|---|
| JioHotstar 26.12.07.0, Android 10 | Accepts 8x. Each new ad starts at normal speed again, so the request has to be repeated. | The app stops allowing "seek" |
| Prime Video 6.24.15, Android 10 | None. During an ad, it ignores every request for another speed or position. | It says it's playing, but at speed 0 |

Go back to normal speed before a Hotstar ad ends. If the ad ends while it's sped up, a Dolby movie that plays on the TV's own speakers keeps racing after it, even though Hotstar reports normal speed. Only the positions it reports show the real speed. The comment at the top of `tv_app/src/app/fastads/AdLogic.java` explains why and what helps.
