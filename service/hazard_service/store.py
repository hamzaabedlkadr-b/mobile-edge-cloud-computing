import sqlite3
import time
from contextlib import contextmanager
from dataclasses import dataclass

from .geo import bounding_box, distance_m, geohash

SCHEMA = """
CREATE TABLE IF NOT EXISTS hazards (
    id TEXT PRIMARY KEY,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    geohash TEXT NOT NULL,
    label TEXT NOT NULL,
    confidence REAL NOT NULL,
    reports INTEGER NOT NULL,
    status TEXT NOT NULL,
    photo TEXT,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS hazards_position ON hazards (lat, lon);
CREATE TABLE IF NOT EXISTS reports (
    id TEXT PRIMARY KEY,
    hazard_id TEXT NOT NULL REFERENCES hazards (id),
    reporter TEXT NOT NULL,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    timestamp INTEGER NOT NULL,
    peak_accel REAL NOT NULL,
    label TEXT NOT NULL,
    confidence REAL NOT NULL,
    photo TEXT,
    sync TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS reports_hazard ON reports (hazard_id);
CREATE INDEX IF NOT EXISTS reports_sync ON reports (sync);
"""


@dataclass(frozen=True)
class Report:
    id: str
    reporter: str
    lat: float
    lon: float
    timestamp: int
    peak_accel: float
    label: str
    confidence: float


class SqliteStore:
    def __init__(self, path, merge_radius_m, confirm_reporters, outbox):
        self._path = str(path)
        self._merge_radius_m = merge_radius_m
        self._confirm_reporters = confirm_reporters
        self._initial_sync = "pending" if outbox else "none"
        with self._connect() as db:
            db.execute("PRAGMA journal_mode = WAL")
            db.executescript(SCHEMA)

    @contextmanager
    def _connect(self):
        db = sqlite3.connect(self._path, timeout=10, isolation_level=None)
        db.row_factory = sqlite3.Row
        try:
            yield db
        finally:
            db.close()

    @contextmanager
    def _transaction(self):
        with self._connect() as db:
            db.execute("BEGIN IMMEDIATE")
            try:
                yield db
                db.execute("COMMIT")
            except BaseException:
                db.execute("ROLLBACK")
                raise

    def add_report(self, report, photo=None):
        """Save a report and merge it into a hazard. Returns (hazard, created).

        A repeated report id changes nothing, so clients can retry safely.
        """
        now = int(time.time() * 1000)
        with self._transaction() as db:
            known = db.execute("SELECT hazard_id FROM reports WHERE id = ?", (report.id,)).fetchone()
            if known:
                return self._hazard(db, known["hazard_id"]), False

            hazard = self._nearest(db, report)
            if hazard is None:
                hazard_id = report.id
                db.execute(
                    "INSERT INTO hazards VALUES (?, ?, ?, ?, ?, ?, 0, 'pending', NULL, ?, ?)",
                    (hazard_id, report.lat, report.lon, geohash(report.lat, report.lon),
                     report.label, report.confidence, now, now),
                )
                hazard = self._hazard(db, hazard_id)
            # One photo per hazard is enough: later ones are not stored or uploaded.
            photo = photo if hazard["photo"] is None else None
            db.execute(
                "INSERT INTO reports VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (report.id, hazard["id"], report.reporter, report.lat, report.lon, report.timestamp,
                 report.peak_accel, report.label, report.confidence, photo, self._initial_sync),
            )
            self._update_hazard(db, hazard, report, photo, now)
            return self._hazard(db, hazard["id"]), True

    def _nearest(self, db, report):
        south, north, west, east = bounding_box(report.lat, report.lon, self._merge_radius_m)
        rows = db.execute(
            "SELECT * FROM hazards WHERE label = ? AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
            (report.label, south, north, west, east),
        ).fetchall()
        near = [(distance_m(report.lat, report.lon, r["lat"], r["lon"]), r["id"]) for r in rows]
        near = [item for item in near if item[0] <= self._merge_radius_m]
        return self._hazard(db, min(near)[1]) if near else None

    def _update_hazard(self, db, hazard, report, photo, now):
        n = hazard["reports"]
        lat = (hazard["lat"] * n + report.lat) / (n + 1)
        lon = (hazard["lon"] * n + report.lon) / (n + 1)
        reporters = db.execute(
            "SELECT COUNT(DISTINCT reporter) FROM reports WHERE hazard_id = ?", (hazard["id"],)
        ).fetchone()[0]
        status = "confirmed" if reporters >= self._confirm_reporters else hazard["status"]
        db.execute(
            "UPDATE hazards SET lat = ?, lon = ?, geohash = ?, confidence = ?, reports = ?,"
            " status = ?, photo = COALESCE(photo, ?), updated_at = ? WHERE id = ?",
            (lat, lon, geohash(lat, lon), max(hazard["confidence"], report.confidence), n + 1,
             status, photo, now, hazard["id"]),
        )

    @staticmethod
    def _hazard(db, hazard_id):
        return dict(db.execute("SELECT * FROM hazards WHERE id = ?", (hazard_id,)).fetchone())

    def hazards_near(self, lat, lon, radius_m):
        south, north, west, east = bounding_box(lat, lon, radius_m)
        with self._connect() as db:
            rows = db.execute(
                "SELECT * FROM hazards WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                (south, north, west, east),
            ).fetchall()
        return [dict(r) for r in rows if distance_m(lat, lon, r["lat"], r["lon"]) <= radius_m]

    def pending_reports(self, limit):
        with self._connect() as db:
            rows = db.execute(
                "SELECT * FROM reports WHERE sync = 'pending' ORDER BY rowid LIMIT ?", (limit,)
            ).fetchall()
        return [dict(r) for r in rows]

    def pending_count(self):
        with self._connect() as db:
            return db.execute("SELECT COUNT(*) FROM reports WHERE sync = 'pending'").fetchone()[0]

    def mark_synced(self, report_id, outcome):
        with self._connect() as db:
            db.execute("UPDATE reports SET sync = ? WHERE id = ?", (outcome, report_id))
