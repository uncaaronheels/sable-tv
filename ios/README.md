# Sable One for iPhone

Native iPhone app for Sable One 2.2.1. It plays live TV from a playlist you add, movies and shows from your NAS or Xtream library, sports listings, and Shield recorder pairing.

This is a personal client for sources you already have. It does not search torrent indexes or resolve magnet links.

## Open in Xcode

On a Mac with Xcode 15 or later:

```bash
brew install xcodegen
cd ios/SableOne
xcodegen generate
open SableOne.xcodeproj
```

Choose an iPhone simulator or a connected iPhone, then Run.

Regenerate the project after pulling changes (`xcodegen generate`). The NAS library is a dynamic framework and must be embedded in the app; a project generated before that setting will install and then quit immediately on a physical iPhone.

The first launch can load the built-in demo streams. Live TV opens a guide: channels down the side, shows across the time row. Drag sideways for later shows, tap a show to watch it, or choose Record on Shield. The Shield does the recording, so the phone does not need to stay on.

Sports shows the games for the selected league. Each game is matched to a broadcast in your playlist guide, preferring a local station when one is carrying it. Tap a game to watch that channel or send the recording to the Shield.

Add your own M3U or Xtream login from More → Playlists.

## Shield recordings

1. Pair the iPhone from the Shield: Settings → Recordings & Downloads → iPhone recorder pairing.
2. Keep Tailscale connected on both devices.
3. In the iPhone app, open More → Shield recorder and enter the Shield `100.x` address and the six-digit code.
4. In the guide, tap a show and choose Record on Shield. Confirm the Shield listing. The Shield schedules that broadcast.

## Tests

```bash
xcodebuild test -scheme SableOne -destination 'platform=iOS Simulator,name=iPhone 16'
```
