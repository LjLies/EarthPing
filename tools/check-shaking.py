"""Screen the impact of near-field limits, not the accuracy of local forecasts.

Pass a USGS GeoJSON catalogue path. Use the event CDI only as context. It is
a maximum from responses at other sites, which may be far from the epicentre.
"""
import json
import math
import statistics
import sys
from pathlib import Path


def allen(m, r):
    rm = -0.209 + 2.042 * math.exp(m - 5)
    return 2.085 + 1.428 * m - 1.402 * math.log(math.hypot(r, rm))


def globalquake(m, depth):
    # ShakePing 1ef612fb, GeoUtils.pgaFunction and MMIIntensityScale, at epicentre.
    correction = math.log10(1 + depth / 160)
    distance = depth / (1 + 0.75 * correction)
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
        old = allen(m, max(0.1, depth))
        limit = 1 + 4 * min(1, 5 - m)
        bounded = allen(m, max(limit, depth))
        yield event["cdi"], old, bounded, globalquake(m, max(1, depth))


if __name__ == "__main__":
    rows = list(sample(json.loads(Path(sys.argv[1]).read_text())))
    print("events", len(rows))
    print("series, median, III+, V+, VII+")
    for name, values in zip(("reported CDI", "old", "bounded", "GlobalQuake"), zip(*rows)):
        print(name, round(statistics.median(values), 2),
              *(sum(v >= level - 0.5 for v in values) for level in (3, 5, 7)), sep=", ")
    for level in (3, 5, 7):
        removed = [cdi for cdi, old, new, _ in rows if old >= level - 0.5 > new]
        print("threshold", level, "lost matches", len(removed),
              "with comparable or higher CDI", sum(cdi >= level - 0.5 for cdi in removed))
