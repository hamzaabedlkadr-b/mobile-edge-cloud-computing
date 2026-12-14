import threading
import time
from contextlib import contextmanager


class QueueFull(Exception):
    pass


class AdmissionQueue:
    """At most `capacity` requests in the system, `workers` of them in service.

    With one worker this is the single-server, finite-capacity queue of the
    M/M/1/K model: a request that finds the system full is not admitted.
    """

    def __init__(self, capacity, workers=1):
        self.capacity = capacity
        self._lock = threading.Lock()
        self._servers = threading.Semaphore(workers)
        self._in_system = 0

    @property
    def length(self):
        return self._in_system

    @contextmanager
    def slot(self):
        """Wait for a server and yield the waiting time in milliseconds."""
        with self._lock:
            if self._in_system >= self.capacity:
                raise QueueFull
            self._in_system += 1
        try:
            start = time.perf_counter()
            with self._servers:
                yield (time.perf_counter() - start) * 1000
        finally:
            with self._lock:
                self._in_system -= 1
