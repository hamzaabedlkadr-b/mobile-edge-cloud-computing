import pytest

from hazard_service.config import Config


def test_config_refuses_unsafe_or_wrong_settings():
    with pytest.raises(ValueError, match="FIREBASE_PROJECT_ID"):
        Config.from_env({})
    with pytest.raises(ValueError, match="CLOUD_URL"):
        Config.from_env({"ROLE": "cloud", "CLOUD_URL": "http://x", "AUTH_MODE": "disabled"})
    with pytest.raises(ValueError, match="PHOTO_BUCKET"):
        Config.from_env({"ROLE": "cloud", "STORE": "firestore", "AUTH_MODE": "disabled"})
