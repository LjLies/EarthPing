#!/usr/bin/env bash
# Builds the offline world map the app ships: app/src/main/assets/map/world.pmtiles.
#
# It is cut from a pinned Protomaps build of OpenStreetMap data (ODbL, © OpenStreetMap
# contributors): the whole world to zoom 7, without the detailed `landuse` layer (most of the
# size); the coarse `landcover` layer gives the green instead. About 77 MB. The file is not in
# git: CI and local builds run this script (needs Go and Python 3).
set -euo pipefail
PROTOMAPS_BUILD=20261128
MAX_ZOOM=7
DROP_LAYERS=landuse
GO_PMTILES=v1.31.2
PY_PMTILES=3.8.1

root=$(cd "$(dirname "$0")/../.." && pwd)
out=$root/app/src/main/assets/map/world.pmtiles
work=${MAP_WORK_DIR:-$root/build/map}
mkdir -p "$work" "$(dirname "$out")"

if [ ! -x "$work/bin/go-pmtiles" ]; then
  GOBIN=$work/bin GOPATH=$work/gopath go install "github.com/protomaps/go-pmtiles@$GO_PMTILES"
fi
if [ ! -x "$work/venv/bin/python" ]; then
  python3 -m venv "$work/venv"
  "$work/venv/bin/pip" install -q "pmtiles==$PY_PMTILES"
fi

full=$work/protomaps-$PROTOMAPS_BUILD-z$MAX_ZOOM.pmtiles
if [ ! -f "$full" ]; then
  "$work/bin/go-pmtiles" extract "https://build.protomaps.com/$PROTOMAPS_BUILD.pmtiles" "$full.part" --maxzoom=$MAX_ZOOM
  mv "$full.part" "$full"
fi
"$work/venv/bin/python" "$root/tools/map/filter.py" "$full" "$out.part" "$DROP_LAYERS" $MAX_ZOOM
mv "$out.part" "$out"
ls -l "$out"
sha256sum "$out"
