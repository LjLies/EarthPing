# Choosing a shaking estimate for EarthPing and ShakePing

This is a research record for [EarthPing #72](https://github.com/LjLies/EarthPing/pull/72)
and [ShakePing #17](https://github.com/LjLies/ShakePing/pull/17). The drafts
use the [revised limits](#revised-tiny-event-limit) for [bounded Allen](TECHNICAL.md#limits-on-estimated-shaking). All other
models here are comparisons. A change to the phone alone can leave a
server-side push filter suppressing events the phone would have shown.

## The Santa Barbara alert

An M1.6 at 3 km depth prompted an estimated III+ notification for a watch
with III+ shaking and M4+ epicentre rules. Either rule suffices. Shaking is
evaluated at the closest point of the circle to the epicentre. If the circle
included it, the old estimate of 2.83 rounded to III regardless of the
distance to the watch centre. The radius at receipt is uncertain. This
reconstructs a possible match without asserting III at Santa Barbara itself.
VII was a zero-depth stress test, not the reported intensity.

The tables through the larger earthquake comparison preserve the first draft
(“Bounded” in the script). The current implementation is “Revised”.

Estimates directly above the source, with magnitudes as supplied and a
minimum displayed intensity of I, are below. GQ returns whole levels.

| M | Depth km | Original Allen | Bounded Allen | AW07 | AWW14 | GQ |
|---|---:|---:|---:|---:|---:|---:|
| 1.6 | 0 | 6.83 | 2.11 | 2.25 | 1.00 | 1 |
| 1.6 | 3 | 2.83 | 2.11 | 2.23 | 1.00 | 1 |
| 2 | 3 | 3.40 | 2.68 | 2.43 | 1.19 | 2 |
| 2.5 | 3 | 4.11 | 3.40 | 2.74 | 1.90 | 3 |
| 3 | 3 | 4.83 | 4.11 | 3.12 | 2.61 | 3 |
| 4 | 3 | 6.23 | 5.53 | 4.07 | 4.03 | 5 |
| 5 | 3 | 7.46 | 7.46 | 5.28 | 5.45 | 7 |
| 6 | 3 | 8.11 | 8.11 | 6.76 | 6.87 | 8 |
| 7 | 3 | 8.27 | 8.27 | 8.49 | 8.29 | 10 |
| 6 | 10 | 7.25 | 7.25 | 6.37 | 6.55 | 7 |

### Distance check at 3 km depth

Each entry gives estimates at 10 / 30 / 50 km surface distance.

| M | Allen (both) | AW07 | AWW14 | GQ |
|---|---|---|---|---|
| 1.6 | 1.08 / 1.00 / 1.00 | 2.03 / 1.49 / 1.42 | 1.00 / 1.00 / 1.00 | 1.00 / 1.00 / 1.00 |
| 2 | 1.65 / 1.00 / 1.00 | 2.22 / 1.61 / 1.49 | 1.00 / 1.00 / 1.00 | 1.00 / 1.00 / 1.00 |
| 2.5 | 2.37 / 1.00 / 1.00 | 2.50 / 1.81 / 1.65 | 1.66 / 1.00 / 1.00 | 2.00 / 1.00 / 1.00 |
| 3 | 3.08 / 1.59 / 1.00 | 2.86 / 2.08 / 1.86 | 2.36 / 1.54 / 1.00 | 3.00 / 2.00 / 1.00 |
| 4 | 4.51 / 3.02 / 2.31 | 3.76 / 2.82 / 2.49 | 3.75 / 2.82 / 2.18 | 4.00 / 3.00 / 2.00 |
| 5 | 5.92 / 4.45 / 3.74 | 4.92 / 3.83 / 3.38 | 5.14 / 4.10 / 3.39 | 6.00 / 5.00 / 4.00 |

## Why these models

* [Allen, Wald & Worden (2012)](https://doi.org/10.1007/s10950-012-9278-7)
  fitted active crust worldwide, Mw 5–7.9, intensity II and up, under 300 km.
  EarthPing uses hypocentral distance. The magnitude-dependent smoothing
  term approaches zero for small events, making the logarithm very sensitive
  to shallow depth. The old 0.1 km distance floor still permits VII. The
  first draft uses at least 1 km depth for shaking, 10 km for missing depth,
  a 5 km minimum distance through M4 tapering to 1 km at M5 and a ceiling
  of 8.31. These are engineering choices. Travel times keep their own depth.
* [Atkinson & Wald (2007)](https://doi.org/10.1785/gssrl.78.3.362), AW07,
  is [Brainstorm's former California equation](https://github.com/LjLies/Brainstorm/blob/9a1a3b9f90d4ab646abc0d2c6eceab66ed639e20/src/brainstorm/earthquakes/model.py#L109).
  Its quadratic magnitude term gives higher estimates at low M than
  [Atkinson, Worden & Wald (2014)](https://doi.org/10.1785/0120140178),
  AWW14, which is linear in magnitude at fixed distance. Both California
  versions add 14 km in quadrature to source distance. We approximate
  the source by a point as Brainstorm did. The change in attenuation
  occurs at effective distance 30 and 50 km respectively.
  [Coefficient reference](https://github.com/treviallen/my_codes/blob/7fdce39dc3db7d9fe13a885a804ddbd8f7164a5f/mmi_tools.py#L513-L561).
* [Brainstorm's switch to Allen](https://github.com/LjLies/Brainstorm/commit/1f716c8c607ce330daa7cd8220de6c6709f3879f)
  cites [USGS OFR 2009-1047](https://doi.org/10.3133/ofr20091047) for a
  worldwide underestimate of roughly 0.5–1 intensity unit with AW07.
  The commit reports a year-long USGS replay increasing expected posts
  from about 0.9 to 1.3 per day. These are historical claims from that
  commit. Its population-based posting rules differ from a circle watch.
* [Teng, Baker & Wald, BSSA 112, 316–330](https://www.jackwbaker.com/Publications/Teng_et_al_(2022)_Small_M_IPE.pdf)
  compared 31,617 Did You Feel It? (DYFI) reports from 3,049 central US
  earthquakes. Both North American equations were developed using larger
  events (around Mw3 and above). AWW14 targeted improvement for large
  events at short distances. Both tracked M2–3 reasonably within 10 km
  hypocentral distance. Beyond 10 km DYFI intensities fell faster than
  either prediction and were closer to AWW14. Below M2 reports were sparse.
  Fits to intensities inferred from peak ground velocity were closer to
  AW07. Site conditions mattered. Their central US equations differ from
  the California coefficients used here. The paper's 5–10 km analysis
  interval inspired the draft floor without validating it.
* GlobalQuake (GQ) is the upstream system behind ShakePing. We test
  [GeoUtils.pgaFunction Gen2](https://github.com/LjLies/ShakePing/blob/1ef612fb/GlobalQuakeCore/src/main/java/globalquake/utils/GeoUtils.java#L146-L174)
  with its depth correction and [MMIIntensityScale](https://github.com/LjLies/ShakePing/blob/1ef612fb/GlobalQuakeCore/src/main/java/globalquake/core/intensity/MMIIntensityScale.java)
  peak ground acceleration thresholds. We apply a 1 km depth floor and
  use a sea-level chord for site distance. The denominator includes a
  constant 10 even directly above a shallow source. This gives a stable
  alternative with discrete output. Comparing integer levels with decimal
  reports includes rounding effects. This exercise cannot measure the
  full detector's speed, station coverage or first magnitude accuracy.

## 2024 shallow events

The [small-event query](https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&starttime=2024-01-01&endtime=2025-01-01&minlatitude=32&maxlatitude=42&minlongitude=-125&maxlongitude=-114&maxdepth=5&minmagnitude=1&maxmagnitude=4.9&producttype=dyfi&limit=2000)
returned 881 entries in the California-area box, M1–4.9, depth up to 5 km.
174 earthquakes had at least five responses and positive event community
decimal intensity (CDI). Magnitude types were 87 ml, 60 md, 26 mw and one
mwr. We rounded magnitudes half up to tenths as in the app, without scale
conversion, and floored negative depths at zero before model safeguards.

| At epicentre | Median | III+ | V+ | VII+ |
|---|---:|---:|---:|---:|
| Event CDI for context | 3.40 | 162 | 20 | 0 |
| Original Allen | 4.59 | 166 | 91 | 27 |
| Bounded Allen | 3.68 | 160 | 48 | 2 |
| AW07 | 2.89 | 136 | 3 | 0 |
| AWW14 | 2.19 | 65 | 3 | 0 |
| GQ | 3.00 | 112 | 21 | 0 |

Bounding Allen removed 6, 43 and 25 matches respectively. Of those,
4, 6 and 0 had event CDI reaching the corresponding threshold. GQ's 21
V+ predictions look close to the 20 reported maxima. Counts alone cannot
show which events matched. Event CDI may come from far away.

### Comparing the same locations

For each event use the nearest non-suspect 1 km DYFI cell with at least
three responses and positive CDI within 10 km **surface** distance.
Predict at the cell centre. This leaves 53 events (M1.5–4.5), 47 reaching
III. Each event gets one vote. MAE is mean absolute error in intensity
units. Bias is mean prediction minus observation. Excess means predicted
above threshold with CDI below it, missed means the reverse. Compare
unrounded values with 2.5 for III, 4.5 for V and 6.5 for VII, inclusive.

| Model | MAE | Bias | Excess III | Missed III | M < 3 MAE / bias (36) | M3–4.9 MAE / bias (17) |
|---|---:|---:|---:|---:|---:|---:|
| Original Allen | .779 | +.639 | 5 | 1 | .675 / +.477 | .998 / +.982 |
| Bounded Allen | .579 | +.364 | 5 | 4 | .452 / +.144 | .847 / +.830 |
| AW07 | .465 | −.264 | 2 | 10 | .413 / −.262 | .575 / −.267 |
| AWW14 | 1.069 | −.985 | 0 | 30 | 1.246 / −1.246 | .693 / −.432 |
| GQ | .675 | −.385 | 0 | 20 | .719 / −.675 | .582 / +.229 |

All III disagreements occurred below M3. All 17 larger cells reached III
and all models caught them. GQ was close to AW07 on MAE in that group.
AW07 had the lowest overall MAE. Bounded Allen missed fewer felt events.

## Larger nearby earthquakes

The [2010–2025 M5+ query](https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&starttime=2010-01-01&endtime=2026-01-01&minlatitude=32&maxlatitude=42&minlongitude=-125&maxlongitude=-114&maxdepth=30&minmagnitude=5&producttype=dyfi&limit=2000)
used the same geographic box with depth up to 30 km. Of 54 entries, 53
passed the same event filters. We widened the nearest-cell search to
30 km for this sparse sample. 29 events (M5.0–7.1) qualified, with 20
cells reaching V and seven reaching VII. The Allen variants agreed here.

| Model | MAE | Bias | Excess / missed V | Excess / missed VII |
|---|---:|---:|---:|---:|
| Both Allen versions | 1.064 | +.682 | 9 / 1 | 6 / 2 |
| AW07 | .979 | −.164 | 5 / 2 | 2 / 7 |
| AWW14 | .937 | +.074 | 6 / 1 | 2 / 6 |
| GQ | 1.162 | +.797 | 9 / 1 | 7 / 2 |

Restricting surface distance to 10 km leaves 12 events, eight reaching V
and four reaching VII. Every model predicted V+ for all 12.

| Model | MAE | Bias | Excess / missed VII |
|---|---:|---:|---:|
| Both Allen versions | 1.536 | +1.214 | 5 / 1 |
| AW07 | 1.378 | +.223 | 2 / 4 |
| AWW14 | 1.334 | +.397 | 2 / 4 |
| GQ | 1.625 | +1.342 | 5 / 1 |

AWW14 had the lowest mean absolute error in both groups, yet caught
only one of seven VII cells within 30 km. GQ and Allen each caught five
with more excess warnings. One cell can have disproportionate influence.
For [Ridgecrest M7.1](https://earthquake.usgs.gov/earthquakes/eventpage/ci38457511/dyfi)
the closest eligible cell has CDI 3.7 from 32 responses, 0.325 km from
the epicentre, while event CDI is 8.7. We retained the cell under the
same rule as all others. A point source poorly represents a long rupture.

## Revised tiny-event limit

EarthPing uses rounded III (2.5) for the personal feed and as the initial
watch setting. ShakePing uses the same rounding for push. A fresh personal
early warning can sound by default, subject to confidence and arrival time.
Watched places receive notices. The default full-volume siren starts at VII.
These are different decisions from whether a push wakes a device.

The first draft still reached III at M1.9. Choose a minimum effective
hypocentral distance of 6 km through M2.0 for estimated intensity only.
At M2.0 this gives at most 2.429, below the rounding boundary. Subtract
2 km per magnitude unit between M2.0 and M2.5 to meet the original 5 km
floor continuously. The drafts agree from M2.5 upward. At 3 km depth
directly above the source the revised estimates are 1.86 at M1.6, 2.43
at M2.0, 2.62 at M2.1 and 3.54 at M2.6. A later larger estimate can qualify.

This is an alerting compromise. Very shallow volcanic events and vulnerable
buildings can produce exceptional local impacts. The model cannot rule
out damage. No magnitude veto applies to provider warnings, independent
magnitude rules or worldwide subscriptions. An explicit II watch can still
match the M1.6 example. An older server may send additional pushes until
updated. Deploy EarthPing first.

* Of 174 epicentral estimates, 141 reached III, 48 reached V and two
  reached VII. Median 3.68. Of 25 III matches lost versus original Allen,
  22 had event CDI of III or more, possibly elsewhere.
* In the 53 matched cells, MAE was 0.577 and bias +0.293. Excess III
  decisions fell from five to one versus the first draft. Missed III
  reports rose from four to six. Two of the six newly suppressed cells
  had CDI at or above III (2.6 and 3.3). Below M3, MAE was 0.449 and
  bias +0.039. All M3+ results were unchanged.

## Future interpolation across models

The [intensity version reference](https://github.com/LjLies/ShakePing/blob/ba692e4c473c0c44c11407416a8574d4820f67cf/docs/INTENSITY-VERSIONS.md)
defines the calculations for this protocol revision. Any blend that
changes matching needs a new documented version and compatibility tests.

Evaluate all four approaches together. Start with published applicability
ranges, then estimate where each performs well on independent data by
magnitude scale, source distance, depth quality and tectonic region.
Record the sample size, uncertainty and provenance for each proposed
transition. The California results suggest testing AW07 at small magnitudes,
GQ alongside it at M3–4.9, AWW14 for larger nearby events and Allen within
its active-crust range. These are hypotheses. California coefficients
need separate evaluation elsewhere.

Use overlapping ranges with smooth, nonnegative weights normalized to sum
to one. Fade each contribution in or out across the overlap. For example,
use 3t² − 2t³ for fractional position t clamped to [0,1]. Convert GQ peak
acceleration to continuous intensity first by testing interpolation in log
acceleration between adjacent MMI threshold boundaries. Preserve its category
crossings and compare with its native integer output. Combine unrounded
intensities, apply shared safeguards and round once for the decision.
Keep the bounded estimate as a fallback where evidence is missing.

Reject blends that increase shaking with distance, introduce jumps on
small revisions or break the inverse radius search. Compare on held-out
events and regions with both missed VII alerts and excess III notices
reported. Replay both clients on identical vectors before deployment.
No interpolation weights are active in these drafts.

## Implications and open questions

The earlier proposal to use AW07 through M4 and blend towards Allen by M5
remains untested. At M5 and 3 km depth the two differ by 2.18 units.
A narrow blend could make a small magnitude revision change alert level
rapidly. Retain AWW14 as a candidate for larger nearby events and GQ as
a separate baseline for stronger warnings. These data do not establish a
safe worldwide winner or justify treating any model as a hard upper bound.

DYFI favours felt events and populated areas. These are threshold disagreements
in selected cells, not population false alarm rates. The sample includes
clusters, mixed magnitude scales and very few high-intensity observations.
Before changing either matcher, compare held-out regions, instrumental
observations, multiple cells per rupture with equal event weights and
preliminary versus revised origins. Evaluate missed strong shaking separately
from nuisance notifications. Check continuity, monotonicity and phone/server
agreement including contour inversion, zero depth and missing depth.

## Reproduction

Run `python3 tools/check-shaking.py` from EarthPing with Python 3 and the
[archived USGS inputs](shaking-sample.csv). No downloads or dependencies
are required. The file records event IDs, rounded magnitudes, scales,
depths, event CDI and the selected cell's distance, CDI, response count
and UTM identifier. Empty cell columns mean no qualifying site.
The tool includes Allen's logarithmic correction beyond 50 km.

To refresh, save the two linked GeoJSON queries as `small.json` and
`large.json`. For each eligible event follow `properties.detail`, then
`properties.products.dyfi[0].contents`. Save the URL content of
`cdi_geo_1km.txt` (fallback `cdi_geo.txt`, retaining 1000 m boxes only)
as `dyfi/<event ID>`. Use the original query bounds and run

```sh
python3 tools/shaking-sample.py small.json large.json dyfi > refreshed.csv
diff -u docs/shaking-sample.csv refreshed.csv
```

Catalogue and DYFI revisions can change the results. The extractor uses
a 6371 km sphere for surface distance. GQ uses its own 6379 km Earth
radius for the source-to-site chord at the same angular separation.
