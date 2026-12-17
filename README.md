# Meld

Android mode manager for automation tools. Define named collections of device settings ("modes") and activate or deactivate them individually — Meld resolves conflicts and always applies the correct combined settings.

<p align="center">
  <img src="docs/screenshots/1.png" width="23%">
  <img src="docs/screenshots/2.png" width="23%">
  <img src="docs/screenshots/3.png" width="23%">
  <img src="docs/screenshots/4.png" width="23%">
</p>

[Download from Releases](https://github.com/jhot21/meld/releases)

Requires Android 12 (API 31) or later.

---

## Contents

- [What is Meld](#what-is-meld)
- [Exclusivity Groups](#exclusivity-groups)
- [Launcher shortcuts](#launcher-shortcuts)
- [Why Meld Instead of Just Tasker](#why-meld-instead-of-just-tasker)
- [Installation](#installation)
- [Permissions Setup](#permissions-setup)
- [Blocking apps](#blocking-apps)
- [Usage from Tasker](#usage-from-tasker)
- [Usage with ntfy](#usage-with-ntfy)
- [Usage via Intent / ADB](#usage-via-intent--adb)
- [Reading Meld's state from another app](#reading-melds-state-from-another-app)
- [Building from Source](#building-from-source)

---

## What is Meld

Meld lets you define **modes** — named collections of device settings like volume, brightness, DND, dark mode, screen rotation, and more. You activate and deactivate modes individually; Meld figures out what settings to apply based on which modes are currently active and their priority order.

For example, you might have a **Focus** mode (DND on, low brightness) and a **Night** mode (dark mode, extra dim). Activating both at once works correctly — Meld resolves any setting conflicts by priority and applies the right combination. Deactivating one mode snaps the remaining mode's settings back into effect automatically.

## Exclusivity Groups

Some modes shouldn't take effect at the same time — for example, you only ever want one of **Home**, **Work**, or **Away** active at once, even if your automations briefly overlap them. Exclusivity groups handle this.

- A mode can belong to zero or more exclusivity groups. A mode in no groups always merges its settings in when active.
- Within a group, only the highest-priority active member applies its settings; other active members of that group are excluded until the winner is deactivated.
- A mode in multiple groups is included as long as it wins at least one of them.

Tap a group's chip in the Mode Editor to toggle a mode's membership, or type a name and tap **+** to create a new group and join it. Rename or delete groups from the **Exclusivity Groups** section of Settings. The mode list shows each mode's group chips for reference.

If you're importing an export from an older version of Meld that used the old "Exclusive"/"Shared" toggle, you'll be prompted to assign each former-Exclusive mode to a group during import (former-Shared modes import with no groups automatically, no prompt needed). Upgrading the app in place (rather than importing an export) migrates this automatically: all former-Exclusive modes are placed into one auto-created "Exclusive" group, preserving behavior.

## Launcher shortcuts

Toggle a mode without opening Meld. Long-press the mode in Meld's list and choose **Show as shortcut**,
then long-press the Meld app icon or search for the mode in your launcher. Tapping the shortcut
activates or deactivates the mode and shows a short confirmation.

Android caps how many shortcuts an app can publish (often 15); once every slot is used, the option is
grayed out until you unselect another mode. Your launcher decides how many it shows, and many show
only four on a long press.

## Why Meld Instead of Just Tasker

Tasker profiles activate settings but don't track state. If a Sleep profile sets volume to 0 and a Focus profile also sets volume to 0, deactivating Sleep would normally need a separate restore action — but how does Tasker know Focus is still active and still wants volume at 0?

Meld solves this by owning the state. It knows which modes are active at all times and always derives the correct settings from that combination. Tasker (or ntfy, or ADB) is your trigger layer; Meld handles the rest.

## Installation

### From Releases

Download the latest APK from [Releases](https://github.com/jhot21/meld/releases) and install it.

### Via Obtainium

Add `https://github.com/jhot21/meld` as a source in [Obtainium](https://github.com/ImranR98/Obtainium) to receive automatic updates.

## Permissions Setup

Meld needs three permissions to control device settings. Open **Settings** in the app to see which are granted and which are missing.

### WRITE_SETTINGS

Required for: volumes (notification and media), brightness, ringer mode, screen rotation, and display timeout.

1. Tap **Grant** next to Write Settings in the app
2. Enable **Modify system settings** for Meld in the system dialog

### WRITE_NOTIFICATION_POLICY

Required for: Do Not Disturb mode.

1. Tap **Grant** next to Notification Policy in the app
2. Enable **Do Not Disturb access** for Meld

### WRITE_SECURE_SETTINGS

Required for: dark mode, night light, extra dim, immersive mode, grayscale, haptic feedback, battery saver, and location mode.

This permission cannot be granted from a dialog. Use ADB or Shizuku.

**Via ADB:**
```sh
adb shell pm grant me.jhot.meld android.permission.WRITE_SECURE_SETTINGS
```

**Via Shizuku:**
If [Shizuku](https://shizuku.rikka.app/) is running on your device, tap **Grant via Shizuku** in the Settings screen. Shizuku must be set up separately — see its documentation.

### Settings that also require Shizuku

Some settings need Shizuku even after WRITE_SECURE_SETTINGS is granted, because Android restricts direct writes for them:

- **Extra Dim** — requires Shizuku on Android 12+ (the setting is restricted to system apps)
- **Keyboard Vibration** — requires Shizuku on devices where the OEM blocks direct writes
- **Media Volume at maximum** — requires Shizuku to bypass Android's safe media volume limit

If Shizuku is not available, these settings are silently skipped.

**Prevent hearing-limit volume drops** also requires Shizuku. Android estimates how much sound
your headphones have delivered over the past week and lowers media volume when it reaches its
limit, including through a USB-C adapter feeding a mixer or monitor board. With this on, Meld
resets that estimate every 30 minutes while the mode is active. This turns off weekly hearing
protection, including for real headphones. If Meld cannot reset it, you get a notification.

**Re-apply media volume when wired headphones connect** is for modes that are already active when
you plug in. Android keeps a separate volume for each kind of output, so connecting wired or USB
audio (including a USB-C adapter) or a line-out switches to the level last used there. With this on, Meld sets
the mode's media volume again, even if Media Volume Override is on. Headphones get that volume,
so take care with a loud mode: Android also keeps that level for the next wired headphones you
plug in, even with the mode off. Unplugging and Bluetooth change nothing.

## Blocking apps

A mode can list apps to block. While the mode is active, Meld suspends those apps through
Android's package-suspend feature, the same one Digital Wellbeing uses. Launching a blocked app
shows "App isn't available"; its notifications are held and reappear when it is unblocked.
Nothing is killed.

Blocking combines by union: if several active modes block apps, all of them are blocked. A mode
can only add blocks, never remove another mode's.

Blocking requires [Shizuku](https://shizuku.rikka.app/) running and granted. It does not need
WRITE_SECURE_SETTINGS. If Shizuku is not running, the rest of the mode still applies and the
notification says app blocking is unavailable.

Meld refuses to block essential apps, which do not appear in the picker: the launcher,
keyboard, dialer, Settings, System UI, Shizuku, Tasker, Meld, and the package installer (the
installer, settings and permission handlers are looked up on the device, so unusual ROMs may
differ). The Default mode cannot block apps.

Active modes are cleared at boot, so after a reboot apps stay blocked until Shizuku is running
again (started over ADB). Meld then releases them automatically. Meld only unblocks apps it
blocked itself (apps another tool suspended at the same moment Meld suspends them cannot be
told apart).

## Usage from Tasker

Install [Tasker](https://tasker.joaoapps.com/), then Meld's plugin will appear automatically in the Tasker plugin list.

### Actions

**Add to Context** — activates a mode by name.

**Remove from Context** — deactivates a mode by name.

In Tasker: add an action → Plugin → Meld → select the action → choose a mode name.

### State Condition

**Meld - Mode State** — evaluates to true when a specific mode is currently active. Use this in Tasker profiles as a condition, or in tasks to branch on mode state.

### Events

**Mode Activated** — fires when a specific mode is added to the active context.

**Mode Deactivated** — fires when a specific mode is removed from the active context.

Use events to react in Tasker when Meld changes state — for example, to update a widget, send a notification, or chain further actions.

### Example Profile

Activate Focus mode when headphones connect, deactivate when they disconnect:

- **Profile:** State → Hardware → Headset Plugged → Any
  - **Enter task:** Plugin → Meld → Add to Context → `Focus`
  - **Exit task:** Plugin → Meld → Remove from Context → `Focus`

## Usage with ntfy

Meld listens for broadcasts from the [ntfy](https://ntfy.sh/) Android app. Send a notification from any ntfy client and Meld will activate or deactivate a mode.

### Message format

| Field | Value |
|-------|-------|
| Body | Exact mode name (case-sensitive) |
| Tags | `meld` + one activate or deactivate tag |

**Activate tags:** `add`, `activate`, `active`, `on`, `enable`, `enabled`, `1`, `true`

**Deactivate tags:** `remove`, `deactivate`, `inactive`, `off`, `disable`, `disabled`, `0`, `false`

Messages are ignored if both an activate and deactivate tag are present, or if neither is present alongside `meld`.

### Example

Activate "Focus":
```
Body:  Focus
Tags:  meld,activate
```

Deactivate "Focus":
```
Body:  Focus
Tags:  meld,deactivate
```

The ntfy notification can be sent from any client — the official Android or iOS apps, a self-hosted ntfy server, the [ntfy CLI](https://ntfy.sh/docs/publish/), or any HTTP client posting to `ntfy.sh`.

## Usage via Intent / ADB

Meld accepts broadcast intents from ADB, Macrodroid, or any other app with broadcast permissions.

**Action:** `meld.intent.SET_MODE`

**Extras:**

| Extra | Type | Description |
|-------|------|-------------|
| `mode` | String | Exact mode name (case-sensitive) |
| `active` | Boolean | `true` to activate, `false` to deactivate (default: `true`) |

**ADB examples:**

```sh
# Activate "Focus"
adb shell am broadcast -a meld.intent.SET_MODE --es mode "Focus" --ez active true

# Deactivate "Focus"
adb shell am broadcast -a meld.intent.SET_MODE --es mode "Focus" --ez active false
```

## Reading Meld's state from another app

Other apps can read which modes exist, which are in effect, and which apps Meld has blocked, and be
told when that changes. Access is read-only and needs the `me.jhot.meld.permission.READ_MODES`
permission, which you approve with a one-time prompt.

**Permission.** A client declares `<uses-permission android:name="me.jhot.meld.permission.READ_MODES" />`
and requests it at runtime (`requestPermissions`). Android shows an Allow / Don't allow prompt. The
permission only exists once Meld is installed, so a client installed before Meld may need to be
reinstalled or relaunched before it can request it. Without the grant, queries throw
`SecurityException` and the broadcast is not delivered.

**What "active" means.** The modes whose settings are actually being applied: activated modes, minus
any that lost their [exclusivity group](#exclusivity-groups) to a higher-priority mode. The Default
(baseline) mode is never listed.

**Query.** Authority `me.jhot.meld.state` (your `applicationId` + `.state`):

| URI | Column | Rows |
|-----|--------|------|
| `content://me.jhot.meld.state/modes` | `name` | every non-default mode name, alphabetical |
| `content://me.jhot.meld.state/active` | `name` | names of modes in effect, alphabetical; no rows when none |
| `content://me.jhot.meld.state/blocked` | `package` | packages Meld has actually suspended, alphabetical; no rows when none |

Mode names are case-sensitive and are the same identifier `meld.intent.SET_MODE` uses.

`/blocked` reports the recorded set, not the desired set: the apps Meld has actually suspended, which
is also exactly what it will later unsuspend. Apps that active modes ask to block but that Meld has
not suspended (for example because Shizuku is down) are not listed. If Meld cannot be queried (for
example before the device is first unlocked, when Android does not start the provider, or when Meld
is not installed) you get a `null` cursor or an exception, never an empty result. Treat both as
"unknown" and keep your last known state; do not write `cursor ?: emptyList()`. This matters most
for `/blocked`, where treating an empty result as real would make a launcher un-hide everything. The
first query can start Meld's process, which shows Meld's background-service notification.

**Change broadcast.** Whenever the set of modes in effect changes (from any source: the app, intents,
ntfy, Tasker, priority or group edits, deleting a mode, import), Meld sends:

| | |
|---|---|
| Action | `meld.intent.MODES_CHANGED` |
| Extra `modes` | `String[]` of active mode names, alphabetical, empty array when none |

Only receivers registered at runtime in apps that hold the permission get it. Register from
process-level code (for example `Application`, not an Activity) with `RECEIVER_EXPORTED`; on Android 14
and later nothing is delivered otherwise. Treat the broadcast as a nudge: re-query the provider when it
arrives, and read the provider when your process starts, since a stopped process misses broadcasts.
The first state change after Meld's process starts always sends, even if the set did not change. Adding, renaming or deleting an inactive mode does
not send one (read `modes` when you show a picker), and neither does the reset of active modes at
device boot, which happens before any client could be listening.

**Blocked-apps change broadcast.** After a suspend/unsuspend pass completes and the set of suspended
packages changed, Meld sends:

| | |
|---|---|
| Action | `meld.intent.BLOCKED_APPS_CHANGED` |
| Extra `packages` | `String[]` of suspended package names, alphabetical, empty array when none |

It is sent only when such a pass changes the set, never when a mode changes, so a launcher never
hides an app that is not blocked yet. Delivery rules and permission are the same as for
`MODES_CHANGED`: re-query the provider when it arrives.

A launcher can alternatively read `ApplicationInfo.FLAG_SUSPENDED` or use `LauncherApps` callbacks,
but those also cover apps suspended by other tools, not just Meld's recorded set.

## Building from Source

```sh
git clone https://github.com/jhot21/meld.git
cd meld
./gradlew assembleDebug
```

Requires Android Studio or the Android command-line tools. The project targets Android 12+ (minSdk 31, targetSdk 35).
