"""Generate EarthPing's geographic region index with ObsPy 1.5.1 installed."""
from pathlib import Path
from obspy import __version__
from obspy.geodetics.flinnengdahl import FlinnEngdahl


def rows(fe):
    # North then south. For each absolute latitude, store east then west.
    # Sample inside each degree cell. Include exact poles and the date line.
    for sign in (1, -1):
        for latitude in range(91):
            y = sign * min(latitude + 0.5, 90)
            for direction in (1, -1):
                previous = None
                changes = []
                for longitude in range(181):
                    x = direction * min(longitude + 0.5, 180)
                    region = fe.get_number(x, y)
                    if region != previous:
                        changes.append(f"{longitude}:{region}")
                        previous = region
                yield " ".join(changes)


if __name__ == "__main__":
    if __version__ != "1.5.1":
        raise RuntimeError("Use ObsPy 1.5.1 for the 1995 crosswalk")
    root = Path(__file__).resolve().parents[1]
    output = root / "app/src/main/resources/fe1995.txt"
    output.write_text("\n".join(rows(FlinnEngdahl())) + "\n", encoding="ascii")
