import logging
import threading
import time

import requests
from google.auth.exceptions import GoogleAuthError

log = logging.getLogger(__name__)

RETRYABLE = {401, 403, 404, 408, 429}


class CloudUnavailable(Exception):
    pass


class ReportRejected(Exception):
    pass


class CloudClient:
    def __init__(self, base_url, timeout_s, identity=None):
        self._base_url = base_url
        self._timeout_s = timeout_s
        self._identity = identity

    def infer(self, image, authorization):
        """Offload one inference, with the token of the user who asked for it."""
        headers = {"Authorization": authorization} if authorization else {}
        response = self._post("/v1/infer", headers, files={"image": ("image.jpg", image, "image/jpeg")})
        if response.status_code != 200:
            raise CloudUnavailable(f"cloud answered {response.status_code}")
        return response.json()

    def send_report(self, report, photo):
        fields = ("id", "reporter", "lat", "lon", "timestamp", "peak_accel", "label", "confidence")
        files = {"photo": ("photo.jpg", photo, "image/jpeg")} if photo else None
        try:
            headers = self._identity.headers() if self._identity else {}
        except GoogleAuthError as error:
            raise CloudUnavailable("cannot get an identity token") from error
        response = self._post("/v1/reports", headers, data={f: report[f] for f in fields}, files=files)
        if response.ok:
            return
        if 400 <= response.status_code < 500 and response.status_code not in RETRYABLE:
            raise ReportRejected(f"cloud answered {response.status_code}")
        raise CloudUnavailable(f"cloud answered {response.status_code}")

    def _post(self, path, headers, **kwargs):
        try:
            return requests.post(self._base_url + path, headers=headers, timeout=self._timeout_s, **kwargs)
        except requests.RequestException as error:
            raise CloudUnavailable("cannot reach the cloud") from error


class Outbox(threading.Thread):
    """Sends stored reports to the cloud, and keeps them while it is unreachable."""

    MAX_DELAY_S = 60

    def __init__(self, store, client, photo_dir, interval_s):
        super().__init__(name="outbox", daemon=True)
        self._store = store
        self._client = client
        self._photo_dir = photo_dir
        self._interval_s = interval_s

    def run(self):
        delay = self._interval_s
        while True:
            try:
                reachable = self.flush()
            except Exception:
                log.exception("outbox failed")
                reachable = False
            delay = self._interval_s if reachable else min(delay * 2, self.MAX_DELAY_S)
            time.sleep(delay)

    def flush(self):
        """Send everything that is pending. Returns False if the cloud is unreachable."""
        while batch := self._store.pending_reports(limit=20):
            for report in batch:
                photo = (self._photo_dir / report["photo"]).read_bytes() if report["photo"] else None
                try:
                    self._client.send_report(report, photo)
                    self._store.mark_synced(report["id"], "sent")
                except ReportRejected as error:
                    log.error("report %s rejected: %s", report["id"], error)
                    self._store.mark_synced(report["id"], "rejected")
                except CloudUnavailable as error:
                    log.warning("cloud unavailable, %d reports waiting: %s", self._store.pending_count(), error)
                    return False
        return True
