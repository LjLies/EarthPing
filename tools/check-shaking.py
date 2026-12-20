"""Screen the impact of near-field limits, not the accuracy of local forecasts.

Run without arguments for the archived comparison or pass a small-event USGS GeoJSON path. Use the event CDI only as context. It is
a maximum from responses at other sites, which may be far from the epicentre.
"""
import csv
import json
import math
import statistics
import sys
from pathlib import Path


def allen(m, r):
    rm = -0.209 + 2.042 * math.exp(m - 5)
    value = 2.085 + 1.428 * m - 1.402 * math.log(math.hypot(r, rm))
    return value + 0.078 * max(0, math.log(r / 50))


def globalquake(m, depth, km=0):
    # ShakePing 1ef612fb, GeoUtils.pgaFunction and MMIIntensityScale. Sea-level chord.
    correction = math.log10(1 + depth / 160)
    chord = math.hypot(depth, 2 * math.sqrt(6379 * (6379 - depth)) * math.sin(km / 12742))
    distance = chord / (1 + 0.75 * correction)
    adjusted = m + 0.4 * correction
    pga = 10 ** (0.575 * adjusted) / (0.36 * distance ** (1.25 + adjusted / 22) + 10)
    levels = (0.5, 1, 2.1, 5, 11, 26, 60, 140, 321.8, 740, 1702, 3000)
    return max(1, sum(pga >= threshold for threshold in levels))


def sample(catalogue):
    for feature in catalogue["features"]:
        event = feature["properties"]
        if event["type"] != "earthquake" or (event["felt"] or 0) < 5 or not event["cdi"]:
            continue
        m = math.floor(event["mag"] * 10 + 0.5) / 10
        depth = max(0, feature["geometry"]["coordinates"][2])
        if depth > 5 or not 1 <= m <= 5:
            continue
        old, _, _, _, gq, bounded = predictions(m, depth, 0)
        yield event["cdi"], old, bounded, gq


def catalogue_report():
    rows = list(sample(json.loads(Path(sys.argv[1]).read_text())))
    print("events", len(rows))
    print("series, median, III+, V+, VII+")
    for name, values in zip(("reported CDI", "old", "bounded", "GlobalQuake"), zip(*rows)):
        print(name, round(statistics.median(values), 2),
              *(sum(v >= level - 0.5 for v in values) for level in (3, 5, 7)), sep=", ")
    lost_matches([row[:3] for row in rows])


def lost_matches(rows):
    for level in (3, 5, 7):
        removed = [cdi for cdi, old, new in rows if old >= level - 0.5 > new]
        print("threshold", level, "lost matches", len(removed),
              "with comparable or higher CDI", sum(cdi >= level - 0.5 for cdi in removed))


def predictions(m, depth, km):
    """Order matches NAMES. Short distances only, see docs/SHAKING.md."""
    r = math.hypot(km, depth)
    z = max(depth, 1)
    limit = 1 + 4 * min(1, max(0, 5 - m))
    old = allen(m, max(0.1, r))
    bounded = min(8.31, allen(m, max(limit, math.hypot(km, z))))
    # Preserve the initial draft for comparison with the revised tiny-event limit.
    revised_limit = limit + min(1, max(0, 2 * (2.5 - m)))
    revised = min(8.31, allen(m, max(revised_limit, math.hypot(km, z))))
    reach = math.hypot(r, 14)
    log = math.log10(reach)
    aw07 = (12.27 + 2.27*(m-6) + 0.1304*(m-6)**2 - (1.30 + 0.577*m)*log
            - 0.000707*reach + 1.95*max(0, math.log10(reach/30)))
    aww14 = (0.309 + 1.864*m - (1.672 + 0.383*m)*log
             - 0.00219*reach + 1.77*max(0, math.log10(reach/50)))
    return [max(1, v) for v in (old, bounded, aw07, aww14, globalquake(m, z, km), revised)]


NAMES = ("Allen", "Bounded", "AW07", "AWW14", "GlobalQuake", "Revised")


def compare(label, rows, threshold):
    print(label, len(rows), "observed above threshold", sum(c >= threshold for c, _ in rows))
    print("model, MAE, bias, excess, missed")
    for i, name in enumerate(NAMES):
        errors = [p[i] - c for c, p in rows]
        print(name, f"{statistics.mean(map(abs, errors)):.3f}", f"{statistics.mean(errors):+.3f}",
              sum(p[i] >= threshold > c for c, p in rows),
              sum(p[i] < threshold <= c for c, p in rows), sep=", ")


def offline_report():
    path = Path(__file__).resolve().parents[1] / "docs/shaking-sample.csv"
    with path.open() as stream:
        data = list(csv.DictReader(stream))
    print("M, depth,", ", ".join(NAMES))
    for m, z in [(1.6, 0), (1.6, 3), (2, 3), (2.1, 3), (2.5, 3), (2.6, 3), (3, 3), (4, 3), (5, 3),
                 (6, 3), (7, 3), (6, 10)]:
        print(m, z, *(f"{v:.2f}" for v in predictions(m, z, 0)), sep=", ")
    print("M, surface km at 3 km depth,", ", ".join(NAMES))
    for m in (1.6, 2, 2.5, 3, 4, 5):
        for km in (10, 30, 50):
            print(m, km, *(f"{v:.2f}" for v in predictions(m, 3, km)), sep=", ")
    epicentres = []
    cells = []
    for row in data:
        m, z = float(row["m"]), float(row["depth"])
        if m < 5:
            epicentres.append([float(row["event_cdi"])] + predictions(m, z, 0))
        if row["km"]:
            km = float(row["km"])
            cells.append((m, km, (float(row["cdi"]), predictions(m, z, km))))
    print("epicentres", len(epicentres))
    for name, col in zip(("CDI", *NAMES), zip(*epicentres)):
        print(name, round(statistics.median(col), 2),
              *(sum(v >= level for v in col) for level in (2.5, 4.5, 6.5)))
    print("Original to first draft")
    lost_matches([row[:3] for row in epicentres])
    print("Original to revised")
    lost_matches([(row[0], row[1], row[-1]) for row in epicentres])
    for low, high in [(1, 5), (1, 3), (3, 5)]:
        compare(f"M{low} to <{high}", [r for m, _, r in cells if low <= m < high], 2.5)
    for limit in (30, 10):
        large = [r for m, km, r in cells if m >= 5 and km <= limit]
        compare(f"M5+ within {limit} km", large, 4.5)
        compare(f"M5+ within {limit} km, VII+", large, 6.5)


if __name__ == "__main__":
    if len(sys.argv) == 1:
        offline_report()
    else:
        catalogue_report()
