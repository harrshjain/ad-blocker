# Fast Ads for Android TV

Watch Prime Video, JioHotstar and YouTube on your TV without sitting through the ads. Fast Ads is free and open source. It runs on the TV itself, so there is no subscription, no account and no server.

| App | What happens to the ads | What you install |
|---|---|---|
| Prime Video | They are left out, before the movie and during it. | Fast Ads, the app from this page |
| JioHotstar | They run at 16x speed, without sound and picture. A break of 70 seconds was over in 10. | Fast Ads |
| YouTube | There are none. | [SmartTube](https://github.com/yuliskov/SmartTube), a free app from another project |

![Fast Ads on the TV, with one switch for JioHotstar and one for Prime Video](docs/fast-ads.png)

## Before you start

**What you need**

- An Android TV or Google TV with Android 10 or newer. Fast Ads isn't made for Fire TV, Samsung or LG TVs.
- A Windows, Mac or Linux computer in the same network as the TV. You only need it for the setup.

**What you should know**

> [!WARNING]
> JioHotstar may lock your account for about a day. [This happened to people who blocked its ads.](https://github.com/uBlockOrigin/uAssets/issues/35246) Fast Ads lets every ad play to its end, only faster. That should be less of a risk, but only JioHotstar knows what it checks. If you don't want to risk it, use Fast Ads for Prime Video only.

- Fast Ads is new. So far it has been used on one real TV, a Sony with Android 10, Prime Video 6.24.15 and JioHotstar 26.12.07.0. It also ran on a simulated Google TV with Android 14, but with test players instead of the two apps. If it behaves differently on your TV, please [report it](#report-a-problem).
- Amazon and JioHotstar can change their apps at any time. Then Fast Ads may stop working until there is an update.
- Fast Ads isn't connected to Amazon, JioHotstar or Google. Skipping ads may be against their terms of use, so you use it at your own risk.

## Set it up

### 1. Get the computer ready

1. Download [fast-ads.apk](https://github.com/harrshjain/ad-blocker/releases/latest/download/fast-ads.apk).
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

### 3. Install Fast Ads

```sh
cd ~/Downloads
adb install -r fast-ads.apk
adb shell cmd notification allow_listener app.fastads/.AdService
```

The last line gives Fast Ads notification access. Android asks for that before an app may see and control what other apps play. Fast Ads doesn't read your notifications.

### 4. Turn it on

1. On the TV, open **Fast Ads**. If you don't see it with your apps, go to **Settings > Apps > See all apps > Fast Ads > Open**.
2. **Speed up ads in JioHotstar** is already on. Turn it off if you don't want to risk your account (see the warning above).
3. Turn on **Leave out ads in Prime Video**. You only see this switch if Prime Video is installed. Android asks whether Fast Ads may set up a VPN connection. Choose **OK**. There is no VPN server behind it: [this is what it does](#what-fast-ads-can-see).
4. Close Prime Video completely once: **Settings > Apps > See all apps > Prime Video > Force stop**. If it was already open, its old connections would go around Fast Ads.
5. Turn **USB debugging** off again in the developer options.

That's it. Fast Ads works in the background from now on, also after the TV restarts.

### 5. YouTube

Install [SmartTube](https://github.com/yuliskov/SmartTube#installation) and use it instead of the YouTube app. Its page explains how. Only download it from there: its developer warns that copies from other sites may contain malware.

### Without a computer

You can try the setup with only the TV:

1. Install **Downloader by AFTVnews** from the Play Store and open it.
2. Enter `github.com/harrshjain/ad-blocker/releases/latest/download/fast-ads.apk`. When Android asks, allow Downloader to install unknown apps.
3. Open **Fast Ads**, choose **Open settings** and turn on **Fast Ads** in the list. If your TV can't open that page, look for **Settings > Apps > Special app access > Notification access**.
4. Go on with [step 4](#4-turn-it-on).

In India and some other countries, Google Play Protect may refuse the installation, because it [blocks apps from a browser that ask for notification access](https://developers.google.com/android/play-protect/warning-dev-guidance). Then use a computer.

## What to expect

**Prime Video**

- Movies start without an ad and play on past the breaks. A clip of about 5 seconds may still come first.
- When you come back to a movie, it may start up to three minutes earlier than where you stopped.
- Android allows only one VPN app at a time. While Fast Ads is on for Prime Video, others such as Tailscale or NordVPN have to be off on the TV.

**JioHotstar**

- At a break, the picture freezes for a few seconds. Then you see the end of the last ad without sound, and the movie goes on where it stopped.
- If JioHotstar doesn't allow the 16x anymore, for example after an update, Fast Ads mutes the ads and plays them at up to 8x.

## If something doesn't work

| What you see | What helps |
|---|---|
| `adb connect` fails | Check that the TV is on, in the same network, and that USB debugging is on. For newer TVs, see **Wireless debugging** in [step 2](#2-connect-the-computer-to-the-tv). |
| `adb devices` says `unauthorized` | Look at the TV and allow your computer. Then connect again. |
| `INSTALL_FAILED_OLDER_SDK` | The TV has Android 9 or older. Fast Ads needs Android 10. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The TV has a self-built version of Fast Ads. Run `adb uninstall app.fastads`, then install again. |
| Fast Ads says it needs notification access | Run the last line of [step 3](#3-install-fast-ads) again. Some TVs with Android 10 and very little memory don't give this access to any app. Fast Ads can't work on them. |
| Prime Video shows ads | [Update Fast Ads](#update-or-remove-it) first. Prime Video changed how it gets its ads at the end of December 2026, and version 3.3 can't stop them anymore. Then open Fast Ads and check its switch. It goes off when another VPN app takes over, and it can go off if the TV loses power soon after the setup. If it's on, close Prime Video completely, as in [step 4](#4-turn-it-on). If you still see ads, please [report it](#report-a-problem). Your TV may ask for its ads a little differently. |
| A Prime Video movie doesn't start | Try again. After three failed starts in a row, Fast Ads lets the ads through. If it only works with the switch off, please [report it](#report-a-problem). |
| After an ad in JioHotstar, the movie runs too fast or has no sound | Press **Back** on the remote and open the movie again. |
| JioHotstar reports unusual activity | Turn off **Speed up ads in JioHotstar**, and wait a day. |
| Another VPN app starts with the TV and takes over | Run `adb shell settings put secure always_on_vpn_app app.fastads` and restart the TV from its settings. `adb shell settings delete secure always_on_vpn_app` undoes that. Until then, no other VPN app can connect, and the TV doesn't say why. |

### Report a problem

[Open an issue](https://github.com/harrshjain/ad-blocker/issues/new) with your TV's model, its Android version, and the version of Prime Video or JioHotstar. The app's log helps a lot. Turn USB debugging on again, connect, and run:

```sh
adb shell setprop log.tag.FastAds DEBUG
```

Then play the movie until the problem shows up, and save the log right after that:

```sh
adb logcat -d -s FastAds > fast-ads.txt
```

The log has times, positions, sizes and the names of Prime Video's servers. It has no titles and nothing about your account.

## Update or remove it

**Update:** download the [new version](https://github.com/harrshjain/ad-blocker/releases/latest/download/fast-ads.apk), turn **USB debugging** on again, [connect](#2-connect-the-computer-to-the-tv) and run `adb install -r fast-ads.apk`. Your settings stay. Then close Prime Video completely, as in [step 4](#4-turn-it-on). To hear about new versions, choose **Watch > Custom > Releases** at the top of this page.

**Remove:** on the TV, open **Settings > Apps > See all apps > Fast Ads** and choose **Uninstall**.

## What Fast Ads can see

Fast Ads asks for two strong permissions, so here is what it does with them. It has no server and sends nothing about you to anyone.

- **Notification access** lets it follow and control the players of JioHotstar and Prime Video. It ignores the notifications themselves.
- **The VPN permission** lets it stand between Prime Video and the servers that hand out the ads. Before each break, Prime Video asks for a list of ads. Fast Ads recognizes the list by its size and ends the connection before Prime Video has all of it, and Prime Video plays on. These connections are encrypted, so Fast Ads can't read them. It only sees which servers Prime Video uses and how large each request and its answer is. The movies themselves and all other apps don't pass through it.

You can check all of this in the [source code](tv_app/src/app/fastads). [DEVELOPMENT.md](DEVELOPMENT.md) explains how it works, how to build and test it, and what else is in this repository.

## License

[MIT](LICENSE): you may use, change and share it for free. The app also contains Google's media3, AndroidX and Guava libraries, which have the [Apache License 2.0](tv_app/LICENSE-libraries.txt).
