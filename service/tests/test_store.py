import os
import uuid
from concurrent.futures import ThreadPoolExecutor

import pytest

from hazard_service.store import Report, SqliteStore

LAT, LON = 41.8902, 12.4922
TEN_METRES = 0.00009


@pytest.fixture(params=["sqlite", "firestore"])
def store(request, tmp_path):
    if request.param == "sqlite":
        return SqliteStore(tmp_path / "hazards.db", 15, 2, outbox=False)
    if "FIRESTORE_EMULATOR_HOST" not in os.environ:
        pytest.skip("the Firestore emulator is not running")
    from google.cloud import firestore

    from hazard_service.firestore_store import FirestoreStore

    # A new project for each test, so that each one starts empty.
    return FirestoreStore(firestore.Client(project=f"test-{uuid.uuid4().hex[:8]}"), 15, 2)


def report(reporter="anna", lat=LAT, lon=LON, label="pothole", confidence=0.8):
    return Report(str(uuid.uuid4()), reporter, lat, lon, 1_765_700_000_000, 14.2, label, confidence)


def test_a_repeated_report_counts_once(store):
    first = report()
    assert store.add_report(first)[1] is True
    hazard, created = store.add_report(first)
    assert (created, hazard["reports"]) == (False, 1)


def test_close_reports_become_one_confirmed_hazard(store):
    store.add_report(report(confidence=0.9), "first.jpg")
    hazard, _ = store.add_report(report("bruno", lat=LAT + TEN_METRES, confidence=0.5), "second.jpg")
    assert hazard["lat"] == pytest.approx(LAT + TEN_METRES / 2)
    assert (hazard["reports"], hazard["status"]) == (2, "confirmed")
    assert (hazard["confidence"], hazard["photo"]) == (0.9, "first.jpg")


def test_one_user_cannot_confirm_a_hazard(store):
    store.add_report(report())
    assert store.add_report(report())[0]["status"] == "pending"


def test_confirmed_hazards_stay_confirmed(store):
    for user in ("anna", "bruno", "anna"):
        hazard, _ = store.add_report(report(user))
    assert (hazard["reports"], hazard["status"]) == (3, "confirmed")


def test_other_kinds_and_far_reports_stay_separate(store):
    store.add_report(report())
    store.add_report(report(label="alligator_crack"))
    store.add_report(report(lat=LAT + 3 * TEN_METRES))
    assert len(store.hazards_near(LAT, LON, 1000)) == 3
    assert len(store.hazards_near(LAT, LON, 15)) == 2


def test_simultaneous_reports_make_one_hazard(store):
    with ThreadPoolExecutor(8) as pool:
        list(pool.map(lambda i: store.add_report(report(f"user-{i}")), range(8)))
    hazards = store.hazards_near(LAT, LON, 100)
    assert [(h["reports"], h["status"]) for h in hazards] == [(8, "confirmed")]
