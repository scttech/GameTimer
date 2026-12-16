<p align="center">
  <img src="docs/images/gametimer-logo.png" alt="GameTimer" width="360">
</p>

# GameTimer

A private Android app that manages a kids' **game-time bank** and enforces it on an **LG webOS TV** and a **Kasa smart plug** powering a PS4. The parent is present and runs it on their own phone. Everything stays on the home network: there is no backend and no account in the cloud.

## Why - Behavior

One of the issues in my house is how earn kids game time.  Originally, a set time per day was
allotted and bad behavior reduced the allowed time.

However, we wanted to go with a reward system for good behavior.  So, rather than removing time,
the kids now earn time throughout the day.  For bad behavior the accrual of time may be paused.

## Why - Turning games off

Another issue is that when playing games turning them off is difficult for our kids.  First, we 
tried only telling them verbally that time was up.

Next, we tried setting alarms to let them know it was time to turn the games off.  These worked just
as well as asking them to turn it off.

As a next step, we used a Kasa plug to set a timer that would hard shut the console off.  This
worked well as a failsafe to force the console off.  However, the PS4 doesn't like being turned off 
that way.

## Solution

Introducing accruing time made it a little trickier to keep track of the time.  So, I wanted to 
create an app to handle that.

From there, it was a natural extension to include controlling the Kasa plug from within the app
allowing it to be shut down (if needed).

The next extension was to control the television.  Showing messages warning the kids that the time
was about to expire and that it would soon shut down.  Instead of a hard shutdown we can switch from
the HDMI that the PS4 is on to another one.

The benefits of this approach are:
* Provide alerts at 5 minutes and 1 minute of play left.  The modal displayed on the TV temporarily
interrupts the gameplay.  "Forcing" the child to acknowledge it.
* The kasa plug can still shutdown the PS4 if they "refuse" or are unable to disengage.

## How it works

- **Earning.** Each child earns 5 minutes per 4 hours, continuously, only between 06:00am and 19:00pm local time (20 minutes a day). 
A cap (default 60 minutes) limits the bank. A separate parent-granted **bonus** pool has its own cap. Play spends earned time first.
- **Sessions.** The parent starts and stops a session on their phone. A duration is optional: a chosen duration gets warnings and a lockout when it ends, and free play uses the whole bank.
- **Warnings.** A toast, modal, or both appear on the TV at 5 minutes and 1 minute remaining.
- **Lockout.** At zero the TV is switched to an unused HDMI input and muted. The app re-applies it while the lockout is active and releases it only from the app.
- **Power cut (optional, off by default).** After the bank runs out, the plug can be turned off after a configurable delay.
- **Balances come from timestamps**, never from tick counters, so they survive the app being killed.

## Setup

1. Install the app and add a profile for each child (with an optional starting balance).
2. **Settings → TV:** turn the TV fully on and press **Find my TV** (or type its address), choose the PS4 and lockout HDMI inputs, then press **Pair with TV** and approve the prompt on the screen with the TV remote.
3. **Settings → Plug:** set the plug's address. Newer Kasa plugs need the TP-Link account email and password they are registered to (stored encrypted on the phone). Use **Test plug connection** to check.
4. **Settings → Reliability in the background:** allow notifications and set the app to *Don't optimize* for battery, so the lockout still happens with the screen off.

Give the TV and the plug a reserved IP address in your router so the saved addresses stay valid.

## Security notes

- The TP-Link password and the TV's client key are encrypted with an Android Keystore key, kept in a separate file excluded from backup, and never logged or shown.
- The TV's self-signed certificate is trusted only for the one paired TV and only while it matches the fingerprint recorded at pairing. There is no global trust-all.
- Enforcement failures are never silent: an unreachable or refused device shows an error to the parent.
