import random
import time
from dataclasses import asdict

from google.api_core.exceptions import Aborted
from google.cloud import firestore
from google.cloud.firestore_v1.base_query import FieldFilter

from .geo import bounding_box, distance_m
from .store import StoreBusy, merge, nearest, new_hazard


class FirestoreStore:
    """Cloud counterpart of SqliteStore, with the same merging rules.

    The app may read `hazards`. Who reported what stays in `reports`, which only
    the service can read.
    """

    MAX_ATTEMPTS = 12
    MAX_DELAY_S = 1.0

    def __init__(self, client, merge_radius_m, confirm_reporters):
        self._db = client
        self._hazards = client.collection("hazards")
        self._reports = client.collection("reports")
        self._merge_radius_m = merge_radius_m
        self._confirm_reporters = confirm_reporters

    def add_report(self, report, photo=None):
        """Save a report and merge it into a hazard. Returns (hazard, created)."""
        # Simultaneous reports of one hazard conflict. The client library retries at
        # once, so they would collide again: wait a random time instead.
        for attempt in range(self.MAX_ATTEMPTS):
            try:
                return firestore.transactional(self._add)(
                    self._db.transaction(max_attempts=1), report, photo
                )
            except Aborted:
                pass
            except ValueError as error:
                if not isinstance(error.__cause__, Aborted):
                    raise
            time.sleep(random.uniform(0, min(0.05 * 2**attempt, self.MAX_DELAY_S)))
        raise StoreBusy("too many simultaneous reports of the same hazard")

    def _add(self, transaction, report, photo):
        # Firestore requires every read of a transaction to come before its writes.
        report_ref = self._reports.document(report.id)
        known = report_ref.get(transaction=transaction)
        if known.exists:
            hazard_ref = self._hazards.document(known.get("hazard_id"))
            return hazard_ref.get(transaction=transaction).to_dict(), False

        now = int(time.time() * 1000)
        box = bounding_box(report.lat, report.lon, self._merge_radius_m)
        query = self._inside(box).where(filter=FieldFilter("label", "==", report.label))
        candidates = [doc.to_dict() for doc in query.stream(transaction=transaction)]
        hazard = nearest(candidates, report, self._merge_radius_m) or new_hazard(report, now)

        confirmed = hazard["status"] == "confirmed"
        if not confirmed:
            earlier = self._reports.where(filter=FieldFilter("hazard_id", "==", hazard["id"]))
            reporters = {doc.get("reporter") for doc in earlier.stream(transaction=transaction)}
            confirmed = len(reporters | {report.reporter}) >= self._confirm_reporters

        photo = photo if hazard["photo"] is None else None
        hazard = merge(hazard, report, photo, confirmed, now)
        transaction.set(self._hazards.document(hazard["id"]), hazard)
        transaction.set(report_ref, {**asdict(report), "hazard_id": hazard["id"], "photo": photo})
        return hazard, True

    def _inside(self, box):
        south, north, west, east = box
        query = self._hazards
        for field, operator, value in (
            ("lat", ">=", south), ("lat", "<=", north), ("lon", ">=", west), ("lon", "<=", east),
        ):
            query = query.where(filter=FieldFilter(field, operator, value))
        return query

    def hazards_near(self, lat, lon, radius_m):
        found = [doc.to_dict() for doc in self._inside(bounding_box(lat, lon, radius_m)).stream()]
        return [h for h in found if distance_m(lat, lon, h["lat"], h["lon"]) <= radius_m]

    def pending_count(self):
        return 0
