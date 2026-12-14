import math

EARTH_RADIUS_M = 6_371_000
_BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz"


def distance_m(lat1, lon1, lat2, lon2):
    """Great-circle distance (haversine)."""
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(min(1.0, a)))


def bounding_box(lat, lon, radius_m):
    """Box containing the circle. It does not wrap around the 180th meridian."""
    dlat = math.degrees(radius_m / EARTH_RADIUS_M)
    dlon = min(180.0, dlat / max(math.cos(math.radians(lat)), 1e-6))
    return lat - dlat, lat + dlat, lon - dlon, lon + dlon


def geohash(lat, lon, precision=7):
    lat_range, lon_range = [-90.0, 90.0], [-180.0, 180.0]
    out, bits, value, use_lon = [], 0, 0, True
    while len(out) < precision:
        rng, coord = (lon_range, lon) if use_lon else (lat_range, lat)
        mid = (rng[0] + rng[1]) / 2
        if coord >= mid:
            value, rng[0] = value * 2 + 1, mid
        else:
            value, rng[1] = value * 2, mid
        use_lon = not use_lon
        bits += 1
        if bits == 5:
            out.append(_BASE32[value])
            bits, value = 0, 0
    return "".join(out)
