# Signal Bubble (Android)

A floating bubble that sits over Olymp Trade on your phone. Tap it and it pulls live 5-minute candles from Twelve Data, runs the
Confluence Signal Engine v2 (a line-by-line Java port of `signal_engine.py`) and shows **BUY (Up)**, **SELL (Down)** or **NO TRADE**.
Calls only: the app never taps anything in Olymp Trade and never places trades. **Practise on the demo account.**

## Install
1. Open the latest release on this repo's Releases page on your phone and download `SignalBubble-1.0.N.apk`.
2. Open it. Android asks to allow installs from your browser: allow, then Install.
3. In the app: paste your free Twelve Data key (twelvedata.com), allow "display over other apps", tap **Start bubble**.
4. Optional: turn on screen reading (Settings > Accessibility > Signal Bubble) so the bubble reads the asset name off the screen.

## Updates
Every push to `main` builds a new signed APK and publishes it as a GitHub Release (`v1.0.<build>`). The app checks twice a day and shows a
notification; you tap Install once. Android does not allow side-loaded apps to update silently. Updates install over the old version and
keep your key and call log, because every build is signed with the same key. The first signed build creates that key, encrypts it with the
`SIGNING_PASSWORD` repo secret (which only you know) and saves it as `signing/release.jks.enc`; later builds reuse it.
The update check only works while this repo is public.

### One-time setup (owner)
1. Repo Settings > Secrets and variables > Actions > New repository secret. Name `SIGNING_PASSWORD`, value: a password you make up,
   at least 12 characters. Keep a copy: you need it only if you ever move the build elsewhere.
2. Repo Settings > General > Danger Zone > Change visibility > Public (needed for the in-app update check). The code holds no secrets:
   your API key stays on your phone and the signing key is encrypted.
3. Actions tab > Build APK > Run workflow (or push any change) to publish the first release.

## Engine checks
`app/src/test/.../EngineParityTest.java` compares the Java engine with saved outputs of the Python engine on 11,540 candles
(call, score, setup, stop and every reason). It runs in CI before each build.

## What the calls mean
Only one setup tested well: fading a strong 5-minute candle on forex and gold, 15-minute expiry, entered within about 60 seconds of the
candle closing (~58% on 670 unseen signals; ~54% if 5 minutes late, which loses at Olymp payouts). Calls older than 60 seconds become
NO TRADE. OTC assets, Bitcoin and stocks always get NO TRADE. Olymp Trade is on the RBI's Alert List of unauthorised forex platforms.
