# Voidcast Jellyfin plugin

Server side of Voidcast: searches YouTube Music for the clients, streams tracks and music videos, and downloads them with [yt-dlp](https://github.com/yt-dlp/yt-dlp) into the Jellyfin library. Songs are tagged and saved as `Album Artist/YYYY - Album/NN Title.opus`. Music videos go into a *Music Videos* library as `Artist/Title.mp4` with an NFO file. A weekly scheduled task (*Scan for new releases*) looks for releases of the library's artists that aren't in the library yet (configurable via the client). 

Both yt-dlp and [Deno](https://deno.com) (needed for signed-in downloads) are bundled for Linux, and yt-dlp updates itself daily; on other platforms install both on the `PATH`. ffmpeg comes from the `PATH`or Jellyfin.

## Configuration

*Dashboard → Plugins → Voidcast*:

| Setting | Default |
|---|---|
| Download folder | First folder of the first music library |
| Cookies file | None (blank: use the browser cookies) |
| Use cookies from browser | `firefox` (blank: download without signing in) |
| Browser profile | Default profile of the user Jellyfin runs as |
| yt-dlp path | The bundled yt-dlp, else the one on the `PATH` |
| Allow all users to download | Off: only administrators can download |
| Parallel downloads | 2 (applies after a restart) |

## Building

Needs the .NET 10 SDK and network access (yt-dlp and Deno are downloaded into `.tools/`; delete it to bundle newer
releases):

```sh
./build.sh [URL dist/ will be served from]   # writes dist/voidcast_<version>.zip and dist/manifest.json
dotnet test Jellyfin.Plugin.Voidcast.Tests
```

The version is the latest `plugin-v<major>.<minor>.<patch>` tag plus the commits since (`plugin-v1.9.0` + 2 commits:
`1.9.0.2`); `VERSION` overrides it. To test a local build, serve `dist/` over HTTP (e.g.
`cd dist && python3 -m http.server 8765`) and add `<URL>/manifest.json` as repository.

## Releasing

```sh
git tag -a plugin-v1.10.0 -m "What changed"   # the message is the changelog shown in Jellyfin
git push origin plugin-v1.10.0
```

The [release workflow](../.github/workflows/jellyfin-plugin.yml) builds the plugin, creates a GitHub release and
updates `manifest.json` on the `plugin-repository` branch.

## API

The endpoints under `/Voidcast` are documented in
[`VoidcastController.cs`](Jellyfin.Plugin.Voidcast/Api/VoidcastController.cs). All require a Jellyfin access token.
