# YoutubeRSS

Convert any YouTube playlist or channel into a podcast RSS feed you can subscribe to with your favourite podcast player.

For standalone Android listening, see [Listen](android/README.md). Install
[the signed APK](https://github.com/JohnAZoidberg/YoutubeRSS/releases/latest/download/listen.apk)
or add this repository to Obtainium with prereleases excluded.

## Configuration

Create a `conf.json` in the project root (or set `YOUTUBERSS_CONFIG` to point elsewhere):

```json
{
    "api_key": "YOUR_YOUTUBE_API_KEY",
    "flask_root": "https://youtuberss.example.org/"
}
```

Feeds use the YouTube Data API only. Each page of up to 50 entries uses
one playlistItems request and one batched videos request for durations.
Entries with missing or zero duration are skipped. RSS enclosure sizes
are estimates at 128 kbps. Existing `db_path` settings are ignored.

Playback still requires yt-dlp to resolve a temporary URL on demand.
The client downloads directly from YouTube. A successful feed does not
guarantee playback if YouTube challenges the server or rejects the client.

## Running

### With Nix

```bash
# Development shell with all dependencies
nix develop

# Run the app directly
nix run
```

### With pip

```bash
pip install -r requirements.txt
gunicorn --bind 0.0.0.0:8080 --workers 2 --timeout 120 wsgi:app
```

### With Docker

```bash
docker build -t youtuberss .
docker run -p 8080:8080 -v ./conf.json:/app/conf.json youtuberss
```

## Endpoints

- `/channel/<channel_id>?limit=50`
- `/user/<username>?limit=50`
- `/list/<playlist_id>?limit=50`

The `limit` query parameter limits the number of videos included in the feed. Useful for channels or playlists with thousands of videos.

You can also get the audio of a single video directly:

- `/converter/file/<video_id>` — redirects to the audio stream URL

### NixOS service

Import `youtuberss.nixosModules.default` from this flake and configure:

```nix
services.youtuberss = {
  enable = true;
  configFile = "/var/lib/youtuberss-secrets/conf.json";
  port = 8080;
};
```

Create the JSON file on the host with mode 0600, owned by root. Use a quoted
string for the path to keep credentials out of the Nix store. Set
`flask_root` to the public HTTPS URL with a trailing slash.
Systemd passes the file as a credential. Restart youtuberss after rotating it.
Proxy the public site to 127.0.0.1 on the configured port.
