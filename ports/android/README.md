# Independent transport library and preview

This repository is [ColliderTalk for Android](https://github.com/TechnoColliderCode/ColliderTalk-Android). Besides the app in `app/`, it contains the shared independent TeamTalk transport, voice codecs, JNI API and native speech DSP:

| Path | Content |
| --- | --- |
| `native/collider_transport` | Rust TeamTalk protocol, file transfer, TLS, Opus/Speex and UDP media transport. Versioned C ABI. |
| `native/android_bridge` | JNI adapter and the `TransportSession` Java class for the C ABI. |
| `native/audio_processing` | Native speech DSP (SpeexDSP). |
| `ports/android/transport` | Reusable Android Gradle library that packages the native code as an AAR. |
| `ports/android/preview` | Small integration test harness. Its application ID is for development builds only. |

The library does not link the TeamTalk SDK and does not need a TeamTalk SDK key.

## Build the library

Install Android Studio or the Android command-line SDK, JDK 17, Gradle 8.11.1, Python 3, Rust, CMake 3.24 or newer, Ninja, Clang/libclang, Perl and GNU Make. On Windows, the Android OpenSSL cross-build requires working Perl and GNU Make in the build environment. Linux is the reference build environment. Install SDK platform 35, build-tools 35.0.0 and NDK 27.1.12297006 using SDK Manager.

From the repository root, with `ANDROID_HOME` configured:

```sh
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
gradle -p ports/android :transport:assembleDebug
python ports/android/check_aar.py
```

Or open `ports/android` as the Gradle project in Android Studio, using Gradle 8.11.1 and the same tools in its environment. The native Gradle task runs `ports/android/build_native.py` and places the matching transport, JNI and speech DSP libraries in the generated JNI package for ARM64 and x86-64. Use `-PpythonExecutable=/path/to/python` if necessary. The reusable AAR is generated at `ports/android/transport/build/outputs/aar/transport-debug.aar`. To exercise the integration test harness, build `:preview:assembleDebug` or run `:preview:connectedDebugAndroidTest` with an authorized local emulator. See the [integration guide](INTEGRATION.md).

The Android-specific native TLS build uses the locked vendored OpenSSL dependency because Android does not provide an NDK OpenSSL ABI. Native TLS validates the peer certificate and hostname. Android system trust behavior, encrypted TeamTalk Pro media and private CA handling require device interoperability validation. The release inventory must include the Android-specific dependencies and OpenSSL source/licenses. No release signing or app-store configuration has been chosen.

The app module in `app/` still uses the BearWare TeamTalk 5 Java SDK. The library in `ports/android` is a separate, SDK-free module.

## Integration test harness

- Native forms for server address, TCP/UDP ports, encryption choice, nickname and ordinary account login.
- Channel selection, password entry, join and leave, display of participants and separate channel, private and broadcast message histories. Chat uses UTF-8-safe message fragmentation and native text selection. Histories are in memory and cleared on disconnect.
- Shared Opus/Speex transport, foreground 48 kHz Android audio input/output, bounded PCM queues, mono/stereo mixing, explicit microphone permission, default mute, deafen and server-authoritative voice gating. The microphone stops on channel or permission changes, loss of focus or disconnect. This preview disconnects on leaving the foreground until a proper foreground call service is implemented.
- Dedicated transport worker with no proprietary TeamTalk library.

## Verification and remaining parity work

The upstream Android development workflow builds both ABIs, then runs emulator instrumentation tests for the native connection, Unicode channel chat, standard accessible controls, voice permission state and synthetic PCM mixing. No real microphone or camera is opened by the tests. The host JVM bridge test is in `native/android_bridge/tests`.

Migrating the app call sites to the independent module and qualifying TalkBack, actual hardware, WebLogin, encrypted server interoperability and the remaining media functionality is still open work (see [INTEGRATION.md](INTEGRATION.md)). Do not silently capture other applications or screen reader speech.
