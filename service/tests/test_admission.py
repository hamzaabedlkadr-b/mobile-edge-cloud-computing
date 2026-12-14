import threading

import pytest

from hazard_service.admission import AdmissionQueue, QueueFull


def test_queue_rejects_when_full_and_recovers():
    queue = AdmissionQueue(capacity=2)
    entered, leave = threading.Event(), threading.Event()

    def occupy():
        with queue.slot():
            entered.set()
            leave.wait(5)

    threads = [threading.Thread(target=occupy) for _ in range(2)]
    threads[0].start()
    assert entered.wait(5)
    threads[1].start()
    while queue.length < 2:
        pass
    with pytest.raises(QueueFull), queue.slot():
        pass
    leave.set()
    for thread in threads:
        thread.join(5)
    assert queue.length == 0
    with queue.slot():
        assert queue.length == 1


def test_queue_frees_the_slot_after_an_error():
    queue = AdmissionQueue(capacity=1)
    with pytest.raises(RuntimeError), queue.slot():
        raise RuntimeError
    assert queue.length == 0
