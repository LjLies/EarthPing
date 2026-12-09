#!/usr/bin/env bash
# Gets the offline world map the app ships: app/src/main/assets/map/world.pmtiles.
#
# The map is cut from a Protomaps build of OpenStreetMap data (ODbL, © OpenStreetMap
# contributors): the whole world to zoom 7, without the detailed `landuse` layer (most of the
# size); the coarse `landcover` layer gives the green instead. About 77 MB. The file is not in
# git. Protomaps deletes most of its builds after about a week, so the map in use is published
# as a data-only release of this repository (MAP_RELEASE), and this script downloads it and
# checks its SHA-256 (needs curl).
#
#   tools/map/build-map.sh --from-protomaps YYYYMMDD
#
# cuts a new map from a current Protomaps build instead (needs Go and Python 3; see
# https://maps.protomaps.com/builds). To use it, publish it as a new map-YYYYMMDD release and
# update MAP_RELEASE and MAP_SHA256 here.
set -euo pipefail
MAP_RELEASE=map-20261128
MAP_SHA256=d4c6cb99abaf8e175f69558191534e8c0d181fa8af7162afbcd9cb40c22d6100
MAX_ZOOM=7
DROP_LAYERS=landuse
GO_PMTILES=v1.31.2
PY_PMTILES=3.8.1

root=$(cd "$(dirname "$0")/../.." && pwd)
out=$root/app/src/main/assets/map/world.pmtiles
work=${MAP_WORK_DIR:-$root/build/map}
mkdir -p "$work" "$(dirname "$out")"

if [ "${1:-}" != --from-protomaps ]; then
  saved=$work/$MAP_RELEASE.pmtiles
  if [ ! -f "$saved" ] || ! echo "$MAP_SHA256  $saved" | sha256sum -c --quiet; then
    curl -fL --retry 3 -o "$saved.part" \
      "https://github.com/LjLies/EarthPing/releases/download/$MAP_RELEASE/world.pmtiles"
    echo "$MAP_SHA256  $saved.part" | sha256sum -c --quiet
    mv "$saved.part" "$saved"
  fi
  cp "$saved" "$out"
  ls -l "$out"
  exit 0
fi
PROTOMAPS_BUILD=${2:?usage: build-map.sh --from-protomaps YYYYMMDD}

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
