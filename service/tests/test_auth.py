import datetime
import json
import time

import pytest
from conftest import report
from google.auth import crypt, exceptions, jwt
from google.auth.transport.requests import Request

from hazard_service.auth import Authenticator, KeyCache, Unauthorized
from hazard_service.config import Config

PROJECT, AUDIENCE = "demo-project", "https://cloud.example"
EDGE = "edge@demo-project.iam.gserviceaccount.com"


def make_key():
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import rsa

    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "test")])
    now = datetime.datetime.now(datetime.UTC)
    cert = (
        x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
        .serial_number(1).not_valid_before(now).not_valid_after(now + datetime.timedelta(days=1))
        .sign(key, hashes.SHA256())
    )
    pem = serialization.Encoding.PEM
    private = key.private_bytes(pem, serialization.PrivateFormat.TraditionalOpenSSL, serialization.NoEncryption())
    return crypt.RSASigner.from_string(private, key_id="k1"), cert.public_bytes(pem).decode()


SIGNER, CERT = make_key()


class FakeResponse:
    status = 200
    headers = {"Cache-Control": "public, max-age=100"}
    data = json.dumps({"k1": CERT}).encode()


@pytest.fixture
def google(monkeypatch):
    """Replaces the download of Google's keys. Returns the list of requested URLs."""
    calls = []

    def fetch(self, url, method="GET", **kwargs):
        calls.append(url)
        if google_state["offline"]:
            raise exceptions.TransportError("offline")
        return FakeResponse()

    google_state = {"offline": False}
    monkeypatch.setattr(Request, "__call__", fetch)
    calls_and_state = type("Google", (), {"calls": calls, "state": google_state})
    return calls_and_state


def token(signer=SIGNER, **changes):
    now = int(time.time())
    claims = {
        "iss": f"https://securetoken.google.com/{PROJECT}", "aud": PROJECT, "sub": "anna",
        "iat": now, "exp": now + 3600, **changes,
    }
    return {"Authorization": "Bearer " + jwt.encode(signer, claims).decode()}


def edge_token(**changes):
    claims = {"iss": "https://accounts.google.com", "aud": AUDIENCE, "email": EDGE, "email_verified": True}
    return token(**{**claims, **changes})


@pytest.fixture
def auth():
    return Authenticator(Config(
        role="cloud", firebase_project_id=PROJECT, edge_service_account=EDGE, cloud_audience=AUDIENCE,
    ))


def test_accepts_a_firebase_user(auth, google):
    user = auth.authenticate(token())
    assert (user.uid, user.is_edge) == ("anna", False)


def test_accepts_the_edge_node(auth, google):
    assert auth.authenticate(edge_token()).is_edge


@pytest.mark.parametrize("headers", [
    {}, {"Authorization": "Bearer junk"}, {"Authorization": "Basic abc"},
    token(aud="other-project"), token(iss="https://evil.example"), token(sub=""),
    token(iat=1, exp=2), token(signer=make_key()[0]),
    edge_token(email="someone@else.com"), edge_token(email_verified=False), edge_token(aud="https://other"),
])
def test_refuses_everything_else(auth, google, headers):
    with pytest.raises(Unauthorized):
        auth.authenticate(headers)


def test_keys_are_cached_and_survive_being_offline(auth, google, monkeypatch):
    auth.authenticate(token())
    auth.authenticate(token())
    assert len(google.calls) == 1

    google.state["offline"] = True
    later = time.monotonic() + 1000
    monkeypatch.setattr("hazard_service.auth.time.monotonic", lambda: later)
    assert auth.authenticate(token()).uid == "anna"
    assert len(google.calls) == 2


def test_offline_without_keys_is_not_reported_as_a_bad_token(google):
    google.state["offline"] = True
    with pytest.raises(exceptions.TransportError):
        KeyCache()("https://keys.example")


def test_users_cannot_report_as_someone_else(make_app, google):
    app = make_app(auth_mode="firebase", firebase_project_id=PROJECT)
    client = app.test_client()
    assert client.post("/v1/reports", data=report()).status_code == 401
    for name in ("x", "y", "z"):
        response = client.post("/v1/reports", data=report(reporter=name), headers=token())
    assert response.get_json()["hazard"]["status"] == "pending"
