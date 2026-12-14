# Hazard service

Flask service that recognises road hazards in photos and collects reports. The same
container image runs in two roles:

- **edge**: a PC near the phones. When its queue is full it offloads inference to the
  cloud. Reports are stored locally and sent to the cloud when it is reachable.
- **cloud**: the same service on Cloud Run, with Firestore for the hazards and Cloud Storage
  for the photos.

## Run it locally

```sh
python3.12 -m venv .venv
.venv/bin/pip install -r requirements-dev.txt
.venv/bin/python -m pytest

# The Firestore tests are skipped unless its emulator is running.
npx firebase-tools emulators:exec --only firestore --project demo-hazards \
  ".venv/bin/python -m pytest"

# Edge node with a fixed answer instead of a model, and no login. Development only.
AUTH_MODE=disabled DETECTOR=stub .venv/bin/gunicorn --workers 1 --threads 32 \
  --bind 127.0.0.1:8080 "hazard_service:create_app()"
```

The Android emulator reaches it at `http://10.0.2.2:8080`. For a phone on the same
network, bind to `0.0.0.0` and use the address of the PC.

## API

Every request except `/health` needs `Authorization: Bearer <Firebase ID token>`.
With `AUTH_MODE=disabled` the optional header `X-Debug-User` sets the user instead.
Errors are `{"error": "..."}`.

### `POST /v1/infer`

Multipart form with the file `image` (JPEG, PNG or WebP, up to 8 MB).

```json
{
  "label": "pothole", "confidence": 0.9, "box": [0.3, 0.4, 0.7, 0.8],
  "detections": [{"label": "pothole", "confidence": 0.9, "box": [0.3, 0.4, 0.7, 0.8]}],
  "model": "detector", "node": "edge", "forwarded_by": null,
  "wait_ms": 0.01, "infer_ms": 84.2, "total_ms": 91.7
}
```

- `box` is x1, y1, x2, y2 as fractions of the image size.
- `label`, `confidence` and `box` are `null` when nothing is found.
- `node` is where the model ran. `forwarded_by` is the edge that offloaded the request.
- `503` means that no node has room: use the model on the phone.

### `POST /v1/reports`

Multipart form. Send the same `id` again when retrying: it is counted once.

| Field | Value |
|---|---|
| `id` | UUID created by the phone |
| `lat`, `lon` | degrees |
| `timestamp` | milliseconds since 1970 |
| `peak_accel` | m/s², positive |
| `label` | `pothole`, `longitudinal_crack`, `transverse_crack` or `alligator_crack` |
| `confidence` | 0 to 1 |
| `photo` | file, optional, already blurred |

Answers `201`, or `200` if the report was already known, with
`{"created": true, "hazard": {...}}`.

Reports of the same kind within 15 m become one hazard. Its `status` goes from
`pending` to `confirmed` when two different users have reported it.

### `GET /v1/hazards?lat=41.89&lon=12.49&radius_m=1000`

`{"hazards": [{"id", "lat", "lon", "geohash", "label", "confidence", "reports", "status", "photo", "created_at", "updated_at"}]}`

### `GET /health`

Role, model, queue length and number of reports waiting to be sent. It is not called
`/healthz` because Cloud Run reserves that path.

## Settings

| Variable | Default | Meaning |
|---|---|---|
| `ROLE` | `edge` | `edge` or `cloud` |
| `NODE_NAME` | same as `ROLE` | name shown in the answers |
| `DETECTOR` | `onnx` | `stub` returns a fixed answer |
| `MODEL_PATH` | `models/detector.onnx` | YOLO detector exported to ONNX |
| `MIN_CONFIDENCE` | `0.35` | weaker detections are ignored |
| `STUB_DELAY_MS` | `0` | simulated inference time of the stub |
| `QUEUE_CAPACITY` | `8` | requests in the system, including those in service |
| `WORKERS` | `1` | inferences running at the same time |
| `CLOUD_URL` | none | edge only: where to offload and send reports |
| `CLOUD_TIMEOUT_S` | `10` | timeout of calls to the cloud |
| `SYNC_INTERVAL_S` | `5` | pause between deliveries of stored reports |
| `AUTH_MODE` | `firebase` | `disabled` accepts everyone, development only |
| `FIREBASE_PROJECT_ID` | none | required with `firebase` |
| `EDGE_KEY_FILE` | none | edge only: key of its service account |
| `EDGE_SERVICE_ACCOUNT` | none | cloud only: email of that service account |
| `CLOUD_AUDIENCE` | `CLOUD_URL` | audience of the edge identity token |
| `MERGE_RADIUS_M` | `15` | distance within which reports are merged |
| `CONFIRM_REPORTERS` | `2` | different users needed to confirm a hazard |
| `STORE` | `sqlite` | `firestore` on Cloud Run, whose disk is temporary |
| `DATA_DIR` | `data` | database and photos, with `sqlite` |
| `PHOTO_BUCKET` | none | Cloud Storage bucket, required with `firestore` |
