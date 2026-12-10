# YouTube projects

This repository contains two separate projects in their own folders. They are still maintained on the same Git branch and in the same Git repository; the folders organize the source code but do not create separate branches.

| Project | What it is | Project folder and guide |
| --- | --- | --- |
| **Yousub** | Chrome extension that marks YouTube channels you are not subscribed to. | [`yousub/`](yousub/README.md) |
| **Youtv** | Android TV YouTube player for low-end Android TV boxes. | [`youtv/`](youtv/README.md) |

The repository-wide license is MIT; see [`LICENSE`](LICENSE).

## Clone and open a project

Clone the `youtv` branch:

```sh
git clone --branch youtv --single-branch https://github.com/patrickbuhagiar24/youtube.git
```

- For Yousub, load the `yousub/` folder as an unpacked extension in Chrome or Chromium. See [`yousub/README.md`](yousub/README.md) for installation, Google Drive setup, and development.
- For Youtv, open the `youtv/` folder in Android Studio. See [`youtv/README.md`](youtv/README.md) for setup and build instructions.

## Distribution

- **Yousub** releases are published to [GitHub Releases](https://github.com/patrickbuhagiar24/youtube/releases) when a `yousub-vVERSION` tag matches the extension version. Yousub no longer publishes an APT repository.
- **Youtv**'s distribution path is a signed F-Droid-compatible repository for Flicky; its first publication requires the Android release-signing secrets and a successful workflow run. See [`youtv/docs/FLICKY.md`](youtv/docs/FLICKY.md). GitHub Pages is reserved for that repository.

## Tests

Yousub's Node.js tests use Node.js 22 or newer and run from its project folder:

```sh
cd yousub
npm ci
npm test
```
