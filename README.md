# sable-tv

Sable for Nvidia Shield, plus the Sable One iPhone app.

## Shield

The Android TV app lives in `app/`. Open the project in Android Studio to build the Shield client.

## iPhone

The iPhone app lives in `ios/SableOne`. On a Mac:

```bash
brew install xcodegen
cd ios/SableOne
xcodegen generate
open SableOne.xcodeproj
```

Regenerate with `xcodegen generate` after pulling. See `ios/README.md` for playlist, NAS, and Shield pairing notes.
