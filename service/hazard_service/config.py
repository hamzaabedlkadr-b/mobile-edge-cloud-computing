import os
from dataclasses import dataclass
from pathlib import Path

LABELS = ("longitudinal_crack", "transverse_crack", "alligator_crack", "pothole")


@dataclass(frozen=True)
class Config:
    role: str = "edge"
    node_name: str = "edge"
    store: str = "sqlite"
    data_dir: Path = Path("data")
    photo_bucket: str | None = None

    detector: str = "onnx"
    model_path: Path = Path("models/detector.onnx")
    min_confidence: float = 0.35
    stub_delay_ms: int = 0

    queue_capacity: int = 8
    workers: int = 1

    cloud_url: str | None = None
    cloud_timeout_s: float = 10.0
    sync_interval_s: float = 5.0

    auth_mode: str = "firebase"
    firebase_project_id: str | None = None
    # Cloud side: the only service account allowed to report on behalf of users.
    edge_service_account: str | None = None
    # Edge side: key file of that service account.
    edge_key_file: str | None = None
    cloud_audience: str | None = None

    merge_radius_m: float = 15.0
    confirm_reporters: int = 2
    max_upload_bytes: int = 8 * 1024 * 1024

    def __post_init__(self):
        if self.role not in ("edge", "cloud"):
            raise ValueError("ROLE must be 'edge' or 'cloud'")
        if self.role == "cloud" and self.cloud_url:
            raise ValueError("CLOUD_URL is only valid when ROLE=edge")
        if self.store not in ("sqlite", "firestore"):
            raise ValueError("STORE must be 'sqlite' or 'firestore'")
        if self.store == "firestore" and (self.role != "cloud" or not self.photo_bucket):
            raise ValueError("STORE=firestore needs ROLE=cloud and PHOTO_BUCKET")
        if self.detector not in ("onnx", "stub"):
            raise ValueError("DETECTOR must be 'onnx' or 'stub'")
        if self.auth_mode not in ("firebase", "disabled"):
            raise ValueError("AUTH_MODE must be 'firebase' or 'disabled'")
        if self.auth_mode == "firebase" and not self.firebase_project_id:
            raise ValueError("FIREBASE_PROJECT_ID is required when AUTH_MODE=firebase")
        if self.queue_capacity < 1 or not 1 <= self.workers <= self.queue_capacity:
            raise ValueError("QUEUE_CAPACITY must be >= WORKERS >= 1")

    @classmethod
    def from_env(cls, env=os.environ):
        role = env.get("ROLE", "edge")
        cloud_url = (env.get("CLOUD_URL") or "").rstrip("/") or None
        return cls(
            role=role,
            node_name=env.get("NODE_NAME", role),
            store=env.get("STORE", "sqlite"),
            data_dir=Path(env.get("DATA_DIR", "data")),
            photo_bucket=env.get("PHOTO_BUCKET"),
            detector=env.get("DETECTOR", "onnx"),
            model_path=Path(env.get("MODEL_PATH", "models/detector.onnx")),
            min_confidence=float(env.get("MIN_CONFIDENCE", "0.35")),
            stub_delay_ms=int(env.get("STUB_DELAY_MS", "0")),
            queue_capacity=int(env.get("QUEUE_CAPACITY", "8")),
            workers=int(env.get("WORKERS", "1")),
            cloud_url=cloud_url,
            cloud_timeout_s=float(env.get("CLOUD_TIMEOUT_S", "10")),
            sync_interval_s=float(env.get("SYNC_INTERVAL_S", "5")),
            auth_mode=env.get("AUTH_MODE", "firebase"),
            firebase_project_id=env.get("FIREBASE_PROJECT_ID"),
            edge_service_account=env.get("EDGE_SERVICE_ACCOUNT"),
            edge_key_file=env.get("EDGE_KEY_FILE"),
            cloud_audience=env.get("CLOUD_AUDIENCE") or cloud_url,
            merge_radius_m=float(env.get("MERGE_RADIUS_M", "15")),
            confirm_reporters=int(env.get("CONFIRM_REPORTERS", "2")),
        )
