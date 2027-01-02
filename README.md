<p align="center">
  <img src="desktopApp/icons/icon.png" alt="Voidcast icon" width="128">
</p>

# Voidcast

[![Jellyfin](https://img.shields.io/badge/jellyfin-12.2%2B-00A4DC?logo=jellyfin)](https://jellyfin.org/)
![Linux](https://img.shields.io/badge/Linux-FCC624?logo=linux&logoColor=black)
![Windows](https://img.shields.io/badge/Windows-0078D6?logo=data:image/svg%2bxml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHZpZXdCb3g9IjAgMCAyNCAyNCI+PHBhdGggZmlsbD0id2hpdGUiIGQ9Ik0wIDBoMTEuNHYxMS40SDB6TTEyLjYgMEgyNHYxMS40SDEyLjZ6TTAgMTIuNmgxMS40VjI0SDB6TTEyLjYgMTIuNkgyNFYyNEgxMi42eiIvPjwvc3ZnPg==)
![macOS](https://img.shields.io/badge/macOS-000000?logo=apple&logoColor=white)
![Android](https://img.shields.io/badge/Android-3DDC84?logo=android&logoColor=white)
![Web](https://img.shields.io/badge/Web-654FF0?logo=webassembly&logoColor=white)

A music player for **Jellyfin** servers that brings **YouTube Music** right next to the music already in the library.

## Screenshots
![Voidcast playing a playlist](docs/screenshots/playlist.png)

<details>

<Summary>More</Summary>

![Search with library and YouTube Music results](docs/screenshots/search-youtube.png)

| | |
|---|---|
| ![Album](docs/screenshots/album.png) | ![Artist](docs/screenshots/artist.png) |
| ![Synced lyrics](docs/screenshots/lyrics.png) | ![Library](docs/screenshots/library.png) |

| | | | |
|---|---|---|---|
| ![Android: library](docs/screenshots/android-library.png) | ![Android: playlist](docs/screenshots/android-playlist.png) | ![Android: player](docs/screenshots/android-player.png) | ![Android: synced lyrics](docs/screenshots/android-lyrics.png) |
</details>

## Features

- Listen to music from your Jellyfin library and YouTube Music all in one place.
- Download songs from YouTube and add them to your Jellyfin playlists, fully tagged and in the best available quality
- Song radio: start a radio from any song to discover similar music from YouTube Music
- Offline listening: download playlists, albums and songs to your device
- Support for Synced lyrics
- Gapless playback and crossfade
- Remote control of other Jellyfin clients
- Music videos
- Show new releases of your favorite artists
- Show Listening Stats (requires [Jellyfin Playback Reporting Plugin](https://github.com/jellyfin/jellyfin-plugin-playbackreporting))
- Basic support for Navidrome and other Subsonic servers (YouTube integration and remote control require Jellyfin instead)

## Requirements

- A **Jellyfin** server (version 12.2 or newer)
- (Optional): YouTube Music or YouTube Premium subscription for higher audio quality

## Installation

Voidcast consists of two components: A client that you interact with to listen to music and a Jellyfin plugin that is set-and-forget. The plugin uses yt-dlp under the hood and is necessary for anything YouTube Music related. Without it, Voidcast only works as a regular Jellyfin music player.

### Install the Jellyfin plugin
Add this repository in Jellyfin under *Dashboard → Plugins → Repositories*:

```
https://raw.githubusercontent.com/ronnyporsch/Voidcast/plugin-repository/manifest.json
```

Then install *Voidcast* from the catalog and restart Jellyfin

#### Signing in to YouTube (optional)

**Why:** Without signing in, the plugin only gets the audio formats YouTube offers to everyone. Signed in with a YouTube Music or YouTube Premium account, higher bitrates are offered where available.

**How:** The plugin signs in with your browser's YouTube cookies:

1. Sign in to [music.youtube.com](https://music.youtube.com) in a browser and export the cookies as a `cookies.txt` file in Netscape format (for a detailed explanation, see the [yt-dlp wiki](https://github.com/yt-dlp/yt-dlp/wiki/Extractors/#exporting-youtube-cookies)).
2. Put the file on the Jellyfin server and enter its path under *Dashboard → Plugins → Voidcast → Cookies file*.

If Jellyfin runs in Docker, mount the file into the container like this:
```yaml
services:
  jellyfin:
    volumes:
      - /path/to/cookies.txt:/cookies.txt:ro
```

> [!CAUTION]
> Treat the cookies file like a password: it gives access to your Google account.

### Install the Client

Download and install the [latest release](https://github.com/ronnyporsch/Voidcast/releases/latest) for your platform:
- Android: [voidcast.apk](https://github.com/ronnyporsch/Voidcast/releases/latest/download/voidcast.apk)
- Debian/Ubuntu/Mint: [voidcast.deb](https://github.com/ronnyporsch/Voidcast/releases/latest/download/voidcast.deb)
- Fedora/openSUSE/RHEL: [voidcast.rpm](https://github.com/ronnyporsch/Voidcast/releases/latest/download/voidcast.rpm)
- Windows: [voidcast.msi](https://github.com/ronnyporsch/Voidcast/releases/latest/download/voidcast.msi)


## Build it yourself

### Arch Linux

```sh
cd packaging/arch && makepkg -si
```

### Other Linux systems, Windows and macOS

- Debian/Ubuntu/Mint: `./gradlew :desktopApp:packageDeb`
- Fedora/OpenSUSE/RHEL: `./gradlew :desktopApp:packageRpm`
- Windows: `./gradlew :desktopApp:packageMsi`
- macOS: `./gradlew :desktopApp:packageDmg`

The installer ends up in `desktopApp/build/compose/`. The Desktop version requires [VLC Player](https://www.videolan.org/) to be installed.

### Android

`./gradlew :androidApp:assembleRelease` builds the app at `androidApp/build/outputs/apk/release/androidApp-release.apk`.

### Web

`./gradlew :webApp:wasmJsBrowserDistribution` builds the web app into `webApp/build/dist/`

## Development

See [DEVELOPMENT.md](./DEVELOPMENT.md) for building, testing and how the project is organized.
