import logging
import math
import time
import uuid

from flask import Flask, g, jsonify, request
from google.auth.exceptions import TransportError
from werkzeug.exceptions import HTTPException

from .admission import AdmissionQueue, QueueFull
from .auth import Authenticator, EdgeIdentity, Unauthorized
from .cloud import CloudClient, CloudUnavailable, Outbox
from .config import LABELS, Config
from .detector import InvalidImage, build_detector, load_image, to_clean_jpeg
from .photos import BucketPhotos, LocalPhotos
from .store import Report, SqliteStore, StoreBusy

MAX_RADIUS_M = 50_000


class BadRequest(ValueError):
    pass


def number(source, name, low=-math.inf, high=math.inf, default=None):
    raw = source.get(name, default)
    try:
        value = float(raw)
    except (TypeError, ValueError):
        raise BadRequest(f"{name} must be a number") from None
    if not math.isfinite(value) or not low <= value <= high:
        raise BadRequest(f"{name} is out of range")
    return value


def parse_report(form, principal):
    try:
        report_id = str(uuid.UUID(form.get("id", "")))
    except ValueError:
        raise BadRequest("id must be a UUID") from None
    if form.get("label") not in LABELS:
        raise BadRequest(f"label must be one of: {', '.join(LABELS)}")
    # Only the edge node may say who the original reporter was.
    reporter = form.get("reporter") if principal.is_edge else None
    return Report(
        id=report_id,
        reporter=reporter or principal.uid,
        lat=number(form, "lat", -90, 90),
        lon=number(form, "lon", -180, 180),
        timestamp=int(number(form, "timestamp", 0, 1e14)),
        peak_accel=number(form, "peak_accel", 0, 1000),
        label=form["label"],
        confidence=number(form, "confidence", 0, 1),
    )


def build_storage(config):
    """Returns the report store and the photo store."""
    rules = (config.merge_radius_m, config.confirm_reporters)
    if config.store == "firestore":
        from google.cloud import firestore, storage

        from .firestore_store import FirestoreStore

        bucket = storage.Client().bucket(config.photo_bucket)
        return FirestoreStore(firestore.Client(), *rules), BucketPhotos(bucket)
    photos = LocalPhotos(config.data_dir / "photos")
    return SqliteStore(config.data_dir / "hazards.db", *rules, outbox=bool(config.cloud_url)), photos


def create_app(config=None, start_outbox=True):
    config = config or Config.from_env()
    if config.role == "edge" and config.cloud_url and config.auth_mode == "firebase" and not config.edge_key_file:
        raise ValueError("EDGE_KEY_FILE is required to send reports to the cloud")

    app = Flask(__name__)
    app.config["MAX_CONTENT_LENGTH"] = config.max_upload_bytes
    app.logger.setLevel(logging.INFO)

    detector = build_detector(config)
    queue = AdmissionQueue(config.queue_capacity, config.workers)
    authenticator = Authenticator(config)
    store, photos = build_storage(config)

    cloud = None
    if config.cloud_url:
        identity = EdgeIdentity(config.edge_key_file, config.cloud_audience) if config.edge_key_file else None
        cloud = CloudClient(config.cloud_url, config.cloud_timeout_s, identity)
        app.extensions["outbox"] = Outbox(store, cloud, photos, config.sync_interval_s)
        if start_outbox:
            app.extensions["outbox"].start()

    @app.before_request
    def authenticate():
        if request.endpoint != "health":
            g.principal = authenticator.authenticate(request.headers)

    def uploaded(name):
        file = request.files.get(name)
        return file.read() if file else None

    @app.get("/health")
    def health():
        return jsonify(
            status="ok", role=config.role, node=config.node_name, model=detector.name,
            queue_length=queue.length, queue_capacity=queue.capacity,
            pending_sync=store.pending_count(),
        )

    @app.post("/v1/infer")
    def infer():
        start = time.perf_counter()
        data = uploaded("image")
        if not data:
            raise BadRequest("image is required")
        image = load_image(data)
        try:
            with queue.slot() as wait_ms:
                infer_start = time.perf_counter()
                detections = detector.detect(image)
                infer_ms = (time.perf_counter() - infer_start) * 1000
        except QueueFull:
            if cloud is None:
                return jsonify(error="queue is full"), 503, {"Retry-After": "1"}
            result = cloud.infer(data, request.headers.get("Authorization"))
            result.update(forwarded_by=config.node_name, total_ms=round((time.perf_counter() - start) * 1000, 2))
            return jsonify(result)

        best = detections[0].to_dict() if detections else {"label": None, "confidence": None, "box": None}
        return jsonify(
            **best, detections=[d.to_dict() for d in detections],
            model=detector.name, node=config.node_name, forwarded_by=None,
            wait_ms=round(wait_ms, 2), infer_ms=round(infer_ms, 2),
            total_ms=round((time.perf_counter() - start) * 1000, 2),
        )

    @app.post("/v1/reports")
    def add_report():
        report = parse_report(request.form, g.principal)
        data = uploaded("photo")
        photo = None
        if data:
            photo = f"{report.id}.jpg"
            photos.save(photo, to_clean_jpeg(load_image(data)))
        hazard, created = store.add_report(report, photo)
        if photo and hazard["photo"] != photo:
            photos.delete(photo)
        return jsonify(hazard=hazard, created=created), 201 if created else 200

    @app.get("/v1/hazards")
    def hazards():
        lat = number(request.args, "lat", -90, 90)
        lon = number(request.args, "lon", -180, 180)
        radius_m = number(request.args, "radius_m", 1, MAX_RADIUS_M, default=1000)
        return jsonify(hazards=store.hazards_near(lat, lon, radius_m))

    @app.errorhandler(BadRequest)
    @app.errorhandler(InvalidImage)
    def bad_request(error):
        return jsonify(error=str(error)), 400

    @app.errorhandler(Unauthorized)
    def unauthorized(error):
        return jsonify(error=str(error)), 401, {"WWW-Authenticate": "Bearer"}

    @app.errorhandler(CloudUnavailable)
    def cloud_unavailable(error):
        app.logger.warning("offload failed: %s", error)
        return jsonify(error="queue is full and the cloud is unavailable"), 503, {"Retry-After": "1"}

    @app.errorhandler(StoreBusy)
    def store_busy(error):
        return jsonify(error=str(error)), 503, {"Retry-After": "1"}

    @app.errorhandler(TransportError)
    def keys_unavailable(error):
        app.logger.warning("cannot fetch the token keys: %s", error)
        return jsonify(error="cannot verify the token right now"), 503, {"Retry-After": "5"}

    @app.errorhandler(HTTPException)
    def http_error(error):
        return jsonify(error=error.description), error.code

    return app
