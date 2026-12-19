# Places and earthquake providers

Design for incremental implementation. [How EarthPing works](TECHNICAL.md) describes the
shipping behaviour. In particular, today's three watched slots and single feed address are
migration inputs. They should never become limits on the number of saved places or sources.

## What people see

Places starts with **My location**, either detected or set by hand. It is always a point.
Only this point drives personal warnings and the countdown. Below it, show saved places in
priority order. Support dragging and Move up/down with a TV remote. A place has a stable ID,
name, centre, radius (zero for a point) and notification criteria. Reordering preserves its ID.
Use one map editor with a radius control. Watched matches give ordinary notifications.

Show saved places even when coverage is unavailable. When Tokyo is both home and watched,
show both roles even if they share one subscription. Show effective coverage per place, e.g.
“Entire area”, “Centre only”, “While connected”, “Waiting for permission” or “No free slots”.
A detail view explains which sources are active and why. Keep decoys out of this list.

Sources offers **Automatic** (default), **Always enabled** and **Disabled** per configured
instance. Automatic responds to travel and all saved places. Always enabled bypasses geographic
recommendations. Neither mode bypasses consent, missing configuration or capacity. Disabled wins
over recommendations. Keep a source needed by a watched place when the user travels.

## Provider contract

Bundle trusted Kotlin plugins at build time. Target one source file per new adapter plus
optional coverage data and localised resources. Generate a deterministic registry from plugin
declarations, failing the build on duplicate stable IDs. No downloaded executable code.
The UI reads the registry. A plugin describes:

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

## Matching a circle

A point provider gets the centre only. Never spend multiple slots approximating a circle.
A rectangle provider gets one enclosing spherical bounding box, rounded outwards. Account for
poles and longitude wrap. If wrap is unsupported, use a legal enclosing box or report the
limitation. Never quietly truncate the area. A whole stream needs no remote geometry.

Filter again against the original circle on receipt, including after a push wake-up.
For a magnitude rule require an epicentre inside the circle and the minimum magnitude.
For shaking use the nearest point to the epicentre (surface distance minus radius, floored
at zero), then depth and the same intensity model and rounding as the server. An earthquake
outside the circle can still cause shaking inside it. Evaluate personal, other watched and
worldwide rules independently before discarding a box-only match. If data is insufficient
to refine a warning, preserve it with an uncertainty indication. Combine overlapping
matches into one event with all matching place IDs.

## Coverage data

Use versioned JSON per plugin with sparse lists of Flinn–Engdahl geographic region IDs.
The research CSV can be converted offline. Example fragment for one product:

```json
{"version":1,"product":"jma_eew","default":"unknown","overlap":[227,228],"fringe":[229]}
```

Preserve overlap, fringe, catalogue, unverified and missing evidence separately, including
historical evidence and provenance. Catalogue availability says nothing about early warnings.
Overlap is stronger evidence than fringe, not a guarantee. Keep these details out of the
ordinary UI. Use an offline coordinate index, intersecting actual circles with regions.
The research already includes leeway. Do not automatically add another ring of neighbours.
Coverage informs recommendations only. Never discard an incoming warning on F-E grounds.

A plugin can publish a replacement snapshot at runtime, e.g. from a ShakePing handshake.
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

1. Filter by product, mode, configuration and consent. Reserve My location first on each
   applicable source. Count distinct wire keys, retaining every associated place ID.
2. Within each product, give watched places their first useful source in list order before
   adding redundant coverage. Include free matches and whole streams. Compare coverage
   certainty first. Unknown or fringe coverage must never displace a confirmed match.
3. Use capacity-aware matching. Allow reassignment to an equally good alternative to avoid
   starving a later place. Preserve higher-priority places and their coverage quality.
   Among equivalent plans prefer full geometry, then measured reliability and latency,
   then stable assignments and IDs. Keep defaults until measurements are representative.
4. Use remaining capacity for backups in priority order, then let adapters add decoys.
   Report actual allocated and acknowledged coverage separately.

For example, A and B have one free slot each. Both cover Tokyo equally well but only A covers
Schinias. Assign Tokyo to B and Schinias to A even if A is faster. If B's Tokyo coverage is
uncertain, keep Tokyo on A. With nine equally eligible places and three providers with three
free slots each, cover all nine before adding backups. Users manage one ordered list.

## Provenance and attribution

Keep transport instance, original agency, upstream event ID and revision separate.
A plugin supplies per-message credits, links and any mandatory display requirements,
including multiple agencies or a relay. Preserve them in history and through merges.
Scope revisions and cancellations to their origin. Correlate direct and relayed copies
without sounding twice or withdrawing another agency's independent warning.

Keep the countdown prominent. Use a short credit on the warning screen and full credits
on map details, history and expanded notifications. Omit compact credits only when permitted.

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
