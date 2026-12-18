# Amlogic p291 target-device notes

This summary is based on the uploaded Device Info HW report `Amlogic_p291.html`. It describes the target, not a guarantee that every firmware image exposes all listed hardware correctly.

| Area | Reported specification | App implication |
| --- | --- | --- |
| Board / SoC | Amlogic p291; S905-series, quad-core ARM Cortex-A53 | No native code or heavyweight framework required. |
| Android | Android 9, API 28 reported; report also flags a spoofed/fake newer version | `minSdk 28`, `targetSdk 33`; use API 28 behavior as the reliable baseline. |
| ABI | 32-bit `armeabi-v7a` | Pure Java app; no 64-bit native dependency. |
| Memory / storage | 1 GB RAM, 8 GB flash | 12 search results, modest thumbnail cache, no bundled video assets or local database. |
| Display | 720 × 1280 report resolution, 160 dpi / mdpi, 60 Hz | Responsive layouts; no fixed orientation. D-pad focus and touch input both supported. |
| Graphics | Mali-450 MP2, OpenGL ES 2.0 | Standard Android views; no Compose, Vulkan, or custom 3D UI. |
| HDR | HLG / HDR10 reported | Media3 playback uses Android's codec stack; HDR depends on firmware, display, decoder support, and the selected stream. |
| Video decoder families | Report lists VP9, HEVC, AV1, H.264, MPEG-2/4, VC-1, WMV, Dolby Vision and Amlogic/Google OMX variants | Actual codec/profile support varies by firmware and stream. The app does not force a codec or transcode video. |
| Audio decoder families | Report lists AAC, Opus, FLAC, AC3/EAC3, DTS-HD and related vendor decoders | Media3 selects available platform decoders; actual codec/profile support depends on vendor firmware. |

## Compatibility expectations

- The project includes no native libraries, so the APK can be installed on 32-bit ARM without ABI splits.
- Playback uses native AndroidX Media3 with streams resolved from YouTube player responses; available inputs may be progressive, DASH, HLS, or SABR/UMP. No embedded player or external-player fallback is used. Working HTTPS access to YouTube and Googlevideo is required.
- Native stream availability is subject to YouTube's client-profile, age/region, and proof-of-origin restrictions. Some videos may not play if YouTube withholds a usable stream.
- The device report is not an Android compatibility certification. Vendor firmware may misreport Android version, codec capability, or memory. Test playback on the actual p291 before production use.
- Search and subscription requests use HTTPS and run off the UI thread. The app's low memory footprint does not override video-player buffering requirements.
