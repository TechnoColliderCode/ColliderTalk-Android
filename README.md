# ColliderTalk for Android

An Android version of ColliderTalk, the TeamTalk 5 client.

It uses the BearWare TeamTalk 5 SDK for Android (Java).

## Main screen (GalCoy / WhatsApp style)

Black background with green accents, a "ColliderTalk" title bar on top, and a 3-button bottom bar.

- **Direct Messages** (left): TTCom users seen by online monitors. Tap a user to open a chat and send a direct message through the monitor.
- **Server List** (middle): the default page.
  - Header: "Saved Servers" and a green "+ Add New Server" button.
  - Server cards: dark card with a thin green border. Each card shows the server
    name, the host, and `Channel: /...`.
  - **Connect** button: full-width green button with a Wi-Fi icon.
  - **Edit** button: dark gray button with a pencil icon. It opens the server
    form filled with the saved values.
  - **Delete** button: red button with a trash icon. It asks before deleting.
  - Saved servers are kept on the device.
- **Settings** (right): all Windows Settings pages, including Monitor (TTCom monitors) and Media Bot (Parekoy music bot).

The selected bottom button has a rounded green-tinted pill behind its icon and
bold white text, like WhatsApp.

### Add / Edit Server dialog

Two tabs, same as before:

- "Join Using TT Link": paste `tt://host:port/channel` or `teamtalk://...`.
- "Join By Adding Server Information": Name, Host, TCP Port, UDP Port, Username,
  Password, Channel.

When editing, the dialog opens on the manual tab with the saved values.

## Server screen (same parts as the Windows app)

The server screen still uses the ColliderTalk dark theme from Windows:

- Header: lightning icon, server name, `host:port`, "Chat" toggle, red "Leave".
- Channel list with users under each channel. Tap a channel to join it.
- Voice tiles: round avatar, name, status (Online / Speaking / Muted), status
  message, Away/Question mode. Green border = talking, red = muted.
- Chat panel: shown by the "Chat" toggle, with channel messages and input box.
- Bottom control bar: round Mic button (red when off, green when on) and Deafen
  button (mutes all sound and stops the mic).

## Monitor and Media Bot

- **Settings > Monitor**: add a TTCom monitor from a saved server or by hand.
  Start/Stop Monitoring, Auto-Login on Start, event switches, and the activity
  log. Monitors log in with client name "ColliderTalk Monitor". Direct Messages
  on the home screen uses the users seen by running monitors.
- **Settings > Media Bot**: add the Parekoy music bot for a saved server. The
  bot engine comes from the Parekoy Android open-source project
  (https://github.com/Walter0506/PareKoy-Music-Bot-android-source). It uses
  yt-dlp and ffmpeg (youtubedl-android) to play songs from YouTube and links
  into the TeamTalk channel. Type commands in the bot's channel or in private
  chat: `p <song>`, `q`, `n`, `s`, `b`, `v <0-100>`, `help`.

## Voice Effects

The voice control bar has a Voice Effects button between Share Screen and Raise
Hand. Tap it to pick an effect: Normal, Echo & Reverb, Deep Voice, Chipmunk, Robot,
Walkie Talkie, Megaphone, Monster, Alien, Underwater, Chorus, Telephone, Ghost,
Whisper, Harmony, Vibrato, Flanger, Old Tape, 8 Bit, Titan, Cyber Droid,
Crystal Fairy, Dark Choir, Space Comms and Glitch.

When an effect is on, ColliderTalk captures the microphone itself, runs the effect
and sends the audio to the TeamTalk library with its custom audio input call. The
Normal setting uses the normal TeamTalk microphone path.

## Top icon bar

The top icon bar on the server screen scrolls left and right. Five icons fit on
the screen at a time:

- First screen: Chat, Channels, People, Private Messages, Files.
- Scroll to see: Media, Streaming, Server Management.

Tapping an icon opens its page and scrolls the icon bar quickly to that icon.
The new page also slides in fast, and its list starts at the top.

## Viewing cameras

Other users' cameras show live on the **People** page. When a user in your
channel turns on the camera, a live camera tile appears at the top of People.
Tap the tile to open the video in a big window with a **Close** button.

You can also watch a camera from these places:

- The **People** tile shows **Camera on**. Tap the user to watch the camera.
- The **Media** icon shows a Camera row. Tap **Watch camera**.
- In user properties, tap **Watch camera** when the user has the camera on.

Your own camera also shows in the live camera strip on **People** when it is on.
Tap your tile to see your camera preview. Your user tile shows **Camera on**.
The app now stops the camera if the server does not accept the video stream.

The video closes by itself when the connection is lost.

## Direct message notifications

When another user sends you a private message, the app shows a system
notification with the sender name and the message. Tap the notification to
open that conversation. The notification goes away when you open the chat.
Android 13 and newer asks for notification permission on first start.

## Server Management

The last icon on the server screen is **Server Management**. It has the same
server tools as TeamTalk Plus:

- **Server Information**: view the server name, message of the day and max users.
  Users with the server properties right can change and save them.
- **User Accounts**: list, add, edit and delete user accounts. This shows for
  server admins only.
- **Server Banned Users**: view bans and remove a ban. This shows for users with
  the ban right only.

## Password privacy

Passwords are never shown as text, the same as Windows ColliderTalk. Server,
monitor, media bot, channel and user account password boxes always hide the
password.

## Screen reader support (TalkBack)

ColliderTalk works with TalkBack and other Android screen readers:

- Every button, tab and icon has a spoken label. Icon-only buttons (Mic, Deafen,
  Camera, Share Screen, Voice Effects, Raise Hand) also speak their on/off state.
- Decorative icons and duplicate labels are hidden from the screen reader.
- Status text and new chat messages are read out when they change.
- All input boxes in the server form have spoken hints (server name, host, ports,
  username, password, channel).
- Server cards, chat rows, voice tiles, settings rows and selectors are read as
  one item, and selected tabs are marked as selected.
- Server Management buttons, user account rows and ban rows are read as one item.

## Transfer from TeamTalk

If the TeamTalk app is on the phone, ColliderTalk asks if you want to move your
servers over. ColliderTalk cannot read the private data of another app, so the
TeamTalk app must export its server list first:

1. Open TeamTalk, then open the Server List.
2. Tap the menu (3 dots) and tap **Export server list**. TeamTalk saves
   `tt5servers.tt` in Downloads.
3. In ColliderTalk, tap **Choose file** (or **Settings > Transfer from TeamTalk**)
   and pick `tt5servers.tt`. The servers are added to **Saved Servers**.

## Not in this build yet

- Record button; encryption (TLS) UI for the main server screen;
  desktop view; DJ mode and Premium features of Parekoy.

## Monitor and your own login

Many TeamTalk servers allow only one login per username. If a monitor uses the
same server and the same username as you, the server logs off one of them.
ColliderTalk now pauses that monitor while you are connected and starts it again
when you leave. For both to stay online at the same time, give the monitor its
own TeamTalk account (or a guest login with empty username and password), or ask
the server owner to turn on **User can log in multiple times**.

## Shared transport library

The independent TeamTalk transport (Rust), the JNI bridge and the native speech
DSP are in this repo under `native/`. The reusable Android library module and a
small preview harness are in `ports/android`. See
[ports/android/README.md](ports/android/README.md). The app in `app/` still uses
the BearWare TeamTalk 5 Java SDK.

## Build the APK (free, in GitHub Actions)

Each push to GitHub builds a debug APK. No Play Store account is needed.

1. Push this repo to GitHub.
2. Open the repo on GitHub. Click **Actions**.
3. Click the latest **Build APK** run.
4. Download the artifact **ColliderTalk-debug-apk**. Unzip it to get `app-debug.apk`.

The workflow builds the TeamTalk SDK for Android from TeamTalk 5 source at commit
`0c052d3e` (with Android camera capture). The first run takes about one hour. Later
runs reuse the cached SDK files. The SDK files are not stored in this repo.

### Optional: TeamTalk SDK license

The SDK runs in 30-day trial mode without a license. To use your license:

1. In the GitHub repo, go to **Settings -> Secrets and variables -> Actions**.
2. Add two repository secrets:
   - `TEAMTALK_REG_NAME`
   - `TEAMTALK_REG_KEY`
3. Run the workflow again.

The values are the same `TEAMTALK_REG_NAME` and `TEAMTALK_REG_KEY` from the
ColliderTalk Python `backend/config.py`. Do not commit them to the repo.

## Install in an Android emulator

1. Start your Android emulator (x86_64 image, Android 8.1 or newer).
2. Drag `app-debug.apk` onto the emulator window, or run:

   ```
   adb install app-debug.apk
   ```

3. Open **ColliderTalk** in the emulator.
4. Tap **+ Add New Server**, paste a TT link or enter the server details, then **Save**.
5. Tap **Connect** on the server card.
6. Tap the Mic button to allow the microphone and start sending voice.

An emulator is for testing only. It is not under Family Link, so the APK installs
there. To install on a real phone, a parent must approve the app in Family Link.

## Local build (optional)

Needs JDK 17 and the Android SDK (platform 35, build-tools 35.0.0).

1. Put the TeamTalk SDK files in place:
   - `app/libs/TeamTalk5.jar`
   - `app/src/main/jniLibs/arm64-v8a/libTeamTalk5-jni.so`
   - `app/src/main/jniLibs/x86_64/libTeamTalk5-jni.so`
2. Add `sdk.dir=/path/to/android-sdk` to `local.properties`.
3. Run `./gradlew assembleDebug`.

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Credits

TeamTalk 5 SDK (c) BearWare.dk. Use of the SDK follows the BearWare TeamTalk 5
SDK License Agreement.

The Media Bot uses the Parekoy music bot source code by Walter0506
(https://github.com/Walter0506/PareKoy-Music-Bot-android-source, GPL-3.0) and
the youtubedl-android library by junkfood02.
