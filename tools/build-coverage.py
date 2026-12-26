"""Convert the EarthPing 1995 F-E research CSV to provider-specific evidence layers.

The CSV is docs/quake-streams/EEW-REGIONS.csv in https://github.com/LjLies/EarthFeed.
"""
import csv
import json
from pathlib import Path
import sys

# Keep upstream layers distinct even when one connection carries multiple products.
feeds = {
    "google": ["aea_help_list", "aea_possible_historical", "aea_shakealert_west_coast"],
    "shakeping": ["shakeping_self_hosted"],
    "seismicportal": ["seismicportal_rapid_post_event"],
    "wolfx": [f"wolfx_{source}_eew" for source in ("jma", "cenc", "sc", "fj", "cq")],
    "p2pquake": ["p2pquake_551_rapid_post_event", "p2pquake_554_context_only"],
    "usgs": ["aea_shakealert_west_coast"],
}

# Not in the CSV. Taiwan by the CSV's method: the whole-degree cells that touch its land,
# Penghu, Kinmen and Matsu included, and the cells next to those.
extra = {
    "exptech": {"source": "exptech_cwa_rapid_post_event", "product": "rapid_report", "scope": "origin",
                "default": "unknown", "overlap": [242, 243, 244], "fringe": [245, 246]},
    "usgs": {"source": "usgs_pdl_rapid_post_event", "product": "rapid_report", "scope": "unspecified",
             "default": "catalogue"},
}


def layer(name, rows):
    values = {int(row["fe_id"]): row[name] for row in rows}
    universal = {"shakeping_self_hosted": "unverified", "seismicportal_rapid_post_event": "catalogue"}
    default = universal.get(name, "")
    allowed = {default} if default else {"", "overlap", "fringe"}
    if not set(values.values()) <= allowed:
        raise ValueError(f"Unknown or inconsistent evidence for {name}")
    product = ("rapid_report" if "rapid_post_event" in name else
               "context" if "context_only" in name else "early_warning")
    result = {"source": name, "product": product, "scope": "unspecified" if default else "origin",
              "default": default or "unknown"}
    for kind in ("overlap", "fringe"):
        ids = sorted(i for i, value in values.items() if value == kind)
        if ids:
            result[kind] = ids
    return result


def write(provider, layers):
    data = {"version": 1, "layers": layers}
    (dest / f"{provider}.json").write_text(json.dumps(data) + "\n", encoding="ascii")


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8-sig", newline="") as src:
        rows = list(csv.DictReader(src))
    if sorted(int(row["fe_id"]) for row in rows) != list(range(1, 758)):
        raise ValueError("Expected each geographic ID 1–757 exactly once")
    dest = Path(__file__).resolve().parents[1] / "app/src/main/resources/coverage"
    dest.mkdir(exist_ok=True)
    for provider, names in feeds.items():
        layers = [layer(name, rows) for name in names]
        if provider == "shakeping":
            layers.append(dict(layers[0], product="rapid_report"))
        elif provider == "p2pquake":
            # The same JMA warnings as Wolfx's, for the same places.
            layers.append(dict(layer("wolfx_jma_eew", rows), source="p2pquake_556_jma_eew"))
        elif provider == "usgs":
            layers = [dict(layers[0], source="usgs_pdl_shakealert"), extra["usgs"]]
        write(provider, layers)
    # It depends on the sources that each server has.
    write("earthfeed", [{"source": "earthfeed_self_hosted", "product": product, "scope": "unspecified",
                         "default": "unverified"} for product in ("early_warning", "rapid_report")])
    for provider in extra.keys() - feeds.keys():
        write(provider, [extra[provider]])
