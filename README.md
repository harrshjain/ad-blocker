<p align="center"><img src="docs/banner.svg" width="480" alt="Nonstop"></p>

# Nonstop for Android TV

Watch Prime Video, JioHotstar, Sony LIV, ZEE5 and YouTube on your TV without sitting through the ads. Nonstop is free and open source. It runs on the TV itself, so there is no subscription, no account and no server.

Until version 3.6, it was called Fast Ads. If you have that, [update it](#update-or-remove-it), and your settings stay.

| App | What happens to the ads | What you install |
|---|---|---|
| Prime Video | They are left out, before the movie and during it. | Nonstop, the app from this page |
| JioHotstar | They run at 16x speed, without sound and picture. Breaks of 70 seconds were over in 6 to 10. | Nonstop |
| Sony LIV | They are left out, before a video and during it. Only the ones in live sport stay. | Nonstop |
| ZEE5 | They are left out, also on live channels. | Nonstop |
| YouTube | There are none. | [SmartTube](https://github.com/yuliskov/SmartTube), a free app from another project |

![Nonstop on the TV: one unbroken line across the screen, and a switch each for JioHotstar, Prime Video, Sony LIV and ZEE5](docs/nonstop.png)

The line at the top shows how it goes: it runs on without a gap while the ads are gone, and breaks where they get through.

There's a second app here, too: [**Nonstop Home**](tv_home/README.md), a home page for the TV without ads and suggestions. It shows what you've been watching in your apps, so that you can go on with one press. You can use one app without the other.

## Before you start

**What you need**

- An Android TV or Google TV with Android 10 or newer. Nonstop isn't made for Fire TV, Samsung or LG TVs.
- A Windows, Mac or Linux computer in the same network as the TV. You only need it for the setup.

**What you should know**

> [!WARNING]
> JioHotstar may lock your account for about a day. [This happened to people who blocked its ads.](https://github.com/uBlockOrigin/uAssets/issues/35246) Nonstop lets every ad play to its end, only faster. That should be less of a risk, but only JioHotstar knows what it checks. If you don't want to risk it, turn JioHotstar off in Nonstop.

- Nonstop is new. So far it has been used on one real TV, a Sony with Android 10, Prime Video 6.24.15, JioHotstar 26.12.07.0, Sony LIV 6.29.13 and ZEE5 5.93.1. It also ran on simulated devices with Android 10 and 14, but mostly with test players instead of the real apps. If it behaves differently on your TV, please [report it](#report-a-problem).
- The makers of these apps can change them at any time. Then Nonstop may stop working until there is an update.
- Nonstop isn't connected to the makers of these apps or to Google. Skipping ads may be against their terms of use, so you use it at your own risk.

## Set it up

### 1. Get the computer ready

1. Download [nonstop.apk](https://github.com/harrshjain/ad-blocker/releases/latest/download/nonstop.apk).
2. Open a terminal (on Windows, PowerShell) and install `adb`, Google's tool for connecting to Android devices:

   | Computer | Command |
   |---|---|
   | Windows | `winget install Google.PlatformTools` |
   | Mac, with [Homebrew](https://brew.sh) | `brew install --cask android-platform-tools` |
   | Ubuntu, Debian | `sudo apt install adb` |

   You can also [download it from Google](https://developer.android.com/tools/releases/platform-tools).
3. Close the terminal and open a new one, so that it finds `adb`.

### 2. Connect the computer to the TV

On the TV:

1. Open **Settings > System > About**. On older TVs, it's **Settings > Device Preferences > About**.
2. Open **Status** and write down the **IP address**, for example `192.168.1.50`. Go back.
3. Move down to **Android TV OS build** (on older TVs, **Build**) and press OK on it seven times. The TV tells you that you are now a developer.
4. Go back once, open **Developer options** and turn on **USB debugging**. You don't need a USB cable.

On the computer, with your TV's address:

```sh
adb connect 192.168.1.50:5555
```

The TV asks whether to allow USB debugging. Tick **Always allow from this computer** and choose **Allow**. To check the connection, run `adb devices`. Your TV should be in the list, with the word `device` next to it.

<details>
<summary>The connection fails, and the TV's developer options have <b>Wireless debugging</b></summary>

Some newer TVs want you to pair the computer first. Turn on **Wireless debugging**, open it and choose **Pair device with pairing code**. The TV shows a code and an address. Use that address here, and type in the code when you're asked for it:

```sh
adb pair 192.168.1.50:37123
```

Then connect with the address next to **IP address & Port** on the **Wireless debugging** page. Its last number is different:

```sh
adb connect 192.168.1.50:41234
```

</details>

### 3. Install Nonstop

```sh
cd ~/Downloads
adb install -r nonstop.apk
adb shell cmd notification allow_listener app.fastads/.AdService
```

The last line gives Nonstop notification access. Android asks for that before an app may see and control what other apps play. Nonstop doesn't read your notifications. `app.fastads` comes from its old name. That has to stay: with a new one, Android would take Nonstop for a different app instead of an update.

### 4. Turn it on

1. On the TV, open **Nonstop**. If you don't see it with your apps, go to **Settings > Apps > See all apps > Nonstop > Open**.
2. **JioHotstar** is already on. Turn it off if you don't want to risk your account (see the warning above).
3. Turn on **Prime Video**, **Sony LIV** and **ZEE5**. You only see an app here if it's installed. The first time, Android asks whether Nonstop may set up a VPN connection. Choose **OK**. There is no VPN server behind it: [this is what it does](#what-nonstop-can-see).
4. After each of them, Nonstop may ask you to close the app once. Choose **Open its page**, then **Force stop**, and go back. An app that was already open could still get its ads around Nonstop.
5. Turn **USB debugging** off again in the developer options.

That's it. Nonstop works in the background from now on, also after the TV restarts.

### 5. YouTube

Install [SmartTube](https://github.com/yuliskov/SmartTube#installation) and use it instead of the YouTube app. Its page explains how. Only download it from there: its developer warns that copies from other sites may contain malware.

### Without a computer

You can try the setup with only the TV:

1. Install **Downloader by AFTVnews** from the Play Store and open it.
2. Enter `github.com/harrshjain/ad-blocker/releases/latest/download/nonstop.apk`. When Android asks, allow Downloader to install unknown apps.
3. Open **Nonstop** and choose **Open settings**. There, go to **Special app access > Notification access** and turn on **Nonstop**. Then it comes back by itself.
4. Go on with [step 4](#4-turn-it-on).

In India and some other countries, Google Play Protect may refuse the installation, because it [blocks apps from a browser that ask for notification access](https://developers.google.com/android/play-protect/warning-dev-guidance). Then use a computer.

## What to expect

**Prime Video**

- Movies start without an ad and play on past the breaks. A clip of about 5 seconds may still come first.
- When you come back to a movie, it may start up to three minutes earlier than where you stopped.

**JioHotstar**

- At a break, the picture freezes for a few seconds, and a small note says **Skipping the ads**. Then you see the end of the last ad without sound, and the movie goes on where it stopped.
- If JioHotstar doesn't allow the 16x anymore, for example after an update, Nonstop mutes the ads and plays them at up to 8x.

**Sony LIV and ZEE5**

- Videos start right away and play on past the breaks. Live channels in ZEE5 do, too.
- The breaks in Sony LIV's live sport stay. The ads there come as a part of the match, from the same server.
- What a TV channel shows between its programs stays as well, and so do logos inside the picture and ZEE5's own tips when you pause.

**Other VPN apps**

- Android allows only one VPN app at a time. While Nonstop is on for Prime Video, Sony LIV or ZEE5, others such as Tailscale or NordVPN have to be off on the TV. If one takes over, Nonstop says so, and one press on an app brings all of them back.

## If something doesn't work

| What you see | What helps |
|---|---|
| `adb connect` fails | Check that the TV is on, in the same network, and that USB debugging is on. For newer TVs, see **Wireless debugging** in [step 2](#2-connect-the-computer-to-the-tv). |
| `adb devices` says `unauthorized` | Look at the TV and allow your computer. Then connect again. |
| `INSTALL_FAILED_OLDER_SDK` | The TV has Android 9 or older. Nonstop needs Android 10. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The TV has a self-built version of Nonstop or Fast Ads. Run `adb uninstall app.fastads`, then install again. |
| Nonstop asks you to let it see what's playing | Choose **Open settings** and give it notification access, or run the last line of [step 3](#3-install-nonstop) again. Some TVs with Android 10 and very little memory don't give this access to any app. Nonstop can't work on them. |
| Prime Video, Sony LIV or ZEE5 shows ads | Open Nonstop. It says so if another VPN app has taken over, if the TV needs a restart, or if Android wants your OK again. If all looks well there, close the app completely: under **Help**, there is a button for each one. A few ads [always stay](#what-to-expect). Then [look for a new version](#update-or-remove-it). Prime Video changed how it gets its ads at the end of December 2026, and versions before 3.6 can't stop them anymore. If you still see ads, please [report it](#report-a-problem). Your TV may ask for its ads a little differently. |
| A video doesn't start | Try again. In Prime Video, Nonstop lets the ads through after three failed starts in a row. If an app only works while it's turned off in Nonstop, please [report it](#report-a-problem). |
| After an ad in JioHotstar, the movie runs too fast or has no sound | Press **Back** on the remote and open the movie again. |
| JioHotstar reports unusual activity | Turn off **JioHotstar** in Nonstop, and wait a day. |
| Another VPN app starts with the TV and takes over | Run `adb shell settings put secure always_on_vpn_app app.fastads` and restart the TV from its settings. `adb shell settings delete secure always_on_vpn_app` undoes that. Until then, no other VPN app can connect, and the TV doesn't say why. |

### Report a problem

[Open an issue](https://github.com/harrshjain/ad-blocker/issues/new) with your TV's model, its Android version, and the name and version of the app that has the problem. Nonstop's log helps a lot. Turn USB debugging on again, connect, and run:

```sh
adb shell setprop log.tag.Nonstop DEBUG
```

Then play the movie until the problem shows up, and save the log right after that:

```sh
adb logcat -d -s Nonstop > nonstop.txt
```

The log has times, positions, sizes and the names of servers. It has no titles and nothing about your account.

## Update or remove it

**Update:** download the [new version](https://github.com/harrshjain/ad-blocker/releases/latest/download/nonstop.apk), turn **USB debugging** on again, [connect](#2-connect-the-computer-to-the-tv) and run `adb install -r nonstop.apk`. Your settings stay, also when you come from Fast Ads. Then restart the TV once, so that no app is still open that could get around Nonstop. To hear about new versions, choose **Watch > Custom > Releases** at the top of this page.

**Remove:** on the TV, open **Settings > Apps > See all apps > Nonstop** and choose **Uninstall**.

## What Nonstop can see

Nonstop asks for two strong permissions, so here is what it does with them. It has no server and sends nothing about you to anyone.

- **Notification access** lets it follow and control the players of JioHotstar and Prime Video. It ignores the notifications themselves.
- **The VPN permission** lets it stand between Prime Video, Sony LIV and ZEE5 and the servers that hand out the ads. For that, Android sends it the name of every server that these apps look for.
  - Sony LIV and ZEE5 ask a server of Google for the ads of each video. Nonstop answers that there is no such server, and they play on.
  - Prime Video asks its own servers for a list of ads before each break. Nonstop recognizes the list by its size and ends the connection before Prime Video has all of it, and Prime Video plays on. These connections are encrypted, so Nonstop can't read them. It only sees how large each request and its answer is.

  The videos themselves and all other apps don't pass through it.

You can check all of this in the [source code](tv_app/src/app/fastads). [DEVELOPMENT.md](DEVELOPMENT.md) explains how it works, how to build and test it, and what else is in this repository.

## License

[MIT](LICENSE): you may use, change and share it for free. The app also contains Google's media3, AndroidX and Guava libraries, which have the Apache License 2.0, and the fonts Outfit and Figtree, which have the SIL Open Font License 1.1. [Both licenses are here.](tv_app/LICENSE-libraries.txt)
