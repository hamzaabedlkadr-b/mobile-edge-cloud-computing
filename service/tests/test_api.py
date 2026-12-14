import io
import threading

import pytest
from conftest import jpeg, report
from PIL import Image
from werkzeug.serving import make_server


def send(client, fields, user="anna", photo=None):
    data = dict(fields)
    if photo:
        data["photo"] = (io.BytesIO(photo), "photo.jpg")
    return client.post("/v1/reports", data=data, headers={"X-Debug-User": user})


def infer(client, data):
    return client.post("/v1/infer", data={"image": (io.BytesIO(data), "image.jpg")})


@pytest.fixture
def cloud(make_app):
    """A second instance with the cloud role, listening on a real port."""
    app = make_app("cloud", role="cloud", node_name="cloud")
    server = make_server("127.0.0.1", 0, app, threaded=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    app.url = f"http://127.0.0.1:{server.server_port}"
    yield app
    server.shutdown()


def test_health(client):
    body = client.get("/health").get_json()
    assert body["status"] == "ok"
    assert body["queue_length"] == 0


def test_infer(client):
    body = infer(client, jpeg()).get_json()
    assert (body["label"], body["node"], body["forwarded_by"]) == ("pothole", "edge", None)
    assert body["infer_ms"] >= 0


@pytest.mark.parametrize("data", [b"not an image", b""])
def test_infer_refuses_bad_images(client, data):
    assert infer(client, data).status_code == 400


def test_upload_limit(make_app):
    client = make_app(max_upload_bytes=1000).test_client()
    assert infer(client, b"x" * 2000).status_code == 413


def test_retrying_a_report_does_not_duplicate_it(client):
    fields = report()
    assert send(client, fields).status_code == 201
    again = send(client, fields)
    assert again.status_code == 200
    assert again.get_json()["hazard"]["reports"] == 1


def test_confirmed_only_by_different_users(client):
    assert send(client, report(), "anna").get_json()["hazard"]["status"] == "pending"
    assert send(client, report(), "anna").get_json()["hazard"]["status"] == "pending"
    hazard = send(client, report(), "luca").get_json()["hazard"]
    assert (hazard["status"], hazard["reports"]) == ("confirmed", 3)


def test_merges_only_close_reports_of_the_same_kind(client):
    first = send(client, report()).get_json()["hazard"]["id"]
    near = send(client, report(lat=41.89025)).get_json()["hazard"]
    far = send(client, report(lat=41.8912)).get_json()["hazard"]
    other = send(client, report(label="alligator_crack")).get_json()["hazard"]
    assert near["id"] == first
    assert near["lat"] == pytest.approx(41.890225)
    assert len({first, far["id"], other["id"]}) == 3


@pytest.mark.parametrize("change", [
    {"id": "../../etc/passwd"}, {"lat": 91}, {"lon": "nan"}, {"label": "cat"}, {"confidence": 2}, {"timestamp": ""},
])
def test_refuses_bad_reports(client, change):
    assert send(client, report(**change)).status_code == 400


def test_photo_metadata_is_removed_and_one_photo_is_kept(make_app, tmp_path):
    client = make_app().test_client()
    exif = Image.Exif()
    exif[0x010F] = "PhoneMaker"
    first, second = report(), report()
    send(client, first, photo=jpeg(exif=exif))
    send(client, second, photo=jpeg())
    send(client, second, photo=jpeg())
    photos = list((tmp_path / "edge" / "photos").iterdir())
    assert [p.name for p in photos] == [f"{first['id']}.jpg"]
    assert b"PhoneMaker" not in photos[0].read_bytes()


def test_hazards_near_a_point(client):
    send(client, report())
    assert len(client.get("/v1/hazards?lat=41.8902&lon=12.4922&radius_m=50").get_json()["hazards"]) == 1
    assert client.get("/v1/hazards?lat=41.9&lon=12.4922&radius_m=50").get_json()["hazards"] == []
    assert client.get("/v1/hazards?lat=x&lon=12").status_code == 400


def fill_queue(client):
    """Occupy the only place in the queue with a slow request."""
    thread = threading.Thread(target=infer, args=(client.application.test_client(), jpeg()))
    thread.start()
    while client.get("/health").get_json()["queue_length"] == 0:
        pass
    return thread


def test_full_edge_offloads_to_the_cloud(make_app, cloud):
    client = make_app(cloud_url=cloud.url, queue_capacity=1, stub_delay_ms=500).test_client()
    slow = fill_queue(client)
    body = infer(client, jpeg()).get_json()
    slow.join()
    assert (body["node"], body["forwarded_by"]) == ("cloud", "edge")


@pytest.mark.parametrize("cloud_url", [None, "http://127.0.0.1:9"])
def test_full_edge_without_a_cloud_answers_503(make_app, cloud_url):
    client = make_app(cloud_url=cloud_url, queue_capacity=1, stub_delay_ms=500).test_client()
    slow = fill_queue(client)
    response = infer(client, jpeg())
    slow.join()
    assert response.status_code == 503
    assert "Retry-After" in response.headers


def test_reports_made_offline_reach_the_cloud_once(make_app, cloud):
    edge = make_app(cloud_url="http://127.0.0.1:9")
    client, outbox = edge.test_client(), edge.extensions["outbox"]
    send(client, report(), "anna", photo=jpeg())
    send(client, report(), "luca")
    assert outbox.flush() is False
    assert client.get("/health").get_json()["pending_sync"] == 2

    outbox._client._base_url = cloud.url
    assert outbox.flush() is True
    assert outbox.flush() is True
    assert client.get("/health").get_json()["pending_sync"] == 0

    hazards = cloud.test_client().get("/v1/hazards?lat=41.8902&lon=12.4922").get_json()["hazards"]
    assert [(h["reports"], h["status"], h["photo"] is not None) for h in hazards] == [(2, "confirmed", True)]


def test_rejected_report_does_not_block_the_others(make_app, cloud):
    edge = make_app(cloud_url=cloud.url)
    client, outbox = edge.test_client(), edge.extensions["outbox"]
    send(client, report())
    send(client, report(lat=41.9))
    original = outbox._client.send_report
    first = outbox._store.pending_reports(1)[0]["id"]
    outbox._client.send_report = lambda r, p: original({**r, "label": "bad"} if r["id"] == first else r, p)
    assert outbox.flush() is True
    assert client.get("/health").get_json()["pending_sync"] == 0
    assert len(cloud.test_client().get("/v1/hazards?lat=41.9&lon=12.4922").get_json()["hazards"]) == 1
