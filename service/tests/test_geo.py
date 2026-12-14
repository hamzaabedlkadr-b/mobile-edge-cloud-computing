import pytest

from hazard_service.geo import bounding_box, distance_m, geohash


def test_distance_of_one_degree_of_latitude():
    assert distance_m(41, 12, 42, 12) == pytest.approx(111_195, rel=1e-3)


def test_geohash_reference_value():
    assert geohash(57.64911, 10.40744, 11) == "u4pruydqqvj"


def test_bounding_box_contains_the_circle():
    south, north, west, east = bounding_box(41.9, 12.5, 100)
    assert distance_m(41.9, 12.5, north, 12.5) == pytest.approx(100, rel=1e-3)
    assert distance_m(41.9, 12.5, 41.9, east) == pytest.approx(100, rel=1e-3)
