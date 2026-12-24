# Integrating the independent transport into the app

The independent transport library lives in this repository:

- `native/collider_transport`, `native/android_bridge`, `native/audio_processing`: native sources.
- `ports/android/transport`: Gradle library module that builds them into an AAR with `arm64-v8a` and `x86_64` libraries.

The app in `app/` still uses the BearWare TeamTalk 5 Java SDK. The library is a separate module until the call sites are migrated.

## Add the library to the app build

The root `build.gradle` must declare the library plugin with the same Android Gradle plugin version:

```groovy
id 'com.android.library' version '8.7.3' apply false
```

In `settings.gradle`, add the module without changing the `:app` namespace or application ID:

```groovy
include ':colliderTransport'
project(':colliderTransport').projectDir = file('ports/android/transport')
```

The module reads `native/` from the repository root, so keep the folder layout as it is. In `app/build.gradle`, add the dependency while migrating the existing SDK call sites:

```groovy
implementation project(':colliderTransport')
```

Install the NDK, Rust targets, `cargo-ndk`, CMake, Ninja, Perl, GNU Make and Python as described in the [build guide](README.md). In CI, provision these tools. Run `gradle -p ports/android :transport:assembleDebug` to build the library alone and run `python ports/android/check_aar.py` against the resulting AAR. The module keeps the Java JNI class through shrinking and does not require a TeamTalk SDK key.

## Migrate the app incrementally

The app has a saved-server home screen, channel and people views, call service, monitor and media bot. Keep those screens, semantics, theme, settings, permissions and navigation. The preview in `ports/android/preview` is a development harness. It can provide code examples for a serialized transport worker, audio device permission and focus, channel voice rights, UTF-8 message fragmentation, and separate message histories.

| Current Android code | Shared integration work |
| --- | --- |
| `ServerActivity.java` and `CallService.java` | Replace direct SDK connection, event and command calls through a session adapter. Use the native request API for connect, login, join, moderation and channel operations, and the existing Android audio/foreground service for device lifecycle. Preserve the call notification and explicit mute/deafen. |
| `MonitorManager.java` | Use an independent session per monitor, serialized requests and polling, existing monitor privacy settings and notification UI. |
| `com/parekoy/bot/ParekoyBot.java` and `MediaBotService.java` | Migrate bot account and channel operations, media PCM input and transfer requests to the shared transport with the existing bot settings and Android media providers. |
| `ServerStore.java`, `AddServerDialog.java`, `TTLink.java`, `SettingsUi.java` | Retain saved profiles, server entry forms, and link import. Add the independent WebLogin identity exchange and Keystore-backed optional remembered token before removing the SDK login path. |

The ABI contract and command details are documented in the [transport README](../../native/collider_transport/README.md). `native/android_bridge/src/main/java/org/collidertalk/transport/TransportSession.java` is the Java boundary. See `preview/src/main/java` for Android-side audio and session integration examples. Each native session must have one serialized worker, with all callbacks marshalled onto the UI thread and no blocking calls during TalkBack navigation.

Build the shared library as a separate milestone, then migrate the app against the independent API. Only remove `TeamTalk5.jar`, the vendor JNI libraries, the SDK download/registration build steps and the legacy API wrappers once the new implementation covers their existing callers. Keep a release gate until SDK-free APK verification, dependency licensing, real TalkBack navigation, foreground/background voice, file transfers, WebLogin, moderation and media interoperability pass. The native AAR does not contain a UI or replicate the original Java SDK classes.
