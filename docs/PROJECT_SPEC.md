# Kids Game Time Bank: Project Spec and Roadmap

Status: M0 (project setup), M1 (bank engine), M2 (persistence and sessions) and M3 (parent UI, first built against fake devices) M4 (Kasa plug integration, validated up to the account login) M5 (LG TV integration, paired with the real TV by the user) M6 (background service, alarms, boot recovery, built and tested on the JVM, not yet run on a phone) and M7 (centered TV message with the child's name, history screen, home-screen permission warning) done. This document records every decision made so far, what is still unknown, and the build order.

## 1. Goal

A private Android app (Kotlin) for one household. It tracks a "game time bank" for each child. The parent starts a session, and the app counts the time down against that child's bank. It warns on the TV, then locks the TV screen when time runs out. Optionally it cuts power to the PS4 through a Kasa smart plug.

The parent is present and monitors from their own phone. This is not a remote-parenting or locked-down system.

## 2. Hardware and environment

| Item | Detail |
|---|---|
| Console | PlayStation 4, plugged into a TP-Link Kasa smart plug. The plug model is **unknown** (see section 9). |
| TV | LG smart TV running webOS. The webOS version is **unknown**. The PS4 is on an HDMI input, and **which one is unknown**. |
| Controller | Parent's Android phone, on the same home Wi-Fi as the TV and plug. |
| Language and stack | Kotlin, Jetpack Compose, Room, OkHttp, DataStore, a foreground service. |

Everything runs on the LAN. There is no backend and no cloud. The phone does not need to be reachable from outside the house.

## 3. Bank rules (decided)

- **Earning:** 5 minutes of game time per 4 hours of elapsed time, **continuous drip**. That is 1.25 min/hour, or 1/48 min per minute.
- **Earning window:** only wall-clock time between **06:00 and 22:00** in the device's local time zone counts. That is 16 hours, so **20 minutes per day**. Nothing accrues from 22:00 to 06:00.
- **Cap:** configurable, default 60 minutes of *earned* time per child. Earning stops at the cap, and anything beyond it is lost. Going from empty to full takes about 3 days. Lowering the cap never discards time that is already banked; it only stops further earning.
- **Bonus time:** a separate pool the parent grants manually, with its own configurable cap (default 60 minutes). Bonus never earns. Play spends earned time first, then bonus, so earning is not wasted at the cap. Extending a running session adds to the bonus pool.
- **Every day:** there are no weekday or weekend differences.
- **Separate banks per child.** Children select their own name to start a session (see section 4). Profiles are created by the parent with a settable starting balance (earned pool).
- **Earning continues during a session.** This is a simplification that is easy to change (see section 9).
- **Starting balance:** configurable per child. The default is 0.

### Implementation guidance for the bank

Store the balance as `(balanceMillis, lastUpdatedEpochMs)`. Do not run a ticking timer to accrue time. Compute accrual lazily from timestamps whenever the app opens, a session starts or a session ends. This stays correct if the phone is off, the app is killed or the network is down.

Write one **pure function**, with no Android dependencies and a clock/time zone as input:

`advance(balance, fromInstant, toInstant, isPlaying, zone) -> newBalance`

Integrate piecewise over segments split at the 06:00 and 22:00 boundaries, and at the moment the balance would hit 0 or the cap. In each segment:

`rate = (earningWindowActive ? 1/48 : 0) - (isPlaying ? 1 : 0)` (in minutes per minute)

Clamp the balance to `[0, cap]`. Use `java.time` with a `ZoneId`, and make sure DST days work (a 23-hour or 25-hour day).

Because this function is pure, unit test it heavily **before any UI exists**. Cases to cover:

- an exact full 16-hour window gives +20 min
- the cap is hit part-way through a window
- a session crossing 22:00, so earning stops mid-session
- a session crossing 06:00
- DST spring-forward and fall-back days
- very long gaps, such as a week
- zero or negative elapsed time
- the balance hitting 0 mid-segment

## 4. Sessions (decided)

1. A child selects their name on the app. The app is used on the **parent's device while the parent is present**, so there is no PIN in v1.
2. The child (or parent) either picks a play duration (up to their current total balance), which gives the warnings and a lockout when it runs out, or picks **free play**, which can use everything in the bank. Free play still ends with the lockout when the bank is empty, and still gets the 5 and 1 minute warnings (assumption: they protect the PS4 from a hard shutdown).
3. The app turns the Kasa plug ON (if the app manages the plug) and starts a foreground-service countdown.
4. **Warnings** are sent to the TV as toasts at **5 minutes** and **1 minute** of remaining balance.
5. At 0, the **lockout** starts (section 5).
6. Stopping early deducts only the time actually used.
7. The parent can always extend a session, stop it, add or remove minutes manually, and release a lockout.

Persist the session start time and state in Room so the app recovers after the process is killed or the phone reboots. Remaining time is always derived from timestamps, never from counting ticks.

## 5. At zero: lockout, and configurable power cut (decided)

### 5a. Screen lockout (TV side)

The PS4's HDMI picture cannot be drawn over by a TV app. Instead, the app changes what the TV is showing:

- Switch the TV to a configurable "lockout" input (an unused HDMI port or the TV tuner, which shows blank or no signal), **or** launch a configurable built-in webOS app.
- Mute the TV.
- Keep **enforcing** while the lockout is active. The app subscribes to the TV's current input or foreground app, and if the kids switch back to the PS4 it switches away again and re-mutes.
- The lockout ends when the parent releases it, or when the parent adds time to the bank and starts a new session.
- If the kids power-cycle the TV, the lockout state is lost on the TV. The app should detect that the TV reconnected while the bank is empty and re-apply the lockout. A power cycle may briefly show the game, which is acceptable.

Optional later upgrade: a small sideloaded webOS app that shows a "Time's up" message on the TV. This needs Developer Mode, which probably needs periodic renewal. Skip it in v1.

### 5b. Optional power cut (configurable)

A setting controls whether and when the app cuts power to the PS4 through the Kasa plug after the bank runs out:

- `powerCutEnabled` (boolean, default **off**)
- `powerCutDelayMinutes` (how long **after** the bank hits 0, `0` means immediately)

This follows the instruction "make it configurable that we can cut the power at a certain threshold of running out of time". The exact meaning is recorded as an open question in section 9.

**Warning about hard shutdown:** cutting power while the PS4 is running is a hard shutdown. It can corrupt saves or force a database rebuild. That is why the 5-minute and 1-minute warnings exist and why the cut is configurable and off by default. The PS4 also has its own parental-control play-time limits (through a PSN family account) that shut a session down cleanly, and they could be used alongside this app.

## 6. Technical notes by component

**Verify every protocol detail below against real source before relying on it.** These notes come from memory, not from testing.

### 6a. LG webOS control (SSAP)

- WebSocket to the TV: `ws://<tv-ip>:3000`, or `wss://<tv-ip>:3001` on newer webOS versions.
- First connection sends a `register` message with a permission manifest. The TV shows an on-screen "Allow" prompt, then returns a **client key**. Store it (DataStore, ideally encrypted) and reuse it.
- Commands, as `ssap://` URIs (confirm exact URIs and payloads):
  - Toast: `ssap://system.notifications/createToast`
  - Mute: `ssap://audio/setMute`
  - Switch input: `ssap://tv/switchInput`
  - List inputs: `ssap://tv/getExternalInputList`
  - Foreground app (subscribable): `ssap://com.webos.applicationManager/getForegroundAppInfo`
  - Power off: `ssap://system/turnOff`
- Reference implementations to read: the Python `aiowebostv` library, and `bscpylgtv`.
- TV settings usually needed: "LG Connect Apps" and/or "Mobile TV On" enabled, and a static or reserved IP for the TV.
- Use OkHttp's WebSocket client (done at M5). On newer webOS the TV uses a self-signed certificate on port 3001, so the TLS handling needs care (scope it to this one host, not a global trust-all).

### 6b. Kasa plug control

- **Local control first.** The older Kasa protocol uses obfuscated (XOR-autokey) JSON over TCP port 9999, with commands like `{"system":{"set_relay_state":{"state":1}}}`. Newer firmware uses an authenticated encrypted protocol (KLAP) over HTTP on port 80, which needs TP-Link account credentials.
- The reference to port is the open-source **`python-kasa`** project, including its protocol documentation.
- Build a `KasaClient` interface with a protocol-detection step, so supporting a second protocol later does not change callers.
- The unofficial cloud API is a last resort. It is slower and less reliable, and it is not needed for local use.
- Give the plug a static or reserved IP.
- **Verified at M4 (EP10, fw 1.1.2):** this plug speaks **KLAP v1 over HTTP port 80** (port 9999 is refused). See "Decisions made at M4" for the verified details.

### 6c. Android specifics

- **Foreground service** for active sessions, with an ongoing notification showing the countdown.
- **Exact alarms** (`AlarmManager.setExactAndAllowWhileIdle`) for the warning times and session end, so Doze mode does not delay them. Handle the `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM` permission requirements for the target SDK.
- Prompt the user to **exempt the app from battery optimization**.
- Cleartext traffic to LAN devices needs a network security config that allows the specific hosts or local ranges you use.
- Restore state on boot (`BOOT_COMPLETED`) so an in-progress session or active lockout resumes.
- **Fail-safe rule:** if the app cannot reach the TV or the plug, show a clear error and notify the parent. Never silently fail to enforce.

## 7. Suggested architecture

Modules or packages (keep the domain layer free of Android classes):

- `domain/bank`: the pure `advance` function, bank models, rules and the clock abstraction. Fully unit tested.
- `domain/session`: session state machine (idle, running, warned5, warned1, expired/locked, power-cut), driven by timestamps.
- `data`: Room entities and DAOs (children, bank state, sessions, ledger of adjustments), DataStore for settings.
- `device/lgtv`: `TvClient` interface with an SSAP WebSocket implementation and a fake for tests.
- `device/kasa`: `PlugClient` interface with a local implementation and a fake for tests.
- `service`: foreground service and alarm scheduling.
- `ui`: Compose screens. A home screen with a card per child (balance, a Start button), an active-session screen with countdown and extend/stop, and a settings screen for the TV pairing, the plug, the lockout input, the power-cut threshold and the starting balances.

Keep a **ledger** table of every change (earning snapshots, session usage, manual adjustments) so the parent can see how a balance got to its value.

## 8. Roadmap

Each milestone should leave the project building, with tests passing.

- **M0: Project setup.** New Kotlin and Compose project, Gradle with version catalog, Hilt or manual DI (pick one and stay consistent), a CI-free local test setup, this document checked in.
- **M1: Bank engine (no Android).** Implement and fully unit test `advance` and the bank rules. Done when all test cases in section 3 pass.
- **M2: Persistence and sessions.** Room schema, session state machine, ledger and manual adjustments. Unit tests with a fake clock for the whole session lifecycle, including warnings, expiry and process-death recovery.
- **M3: Parent UI.** Children list, balances, session start and stop, manual adjustments, with fake device clients. The app is usable end to end with no real hardware.
- **M4: Kasa integration (done, see below).** Detect the protocol on the actual plug, implement on/off and status, test on the real device. Use a small throwaway CLI or an instrumented test to validate before wiring it into the app.
- **M5: LG TV integration (done against a fake TV, see below).** Pairing and client-key storage, toasts, input switching, mute, and foreground subscription. Test on the real TV. This is where the lockout approach gets validated.
- **M6: Service, alarms, reliability (done in code, see below; needs a device test).** Foreground service, exact alarms, boot recovery, battery-optimization prompt, reconnect logic, lockout re-enforcement, error notifications. Test with the screen off, in Doze and after a reboot.
- **M7: Power-cut setting and polish.** Configurable power cut with its delay, settings screen, history screen from the ledger, a manual "release lockout" action.
- **M8 (optional):** a "Time's up" webOS app on the TV, a parent PIN, widgets or quick-settings tile, CSV export of the ledger.

### Decisions made at M0

- **DI:** Hilt (with KSP). **minSdk 36**, targetSdk and compileSdk 37.
- **Testing:** JUnit4 and coroutines-test for the domain layer, Robolectric (pinned to SDK 36 in `src/test/resources/robolectric.properties`) for fast Compose UI tests on the JVM, and Hilt-based instrumented tests in `androidTest` for end-to-end flows against fake `TvClient` and `PlugClient`.
- **Build strictness:** Kotlin warnings and lint warnings are errors. Use `androidx.compose.ui.test.junit4.v2` rules, not the deprecated ones.
- **Version pins (revisit on upgrade):** Kotlin is held at 2.4.x because Hilt 2.61 cannot read Kotlin 2.5 metadata. The Compose BOM is held at 2026.09.00 because later releases need compileSdk 37.1, which is not installed.
- **`:domain` module:** pure Kotlin/JVM (no Android plugin), holding `domain/bank` and later `domain/session`. The `:app` module depends on it.
- Room, DataStore and OkHttp are added in the milestones that need them (M2, M4, M5).

### Decisions made at M1

- **Exact arithmetic:** `BankBalance` stores units of 1/48 ms (earning is exactly 1 unit per elapsed ms, playing costs 48). No rounding drift, so splitting an interval anywhere gives an identical result. `BankBalance.millis` rounds down for display.
- **Segmenting:** `advance` only splits at the window boundaries. Clamping at the end of a constant-rate segment equals clamping where the bound is hit, so extra split points at 0 or the cap are unnecessary.
- **Window is wall-clock:** 06:00 and 22:00 are resolved with `java.time` in the given zone. A DST day still earns 20 min, but a custom window that spans the transition changes length. A window start inside the spring-forward gap shifts forward.
- `advance` takes only a balance. The `(balance, lastUpdated)` pairing arrives with persistence in M2.

### Decisions made at M2

- **Single manager:** `GameTimeManager` (in `:domain`) owns children, balances, the ledger and the session lifecycle behind the `GameTimeStore` port. Room implements it in `:app` (`RoomGameTimeStore`). `InMemoryGameTimeStore` and `MutableClock` are shared with `:app` tests through `java-test-fixtures`. The Room schema is exported to `app/schemas` and should be committed.
- **Settled bank + lazy projection:** the stored bank is exact at `lastUpdated`. Reads project forward with `advance` and never write. Settling writes a ledger entry: `Session` when playing, `Earning` when idle (only if it changed anything). Manual changes are `Adjustment`, added session minutes are `Extension`, and a child's initial balance is `StartingBalance`. Ledger deltas always sum to the balance.
- **Session end:** a session ends at the earlier of "balance empty" and "requested duration used". Because earning continues during play, `balanceFallsTo` finds the empty instant (slightly later than naive subtraction inside the window).
- **Phases:** `Running`, `FirstWarning` (5 min), `FinalWarning` (1 min), `Expired` (lockout), `PowerCut`, `Ended`. Phases are derived from timestamps and persisted. They only move forward, except back among the live phases when time is added. A warning that is already behind at session start is skipped.
- **Events:** warnings, expiry and power cut go to a `SessionEventListener` after the transaction commits, each with the time it was due so stale ones can be dropped. **Lockout enforcement must be driven by persisted state (`SessionPhase.isLocked`), never by event delivery.**
- **Catch-up:** every command first reconciles, so an expiry that happened while the app was dead is applied before anything else. `nextWake()` gives the next alarm time for M6.
- **Lockout lifecycle:** a locked session stays current until `releaseLockout()` or until a new session starts (which clears it). Stopping a locked session releases it.
- **One live session at a time** (one console).
- **Manual adjustments are clamped** to `[0, cap]` (earned) or `[0, bonusCap]` (bonus), and the ledger records the change that actually happened.

### Decisions made after M2 (user answers)

- **Duration is optional.** A chosen duration gets warnings and a lockout at its end. Free play (`requestedDuration == null`) uses the whole bank.
- **Two pools:** `Balance(earned, bonus)`, with `BankRules.cap` and `BankRules.bonusCap` (both default 60 min) supplied to `GameTimeManager` through a provider so a settings screen can change them. `advance` and `balanceFallsTo` work on `Balance`. Ledger entries record the change to the total, with type `Bonus` for bonus-pool changes. The Room schema (still version 1, never released) was edited in place: `bank` has `earnedUnits` and `bonusUnits`.
- **While playing with no earned time left**, window earning offsets the bonus spend (47/48 per minute), so the total always behaves like one pool.
- **Power cut action:** turn the Kasa plug off (as already specified). The timing semantics stay as in 5b until told otherwise.
- **Profiles:** `addChild` already takes a starting balance. Renaming, editing the starting balance and deleting a profile come with the M3 UI.

### Decisions made at M3

- **Anything uncertain is a setting, not a constant** (user's instruction). `AppSettings` holds the caps, the earning window, the power cut policy, the PS4 and lockout HDMI inputs (defaults HDMI 2 and HDMI 3, and they cannot be equal), the TV address and connection mode (`Auto`, `Secure`, `Plain`), and the plug address and protocol (`Auto`, `Legacy`, `Klap`). It is stored in Preferences DataStore (`DataStoreSettingsStore`). The TV and plug connection settings are stored and editable but nothing reads them until M4 and M5. The `Legacy` and `Klap` names come from the unverified notes in section 6b.
- **Device ports in `:domain`:** `TvClient` (`showTimeWarning`, `switchInput`, `setMuted`, `currentInput`) and `PlugClient` (`turnOn`, `turnOff`, `isOn`). Failures are `DeviceException`. `FakeTvClient` and `FakePlugClient` live in `:domain` main (not test fixtures) because the app runs on them until M4 and M5. The TV client owns the wording of its warning, so the domain holds no display text.
- **`Enforcer`** turns session events and persisted state into device actions. It never throws on a device failure: each failure becomes a `DeviceIssue` shown to the parent until the same action later succeeds or the parent dismisses it. Lock mutes first, then switches input, and both are attempted independently. A warning more than 30 seconds late is dropped.
- **`GameTimeController`** is what the UI calls. It wraps the manager and adds the device side: start powers the plug (and lifts an earlier lockout), stop or release un-mutes the TV and switches back to the PS4, and `enforceNow()` re-applies a lockout from persisted state (called when the home screen starts).
- **Suspend providers:** `GameTimeManager` now takes `suspend` providers for rules and settings, so the app can read them from DataStore.
- **Profiles:** create with a starting balance, rename, delete (refused while that child has a running or locked session). The starting balance cannot be edited later: use an adjustment.
- **UI:** Home (session panel and banners pinned above the list so a new panel is never scrolled out of view, a card per child, start, adjust, rename, delete) and Settings. Start offers fixed durations that fit the balance, plus free play. Stepper buttons replace number fields. Screens are switched by Navigation 3 (`ui/AppNavigation.kt`), with ViewModels scoped to their screen, so leaving Settings cancels a pairing, search or test still in progress. Leaving during a pairing asks first. A pairing saves itself once approved on the TV. Screens below Home use the standard top app bar back arrow (`BackButton`). Icons are Material icons copied in as vector drawables, which Google recommends over the no longer updated `material-icons` libraries. Standard, well-supported libraries are fine to add; be wary only of ones with questionable support. (The "Simulated devices" card on Home and the "use a simulated TV/plug" switches in Settings were removed once the real integrations worked. The fakes remain for tests only; the app always talks to the real devices.)
- **Known gaps:** dialogs are not restored after rotation, there is no ledger or history screen (M7), and nothing runs in the background (M6): warnings and expiry are only noticed while the app is open or reconciled.

### Decisions made at M4

- **The EP10 uses KLAP (v1) over HTTP, port 80.** Verified live and against the `python-kasa` 0.7.7 source: port 9999 is refused, python-kasa discovers it as `IOT.SMARTPLUGSWITCH` with KLAP login v2, and the handshake endpoint answers. It does **not** accept the vendor default login (`kasa@tp-link.net`), because the plug is bound to the user's TP-Link account. So the app needs the account email and password.
- **Protocol code is checked against reference output.** `KlapCrypto`, `KlapSession` and the legacy XOR codec are tested with golden vectors produced by python-kasa itself (auth hash, both handshake hashes, key, IV, signature, sequence, encrypted requests, and a decrypted reply). A fake KLAP plug and a fake legacy plug (real sockets, in the test sources) cover the handshake, cookie, sequence numbers, session renewal after a 403, wrong login, no login, bad reply and unreachable cases.
- **What is verified and what is not.** Verified on the real plug: the HTTP exchange and handshake 1, which ends in a clean "login refused" with a made-up login (`KasaLivePlugTest`, run with `KASA_HOST=192.168.4.61`). **Not yet verified:** a full authenticated session, because that needs the user's credentials. With `KASA_HOST`, `KASA_USER` and `KASA_PASS` set, the same test reads the relay state (read only). The in-app "Test plug connection" button does the same thing and never switches the plug.
- **Raw-socket HTTP (`RawHttpClient`).** Android's HTTP stacks refuse cleartext HTTP unless each host is listed in the network security config, and the plug address is user-editable. A global cleartext allowance was rejected as too broad, so KLAP uses a small HTTP/1.1 client over a plain socket. The body is KLAP-encrypted.
- **Protocol `Auto`** tries KLAP first and falls back to the legacy protocol only when the plug is unreachable or sends an unintelligible reply. A wrong login is reported as such and is never hidden by the fallback. The working protocol is remembered per address, and the address, protocol and login are re-read on every call, so edits take effect at once.
- **Failures carry a reason** (`DeviceFailure`: unreachable, not configured, login refused, rejected, bad response). The home screen's issue banner and the "Test plug connection" result show a plain explanation of each, from string resources.
- **Credentials.** The TP-Link email is stored in the clear and the password encrypted with AES-GCM using an Android Keystore key, in a separate `secrets` DataStore that is excluded from backup and device transfer. The password is never shown again, logged or printed (`KasaCredentials.toString` prints `***`). A password that cannot be decrypted counts as not saved. `KeystoreSecretBox` can only be tested on a device (`KeystoreSecretBoxTest` in `androidTest`, compiled but not run); the rest is tested on the JVM with a fake box.
- **Settings added:** plug address (default 192.168.4.61), protocol, TP-Link login fields, and "Test plug connection".
- **New unverified risks:** (1) how Android 16/17 treats local-network access for apps (a permission may be needed, only `INTERNET` is declared); (2) the Keystore behaviour on the real phone; (3) whether the plug's session timeout or firmware update changes the handshake.

### Decisions made at M5

- **Protocol checked against the reference libraries** (`aiowebostv` 0.4.2 and `bscpylgtv` 0.5.5, read in a scratch venv): connect to `ws://host:3000`, or `wss://host:3001` when the TV insists on TLS. Send `{"id":"hello","type":"hello"}` and expect a `hello` reply. Send `register` (id `register_0`) with the manifest (and `client-key` when we have one). A new app gets a `response` with `pairingType` `PROMPT`, then `registered` with the `client-key` once the viewer approves. Requests are `{"id","type":"request","uri":"ssap://…","payload"}`. Answers carry the same id, and `returnValue: false` or `type: "error"` means failure.
- **Commands used:** toast `system.notifications/createToast` (`message`, `iconData`, `iconExtension`), mute `audio/setMute` (`mute`), input `tv/switchInput` (`inputId` such as `HDMI_3`), current input `com.webos.applicationManager/getForegroundAppInfo` (`appId` such as `com.webos.app.hdmi2`).
- **Registration manifest** is LG's published sample (the "LG Remote App" test identity and signature), copied verbatim from `aiowebostv` into `RegistrationManifest.kt`. It is what every open-source client sends.
- **OkHttp 5.5.1** was added to `:domain` (spec-listed). `Json.kt` is a small JSON codec so no JSON library was needed. `SsapSession` holds the conversation, `OkHttpSsapSocketFactory` the transport, and `WebOsTvClient` ties them to settings and the pairing store. `SwitchingTvClient` chooses between the real and simulated TV by the new "simulated TV" setting (off by default, so the real TV is used and a missing address shows a banner).
- **TLS is scoped and pinned, never trust-all.** The self-signed certificate is accepted only by the OkHttp client built for the one configured TV, and only after pairing has recorded its SHA-256 fingerprint. From then on a different certificate is refused (`CertificateChanged`, with a clear message to forget the pairing and pair again). An unpaired TV can be probed, but nothing is sent except `hello`.
- **Pairing is explicit.** Normal commands never trigger the on-screen prompt: with no stored key (or one the TV rejects) they fail with `NotPaired`. The "Pair with TV" button does the prompt, waits up to 60 s for the viewer, then stores the key encrypted (Keystore AES-GCM, same `secrets` file as the plug login, excluded from backup) along with the address and certificate fingerprint. Changing the TV address means the pairing no longer applies.
- **Connection handling:** one connection is reused, a dead one is reopened and the command retried once, and `Auto` tries plain first (as the reference does) then TLS, remembering what worked per address. The address, connection mode and pairing are re-read on every call.
- **New failure reasons:** `NotPaired` and `CertificateChanged`, each with its own explanation in the UI.
- **Settings added:** pairing status, Pair and Forget buttons, "Test TV connection" (read only: it asks which input is showing).
- **Tests:** 16 client tests against a fake webOS TV that is a real WebSocket server (pairing, prompt timeout, key reuse, refusals, dropped connections, reconnect and retry, input detection, toast wording, auto and plain behaviour, forgetting), certificate pin tests using real generated certificates, JSON tests, and app tests for the store, view model and screen. `WebOsLiveTvTest` probes a real TV when `TV_HOST` is set (hello only, no prompt).
- **Automatic discovery ("Find my TV").** `SsdpTvDiscovery` sends an SSDP `M-SEARCH` (twice, to 239.255.255.250:1900) for `urn:lge-com:service:webos-second-screen:1` and lists the TVs that answer; the parent taps one to fill in the address. The target comes from community documentation (Gladys, openHAB, Home Assistant's SSDP discovery), not an official LG spec. A TV generally answers **only while fully on, not in standby**. The app holds a Wi-Fi multicast lock during the search (`CHANGE_WIFI_MULTICAST_STATE`). Tested against a fake UDP responder. **A probe from the dev machine on 192.168.4.0/24 found no TV** (TV presumably off), so it has not been seen working on the real TV. Fallback if it never answers: mDNS, or typing the address. The Android 16/17 local-network permission may also affect it (unverified).
- **Not verified on the real TV:** which port answers on webOS 5.6.2, that `HDMI_n` is the right `inputId`, the toast and mute behaviour, that the sample manifest is accepted, and whether OkHttp's default TLS settings can talk to the TV's old self-signed certificate. The TLS handshake itself is only tested through the trust manager, not against a TLS server.
- **Known limitation, Android and plain `ws://`:** OkHttp refuses cleartext connections on Android unless the network security config allows the host, and the TV address is user-editable. I did not weaken that policy. `Auto` therefore ends up on `wss://3001` on a phone, and the `Plain` choice will probably fail there. If a TV needs plain `ws`, a raw-socket WebSocket (like the Kasa HTTP client) is the fallback.

### Decisions made at M6

- **One loop does the background work** (`EnforcementLoop`, pure Kotlin in `:domain`, so it is unit tested with virtual time). Each pass reconciles against the clock, which delivers warnings, the lockout and the power cut through the manager's listener exactly as in the foreground. Then it sleeps until `GameTimeManager.nextWake()`, or, while locked, at most 15 s. It wakes early on a nudge, ends when no live or locked session remains, and survives errors (retries after 5 s). It reads time only from persisted state and the clock, so a late wake-up is harmless.
- **Lockout is re-enforced from state** (`Enforcer.maintain`): every pass while locked it mutes the TV and moves it back to the lockout input only if it is on something else, and, once the power cut is due, turns the plug off again only if it was switched back on. So a TV that was off when time ran out is locked as soon as it is on, and the TV is not spammed with commands.
- **Foreground service** (`EnforcementService`, type `specialUse`) hosts the loop only while a session needs it, with an ongoing notification. The countdown uses the system chronometer (no per-second updates), and a lockout shows "Time is up: the TV is locked". The notification names no child, because it appears on the lock screen. The service is `START_STICKY`, so a killed process resumes from the persisted state.
- **Exact alarm backstop** (`AlarmWakeScheduler`): the loop keeps one `setExactAndAllowWhileIdle` alarm for the next milestone, so a frozen or killed process is woken even in Doze. Both `USE_EXACT_ALARM` (a timer app qualifies) and `SCHEDULE_EXACT_ALARM` are declared, the second because lint requires it; `canScheduleExactAlarms()` is checked and an inexact alarm is the fallback.
- **One receiver** (`ResumeReceiver`, not exported) handles the alarm, `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`, and ignores any other action. It only starts the service if a session is live or locked.
- **Every UI command syncs the service** (`BackgroundLauncher.sync`, also at app start), so an extension, a stop, a release, or time taken away (which can bring the lockout forward) is noticed at once, not at the old wake-up time. A refused command syncs too.
- **Problems reach the parent when the app is closed:** each failing action (TV lock, plug off and so on) posts a high-importance notification with the plain-language reason, once, and withdraws it when the problem clears.
- **Settings → "Reliability in the background"** shows whether notifications are allowed and whether battery optimization is off, with buttons that fix each. Notifications use the runtime permission and fall back to the app's notification settings. For battery it opens the system's optimization list (the direct exemption request is restricted by Play policy and lint flags it). The status refreshes on returning to the screen.
- **Tests:** 11 loop tests (warnings and lockout with nobody watching, re-lock after the kids switch input, re-mute, no needless switching, release ends it, stop ends it, power cut and re-cut, catching up after the phone slept, unreachable TV keeps retrying, an error does not end enforcement); Robolectric tests for the alarm, the notifications, the launcher and the receiver's action check; view-model tests that every command syncs; readiness tests.
- **Not verified (needs a phone):** that the service starts and keeps running with the screen off and in Doze; that the exact alarm fires and starts the service when the process was killed; that a lockout resumes after a reboot (`BOOT_COMPLETED`); that Android accepts a `specialUse` foreground service started this way on the target OS version; the notification permission flow; and that the 15 s re-check is gentle enough on the TV and plug. `EnforcementService` itself has no JVM test (it needs Hilt in Robolectric); its logic lives in the tested loop.
- **Centered message instead of a toast (user request after the first real test).** A toast is easy to miss mid-game, so warnings are now shown as a modal alert by default: `system.notifications/createAlert` with the text and one OK button, which returns an `alertId` that `closeAlert` takes (both endpoints are in `aiowebostv` and `bscpylgtv`). The style is a setting (`Toast`, `Alert`, `Both`, default `Alert`), and so is how long the alert stays (default 30 s; 0 keeps it until OK is pressed). The app removes it after that time, replaces an older alert when a new warning arrives, and never lets the removal block the enforcement loop. If the TV refuses an alert, `Alert` falls back to a toast so the warning always gets through, and `Both` treats a refused alert as non-fatal because the toast was shown.
- **The child's name is in the message:** "Sam, you have 5 minutes of game time left. Time to finish up soon!" (and "...1 minute... Save your game now!"). The name travels on the warning event from the manager, is stripped of control characters and cut to 40 characters, and is sent only to the TV on the LAN. Settings has **Send test warning to TV**, which shows a sample 5-minute warning in the chosen style addressed to the first profile.
- **Unverified for the alert:** that webOS 5.6.2 accepts a button with a label and no `onClick` action (the reference libraries always set one for their own purposes), and how the dialog is drawn over an HDMI game. The fallback and the test button exist so this is quick to find out.
- **M7 so far:** each child card has a **History** button that opens the ledger newest first (type, signed change as m:ss, time played, note, balance after). The home screen shows a banner with a **Fix** button (opens Settings) when notifications are off or battery optimization is on; it re-checks when the app resumes, so a change made in system settings shows up. The ledger can grow without bound (one entry per settlement), and there is no paging or pruning yet.
- **Power cut visibility:** while the TV is locked and the cut is still ahead, the session panel shows "The PS4 power will be cut in m:ss". It disappears once the plug is cut, and is never shown when the power cut is off. The timing rule is confirmed (open question 4).
### Decisions made at M8

- **Quick Settings tile and home screen widget (done, JVM-tested, not yet seen on a phone).** Both are driven by the same status the notification uses (`SessionStatusRelay`), through a small model (`SessionGlance`: idle, playing, locked). Neither names a child, because both can be read without unlocking the phone. The tile is lit while a session exists and shows "Ends 8:42 PM", "Time is up" or "No session"; tapping it opens the app. The widget counts down with the system chronometer and has **+5 min** and **Stop** buttons while playing. Releasing a lockout is deliberately not on the widget (a deliberate tap in the app). `EnforcementService` refreshes both whenever the status changes and once more when it stops. Built with `RemoteViews`, so no new dependency (Glance was not added).
- **"Time's up" TV app: tried and removed (user decision).** A web app for the TV that the phone would launch at lockout was built and tested against a fake TV, then dropped before it was ever installed. The lockout stays "switch to an unused HDMI input and mute". Nothing in the code or settings refers to it any more.
### Decisions made after M8 (user requests)

- **Finer manual adjustment.** The Adjust dialog has a step size of **1, 5 or 15 minutes** (default 5), so time can be added or removed a minute at a time. The amount is kept when the step changes.
- **Pause earning (a consequence for behaviour).** A per-child **earning pause**: for a chosen length (presets 30 min, 1 hour, 3 hours, 24 hours, then a 15-minute stepper up to 30 days) the child earns **no new time**, **including while playing**. Time already earned is kept, and play still spends it. Pausing again **replaces** the current pause (longer or shorter), and **Resume earning now** ends it early. Only that child is affected.
  - **Engine:** `advance` and `balanceFallsTo` take `pausedUntil`; an earning segment that straddles it is split, so earning before the pause ends is zero and resumes exactly at the end. The bank is settled at the moment a pause starts or ends, so earlier earning is credited under the old rule.
  - **During a session:** pausing moves the lockout earlier, because the earning that used to offset play is gone. The background loop re-plans (the command syncs the service).
  - **Visible:** the child's card shows "Earning paused until 3:30 PM" (with the date if it is not today), and **History** records "Earning paused" (with the end time) and "Earning resumed". They change no balance.
  - **Storage:** `BankState.earningPausedUntil` and `LedgerEntry.until`; Room **database version 2** (two nullable columns, automatic migration from version 1, tested against a real version 1 file). The longest pause is 30 days.
  - A pause is not tied to the earning window: it simply delays earning, so a pause that ends before 06:00 changes nothing until the window opens.
- **Known gaps:** issue notifications stay until dismissed if the service has already stopped; dialogs are still not restored after rotation.

### TV readiness check (user request: a lost pairing went unnoticed, so no warnings showed)

- **When:** each time the home screen comes to the front, and again when Start is tapped. `TvClient.verify()` opens a new connection and reads the foreground app, changing nothing.
- **Lost pairing:** the app pairs again by itself with the remembered TV address (the TV may ask for OK). After a failed or ignored prompt it does not ask again by itself until the TV has worked once; a Pair button remains. A changed certificate is never accepted automatically.
- **Before a session:** the start buttons wait for the check. A failed check is explained in the dialog but does not block starting. The home banner stays quiet about a TV that merely does not answer (normal when it is off).
- **New address:** the TV's discovery identifier (the UUID in its SSDP `USN`) is saved when it is picked in Find my TV, or learned after a successful check. When a check fails, the app searches for that identifier and, if the TV has another address, saves it and moves the pairing. The pinned certificate must still match. Typing an address forgets the identifier. Needs the TV to answer SSDP; that the identifier stays the same across TV restarts is unverified.
- **Start message:** starting a session shows "Sam, your timer has started!" in the warning style chosen in Settings. If it cannot be shown, the session still starts and the parent sees an issue.
- **Limits:** it proves connection and pairing, not that a warning is drawn on screen, and does not check again during a session. Why the pairing was lost is not known. Not yet tried on the real TV.

## 9. Open questions and unknowns

1. ~~**Kasa plug model and firmware.**~~ **Resolved:** Kasa **EP10**, hardware 1.0, firmware 1.1.2, at **192.168.4.61** (editable in Settings). It uses KLAP. **Still to do by the user:** enter the TP-Link account email and password in Settings, then press "Test plug connection" (section 8, M4 status).
2. **LG webOS version and model.** M5 is built, but the port, input ids and manifest acceptance are still unverified on the real TV (run `WebOsLiveTvTest`, then pair and test from Settings). Partly known: webOS is **5.6.2** (reported by the user) and the TV software version is 04.64.00. The home screen says "Powered by ThinQ". webOS 5.x is the 2020 platform, and I expect SSAP on `wss://:3001` (with `ws://:3000` as a fallback), but that is unverified. Do not hard-code the port: M5 should probe both and record which one answers. TV model as typed by the user: "65jjun90000auj", probably an LG 65UN9000AUJ (2020, which fits webOS 5.x). Unconfirmed, so it may be a typo.
3. ~~**HDMI inputs.**~~ **Resolved:** the PS4 is on **HDMI 2** and **HDMI 3** is free for the lockout. Both are configurable settings (`ps4Input`, `lockoutInput`), defaulting to those values. If every input is ever in use, fall back to launching a built-in app.
4. ~~**Power-cut timing.**~~ **Resolved:** the plug turns off X minutes after the bank reaches 0 (X configurable, off by default). The alternative "cut when remaining time is at or below X" was rejected: it would cut before the child has used their time.
5. ~~**Earning during sessions.**~~ **Resolved:** earning continues during a session (confirmed by the user).
6. ~~**Child names and starting balances.**~~ **Resolved:** profiles are created in the app with settable starting balances, so no fixed list is needed.
7. ~~**Does lockout also cover the PS4 being turned back on?**~~ **Resolved: no standing guard.** Enforcement runs only while a session is in its lockout. The TV is in the living room and the parent can see it, so nothing watches the TV once a lockout is released or a session is stopped. Revisit only if the TV moves somewhere unsupervised.

8. ~~**Lockout at the end of a requested duration.**~~ **Resolved:** a chosen duration gets the warnings and the lockout. Free play uses the whole bank.
9. ~~**Manual adjustments above the cap.**~~ **Resolved:** the cap is configurable (default 60 min), and a separate bonus pool has its own configurable cap.

## 10. Risks and known limitations

- Cutting power on a running PS4 can corrupt data (section 5b).
- The kids can still use the TV's remote and power button. The lockout is re-enforced by the app but is not tamper-proof, and that is acceptable for a house rule where the parent is present.
- If the phone is off the home network, or the OS kills the app, enforcement stops. The foreground service, battery exemption and reconnect logic reduce this but cannot remove it.
- Protocols for the TV and the plug are undocumented or reverse-engineered. They can change with firmware updates, so keep each behind an interface with a clear error path.
- Some features depend on TV or plug settings being enabled. Document the setup steps in the README once they are known.

## 11. Out of scope for v1

Remote control from outside the home, multiple parent devices or accounts, a cloud backend, per-game tracking or automatic detection of which game is running, automatic detection of play through the plug's power draw, and parental PINs (all possible later).
