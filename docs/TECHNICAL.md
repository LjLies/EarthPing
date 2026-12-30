# How EarthPing works

The technical side: the protocol it speaks with Google, earthquake feeds, how it stays
connected, and how it finds your location. For building and releasing, see [BUILDING.md](BUILDING.md).
See [Places and earthquake providers](PROVIDERS.md) for the proposed architecture.

## How the protocol works

This is a summary of the protocol as worked out by the
[quake-alert-listener](https://github.com/Juanipis/quake-alert-listener) project (see
[Credits](../README.md#credits)).

1. **Anonymous identity.** EarthPing sends a protobuf `POST` to
   `https://android.clients.google.com/checkin`, which returns an `android_id` and a
   `security_token`. This identity is separate from microG's. It is refreshed every
   `checkin_interval`, about 2 days.
2. **MCS connection.** EarthPing opens a TLS connection to `mtalk.google.com:5228` (or port 443
   as a fallback). It sends the version byte `41`, then a `LoginRequest`. Field 29 of that
   request lists the **topics** to subscribe to:
   - `ea.<S2 token>` of the **level-8 S2 cell** (about 40 km wide) that contains you;
   - three decoy cells.
3. **Alerts.** Google publishes each alert to the topics of the cells it affects. It arrives as
   a `DataMessageStanza` with a `rawData` protobuf (an *AlertBatch*). Each alert in the batch
   carries:
   - an id and issue time;
   - a mode (live, silent or test);
   - a type (5 = earthquake, 1 = public alert, 2 = SOS);
   - an area: intensity contours as polygons or circles, a compressed `S2Polygon`, or S2 cells;
   - localized texts;
   - for earthquakes, magnitude, epicentre, depth and **origin time**.

   From these, EarthPing estimates the local intensity (Allen, Wald & Worden 2012) and the
   P/S-wave arrival times.
4. **Liveness.** EarthPing sends heartbeats from exact `AllowWhileIdle` alarms, so they keep
   working in Doze. A heartbeat with no answer within 30 s means the connection is dead.
   Received message ids are acknowledged, so Google doesn't send them again.

## Earthquake feeds

An earthquake server is read over a WebSocket in [seismicportal.eu's format](https://www.seismicportal.eu/realtime.html),
which ShakePing extends with revision numbers, a confidence level (1 to 3), a magnitude range,
a mark for a magnitude that is probably far too high (`mag_doubtful`: warnings then leave out
the magnitude, distance and intensity) and `cancel`, `final` and `hello` messages (ShakePing's `docs/realtime-events.md`). EarthFeed's
[protocol](https://github.com/LjLies/EarthFeed/tree/main/docs/protocol) says `delete` instead of
`cancel`, and adds to each message where it is from and whether it is a warning or a report. One
parser (`feed/FeedMessage.kt`) reads all three. `feed/FeedAddress.kt` resolves the existing server
preference through provider declarations. SeismicPortal supplies its fixed URL and aliases.
The other sources have formats of their own, which their file in `provider/` turns into the
same messages. ExpTech sends Server-Sent Events instead (`feed/EventStream.kt`).
EarthFeed and ShakePing parse `name:port` as `ws://name:port/realtime_events/v1` and use `wss://`
for a bare name or port 443. An empty field leaves the feed off.

- **One alert model.** Google's alerts and feed events both become an `Alert` (`alert/Alert.kt`),
  so `AlertCenter` decides on them the same way. `sameQuake` (150 km, 90 s) merges the same quake
  from both sources into one warning; once Google's alert is in, the feed's revisions are ignored,
  so the warning doesn't swing between two estimates.
- **What concerns the user.** A feed sends every earthquake, so the app estimates the intensity
  (Allen, Wald & Worden 2012) at the user's location. III or more there, with the S-wave
  still to come (or passed less than a minute ago), qualifies for a personal warning
  from early warning sources. A report-only feed such as SeismicPortal gives an ordinary
  notification instead and cannot take over an active warning. A watched circle matches
  if the rounded MMI at its nearest point reaches the selected intensity or an epicentre
  inside it reaches the selected magnitude. Only enabled rules count. The nearest point
  uses the surface distance minus the radius, floored at zero, before accounting for depth.
  Overlapping matches produce one notification for the strongest estimated shaking.
  Existing watches start as points at MMI III. Google continues to use centre cells.
- **Fewer updates.** `FeedTracker` drops messages older than one already seen and passes a
  revision on only when something visible changed, or every 5 s, since ShakePing may revise a
  young event several times a second.
- **Connection.** `FeedClient` (Java-WebSocket) runs in the listener service and reconnects
  with a growing delay (5 s to 5 min), and at once when the network changes. It answers the
  server's pings, and sends its own with Google's heartbeat alarms, at the interval learned for
  the current network (see "Staying alive"); no answer within 30 s means the network dropped
  the connection, and it reconnects. The watchdog job pings it too, in case Google's
  connection is down. An event stream can't be pinged, so it counts as lost after 90 s of
  silence. The parser, tracker and client use no Android classes, for a future desktop version.
- **Push.** If the server's `hello` lists `push`, it also gives its VAPID key. With push on,
  EarthPing asks the UnifiedPush distributor for an endpoint bound to that key (the connector
  library makes the encryption keys on the phone), then sends
  `{"action":"register","device":…,"endpoint":…,"p256dh":…,"auth":…,"areas":[…],"world":…}`
  over the WebSocket. Centres are rounded to 0.1° and radii enlarged by 10 km for rounding.
  The phone checks the original circles. My location uses MMI III. Each watched rule
  uses either `mmi` or `mag`. Identical filters share a slot. With at most 20 filters,
  My location comes first, then one per watch in order (shaking first), then remaining
  rules. Unallocated rules still work on a live stream.
  EarthFeed takes the intensity as it is, and debug builds also ask it for test earthquakes.
  Its `connect` push, which tells a phone to connect to a source itself, isn't supported, so
  EarthPing doesn't list any source for it.
  The server answers `registered` with an expiry. From then on the WebSocket
  closes after 3 minutes without events (not while a warning is on or the app is on screen),
  and reopens on a push, when the app comes on screen, when the places change, and a day before
  the registration expires. A push carries the same message as the WebSocket and goes through
  the same `FeedTracker`, so a quake seen both ways is handled once.

## Staying alive

- A **foreground service** (`specialUse` type, plus `location` when allowed) keeps the
  connection open.
- **Onboarding** asks for unrestricted battery use, which also lets the service restart
  itself. It also asks for unrestricted background data if Data Saver is on, exact alarms,
  "Display over other apps", full-screen intents, Do Not Disturb access, and location (including
  "all the time"). Required items block onboarding until you grant them. The main screen keeps
  warning you about anything still missing.
- **Starts at boot**, before the phone is first unlocked: the service is direct-boot aware and
  keeps its state in device-protected storage. Until the first unlock, text-to-speech and
  microG's location may be unavailable; the last known location is used.
- **Restarts** happen after app updates, after the task is swiped away, a few seconds after a
  crash (more slowly if it keeps crashing), and from a 15-minute `JobScheduler` watchdog. The
  exact heartbeat alarms also restart the service if its process was killed. Only a force stop
  from the system settings keeps it stopped until the app is opened again.
- **Reconnects** happen right away when the network changes. After failures, EarthPing backs off
  exponentially (2 s → 10 min, with jitter) and makes **at most 30 attempts per hour**. It
  registers at most **3 new identities a day**, so Google's servers are never hammered. After a
  long outage you get a notification.

## Location

EarthPing uses the platform **network** location provider. This is coarse location; on microG it
is provided by UnifiedNlp. Passive fixes from other apps are used as well.

**GPS is used only sparingly.** It is tried only when the network provider has been silent for an
hour, for at most 60 seconds, and it stops at the first fix. Attempts back off from every 2 hours
to every 12 hours.

You can also set your location by hand. Precision doesn't matter much: the alert cell is about
40 km wide.

## Limits on estimated shaking

See the [five-model comparison](SHAKING.md) for the numerical runs, observed
threshold misses, sources and reproducible data behind these provisional limits.

EarthPing has used the hypocentral form of [Allen, Wald and Worden
(2012)](https://doi.org/10.1007/s10950-012-9278-7) since the initial Alertroid
commit (00e4602). ShakePing introduced it for push matching in f3aa5047.
ShakePing's older GlobalQuake acceleration and station intensity routines do
not directly predict Modified Mercalli intensity. The published Allen domain
is active crust, Mw 5.0–7.9, intensity II and up, distances below 300 km.
Feed magnitudes are not necessarily Mw. Results outside that domain are
extrapolations, especially for shallow events and distant great earthquakes.

### Why keep a bounded estimate?

[Teng, Baker and Wald (2022)](https://doi.org/10.1785/0120210150) compared
Atkinson and Wald (2007) and Atkinson et al. (2014) against central US data.
Both performed reasonably for M2–3 within 10 km. The latter performed better
farther away. Below M2 data were sparse. The models have separate western
and central US variants. This supports retaining small felt events but does
not validate a worldwide switch or a particular depth floor. Likewise the
[Baumont et al. (2018)](https://doi.org/10.1007/s10518-018-0344-6) models
are regional. Before adopting a regional model, compare against independent
felt and instrumental observations, including missed alerts as well as false
alarms, stratified by magnitude scale, distance, depth quality and region.

### Provisional application policy, shared with ShakePing push

* For intensity only, use a minimum depth of 1 km. A missing depth retains
  the 10 km fallback. Zero is ambiguous. Use the shallow bound rather than
  assuming that every reported zero means 10 km. Preserve reported depth,
  travel times, provider contours and independent magnitude filters.
* Use the closest point of the watched circle. For M2 and below use at least
  6 km hypocentral distance. Reduce this floor linearly to 5 km by M2.5
  and keep it there through M4. The 5 km value is the lower end of
  the 5–10 km fitting interval studied by Teng et al., chosen as an engineering
  guardrail. Their paper does not prescribe it. Taper the distance floor
  linearly to 1 km at M5 to avoid a sudden jump. Estimates for M5 and above
  at depths of at least 1 km in the published range are unchanged.
* Bound all estimates to I–8.31. The upper limit is the rounded M7.9 value
  at 1 km. Continue attenuation beyond 300 km instead of holding intensity
  constant. Clipping magnitude at 7.9 would reduce an M9 at 350 km from
  about VII to V. Keep the actual magnitude in the attenuation calculation.
* These are estimates, not measured maxima. They can understate very local
  shaking. Compare both clients before deploying, updating EarthPing first.
  Older phones could otherwise miss pushes they previously expected.

| M | Depth km | At epicentre before | Bounded estimate |
|---|---:|---:|---:|
| 1.6 | 0 | 6.83 | 1.86 |
| 1.6 | 3 | 2.83 | 1.86 |
| 2.0 | 3 | 3.40 | 2.43 |
| 2.1 | 3 | 3.54 | 2.62 |
| 2.5 | 3 | 4.11 | 3.40 |
| 4.0 | 3 | 6.23 | 5.53 |
| 6.0 | 10 | 7.25 | 7.25 |

A rule set to III matches an estimate of 2.5 or greater. For a watch containing
the epicentre, M1.6 at 3 km no longer triggers III. A magnitude-only rule can
still match. Test vectors are in QuakeRulesTest and ShakePing RegistrationTest.

### Near-field sensitivity check

Download this [2024 USGS catalogue query](https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&starttime=2024-01-01&endtime=2025-01-01&minlatitude=32&maxlatitude=42&minlongitude=-125&maxlongitude=-114&maxdepth=5&minmagnitude=1&maxmagnitude=4.9&producttype=dyfi&limit=2000)
and run `python3 tools/check-shaking.py catalogue.geojson`. Of 881 entries in
the sample, 174 were earthquakes with at least five responses and a positive
community decimal intensity (CDI). Use the same one-decimal magnitudes as
EarthPing. Assume a watched circle containing the epicentre for each event.
The GlobalQuake comparison applies ShakePing's separate GeoUtils PGA function
and MMIIntensityScale thresholds with a 1 km depth floor.

| Series | Median | III and up | V and up | VII and up |
|---|---:|---:|---:|---:|
| USGS event CDI | 3.40 | 162 | 20 | 0 |
| Original estimate | 4.59 | 166 | 91 | 27 |
| Bounded estimate | 3.68 | 141 | 48 | 2 |
| GlobalQuake PGA converted to MMI | 3.00 | 112 | 21 | 0 |

This tests how often a decision changes. Event CDI is a maximum from reporting
communities, potentially far from the epicentre. The sample favours populated
areas and felt events. These counts cannot establish a false alarm rate. 22
of the 25 lost III matches and six of the 43 lost V matches had CDI reaching
the respective rounded threshold. Treat the choice of floor as provisional.
A validation study needs site distances, independent data and other regions.
