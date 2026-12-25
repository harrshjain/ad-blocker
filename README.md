# ad-blocker

Fewer ads in JioHotstar, Prime Video and YouTube on an Android TV.

This is an early version with three parts:

- `tv_app` is an Android TV app, Fast Ads. It runs the ads in JioHotstar at 16x speed, without sound and picture. In Prime Video, it leaves out the ads.
- `dns_blocker.py` stops apps from reaching ad servers, for all your devices and from a computer that is always on.
- `tv_test.py` checks whether an app lets ads be sped up or skipped from outside. That decides which apps Fast Ads could support next.

For YouTube, use [SmartTube](https://github.com/yuliskov/SmartTube) instead of the YouTube app. YouTube sends ads from the same servers as its videos, so DNS can't block them.

## Fast Ads

You need Android 10 or newer on the TV, and `adb` on your computer (see [TV test](#tv-test)). To build the app and install it:

```sh
ANDROID_HOME=/path/to/android/sdk ./tv_app/build.sh
adb connect TV_ADDRESS
adb install -r tv_app/fast-ads.apk
adb shell cmd notification allow_listener app.fastads/.AdService
```

The first build downloads the libraries and the build tool in `tv_app/libs.txt` (about 23 MB). The last line gives the app notification access. Android asks for that before an app may see and control what another app plays. Fast Ads ignores the notifications themselves.

If you update from version 2.0 or older, restart the TV once. Until then, Android 10 doesn't let the app use the network, which it needs for Prime Video.

It works in the background, also after the TV restarts. Open Fast Ads on the TV to turn it on or off for each app.

`tv_app/build.sh` first tests the app without a TV. Among other things, it plays thousands of ad breaks against a simulated Hotstar, and stops if a movie would be disturbed for long. To see what the app does on the TV, run `adb logcat -s FastAds`. For all the details, run `adb shell setprop log.tag.FastAds DEBUG` first.

### JioHotstar

What to expect:

- The picture freezes for a few seconds, then you see the end of the last ad without sound, and the movie goes on where it stopped. On a Sony TV from 2019, a break with 70 seconds of ads took 10.
- The app doesn't change the Hotstar app. It connects to its player, Google's media3, and switches the ads' sound and picture off. With nothing left to decode, the player can run them at any speed.
- Every ad still plays to its end, only much sooner. Hotstar may notice that. Some people who blocked its ads had [their account locked](https://github.com/uBlockOrigin/uAssets/issues/35246) for about a day. If you get an SMS about unusual activity, turn Fast Ads off.
- If Hotstar refuses the connection, for example after an update, the app mutes the ads and plays them at up to 8x with Android's media controls. On the Sony that is about 5x: a break of 80 seconds took 19.
- If a movie ever races after an ad, the app notices, mostly within 10 seconds, and puts it back. If it can't, it pauses the movie and shows a message. Then press **Back** on the remote and open the video again.

### Prime Video

This is off at first. Open Fast Ads on the TV, turn on **Leave out ads in Prime Video**, and choose **OK** when Android asks about a VPN connection.

Before a movie and shortly before every break, Prime Video asks one of Amazon's servers for a list of ads. If it gets no answer, it plays on without them. Fast Ads recognizes these requests by their size and refuses them. Everything else gets through, because Prime Video needs the same server to start a movie and to remember where you stopped.

What to expect:

- If the size of these requests changes one day, ads will play again. When Fast Ads notices a break in the middle of a movie, it cuts Prime Video off from these servers completely while a movie runs, until the TV restarts. The movie itself comes from others. That removes the breaks as well, but then Prime Video can't remember where you stopped.
- If three movies in a row don't start, Fast Ads lets the next one have its ads, in case Prime Video can't start without them anymore.
- Fast Ads uses Android's VPN feature, but no VPN server. It only sees Prime Video's name lookups, and its encrypted connections to those servers. It can't read them, only see how large each request is. No other app is affected.
- Android allows only one VPN app at a time, so Tailscale and others have to be off on the TV. If another one takes over, the switch goes off and you see a message.

On a Sony TV with Android 10 and Prime Video 6.24.15, this left out the ad before a movie and a break in the middle on December 25, 2026. The movie started after 7 seconds instead of 18 to 27. It continued where it had stopped, give or take three minutes. An earlier version that always cut Prime Video off completely left out the breaks in two more movies, but then one of them started from the beginning again. Still open: whether the next episode starts by itself.

Some VPN apps switch themselves on when the TV starts. To keep Fast Ads in charge, make it the TV's fixed VPN app and restart the TV:

```sh
adb shell settings put secure always_on_vpn_app app.fastads
adb reboot
```

To undo that, run `adb shell settings delete secure always_on_vpn_app` and restart the TV again.

Blocking the ads themselves doesn't work. Prime Video first tries a backup server, and if that one is blocked too, the movie stops with an error after about 45 seconds.

## DNS blocker

This stops the apps on all your devices from reaching ad servers. It needs a computer that is always on. It doesn't remove Prime Video's ads (see [Prime Video](#prime-video)).

The names for Prime Video in `rules.txt` come from [another project's tests](https://github.com/atish23/android-tv-adblock). On our TV, blocking them wasn't enough. The blocker itself hasn't been used with the TV yet.

**Don't use it for JioHotstar.** Its ads could be blocked this way, but [paying users report](https://github.com/uBlockOrigin/uAssets/issues/35246) that Hotstar then locks their account for about a day ("Unusual activity", error NM-1001_429). That's why `rules.txt` lets Hotstar's ads through. Fast Ads lets every ad play to its end, which should be less of a risk, but nobody outside Hotstar knows exactly what it checks.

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

If Prime Video stops playing, start the blocker with `--lists` and nothing after it. Then it only uses `rules.txt`, without AdGuard's list.

It only answers private networks and Tailscale. Each lookup is printed as `ok` or `BLOCKED`, which helps to find the server behind an ad that got through.

## TV test

You need `adb` on your computer (on a Mac: `brew install --cask android-platform-tools`) and Python 3. On the TV, turn on ADB or USB debugging in the developer options.

Turn Fast Ads off before testing Hotstar, because both change its speed. Then play a movie or show and run:

```sh
python3 tv_test.py TV_ADDRESS movie
```

The first time, the TV asks whether to allow your computer. Tick **Always allow** and confirm. Then run it again as soon as an ad starts:

```sh
python3 tv_test.py TV_ADDRESS ad
```

It uses Android's media controls, not the direct connection that Fast Ads has to Hotstar. It asks the app for 8x speed for up to 3 seconds, then goes back to normal and times the picture to make sure. If the app refuses during an ad, it also tries to jump 10 seconds ahead. The result is printed, and the details are added to `tv-results.jsonl` on your computer.

If the picture ever keeps racing, press **Back** on the remote and open the video again.

Nothing is installed on the TV. A small helper is copied there, gets notification access so it can see playback controls, and is removed after each test. Its source is `tv_helper/TvTest.java`.

Turn debugging off again when you're done.

### Results so far

| App | Speed-up during ads | How to spot an ad |
|---|---|---|
| JioHotstar 26.12.07.0, Android 10 | Accepts 8x. Each new ad starts at normal speed again, so the request has to be repeated. | The app stops allowing "seek" |
| Prime Video 6.24.15, Android 10 | None. During an ad, it ignores every request for another speed or position. | It says it's playing, but at speed 0 |

Go back to normal speed before a Hotstar ad ends. If the ad ends while it's sped up, a Dolby movie that plays on the TV's own speakers keeps racing after it, even though Hotstar reports normal speed. Only the positions it reports show the real speed. The comment at the top of `tv_app/src/app/fastads/AdLogic.java` explains why and what helps.
