# Places and earthquake providers

See [Places UI and device checks](PLACES-UI.md) for interaction decisions and phone feedback.

Design for incremental implementation. [How EarthPing works](TECHNICAL.md) describes the
shipping behaviour. In particular, the original three watched slots and single feed address are
migration inputs. They should never become limits on the number of saved places or sources.

## What people see

Places starts with **My location**, either detected or set by hand. It is always a point.
Only this point drives personal warnings and the countdown. Below it, show saved places in
priority order. Support dragging and Move up/down with a TV remote. A place has a stable ID,
name, centre, radius (zero for a point) and notification criteria. Reordering preserves its ID.
Use one map editor with a radius control. Watched matches give ordinary notifications.

Offer two independent rules, **Shaking in this area** (minimum Mercalli intensity)
and **Epicentres in this area** (minimum magnitude). Either can trigger a notification.
My location always uses shaking for personal warnings. For watched places default to
accepting reports and offer **Prioritise for early warning**. Reserve the personal point first, then allocate
limited warning cells and push filters to these watches in list order before the rest.
Keep the saved list order unchanged. This preference never authorises a new provider.
If only reports are available, keep delivering useful reports and show “Reports only,
early warning unavailable”. A catalogue cannot fulfil this requirement. Even an EEW
provider cannot guarantee positive lead time for a particular earthquake.

Show saved places even when coverage is unavailable. When Tokyo is both home and watched,
show both roles even if they share one subscription. Show effective coverage per place, e.g.
“Entire area”, “Centre only”, “While connected”, “Waiting for permission” or “No free slots”.
A detail view explains which sources are active and why. Keep decoys out of this list.

Sources offers **Automatic** (default), **Always enabled** and **Disabled** per configured
instance. Automatic responds to travel and all saved places. Always enabled bypasses geographic
recommendations. Neither mode bypasses consent, missing configuration or capacity. Disabled wins
over recommendations. Keep a source needed by a watched place when the user travels.

### Source settings and server addresses

List sources from the registry. Show the selected mode and effective state separately,
including missing configuration, pending consent, connection and push availability.
Open a source for its mode, endpoint when editable, coverage, attribution and disclosures.
Show why it was recommended, including a worldwide request even when all local places
already have good coverage. Keep the consent review accessible from Places and Sources.

The plugin declares its endpoint. Managed transports such as Google MCS handle their
own connection details. A fixed feed supplies a URL such as SeismicPortal's. Neither
needs a textbox. An editable feed supplies a parser and optionally a suggested address.
EarthFeed and ShakePing accept a host, host and port, or URL and currently suggest no server.
Only one of them is registered for push: EarthFeed if both are active, after separate consent.
A suggestion is a hint. Never use it when the field is empty, probe it, overwrite an
existing address on upgrade or infer consent from its presence. A future Sources
editor should offer an explicit action to copy a suggestion into the draft.

Each WebSocket provider has its own approved address and independent socket lifecycle.
Keep one configurable instance per plugin. Push registration is still scoped to the sole
push-capable provider. Before adding another push adapter, separate credentials,
callbacks and subscription acknowledgements by recipient.

### Location disclosure and future decoys

A whole stream can share a socket with a location-bearing subscription. ShakePing
streams all events for local filtering. With separate UnifiedPush consent, EarthPing
also sends registration and filter updates on that same WebSocket. The earthquake
server sees the rounded areas, radii, thresholds, device ID, delivery endpoint and
encryption parameters. The distributor transports encrypted notifications. Sources
shows server registration separately from socket status. Registration requires an
unexpired acknowledgement for that recipient and does not prove end-to-end delivery.

Plan privacy decoys for **every provider and delivery mode that receives locations**,
including server-side push filters. ShakePing currently receives no decoys. Each
adapter should declare support, geometry, capacity and costs. Allocate real areas
first, including both rules where requested. Never displace a real subscription.
Mix eligible synthetic areas with real ones without identifying the personal point
by position. Exclude decoys from monitoring and local alert decisions. Account for
extra wakes and traffic, explain the limits before consent, and test that decoy-only
matches never trigger an alert unless an independent real rule also matches.
Whole-stream delivery with no location input needs no decoys.

### Shared alert preferences

- **Full warning from** sets a common confidence preference for personal warnings.
  A plugin maps rated estimates to the common levels. An unrated warning does not
  wait for a confidence update. Preserve quiet early estimates and let escalation
  cross the alarm threshold. Keep loudness, siren and interruption controls in Settings.
  A future personal information threshold must be independent of the alarm threshold
  so a quiet-notice preference cannot prevent a personal warning.
- **Other notifications** (watched places, earthquakes anywhere) wait for confidence 2,
  whatever that preference says. The log says what was held back.
- **Prefer push delivery** expresses a preference where supported. Check the actual
  distributor, server capability, registration acknowledgement and expiry. Enabling
  push never grants permission to share a location with a new recipient.
- **Earthquakes anywhere** sets one magnitude threshold. Match it locally on every
  applicable report independently of personal and watched matches. On a whole stream
  no remote filter is needed. ShakePing push also sends the threshold in the separate
  `world` field. Turning it off removes that field without dropping area filters.
  A point subscription alone cannot fulfil worldwide coverage. A regional feed can
  contribute reports without providing complete coverage. Avoid redundant global streams.

### Battery review

Compare the existing and proposed connections after combining all reasons for each
source. Warn before a watch edit, worldwide request, push setting or source choice
would add an ongoing connection or keep a previously sleeping one open. Explain which
source needs it, why, and which coverage would be lost by declining. Allow saving the
place or preference without starting that connection. Avoid prompting for each extra
rule on a stream that is already running. A very low worldwide threshold can also
cause frequent push wakeups, even when no new connection is required.

Base this on actual incremental work. EarthPing currently maintains its own Google
connection. A future shared microG transport could have a lower incremental cost.
Never infer shared delivery from the provider name. Keep a working fallback during
temporary push failures and re-evaluate persistent degradation without repeated prompts.

For travel, immediately activate a relevant personal EEW source in Automatic mode
when approval already covers that instance, delivery and disclosure, including any
required persistent connection. No second battery prompt on each border crossing.
Disabled sources and declined scopes stay off. Use the grouped notification below
for missing consent. A catalogue recommendation alone cannot use the EEW exception.

### Current Sources implementation

Approved providers run concurrently. Older addresses retain Always enabled behaviour.
Changing or disabling the push recipient clears its local registration. Accepting a source
that becomes the push recipient is followed by the push consent, if a distributor is installed. Adding or removing
a separate catalogue leaves that registration and the live warning socket alone.
Unregistering at the old server is best effort when connected. The previous registration
can remain at the server until expiry.

Automatic keeps the existing warning sources available because geographic
uncertainty alone is unsafe grounds to stop them. An approved report feed can
enter standby. When no server is configured, a worldwide threshold, watched
circle or watch outside the selected Google cells can suggest a fixed catalogue
feed. Recompute on edits and movement. A notification opens the same
review as Settings and Places. It is quiet, unless a suggested source
could warn at the user's own location and no enabled one is known to. Then it names the source and
sounds, at most once a day. Disabled choices are excluded. The initial
disclosure covers the ongoing connection and its potential battery cost.

Wolfx, P2PQuake and ExpTech are regional: their coverage file lists the regions whose
earthquakes they report. `SourcePolicy` compares these with the F-E regions around My location
and every watched circle. Within `NEAR_KM` (light shaking, IV, from magnitude 7) a source is
recommended and counts as cover for that place. An approved one in Automatic is disconnected
only beyond `REACH_KM` (the same for magnitude 8). Without any known place, a regional warning
source stays connected. USGS in Automatic connects near the US West Coast, for ShakeAlert, or when a worldwide
catalogue is needed. A worldwide threshold never needs a regional source. These sources are
recommended even when a server is configured. USGS is a second worldwide catalogue with frequent
traffic, so it is offered in Sources and never recommended.

Reports from different agencies within 150 km and 90 seconds are one earthquake. The first
one notified leads, and others are ignored unless at least 0.5 magnitudes stronger.
`Provider.agency` tells agencies apart inside one feed.

`Provider.product` tells warnings from reports inside one feed. A P2PQuake 551 report gives the
time to the minute, so it never starts or moves a countdown. Every other message of a warning
source can, if shaking could still be on its way.

Wolfx and P2PQuake both relay JMA's warnings, with JMA's event ID, so `JmaWarning` gives them one
ID. Whichever relay has the newer bulletin revises the warning, and a cancellation from either
one withdraws it. P2PQuake advises against using its warnings, and its consent text says so. It is
a second route when Wolfx is down or slower, without JMA's earlier forecasts.

`SourcePolicy.warns` decides per place whether a source counts as early warning, from its
`early_warning` coverage. USGS counts only near the US West Coast, and Google only within 100 km
of regions where it is known to send alerts. Places and
Sources list warning sources first. This is for display and for Automatic. It never suppresses a
warning. The North Pacific region (611) is ignored, because it reaches from Japan to California.

Future work includes scope-versioned consent records and
connection health scoring. The worldwide threshold already applies both to
local matching and to the ShakePing registration.

## Provider contract

Bundle trusted Kotlin plugins at build time. Target one source file per new adapter plus
optional coverage data and localised resources. Generate a deterministic registry from plugin
declarations, failing the build on duplicate stable IDs. No downloaded executable code.
The UI reads the registry. A plugin whose messages have their own format overrides
`Provider.parse`. A plugin describes:

- Stable provider ID, display name, configuration fields, default priority and disclaimer.
  Scope credentials, consent, push identities and runtime data to a configured instance.
- Products (early warning, rapid report, context, public alert) and delivery modes. Each mode
  declares subscription geometry, capacity, supported filters, what leaves the device,
  precision and any decoy policy. A single provider can have several modes.
- Bundled coverage and optional runtime updates, by product and original source.
- Connection lifecycle, translation to wire requests, canonical subscription keys, and
  normalisation of events, revisions, tests, cancellations and attribution.

The core owns preferences, consent, planning, local matching, warning arbitration and display.
Plugins receive only approved assignments. Reconcile desired and acknowledged subscriptions
by key. Ignore stale callbacks after configuration changes. Retry failed updates with backoff,
keep working coverage during handover where permitted and surface failures. Drop obsolete
registrations on revocation. Never interrupt an active warning merely because a plan changed.

| Delivery | Subscription | Implication |
| --- | --- | --- |
| Google MCS | Four distinct point cells | Coalesce identical cells. The adapter fills unused slots with privacy decoys. |
| ShakePing push | Up to 20 circles including My location | Round centres and enlarge the wake area to cover rounding error. Match precisely on device. |
| ShakePing live WebSocket | Whole stream | Local filtering. Do not promise push for overflow when the socket sleeps. |
| SeismicPortal live WebSocket | Whole stream | Rapid reports. No location upload required. |
| Wolfx live WebSocket | Whole stream | Early warnings for Japan and China over one connection. |
| P2PQuake live WebSocket | Whole stream | JMA public warnings (code 556) and reports (551). Two connections per IP address. |
| USGS PDL live WebSocket | Whole stream | Catalogue updates and ShakeAlert detections, with IDs per contributing network. |
| ExpTech event stream (SSE) | Whole stream | CWA reports. Cannot be pinged. Dead after 90 seconds without data. |

### Goal: Google as one module among many

Google should be a module like the others, and nothing outside the modules should treat it specially. Where the
order of sources matters, the shared code may know about priority: a source that is pinned first, or ranked higher
(see [Allocating scarce slots](#allocating-scarce-slots); source ranking isn't implemented yet). Google may well be that source, but because of its rank,
not its name. So shared code has priority-specific code at most, never Google-specific code.

Don't add a workaround that only makes the result look alike. If a rule should hold for every source, put it where
every source passes. If a source needs something else, let its module declare it.

What is still special, as of December 2026:

- **Delivery:** `AlertCenter.handle` takes Google's alerts and `onFeedEvent` everyone else's. They meet only at
  `notifyReport`.
- **Rules:** an alert from Google for a watched place is notified without checking the place's rules, because Google
  has already chosen whom to tell. A module could declare that its alerts are already selected.
- **Leading a warning:** once Google has the earthquake, `onFeedEvent` ignores the revisions of others
  (`Source.GOOGLE`). This should become a comparison of priorities.
- **Missing warnings:** `SourcePolicy.missingWarnings` checks Google apart from the other sources, with a wider reach.
- **Slots:** `Places` plans Google's cells by itself, with `GoogleProvider.MAX_CELLS`.
- **Data:** `Alert.google` holds fields that shared code reads, such as cells and the issuer.
- **Texts:** the map card says "Updated … by Google" for every source.

### Sources left out

[EarthFeed](https://github.com/LjLies/EarthFeed) surveys these and more. They are not connected directly because:

- **CWA early warnings through ExpTech.** ExpTech answers without credentials, but its
  [rules](https://exptech.dev/llms.txt) make this data available only under a separate contract.
- **Canada's NAAD.** A plain TCP feed for distributors, with every other public alert and no
  epicentre in the messages seen. It suits a server.
- **DMDATA and SASSLA.** They need an account or a server that receives callbacks.

## Matching a circle

Declare the meaning of each remote filter separately from its shape. A circle might
select epicentres, expected shaking anywhere inside it, or an agency-defined warning
area. ShakePing uses magnitude for the first and intensity for the second. If both rules
are requested, use a remote union when supported. Otherwise prefer one broader request
and local filtering. Surface any unsupported rule. Never silently turn OR into AND.

For an epicentre-only subscription serving a shaking rule, add the estimated reach of
the requested intensity to the watched radius before translating geometry. For example,
if MMI IV starts at 3.5 after rounding, solve for 3.5. Use a conservative envelope over
plausible magnitudes and depths for the source, accounting for finite rupture, model
uncertainty and position rounding. Do not use the minimum event magnitude as the maximum
scenario. Prefer the whole stream when feasible. If the reach is unbounded, the model
is out of range or the provider caps the request, treat the result as partial coverage.
The 2,000 km upper bound in Geo.radiusForMmi is a drawing limit. Extrapolating the median
crustal model to great earthquakes and teleseismic distances cannot establish safety.

A point provider gets the centre only. Never spend multiple slots approximating a circle.
A rectangle provider gets one enclosing spherical bounding box, rounded outwards. Account for
poles and longitude wrap. If wrap is unsupported, use a legal enclosing box or report the
limitation. Never quietly truncate the area. A whole stream needs no remote geometry.

In code, each area delivery declares an `AreaGeometry`. Call `translate` once per
filter after choosing its footprint. The result is a single `WireArea`. ShakePing
uses one decimal place and a fixed 10 km allowance so the radius cannot reveal the
rounding displacement. Rectangle adapters specify decimal precision and whether
west greater than east denotes a date-line crossing. Without wrap support the box
spans all longitudes at the required latitudes. Adapters whose service cannot
accept this extent must report the limitation. No bundled source needs boxes yet.

Filter again against the original circle on receipt, including after a push wake-up.
For a magnitude rule require an epicentre inside the circle and the minimum magnitude.
For shaking use the nearest point to the epicentre (surface distance minus radius, floored
at zero), then depth and the same intensity model and rounding as the server. An earthquake
outside the circle can still cause shaking inside it. Evaluate personal, other watched and
worldwide rules independently before discarding a box-only match. If data is insufficient
to refine a warning, preserve it with an uncertainty indication. Combine overlapping
matches into one event with all matching place IDs.

## Coverage data

Place optional evidence in `app/src/main/resources/coverage/<provider-id>.json`.
A file supplies research data only. Adding one cannot register a provider, enable
a connection or change an alert. Regenerate with `python3 tools/build-coverage.py EEW-REGIONS.csv`,
using the table in EarthFeed's `docs/quake-streams`. An abbreviated file looks like this.

```json
{"version":1,"layers":[
  {"source":"wolfx_jma_eew","product":"early_warning","scope":"origin",
   "default":"unknown","overlap":[227,228],"fringe":[229]}
]}
```

Use **1995 F-E geographic numbers** (1–757), with the ObsPy 1.5.1 crosswalk.
Record whether a layer describes possible origins, warned destinations or unspecified
scope. Preserve upstream feeds separately, including the five Wolfx columns. Union them
only to decide whether their shared connection is useful.

- Overlap means a whole-degree cell touches mapped land. Fringe includes a one-degree
  buffer and selected offshore Japanese regions. Both are inferences. Neither verifies
  service at an address. Do not add a second arbitrary buffer.
- Track current official lists, historical candidates, provider claims and observed
  evidence separately. AEA's 578 current candidates become 604 with historical additions.
- Unverified indicates potential worldwide reach for self-hosted ShakePing. Catalogue
  indicates worldwide report scope for SeismicPortal with no local completeness or timing
  guarantee. Missing evidence is unknown. Keep these distinctions internal.

For an origin rule intersect the actual circle with the offline cells. For shaking, search
the expanded origin envelope above, including cells touched at edges, across the date line
and offshore. Union the results with relevant destination coverage. Preserve uncertain
candidates as backups. A provider with overlapping origin cells need not deliver warnings
to that destination. Never use these hints to suppress a received warning.

### Offline geographic lookup

`FlinnEngdahl.region` returns the ObsPy point ID. `intersecting` takes an explicit
radius in kilometres and includes every region touched by the closed disc, even
when a cell centre is outside the disc. At zero radius on a shared edge this can
yield more than one ID. It uses the closest meridian and latitude on the sphere
for each continuous row segment, including the date line and poles. Load the
index on a worker thread before the first recommendation. These functions never
choose a shaking envelope or infer service availability.

The bundled `app/src/main/resources/fe1995.txt` is derived from the geographic
tables in [ObsPy 1.5.1](https://pypi.org/project/obspy/1.5.1/) (ObsPy contributors,
LGPL-3.0-only, see LICENSES). To regenerate, install that version in a Python
environment and run `python3 tools/build-fe.py` from the repository root.
No Python dependency or network access is needed for an Android build.
Each line stores absolute longitude starts and geographic IDs for one quadrant
and latitude band. The generator samples each degree cell and the extreme edges.
Tests compare all cell centres and whole-degree vertices to independent digests
of ObsPy results and check circle boundaries.

### Tokyo regression examples

A review of EEW-REGIONS.csv against ObsPy 1.5.1 (longitude first) found:

| Coordinates (lon, lat) | Geographic ID | Wolfx JMA evidence |
| --- | --- | --- |
| 139.764, 35.677 | 230 | overlap |
| 142.369, 38.322 | 228 | overlap |
| 144, 37 | 229 | fringe |
| 153.221, 54.892 | 663 | unknown |

For a reproducible broad search, enumerate all 64,800 whole-degree cell centres, group
by F-E ID and take the minimum great-circle distance to Tokyo. This samples 754 IDs.
IDs 172, 299 and 550 have no centre in this scan. Retain the full 757-entry index.
The nearest cell centres for the Sea of Okhotsk (663) and Philippine Sea (241) are
about 1,267 and 1,282 km away. Both lack a JMA entry. A 1,300 km test envelope must
include both as potential origins without asserting JMA service. This is a regression
fixture, not a recommended cutoff. Production intersection must include cell edges.

### Other hazards

Separate hazard from delivery and urgency. Keep Google's existing public alerts.
A future tsunami product should match authoritative warning zones, coastal segments
or affected polygons against destinations. Distant ocean-basin sources can matter.
Never apply a shaking radius, earthquake origin shortlist or EEW requirement to tsunami
warnings. Keep updates, cancellations and attribution scoped to the hazard and issuer.

Create an `InstanceCoverage` for each approved configuration. Plugins can publish
a complete replacement for one source, product and scope at a time. Server claims
are stored as claimed, never automatically confirmed. Missing regions in a fresh
snapshot remain unknown. Reads fall back to the bundled layer at expiry, or no
layer if the source was new. Revisions must increase even after expiry. This cache
is in memory and should be discarded on revocation or reconfiguration. There is
no new server communication in this step.

A future transport can deliver snapshots, e.g. from a ShakePing handshake.
Include instance, product, origin, revision and expiry. Validate schema, bounds, conflicting
entries and freshness before atomic replacement. Cache per instance. Fall back to bundled
evidence or unknown after expiry. A malformed update must not erase good data. Avoid
oscillation at borders and retain working sources when location is temporarily unavailable.

## Consent on arrival

Replan on meaningful location changes, edits, reordering, capability or coverage updates,
connection changes and consent decisions. Compute recommendations offline where possible.
When travel or a new saved place makes new sources useful, post one grouped, non-alarm
notification opening a review screen. Avoid revealing locations on the lock screen.
Offer the same review while editing a place. Keep pending choices in the app if notifications
are unavailable. Coalesce repeats, honour refusals and recheck relevance before applying.

Explain the recipient, identifiers, network contact, location precision, decoys and limitations
for each delivery mode. Retain Google's full disclaimer. Whole-stream sources still see the
connection address. Do not contact a new service to discover coverage before consent.
Remember approval by instance, disclosure scope and disclaimer version. Ask again for material
changes such as enabling location-bearing push. Dismissal is never consent. Existing approved
sources continue while a decision is pending.

## Allocating scarce slots

1. Check consent, product, matching semantics and availability. Reserve My location
   on **every** relevant eligible warning source before allocating watched places.
   Include complementary sources. Reports alone never satisfy personal EEW.
   Count distinct wire keys and retain every associated place ID.
2. Process watched places in user order. Seek a first suitable source before redundant
   subscriptions. Treat an explicit EEW requirement as a constraint. Preserve the best
   coverage quality attainable for higher-priority places. Use global matching with
   reassignment among equivalent choices. Confirmed relevant coverage outranks inferred
   overlap, fringe and unknown. A higher speed score cannot reverse that ordering.
3. Among comparable plans use a published, precomputed priority per product and delivery
   mode combining measured reliability, lead time and typical energy cost. On device
   adjust only for local conditions such as repeated disconnects, unavailable push or
   frequent retries. Use sustained failures and recovery with a cooldown. Seek a stable
   backup before dropping intermittent coverage. Quiet periods are not evidence of
   missed earthquakes. Never infer general agency reliability from one phone.
4. Prefer retaining equivalent assignments, then break ties by stable provider, instance
   and place IDs. Identical inputs including prior assignments and connection health must
   produce identical plans regardless of iteration order. Allocate backups in priority
   order, then decoys. Show acknowledged coverage separately from planned coverage.

For example, A and B have one free slot each. Both cover Tokyo equally well but only A covers
Schinias. Assign Tokyo to B and Schinias to A even if A is faster. If B's Tokyo coverage is
uncertain, keep Tokyo on A. With nine equally eligible places and three providers with three
free slots each, cover all nine before adding backups. Users manage one ordered list.

### Current allocator

`allocateSlots` takes one ordered demand per place and one pool per configured delivery
instance. Callers supply only eligible offers for the same need. Apply consent, EEW and
product constraints before offering a source. Each offer lists its canonical filter keys
in preference order. A shared key already serves the place. Otherwise the first key
gets priority. Secondary filters and backups use leftover capacity.

The planner compares coverage evidence in place order. It retains alternatives with
equal evidence until later places can break the tie. Two plans with the same slot counts
and the same keys that later places can reuse have identical remaining options, so only
the preferred one survives. Preference follows score, previous assignment and stable
instance ID in place order. The returned plan links every selected key to all matching
watch IDs, including watches sharing the personal key.

Google centre cells and ShakePing rule filters serve different needs, so each uses
its own pool independently today. Neither can displace the other. Each call currently
has one possible plan per step. With multiple interchangeable instances, many shared
keys can produce many distinct plans. Profile that case before enabling large groups
on a phone. Coverage evidence and health scores are inputs for future source selection.
The planner itself never enables a service or treats a planned subscription as active.

## Provenance and attribution

Keep transport instance, original agency, upstream event ID and revision separate.
A plugin supplies per-message credits, links and any mandatory display requirements,
including multiple agencies or a relay. Preserve them in history and through merges.
Scope revisions and cancellations to their origin. Correlate direct and relayed copies
without sounding twice or withdrawing another agency's independent warning.

Keep the countdown prominent. Use a short credit on the warning screen and full credits
on map details, history and expanded notifications. Omit compact credits only when permitted.

### Revisions and interruptions

The active personal warning can correlate by known ID or by epicentres less than
150 km apart and origin times less than 90 seconds apart. The active merge window is
ten minutes. Google takes the lead when present, which should become
[a matter of priority](#goal-google-as-one-module-among-many).

Every quake the user was told about, by a warning or a notice, has one notification
and one history entry (`ReportedQuakes`). Reports join it by ID, or by the same
distances from the report being shown. Two IDs from one agency are two quakes, but an
automatic system's detections that close are one. An agency's report
replaces an automatic estimate, and the latest agency report is shown. Updates are
silent and don't bring back a dismissed notification, unless the magnitude is at least
0.5 above the one last announced, or the intensity expected at the same place is a level
higher and at least III. Then the notification moves to the "Earthquake updates" channel,
which has its own sound. A withdrawal falls back to another source's report.

The opposite is announced too, once, on the same channel and even if the notification was dismissed: a report at least
0.5 or a level weaker that no longer matches the user's rules ("Corrected: …, first reported as …"), and a
withdrawal that leaves no report. Neither makes a sound for an old quake. A quake held back for its low confidence was
never notified, so it gets no correction.
Entries keep the event IDs, so this survives a restart.

Keep useful revisions in history and on the open map. During active EEW, update
arrival and intensity promptly. After the urgent period, prefer quiet in-place
corrections and avoid resurfacing dismissed notices for small changes. Reserve new
interruptions for actionable changes such as crossing an alarm threshold, a material
increase in expected shaking or withdrawal of an active warning. Test nearby distinct
earthquakes and simultaneous reports before changing correlation or alarm behaviour.

## Delivery and regression checks

Land each conceptual change in its own PR.

1. Introduce provider contracts and adapt existing delivery paths incrementally. Verify
   address parsing, identity, push and WebSocket agreement, Google behaviour and attribution.
2. Move location controls into Places. Migrate the three slots in order with stable IDs,
   zero radius and existing thresholds. Preserve manual location, provider choices and
   consent scope. Test repeated migration, reboot before unlock and duplicate cells.
3. Add circle editing, geometry translation and allocation. Test rectangle corners, date
   line, poles, intensity boundaries, slot scarcity, travel and TV reordering.
4. Add offline F-E lookup, runtime snapshots, automatic selection and consent notifications.
   Test stale data, border movement, denied notifications, refusal and revocation.
5. Exercise the extension contract with a regional source. Check direct and relayed copies,
   revisions, cancellation, attribution and that reports cannot become personal early warnings.

### ShakePing push intensity compatibility

[ShakePing's intensity version reference](https://github.com/LjLies/ShakePing/blob/ba692e4c473c0c44c11407416a8574d4820f67cf/docs/INTENSITY-VERSIONS.md)
defines each policy and its test cases. Follow its upgrade checklist before
changing the calculation. When bumping `ShakePingProvider.INTENSITY_VERSION`,
update both this link and the one in SHAKING.md to the corresponding revision.

Only the ShakePing adapter negotiates this policy. EarthFeed only checks the distance,
generously, and takes the wanted intensity without a margin. Local decisions always
use the installed estimator and the user's own thresholds. The WebSocket
event stream, provider contours, magnitude rules, confidence and existing
geographic padding are independent. See [shaking estimates](SHAKING.md)
for the current limits and the future interpolation proposal.

On each push-capable hello, read the highest supported positive integer
`intensity_version`. Request the lower of that value and EarthPing's
version (2) in register. This selects the complete matching policy,
including depth limits. It is independent of the server build and URL.
Version 1 uses the original Allen calculation. Version 2 uses bounded
Allen. Future versions must retain the previous calculators.

| Server maximum | Requested version | Wire MMI for a IV watch | Push comparison |
|---|---|---|---|
| absent or unusable | omit | 3 | estimate ≥ 2.5 |
| 1 | 1 | 3.5 | estimate ≥ 3.0 |
| 2 or above | 2 | 4 | estimate ≥ 3.5 |

A server advertising versions supports half steps. A legacy server truncates
fractions, so use a whole step there. Clamp to I and apply the margin once,
only to outgoing shaking rules, including the personal point. A newer server
can run the client's exact version. Extra pushes cost battery but the phone
rechecks them before notifying. A margin cannot cover arbitrary future model
differences. Replay threshold misses before assigning a new version.
