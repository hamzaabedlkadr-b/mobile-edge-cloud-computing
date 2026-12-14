import io
import time
import warnings
from dataclasses import dataclass

import numpy as np
from PIL import Image, ImageOps

from .config import LABELS

MAX_PIXELS = 50_000_000
PAD_COLOR = (114, 114, 114)


class InvalidImage(ValueError):
    pass


@dataclass(frozen=True)
class Detection:
    label: str
    confidence: float
    box: tuple  # x1, y1, x2, y2 as fractions of the image size

    def to_dict(self):
        return {
            "label": self.label,
            "confidence": round(self.confidence, 4),
            "box": [round(v, 4) for v in self.box],
        }


def load_image(data):
    try:
        with warnings.catch_warnings():
            warnings.simplefilter("error", Image.DecompressionBombWarning)
            image = Image.open(io.BytesIO(data), formats=("JPEG", "PNG", "WEBP"))
            if image.width * image.height > MAX_PIXELS:
                raise InvalidImage("image is too large")
            return ImageOps.exif_transpose(image).convert("RGB")
    except InvalidImage:
        raise
    except Exception as error:
        raise InvalidImage("not a readable JPEG, PNG or WebP image") from error


def to_clean_jpeg(image):
    """Re-encode without metadata: phone photos carry GPS coordinates in EXIF."""
    clean = Image.new("RGB", image.size)
    clean.paste(image)
    out = io.BytesIO()
    clean.save(out, "JPEG", quality=85)
    return out.getvalue()


def letterbox(image, size):
    scale = min(size / image.width, size / image.height)
    width = max(1, round(image.width * scale))
    height = max(1, round(image.height * scale))
    left, top = (size - width) // 2, (size - height) // 2
    canvas = Image.new("RGB", (size, size), PAD_COLOR)
    canvas.paste(image.resize((width, height), Image.Resampling.BILINEAR), (left, top))
    return canvas, (left, top, width, height)


def non_max_suppression(boxes, scores, iou_threshold):
    order = np.argsort(-scores)
    areas = (boxes[:, 2] - boxes[:, 0]) * (boxes[:, 3] - boxes[:, 1])
    keep = []
    while order.size:
        i, rest = order[0], order[1:]
        keep.append(int(i))
        w = np.minimum(boxes[i, 2], boxes[rest, 2]) - np.maximum(boxes[i, 0], boxes[rest, 0])
        h = np.minimum(boxes[i, 3], boxes[rest, 3]) - np.maximum(boxes[i, 1], boxes[rest, 1])
        inter = np.clip(w, 0, None) * np.clip(h, 0, None)
        iou = inter / np.maximum(areas[i] + areas[rest] - inter, 1e-9)
        order = rest[iou <= iou_threshold]
    return keep


def decode(output, placement, min_confidence, iou_threshold=0.5):
    """Turn a YOLO output (4 box values + one score per class, per column) into detections."""
    left, top, width, height = placement
    rows = output.T
    classes = rows[:, 4:].argmax(axis=1)
    scores = rows[np.arange(len(rows)), 4 + classes]
    selected = scores >= min_confidence
    rows, classes, scores = rows[selected], classes[selected], scores[selected]

    centre, half = rows[:, :2], rows[:, 2:4] / 2
    boxes = np.concatenate([centre - half, centre + half], axis=1)
    boxes = (boxes - [left, top, left, top]) / [width, height, width, height]
    boxes = np.clip(boxes, 0, 1)

    detections = []
    for c in np.unique(classes):
        index = np.flatnonzero(classes == c)
        for k in non_max_suppression(boxes[index], scores[index], iou_threshold):
            i = index[k]
            box = tuple(float(v) for v in boxes[i])
            detections.append(Detection(LABELS[c], float(scores[i]), box))
    return sorted(detections, key=lambda d: -d.confidence)


class OnnxDetector:
    def __init__(self, path, min_confidence):
        import onnxruntime

        if not path.is_file():
            raise FileNotFoundError(f"model not found: {path}")
        self.name = path.stem
        self._min_confidence = min_confidence
        self._session = onnxruntime.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        model_input = self._session.get_inputs()[0]
        channels = self._session.get_outputs()[0].shape[1]
        if channels != 4 + len(LABELS):
            raise ValueError(f"model has {channels} output channels, expected {4 + len(LABELS)}")
        self._input_name = model_input.name
        self._size = model_input.shape[2]

    def detect(self, image):
        canvas, placement = letterbox(image, self._size)
        tensor = np.asarray(canvas, dtype=np.float32).transpose(2, 0, 1)[None] / 255
        output = self._session.run(None, {self._input_name: tensor})[0][0]
        return decode(output, placement, self._min_confidence)


class StubDetector:
    """Fixed answer, for developing the app and testing the queue without a model."""

    name = "stub"

    def __init__(self, delay_ms=0):
        self._delay_s = delay_ms / 1000

    def detect(self, image):
        time.sleep(self._delay_s)
        return [Detection("pothole", 0.9, (0.3, 0.4, 0.7, 0.8))]


def build_detector(config):
    if config.detector == "stub":
        return StubDetector(config.stub_delay_ms)
    return OnnxDetector(config.model_path, config.min_confidence)
