# S-Gold Media Player

Version: 0.11.0-alpha.5.7.35

Android application source and native bridge source snapshot for technical review.

## Build

- JDK 17 or newer.
- Android SDK platform 34 and Build Tools 35.0.0.
- Set ANDROID_SDK_ROOT to the SDK installation and run ./build-source.sh.

The script compiles application resources, Java classes and DEX. It does not sign, install or publish an APK.

Native runtime, original firmware data, instrument banks, proprietary synthesizer components, precompiled libraries, and original visual resources are not part of this source distribution. A complete running build requires independently supplied, appropriately licensed runtime and resource files. The native bridge is not a standalone native build; the complete external DSP implementation, generated templates and build configuration are excluded pending provenance review.

## Implementation

- MIDI and MMF playback, MA-5/MA-7 and DSP routing.
- MIDI event-based seek planning, DSP-specific unsupported SysEx handling.
- Bounded SMF compatibility repair, without modifying original media.
- Playlist, timing, input and interface state management.

No render-based seek mechanism was added by this integration.

## Distribution

The original S-Gold Media Player source code in this repository is licensed under GNU GPL version 2 (GPL-2.0-only); see LICENSE. Third-party components retain their own licenses. This does not grant rights to the separately supplied runtime or assets; their distribution terms must be established separately. Third-party notices must be retained. No signing material, test corpus, logs, OEM images or precompiled runtime is included.
