class LocalPhotos:
    def __init__(self, directory):
        directory.mkdir(parents=True, exist_ok=True)
        self._directory = directory

    def save(self, name, jpeg):
        path = self._directory / name
        if not path.exists():
            path.write_bytes(jpeg)

    def read(self, name):
        return (self._directory / name).read_bytes()

    def delete(self, name):
        (self._directory / name).unlink(missing_ok=True)


class BucketPhotos:
    """Photos in a Cloud Storage bucket."""

    def __init__(self, bucket):
        self._bucket = bucket

    def save(self, name, jpeg):
        from google.api_core.exceptions import PreconditionFailed

        try:
            # Generation 0 means "only if it does not exist yet", so retries change nothing.
            self._bucket.blob(name).upload_from_string(jpeg, "image/jpeg", if_generation_match=0)
        except PreconditionFailed:
            pass

    def delete(self, name):
        self._bucket.delete_blobs([name], on_error=lambda blob: None)
