// Writes app/src/main/assets/map/style.json: Protomaps' "light" style (@protomaps/basemaps,
// BSD-3-Clause) for the offline world map, with clearer colours and the coarse `landcover`
// layer drawn at every zoom (the map has no detailed `landuse`).
//
// Run from a directory where `npm install @protomaps/basemaps@5.5.1` was done:
//   node /path/to/make-style.mjs /path/to/style.json
import { writeFileSync } from "node:fs";
import { createRequire } from "node:module";
const require = createRequire(process.cwd() + "/");
const basemaps = require("@protomaps/basemaps");

const flavor = { ...basemaps.namedFlavor("light"), water: "#9fd3f2", earth: "#f2efe9" };
const layers = basemaps.layers("protomaps", flavor, { lang: "en" })
  .filter((l) => l["source-layer"] !== "landcover");
const landcover = {
  id: "landcover-coarse", type: "fill", source: "protomaps", "source-layer": "landcover",
  paint: {
    "fill-color": ["match", ["get", "kind"],
      "forest", "#b5d8a0", "grassland", "#d3e8b8", "scrub", "#cfe3b0", "farmland", "#e8efc8",
      "urban_area", "#e3dcd6", "barren", "#ece3d0", "glacier", "#ffffff", "#f2efe9"],
  },
};
layers.splice(layers.findIndex((l) => l.id === "earth") + 1, 0, landcover);

const style = {
  version: 8,
  glyphs: "asset://map/fonts/{fontstack}/{range}.pbf",
  sprite: "asset://map/sprites/light",
  sources: {
    protomaps: {
      type: "vector",
      url: "pmtiles://asset://map/world.pmtiles",
      attribution: "© OpenStreetMap contributors",
    },
  },
  layers,
};
writeFileSync(process.argv[2], JSON.stringify(style, null, 1) + "\n");
const fonts = new Set();
for (const l of layers) for (const f of (l.layout?.["text-font"] ?? [])) fonts.add(f);
console.log("fonts:", [...fonts].join(", "));
console.log("icons:", layers.some((l) => l.layout?.["icon-image"]));
