# EarthPing

Earthquake early warnings and public alerts for Android, **without Google Play Services**.

EarthPing listens to the push broadcasts Google sends for the Android Earthquake Alerts
System. It talks to Google's push server directly, so it works with microG or with no
Google software at all. It is 100% free software (GPL-3.0-or-later). Its only dependencies
are AndroidX AppCompat and Preference and Material Components (Apache-2.0), and
[MapLibre](https://maplibre.org) for the map (BSD-2-Clause).

> [!CAUTION]
> EarthPing is unofficial. It relies on an undocumented Google service that can change or stop
> at any time, and it is not a certified warning system. Keep your phone's official emergency
> alerts enabled.

<p align="center">
  <img src="docs/images/alert-screen.webp" width="30%" alt="The full-screen warning: seconds until strong shaking, and a map with the epicentre, the intensity areas and the P- and S-wave fronts">
  <img src="docs/images/real-alert.webp" width="30%" alt="A real alert: the notification and the alert map for a magnitude 4.7 earthquake near Tonosí, Panama, on 27 November 2026">
  <img src="docs/images/main-screen.webp" width="30%" alt="The main screen: connection state, watched areas and recent alerts">
</p>
<p align="center"><sub>The full-screen warning (shown with a real alert's data); a real alert received for a watched place in Panama on 27 November 2026; the main screen.</sub></p>

## Installing

- **F-Droid:** add the [LjL-Droid](https://github.com/LjLies/LjL-Droid) repository by opening
  [this link](https://fdroid.link/#https://ljlies.github.io/LjL-Droid/repo?fingerprint=A54E24739F3816E0BDD8DCBF87FB3B72E744462E4E4E8DE1A5914713F6190DE0)
  on the phone, then install EarthPing from F-Droid (or another F-Droid client). Updates then
  arrive like any other app's.
- **APK:** download `EarthPing-<version>.apk` from the
  [latest release](https://github.com/LjLies/EarthPing/releases/latest).

The APK is about 100 MB because it carries its own world map, so the map appears instantly when
an earthquake strikes, even without an internet connection.

Both are the same APK, signed with the same key, so you can switch between them. Android 8.0 or
later is needed.

## What it does

- **Your location.** When an alert arrives for your area, EarthPing:
  - sounds a siren on the *alarm* stream at full volume, which Do Not Disturb lets through
    unless it is set to silence alarms too. Up to Android 14, with your permission, it lifts
    such a setting for the alert and then puts it back; Android 15 doesn't let apps do that,
    so EarthPing tells you afterwards when alarms were silenced;
  - shows a full-screen warning, even over the lock screen and with the display off. The
    warning has an offline map with the epicentre, your position, Google's intensity
    contours (MMI 5+/4/3) and the **P- and S-wave fronts moving outwards**;
  - counts down the **seconds until the S-wave** (the strong shaking) on screen, in the
    notification, and by **text-to-speech** when a TTS engine is installed;
  - updates the warning in place when Google revises the magnitude or area seconds later.
- **Watched places.** In Places, tap a name to edit it or add a place by search,
  coordinates or a long press on the map. Drag a place by its handle to reorder, or use the arrows on TV.
  Search previews a location. Save confirms it. To remove a place, open it and tap the trash icon.
  Google uses its own rules for the centre cell of the first three distinct watched
  areas outside your own. Unused slots get automatic privacy decoys.
  - **Earthquake feeds** can watch a point or a circle. Choose minimum expected shaking
    anywhere inside it, a minimum magnitude for epicentres inside it, or both. Either
    rule can notify. A zero radius keeps a point. My location always stays a point.
  - **Push from an EarthFeed or ShakePing server** accepts 20 filters. My location comes first, then one filter per
    watched area in priority order, then any additional magnitude rules. Identical
    filters share a slot. Rules beyond the limit need a live connection. A live feed
    checks every place. Watched alerts have no countdown.
- **Other public alerts.** Google uses the same channel for floods, storms, fires and similar
  alerts ("crisis alerts"). You are notified about the ones for your area and your watched places.
- **Settings → Sources.** Choose Automatic, Always enabled or Disabled for each
  source. Sources can run together. Enter the address (`name:port`) of an
  [EarthFeed](https://github.com/LjLies/EarthFeed) or
  [ShakePing](https://github.com/LjLies/ShakePing) server, or also
  select any of the sources below. EarthFeed relays several of them over one connection. Confirm the recipient before connecting.
  Changing the push server requires turning on push again. Adding a catalogue leaves push alone.
  - Existing manually selected feeds stay enabled. In Automatic, Google and a
    configured EarthFeed or ShakePing stay available for warnings. SeismicPortal is useful for
    worldwide reports, circles and watches outside Google's selected cells.
    The regional sources (Wolfx, P2PQuake and ExpTech) connect only while they cover
    your location or a watched place.
    EarthPing offers a review when a source you haven't enabled would be useful. The notification
    is silent unless none of your sources is known to give early warnings where you are.
    Dismissing it changes nothing. "Reset sources" forgets your choices and starts over. You can also review suggestions in Places or Settings.
  - A ShakePing and Google warning for the same earthquake can merge into one
    warning. Once Google has sent one, Google's updates lead.
  - ShakePing rates each estimate from a first guess to well constrained. "Full warning from"
    sets which one sounds the alarm; earlier ones show a quiet notification. If ShakePing
    later withdraws a detection, the warning stops and says so.
  - "Earthquakes anywhere" notifies you of every earthquake above a magnitude, wherever it is.
  - Google, EarthFeed, ShakePing, Wolfx, P2PQuake and, on the US West Coast, USGS can give a warning. What a
    source sends too late for that is a report: with reports, you get notifications for watched places and
    "earthquakes anywhere". An earthquake reported by several of them is notified once, unless
    a later report is clearly stronger, or so much weaker that you wouldn't have been notified. It
    also tells you if the earthquake is withdrawn.
    Early warning services may start with a rough first guess: except for a warning at your
    location, you are notified only once the estimate is surer.

    | Source | Covers | Gives |
    | --- | --- | --- |
    | Wolfx | Japan, China | Early warnings of the Japan Meteorological Agency and of the China, Sichuan, Fujian and Chongqing earthquake administrations |
    | P2PQuake | Japan | Public early warnings and reports of the Japan Meteorological Agency |
    | ExpTech | Taiwan | Reports of the Central Weather Administration (CWA) |
    | SeismicPortal | Worldwide | Reports collected by the EMSC |
    | USGS | Worldwide, most detailed in the US | Reports of the US Geological Survey and US regional networks. ShakeAlert detections on the US West Coast, usually too late for places near the earthquake |

    Wolfx (data source: [Wolfx Project](https://wolfx.jp)), [P2PQuake](https://www.p2pquake.net)
    and [ExpTech Studio](https://exptech.dev) are unofficial relays, and EarthPing is not
    affiliated with them or with the agencies. A Japanese warning issued without an epicentre
    can't be shown. P2PQuake advises against relying on it for early warnings, which can be late or
    missing. These servers see your IP address, and EarthPing sends them no locations.
  - Each connection keeps the phone's radio busier than Google's alone, so it uses more battery,
    USGS and ExpTech the most.
    With **Prefer push delivery**, an EarthFeed or ShakePing server instead wakes EarthPing through a
    [UnifiedPush](https://unifiedpush.org) distributor app of your choice (for example ntfy,
    a microG-based one, or Conversations), and EarthPing closes its connection when no
    earthquake is going on. This needs a distributor installed, and a server that offers push.
    Only one server can do this: EarthFeed if you have both. EarthPing asks about it when you
    connect such a server, if you have a distributor. The switch is in the settings.
- **History map.** Recent alerts are listed on the main screen and shown on a map, each with
  the latest magnitude, epicentre, depth and estimated intensity that Google sent for it.
- **Test mode.** Choose a delay, the seconds until shaking and a magnitude. EarthPing then
  stages a complete alert near you, so you can rehearse it, including with the screen locked.

## On Android TV

EarthPing installs on Android TV and Google TV and appears on the TV's home screen. Everything
works with the remote:

- The selected button or setting has a ring around it.
- The warning screen is laid out for a TV: the countdown takes up most of its left half, so it
  can be read from across the room. **OK** on the remote stops the alarm.
- To pick a place on a map, select the map and press **OK**; the arrows then move it, with a
  cross in the middle, and **OK** again puts the place at the cross (**Back** cancels). The
  **+** and **−** buttons in the map's corner zoom, as do the channel and page keys.

What is different on a TV:

- **Location.** Most TVs have no location provider, so set your location by hand (Places →
  My location, or **Set location** on the main screen while no location is known). Location access
  is not required there.
- **The warning over what you are watching** needs the "display over other apps" permission.
  Many TVs have no settings page for it; it can then be granted from a computer with
  [adb](https://developer.android.com/tools/adb):
  `adb shell appops set io.github.ljlies.earthping SYSTEM_ALERT_WINDOW allow`.
  Without it, Android may keep the warning screen from appearing, but the alarm and the spoken
  countdown still play.
- **Notifications** don't pop up on a TV, so a discreet "earthquake nearby" notice and later
  updates also appear briefly as a message at the bottom of the screen.
- **Sound.** The alarm and the spoken countdown play at the TV's own volume, and the programme
  being watched pauses or quietens meanwhile. "Full volume" turns the TV's volume up to the
  maximum during a real alert (the preview on the Tests page never does). If the volume is set
  on an amplifier or soundbar instead of the TV, EarthPing can't change it.
- **Unrestricted battery use** has no dialog on a TV. It is only recommended there, and can be
  granted with `adb shell dumpsys deviceidle whitelist +io.github.ljlies.earthping`.
- Settings that a TV doesn't have (Do Not Disturb access, silent mode and similar) are left out.
- A TV in standby can neither show nor sound a warning. EarthPing on a TV is an addition to a
  phone, not a replacement.

## Languages

English, Italian, Spanish, Turkish, Greek, Indonesian and Traditional Chinese. The Spanish,
Turkish, Greek, Indonesian and Chinese texts are first drafts that native speakers have not
reviewed yet. On Android 13 and later, choose the app's language in the system settings
(Settings → Apps → EarthPing → Language). On older versions, choose it in EarthPing's own
settings. The spoken warnings have their own language setting, so the app can be in one
language and speak in another.

## Privacy

- **Sent to Google:** the topics, meaning your ~40 km cell mixed with three decoys, plus an
  anonymous checkin. By default the checkin uses a generic device profile, not your phone's
  build fingerprint.
- **Earthquake server:** if you add one, it sees your IP address while EarthPing is connected.
  Without UnifiedPush, the phone filters the full stream locally without sending locations
  to that server. Enabling UnifiedPush also sends a registration over the live connection.
  The earthquake server receives your location and watched places rounded to 0.1°, radii,
  thresholds, any worldwide magnitude, a device ID, the push address and encryption details.
  No decoys are added to these filters. Sources shows whether registration is current.
  The push messages are encrypted for the phone, so the distributor's server sees only their
  size and timing.
- **Maps** are offline: the world map is inside the app, and nothing is downloaded to show it.
- **Location** comes from the network location provider; GPS is used only rarely and briefly,
  when nothing else works. You can also set it by hand.
- **Diagnostics** (in Settings) stay on the phone until you share them, as a file or as text.
  Your location and places, and IDs and addresses, are left out unless you add them. The
  log still names the earthquakes you were alerted to, which can hint at your area.
- **Nothing else** is collected, and there are no analytics.

## More

- [How EarthPing works](docs/TECHNICAL.md): the protocol, staying connected, location.
- [Building EarthPing](docs/BUILDING.md): building, tests, releases, F-Droid.

## Credits

Google's protocol for these alerts was reverse-engineered by the
[quake-alert-listener](https://github.com/Juanipis/quake-alert-listener) project. It found that
phones subscribe to S2-cell topics on Google's push server, decoded the alert format for
earthquakes and other public alerts, and verified it against real alerts. EarthPing is an
independent implementation based on those findings, and uses two of the alert payloads it
published as test data.

The offline map uses [OpenStreetMap](https://www.openstreetmap.org/copyright) data (© OpenStreetMap
contributors, ODbL) as packaged by [Protomaps](https://protomaps.com), drawn by
[MapLibre](https://maplibre.org) with Protomaps' style (BSD-3-Clause), Noto Sans fonts (SIL Open
Font License) and icons derived from MIT-licensed [tangrams/icons](https://github.com/tangrams/icons).

The interface icons are Google's [Material Symbols](https://fonts.google.com/icons) (Apache-2.0).

Ideas for keeping the connection alive also come from [microG](https://github.com/microg/GmsCore)'s
GCM client.

## Licence

GPL-3.0-or-later. See [LICENSE](LICENSE).

The alert sounds are also released under CC0: `notice_chime.wav`, `update_chime.wav`, and the siren, chimes and
beeps that `AlarmPlayer.kt` synthesizes.
