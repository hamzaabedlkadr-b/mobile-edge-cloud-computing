FROM python:3.12-slim

WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY . .

RUN useradd --system app && mkdir /data && chown app /data
USER app
ENV DATA_DIR=/data PORT=8080 PYTHONUNBUFFERED=1

# One process, because the queue lives in memory. Threads must exceed
# QUEUE_CAPACITY, or requests would wait in gunicorn instead of being offloaded.
CMD exec gunicorn --workers 1 --threads 32 --bind "0.0.0.0:$PORT" "hazard_service:create_app()"
