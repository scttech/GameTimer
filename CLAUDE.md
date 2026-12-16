# CLAUDE.md

Private Android app (Kotlin) that manages a kids' game time bank and enforces it on an LG webOS TV and a Kasa smart plug powering a PS4.

**Read `docs/PROJECT_SPEC.md` first.** It holds all decisions, bank rules, architecture, roadmap and open questions. Keep it updated as decisions are made. Update section 9 when an open question is resolved.

## Core rules (summary)

- Earning: 5 min per 4 h, continuous drip, only between 06:00 and 22:00 local time (20 min/day). Configurable cap (default 60 min). Separate bank per child, plus a separate parent-granted bonus pool with its own cap. Play spends earned time first.
- Sessions: manual start/stop on the parent's phone. A duration is optional: a chosen duration gets the warnings and a lockout when it ends, and free play uses the whole bank. TV toast warnings at 5 min and 1 min remaining. At 0, lock the TV screen (switch to a lockout input and mute), re-enforce it while the lockout is active, and release it only from the app.
- Optional, configurable power cut of the Kasa plug after the bank runs out (off by default).
- Everything is local on the LAN. No backend.

## Working agreements

- Build in the order of the roadmap in the spec. The bank engine (a pure Kotlin function) comes first, with thorough unit tests, before UI or devices.
- Keep the domain layer free of Android classes. Inject a clock and a time zone so time is testable.
- Compute balances from timestamps, never from tick counters.
- Put the TV and the plug behind interfaces (`TvClient`, `PlugClient`) with fakes for tests.
- The protocol details in the spec were written from memory. Check them against real sources (`python-kasa`, `aiowebostv`, `bscpylgtv`) and against the actual devices before relying on them. Do not guess at protocol bytes or URIs. Say so when something is unverified.
- Never fail silently on enforcement. If the TV or plug is unreachable, surface a clear error to the parent.
- Do not trust-all TLS globally. Scope any self-signed certificate handling to the TV's host.
- Prefer small, reviewable changes. Run the unit tests after each change.
- Ask before adding dependencies beyond those listed in the spec.

## Things still unknown (ask the user, do not assume)

Kasa plug model and firmware, LG webOS version, which HDMI input the PS4 uses, the children's names, and the exact meaning of the power-cut threshold. See section 9 of the spec.
