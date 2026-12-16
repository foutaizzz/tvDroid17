# Instructions for coding assistants

Read this file and `README.md` before changing tvDroid 17.

## Product and compatibility

- This repository is an Android TV launcher, namespace/application ID `com.tvdroid17`.
- Preserve the installed app ID. Changing it would install a second app and lose upgrade compatibility.
- The tested reference is a Xiaomi Mi TV / Android TV 10 firmware. SET and INPUT remote handling and the `picture_backlight` screensaver integration depend on Xiaomi firmware and must not be advertised as universal.
- The screensaver is `ClockDream`, with a black background, a red analog clock, configurable Open-Meteo weather, and `ScreensaverBacklight` to set the Xiaomi picture backlight to 1 and restore its prior value.
- Normal startup keeps the cover black until the first complete artwork frame is available, then reveals the backdrop/logo-or-title/dock/control chrome together. A bounded fallback must reveal usable dock/controls without artwork when offline or when the network fails; the slider appears automatically once connectivity returns.
- Artwork focus pauses the slideshow timer; on leaving focus, continue the remaining interval. Do not restart a full interval unless the requested behavior changes.
- During grid focus, only the artwork image is blurred; hide its logo and title, and keep the blur/fade synchronized with artwork transitions.
- SET/INPUT use the existing `SourceKeyService` and input panel. Do not replace the firmware-specific mapping without checking the key routing on the reference TV.
- The optional ADB input bridge is documented in `tools/input-bridge/README.md`. It must remain opt-in and separate from ordinary installation: it consumes only the reference Bluetooth remote's SET/INPUT, forwards every other event unchanged through an identical uinput device, and never adjusts volume itself. `ShellKeyBridge` must remain protected by `INJECT_EVENTS`; its lease restores normal accessibility filtering when the daemon stops.
- The slider shows the day’s hot titles from TMDB (films and series mixed), falling back to the Cinemeta catalogues when no TMDB token is present. Summaries are shown in French when TMDB has a French translation, otherwise in the original language; the original summary must never stay hidden if the French one never arrives.
- No streaming application is opened from the artwork: the artwork is a showcase. Do not add a “watch” action without an intent the target app actually declares.

## User configuration

- Edit resource defaults in `app/src/main/res/values/config.xml`: dock package order, hidden packages, grid columns, Live TV package, and weather city/coordinates/time zone.
- Weather must remain a fixed configured location, never inferred from GPS or IP.
- Do not put device IPs, ADB keys, TMDB tokens, personal account data, or private app backups in tracked files.
- TMDB credentials are read at runtime and kept outside the APK/repository.
- Xiaomi hidden package names are not portable; confirm package names on another TV before changing its profile.

## Implementation guardrails

- The launcher intentionally queries installed launcher apps using `LAUNCHER` and `LEANBACK_LAUNCHER`; keep manifest package visibility narrow and purpose-based. Do not add `QUERY_ALL_PACKAGES` when a known package query is sufficient.
- The app grid lists TV/launcher applications, not arbitrary system packages.
- Keep destructive/debloat actions separate from the ordinary build/install flow. Model-specific package removal or disabling must be clearly documented and reversible.
- System settings that Android does not expose to ordinary apps should be opened through Android's own settings UI. Do not claim a feature is supported unless the target firmware API actually permits it.
- Preserve existing remote navigation and focus restoration when changing views.
- Do not run device installation, reset, debloat, or destructive commands unless the user explicitly asks for that action in the current task.

## Project commands

- Linux/macOS build and device setup: `TV_HOST=<TV-IP> ./build-and-install.sh`.
- Windows: `build-and-install.ps1 -TvHost <TV-IP>`.
- Optional ADB input bridge: `TV_HOST=<TV-IP> tools/input-bridge/input-bridge.sh start`, with `stop` and `status`; PowerShell equivalent: `tools/input-bridge/input-bridge.ps1 -Action start -TvHost <TV-IP>`. Do not start/stop it on the TV unless the user asks for that action in the current task. It never starts automatically after reboot.
- JVM test sources are under `app/src/test`; run them with `./gradlew testDebugUnitTest`. The old TV instrumentation suite was intentionally removed: do not add remote-key or visual automation on the reference TV. The user validates visuals manually using `docs/VALIDATION.md`.
- Keep user-facing docs in French and update README configuration guidance whenever a setting or TV-specific dependency changes. Follow `docs/RELEASE.md` for versioned releases; never publish a release or move a tag without the user's explicit request.
- Versions 1.x are behavior-preserving releases. Do not change layouts, drawing constants, focus paths, animation timings, artwork selection or firmware routing while improving build, tests, documentation or code structure.

## Rappels de build (ne pas oublier)

- **Touches SET et INPUT** : elles doivent rester fonctionnelles à chaque build. SET ouvre le centre de contrôle, INPUT ouvre le panneau des entrées — tous deux **en overlay par-dessus l'app en cours** (pas de retour forcé à l'accueil depuis une app tierce). Toggle croisé : si l'un est ouvert et qu'on appuie sur l'autre, l'actif se ferme et l'autre s'ouvre.
- Toujours rebuild + réinstaller sur la TV après une modif de `SourceKeyService` / `RemoteControlsActivity` / `InputsPanel`, puis re-binder le service d'accessibilité (`settings put secure enabled_accessibility_services com.tvdroid17/com.tvdroid17.SourceKeyService`) car une réinstallation le fait sauter.
