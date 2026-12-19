"""Convert the EarthPing 1995 F-E research CSV to provider-specific evidence layers."""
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
        data = {"version": 1, "layers": layers}
        (dest / f"{provider}.json").write_text(json.dumps(data) + "\n", encoding="ascii")
