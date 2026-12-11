# Security and privacy

## What the app stores (only on your phone)
| Data | Where | Protection |
|---|---|---|
| Twelve Data API key | app-private settings | AES-256-GCM, key held in the Android Keystore (can't be exported). Hidden from screenshots/recent apps (FLAG_SECURE). "Remove key" deletes it. |
| Call log (asset, candle time, call, result) | app-private file `calls.json` | Readable only by this app. Shared only when you tap "Share as CSV". |
| Bubble position, last asset | app-private settings | Not sensitive. |

Android backups are off (`allowBackup=false`), so none of this is copied to Google Drive.

## Every network call the app makes
| Host | Why | What is sent |
|---|---|---|
| `api.twelvedata.com` | 5-minute candles | the asset symbol and your API key |
| `api.github.com` | check for a new version (twice a day) | nothing personal |
| `github.com/…/releases/download/` | download an update you approved | nothing personal |

There is no analytics, ads, crash reporting, tracking SDK or any other third-party library (the only dependency is JUnit, used in tests). HTTPS only; user-installed certificates are not trusted, which blocks the usual traffic-snooping setups.

## Screen reading (optional accessibility service)
- Reads text only from Olymp Trade (`com.ticno.olymptrade`, `com.ticno.olymptrade.lite`), only when you tap the bubble or Watch runs. Every other app is ignored.
- It never taps, types, scrolls or performs any action, and it ignores all accessibility events.
- The raw screen text is used only to find the asset name and is then discarded; it is never stored or sent anywhere.
- The detected asset name (for example `EUR/USD`) is kept as your last-used asset, sent to Twelve Data to fetch its candles, and written to your call log, exactly as if you had picked it from the list.
- Exception: when the asset on screen is an OTC one (for example `EUR/USD OTC` or an unsupported one like `AUD/CHF OTC`), the app gives NO TRADE straight away. Nothing is sent to Twelve Data and nothing is written to the call log.

## Updates
- Downloaded only from this repo's own release files.
- Before installing, the app checks the file is signed with the same certificate as the installed app, and Android checks again.
- The signing key is generated in CI, encrypted with the owner's `SIGNING_PASSWORD` secret, and never stored in plain form.

## Tamper resistance (and its limits)
- Release builds are shrunk and obfuscated with R8.
- The app checks its own signing certificate against the one CI built it with. A modified, re-signed copy refuses to give calls.
- Honest limit: any APK can be decompiled, and a skilled person can patch these checks out. This raises the effort; nothing makes an app impossible to reverse-engineer. Since the source is public by design, there are no secrets in it to find.

## Permissions
`INTERNET`, draw over other apps (the bubble), foreground service (keeps the bubble alive), notifications (Watch alerts and update notices), install packages (one-tap updates), and optional accessibility (screen reading above). No contacts, SMS, location, camera, microphone, storage or accounts.
