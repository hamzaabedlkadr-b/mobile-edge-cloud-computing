import numpy as np
import pytest
from PIL import Image

from hazard_service.detector import OnnxDetector, decode, letterbox


def yolo_output(*rows):
    return np.array(rows, dtype=np.float32).T


def test_decode_undoes_the_letterbox():
    # A 200x100 image in a 100x100 input: scaled to 100x50, with 25 px bars.
    _, placement = letterbox(Image.new("RGB", (200, 100)), 100)
    assert placement == (0, 25, 100, 50)
    detections = decode(yolo_output([50, 50, 50, 25, 0, 0, 0, 0.9]), placement, 0.35)
    assert [d.label for d in detections] == ["pothole"]
    assert detections[0].box == pytest.approx((0.25, 0.25, 0.75, 0.75))


def test_decode_drops_overlaps_and_weak_boxes():
    output = yolo_output(
        [50, 50, 40, 40, 0, 0, 0, 0.9],
        [52, 50, 40, 40, 0, 0, 0, 0.7],
        [50, 50, 40, 40, 0.8, 0, 0, 0],
        [10, 10, 10, 10, 0, 0, 0, 0.1],
    )
    detections = decode(output, (0, 0, 100, 100), 0.35)
    assert [d.label for d in detections] == ["pothole", "longitudinal_crack"]


def test_onnx_detector_runs_a_model(tmp_path):
    from onnx import TensorProto, helper, numpy_helper, save

    answer = yolo_output([32, 32, 16, 16, 0, 0, 0, 0.9])[None]
    graph = helper.make_graph(
        [helper.make_node("Constant", [], ["out"], value=numpy_helper.from_array(answer))],
        "constant",
        [helper.make_tensor_value_info("images", TensorProto.FLOAT, [1, 3, 64, 64])],
        [helper.make_tensor_value_info("out", TensorProto.FLOAT, [1, 8, 1])],
    )
    path = tmp_path / "tiny.onnx"
    save(helper.make_model(graph, opset_imports=[helper.make_opsetid("", 17)], ir_version=9), path)

    detections = OnnxDetector(path, 0.35).detect(Image.new("RGB", (64, 64)))
    assert detections[0].label == "pothole"
    assert detections[0].box == pytest.approx((0.375, 0.375, 0.625, 0.625))
