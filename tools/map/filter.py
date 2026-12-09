"""Copies a PMTiles archive, dropping whole vector-tile layers and tiles above a zoom level.

Usage: filter.py IN.pmtiles OUT.pmtiles DROP_LAYERS(comma-separated) MAX_ZOOM

The output is deterministic (fixed gzip header), so the same input always gives the same file.
"""
import gzip
import sys

from pmtiles.reader import MmapSource, Reader, all_tiles
from pmtiles.tile import Compression, zxy_to_tileid
from pmtiles.writer import Writer

src_path, out_path, drop_arg, max_zoom = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
DROP = set(filter(None, drop_arg.split(",")))


def varint(b, i):
    r = s = 0
    while True:
        c = b[i]
        i += 1
        r |= (c & 0x7F) << s
        s += 7
        if c < 0x80:
            return r, i


def skip(b, i, wire):
    if wire == 0:
        return varint(b, i)[1]
    if wire == 1:
        return i + 8
    if wire == 2:
        n, i = varint(b, i)
        return i + n
    if wire == 5:
        return i + 4
    raise ValueError("unsupported wire type %d" % wire)


def layer_name(layer):
    i = 0
    while i < len(layer):
        key, i = varint(layer, i)
        if key >> 3 == 1 and key & 7 == 2:
            n, i = varint(layer, i)
            return layer[i:i + n].decode()
        i = skip(layer, i, key & 7)
    return None


def strip(tile):
    """The tile without the layers in DROP (a Tile message is a list of field-3 layers)."""
    out = bytearray()
    i = 0
    while i < len(tile):
        start = i
        key, i = varint(tile, i)
        if key >> 3 == 3 and key & 7 == 2:
            n, j = varint(tile, i)
            if layer_name(tile[j:j + n]) in DROP:
                i = j + n
                continue
        i = skip(tile, i, key & 7)
        out += tile[start:i]
    return bytes(out)


with open(src_path, "r+b") as f, open(out_path, "wb") as o:
    source = MmapSource(f)
    reader = Reader(source)
    header, metadata = reader.header(), reader.metadata()
    writer = Writer(o)
    tiles = sorted(all_tiles(source), key=lambda t: zxy_to_tileid(*t[0]))
    for (z, x, y), data in tiles:
        if z > max_zoom:
            continue
        writer.write_tile(zxy_to_tileid(z, x, y), gzip.compress(strip(gzip.decompress(data)), 9, mtime=0))
    header["tile_compression"] = Compression.GZIP
    header["max_zoom"] = min(header["max_zoom"], max_zoom)
    writer.finalize(header, metadata)
