"""Extract observations from USGS GeoJSON and local DYFI files named by event ID."""
import csv
import json
import math
import sys
from pathlib import Path


def closest(path, lat, lon, limit):
    candidates = []
    with path.open() as stream:
        rows = csv.reader(stream)
        next(rows)  # USGS column names
        for row in rows:
            box, cdi, count, _, y, x, suspect = row[:7]
            if not box.endswith(" 1000)") or int(suspect) or int(count) < 3 or float(cdi) <= 0:
                continue
            a, b, u, w = map(math.radians, (lat, lon, float(y), float(x)))
            h = math.sin((a-u)/2)**2 + math.cos(a)*math.cos(u)*math.sin((b-w)/2)**2
            distance = 12742 * math.asin(math.sqrt(h))
            if distance <= limit:
                candidates.append((distance, cdi, count, box))
    return min(candidates, default=("", "", "", ""))


def sample(catalogue, directory, large):
    for feature in json.loads(Path(catalogue).read_text())["features"]:
        event = feature["properties"]
        if event["type"] != "earthquake" or (event["felt"] or 0) < 5 or not event["cdi"]:
            continue
        lon, lat, depth = feature["geometry"]["coordinates"]
        magnitude = math.floor(event["mag"] * 10 + 0.5) / 10
        cell = closest(directory / feature["id"], lat, lon, 30 if large else 10)
        yield (feature["id"], magnitude, event["magType"], max(0, depth), event["cdi"], *cell)


if __name__ == "__main__":
    small, large, directory = sys.argv[1:]
    out = csv.writer(sys.stdout, lineterminator="\n")
    out.writerow(("event", "m", "scale", "depth", "event_cdi", "km", "cdi", "responses", "box"))
    out.writerows(sample(small, Path(directory), False))
    out.writerows(sample(large, Path(directory), True))
