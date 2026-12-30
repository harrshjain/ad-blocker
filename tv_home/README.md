# Nonstop Home for Android TV

A home page for your TV that shows what you've been watching and your apps, without ads and suggestions. Like [Nonstop](../README.md), it's free and open source, and it runs on the TV itself, without an account or a server. You can use one without the other.

![Nonstop Home on the TV: the film "Spring" with 3 minutes left as a large picture, next to it three more films that somebody has started, below them six apps, and the time at the top left](../docs/nonstop-home.jpg)

- **Continue watching** has the films and episodes that you've started, from all your apps in one row. One press opens them in their app again.
- **Your apps** are below that. The first row has room for the six that you use most.
- **At the top** are the time, the HDMI inputs, the network and the settings.

## Before you start

**What you need**

- An Android TV or Google TV with Android 10 or newer. Nonstop Home isn't made for Fire TV, Samsung or LG TVs.
- A Windows, Mac or Linux computer in the same network as the TV. You only need it for the setup.

**What you should know**

- It can only show what your apps tell the TV. On the TV it was made for, JioHotstar, Prime Video and Sony LIV do that. Netflix, ZEE5 and SmartTube don't, so you have to open those yourself.
- Google's home page stays on the TV. It's only switched off, and you can [go back](#go-back) at any time.
- Something else may depend on Google's page. On a Chromecast with Google TV, for example, [the YouTube button on the remote stops working without it](https://gitlab.com/flauncher/flauncher/-/blob/master/README.md#known-issues). The microphone button hasn't been tested.
- Nonstop Home is new. So far it's the home page of one real TV, a Sony with Android 10. It also ran on simulated devices with Android 10 and 14, but with test apps instead of the real ones. If it behaves differently on your TV, please [report it](#report-a-problem).

## Set it up

### 1. Connect the computer to the TV

1. Download [nonstop-home.apk](https://github.com/harrshjain/ad-blocker/releases/download/home-v1.0/nonstop-home.apk).
2. If you haven't installed Nonstop, you need `adb` first, Google's tool for connecting to Android devices. [Here's how to get it](../README.md#1-get-the-computer-ready).
3. [Connect the computer to the TV](../README.md#2-connect-the-computer-to-the-tv).

### 2. Install it

```sh
cd ~/Downloads
adb install -r nonstop-home.apk
```

### 3. Try it

1. On the TV, open **Nonstop Home**. If you don't see it with your apps, go to **Settings > Apps > See all apps > Nonstop Home > Open**.
2. Choose **Press OK to see your films and shows here**. Android asks whether Nonstop Home may read the TV listings. That's the list in which your apps write down what you've started. Choose **Allow**.
3. Look around. Nothing else has changed yet: the Home button still opens the old page.

### 4. Make it your home page

> [!IMPORTANT]
> Only do this if step 3 went well. Without a home page that works, the screen stays black when you press Home. If that happens, [switch the old page on again](#go-back).

1. Ask the TV for the name of its home page:

   ```sh
   adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
   ```

   The name is in the last line, up to the slash. Write it down, because you need it to go back.

2. Switch that page off. If the name is `com.google.android.tvlauncher`, you have an Android TV:

   ```sh
   adb shell pm disable-user --user 0 com.google.android.tvlauncher
   ```

   If it's `com.google.android.apps.tv.launcherx`, you have a Google TV. Run both lines, because the second app would switch the page on again. If you get a long error with **Unknown package** for it, your TV doesn't have that app, and that's fine.

   ```sh
   adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx
   adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
   ```

   With any other name, use the first command with that name at its end. Nobody has tried that yet.

3. Press **Home** on the remote, and Nonstop Home opens. If the TV asks which app to use, choose **Nonstop Home** and **Always**.
4. Wait 10 seconds before you restart the TV or unplug it. Android takes a moment to save this.

Once you're sure that you want to keep the page, turn **USB debugging** off again in the developer options.

### Without a computer

You can install Nonstop Home with only the TV and open it like any other app. The Home button keeps opening the old page then.

1. Install **Downloader by AFTVnews** from the Play Store and open it.
2. Enter `github.com/harrshjain/ad-blocker/releases/download/home-v1.0/nonstop-home.apk`. When Android asks, allow Downloader to install unknown apps.
3. Go on with [step 3](#3-try-it).

## How to use it

| Button | What it does |
|---|---|
| **OK** | Opens the film or the app. |
| **OK**, held down, or **Menu** | Shows what else you can do: hide a film, move an app, put another app in the first row, or open its page in the settings. |
| **Down** | Leads to all your other apps. |
| **Home** | Brings you back to the top of the page, from any app. |

In **Continue watching**, the film that you watched last comes first, and a series is usually only there once, with the latest episode. What you've finished disappears, and so does what you haven't watched for 60 days. If you hide a film, it comes back when you watch it again.

## Update it

Download the new version from the [releases](https://github.com/harrshjain/ad-blocker/releases), [connect the computer to the TV](../README.md#2-connect-the-computer-to-the-tv) and run `adb install -r nonstop-home.apk` again. Your apps stay in their order.

## Go back

1. Switch the old page on again, with one of these:
   - **With the computer:** [connect it to the TV](../README.md#2-connect-the-computer-to-the-tv) and run this, with the name that you wrote down. On a Google TV, do it for both names.

     ```sh
     adb shell pm enable --user 0 com.google.android.tvlauncher
     ```

   - **With the remote:** open **Settings > Apps > See all apps**. The old page is near the end of the list, with the other apps that are switched off. On an Android TV, it's called **Android TV Home**, and on a Google TV **Google TV**. Open it and choose **Enable**.
2. Press **Home**. The old page is back.
3. If you don't need Nonstop Home anymore, uninstall it under **Settings > Apps > See all apps > Nonstop Home**. Do this last: without any home page, the screen stays black when you press Home.

## If something doesn't work

| What you see | What helps |
|---|---|
| `adb` reports an error | The [table for Nonstop](../README.md#if-something-doesnt-work) explains the most likely ones. |
| The Home button still opens another page | Do [step 4](#4-make-it-your-home-page) again. The first command shows which page the TV uses now. After an update of the TV, the old one may be on again. |
| The TV refuses to switch its page off | Then it can't be replaced. You can still open Nonstop Home like any other app. |
| The screen is black after you press Home | The old page is off, and Nonstop Home is gone or doesn't start. [Switch the old page on again](#go-back). If you can't get to the settings with the remote, use the computer. |
| There's nothing to continue | Start a film or an episode in one of your apps, and press Home. If it doesn't show up, that app doesn't tell the TV what you watch. |
| A film has no picture | The pictures come from the internet, so check the network at the top right. Some apps don't give one. |

### Report a problem

[Open an issue](https://github.com/harrshjain/ad-blocker/issues/new) with your TV's model and its Android version. If the page crashed or a film didn't open, the TV's log helps. Turn USB debugging on again, connect, and run this right after it happened:

```sh
adb logcat -d -s NonstopHome AndroidRuntime > nonstop-home.txt
```

Have a look at the file before you attach it. It can also have the errors of other apps.

## What Nonstop Home can see

- **What you've started watching:** the titles, how far you've got, and the links to the pictures. It reads this from the TV's list, shows it on the page and sends it to no one.
- **Which apps are on the TV**, because it shows them.
- **The internet**, but only to load the pictures of your films. The links to them come from your apps. There is no server behind Nonstop Home.

You can check all of this in the [source code](src/app/nonstop/home). [DEVELOPMENT.md](../DEVELOPMENT.md#nonstop-home) explains how it works and how to build it.

## License

[MIT](../LICENSE): you may use, change and share it for free. The app also contains the fonts Outfit and Figtree, which have the [SIL Open Font License 1.1](LICENSE-fonts.txt).

Nonstop Home isn't connected to Google or to the makers of the apps that it shows.

The films in the picture are open films by the [Blender Foundation](https://studio.blender.org/films/): [Spring](https://commons.wikimedia.org/wiki/File:Blender_Open_Movie_-_Spring_%282019%29.png) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)), [Cosmos Laundromat](https://commons.wikimedia.org/wiki/File:CosmosLaundromatYouTubeThumbnail.jpg), [Big Buck Bunny](https://commons.wikimedia.org/wiki/File:Big.Buck.Bunny.-.Opening.Screen.png), [Sintel](https://commons.wikimedia.org/wiki/File:Durian_-_Sintel-wallpaper-sintel.jpg) (by David Revoy) and [Tears of Steel](https://commons.wikimedia.org/wiki/File:Blendertof3.jpg) ([CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)). Their pictures are cropped here.
