import io
import uuid

import pytest
from PIL import Image

from hazard_service import create_app
from hazard_service.config import Config


def jpeg(size=(64, 48), exif=None):
    out = io.BytesIO()
    Image.new("RGB", size, "gray").save(out, "JPEG", **({"exif": exif} if exif else {}))
    return out.getvalue()


def report(**changes):
    fields = {
        "id": str(uuid.uuid4()), "lat": 41.8902, "lon": 12.4922, "timestamp": 1_765_700_000_000,
        "peak_accel": 14.2, "label": "pothole", "confidence": 0.8,
    }
    return {**fields, **changes}


@pytest.fixture
def make_app(tmp_path):
    def build(name="edge", **changes):
        settings = {"data_dir": tmp_path / name, "detector": "stub", "auth_mode": "disabled", **changes}
        return create_app(Config(**settings), start_outbox=False)

    return build


@pytest.fixture
def client(make_app):
    return make_app().test_client()
