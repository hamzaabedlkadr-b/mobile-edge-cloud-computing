import re
import time
from dataclasses import dataclass

import requests
from google.auth import exceptions
from google.auth.transport.requests import Request
from google.oauth2 import id_token, service_account


class Unauthorized(Exception):
    pass


@dataclass(frozen=True)
class Principal:
    uid: str
    is_edge: bool = False


class KeyCache(Request):
    """Keeps Google's public keys, so checking a token needs no network call.

    Expired keys are still used when a refresh fails: the edge has to accept
    reports while it is offline.
    """

    DEFAULT_MAX_AGE_S = 3600

    def __init__(self):
        super().__init__(session=requests.Session())
        self._cache = {}

    def __call__(self, url, method="GET", **kwargs):
        response, expires = self._cache.get(url, (None, 0))
        if time.monotonic() < expires:
            return response
        try:
            fresh = super().__call__(url, method=method, **kwargs)
        except exceptions.TransportError:
            if response is None:
                raise
            return response
        if fresh.status != 200:
            return response or fresh
        match = re.search(r"max-age=(\d+)", fresh.headers.get("Cache-Control", ""))
        max_age = int(match.group(1)) if match else self.DEFAULT_MAX_AGE_S
        self._cache[url] = fresh, time.monotonic() + max_age
        return fresh


class Authenticator:
    """Accepts Firebase users and, on the cloud, the service account of the edge node."""

    def __init__(self, config):
        self._config = config
        self._transport = KeyCache()

    def authenticate(self, headers):
        if self._config.auth_mode == "disabled":
            return Principal(headers.get("X-Debug-User", "dev"), is_edge=True)

        scheme, _, token = headers.get("Authorization", "").partition(" ")
        if scheme.lower() != "bearer" or not token:
            raise Unauthorized("missing bearer token")
        principal = self._firebase_user(token) or self._edge_node(token)
        if principal is None:
            raise Unauthorized("invalid token")
        return principal

    def _firebase_user(self, token):
        project = self._config.firebase_project_id
        claims = self._verify(id_token.verify_firebase_token, token, project)
        if not claims or claims.get("iss") != f"https://securetoken.google.com/{project}":
            return None
        return Principal(claims["sub"]) if claims.get("sub") else None

    def _edge_node(self, token):
        email, audience = self._config.edge_service_account, self._config.cloud_audience
        if not email or not audience:
            return None
        claims = self._verify(id_token.verify_oauth2_token, token, audience)
        if not claims or not claims.get("email_verified") or claims.get("email") != email:
            return None
        return Principal(email, is_edge=True)

    def _verify(self, verifier, token, audience):
        try:
            return verifier(token, self._transport, audience=audience)
        except exceptions.TransportError:
            raise
        except (ValueError, exceptions.GoogleAuthError):
            return None


class EdgeIdentity:
    """Identity tokens the edge node uses when it calls the cloud on its own."""

    def __init__(self, key_file, audience):
        self._credentials = service_account.IDTokenCredentials.from_service_account_file(
            key_file, target_audience=audience
        )

    def headers(self):
        if not self._credentials.valid:
            self._credentials.refresh(Request())
        return {"Authorization": f"Bearer {self._credentials.token}"}
