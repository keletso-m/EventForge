# EventForge

[![CI](https://github.com/keletso-m/EventForge/actions/workflows/ci.yml/badge.svg)](https://github.com/keletso-m/EventForge/actions/workflows/ci.yml)

**How do distributed systems reliably process work?**

EventForge is an event-driven system that demonstrates reliable asynchronous processing: durable storage, queue-based decoupling, independent workers, idempotency, exponential-backoff retries, and a dead-letter queue.

Clients submit events over a REST API. Each event is persisted, placed on a queue, and processed by independent workers that can be scaled separately from the API. An Angular dashboard shows every event's status in real time.

## Architecture

```
                 Angular UI (nginx)
                        │
                        │ HTTP
                        ▼
               ┌──────────────────┐
               │ Spring Boot API  │
               └───┬──────────┬───┘
          persist  │          │  enqueue event ID
                   ▼          ▼
          ┌──────────────┐  ┌──────────────────┐
          │  PostgreSQL  │  │  SQS events-queue │──(after 3 failed receives)──┐
          └──────▲───────┘  └─────────┬────────┘                             ▼
                 │                    │                              ┌──────────────┐
                 │          ┌─────────┴─────────┐                    │ SQS events-dlq│
                 │          ▼         ▼         ▼                    └──────┬───────┘
                 │      Worker 1  Worker 2  Worker N                        │
                 │          │         │         │                            │
                 └──────────┴────┬────┴─────────┘                            │
                         update status  ◄──────────── mark FAILED ───────────┘
```

The API and the workers are the same Spring Boot image. The `EVENTFORGE_WORKER_ENABLED` setting decides whether an instance polls the queue, so API containers and worker containers deploy and scale independently.

## How it works

**Ingestion.** `POST /events` saves the event as `PENDING`, sends its ID to SQS, and returns `201`. The event is durable before any processing starts.

**Idempotency.** SQS standard queues deliver at least once, so duplicates will happen. Before processing, a worker claims the event with an atomic `UPDATE ... WHERE status IN ('PENDING','RETRYING')`. Only one worker can win the claim. Messages for events that are already `COMPLETED` or `FAILED` are discarded.

**Retries with exponential backoff.** When processing fails, the worker increments the attempt count, sets the event to `RETRYING`, and changes the message's SQS visibility timeout to `5s × 2^(attempt-1)` (5s, 10s, 20s, capped at 5 minutes). The message stays on the queue and is redelivered after that delay.

**Dead-letter handling.** The queue's redrive policy moves a message to `events-dlq` after 3 receives. A second poller reads the DLQ, marks the event `FAILED`, and deletes the message.

**Event lifecycle.**

```
PENDING → PROCESSING → COMPLETED
              │
              └─ failure → RETRYING → PROCESSING → ... → FAILED (via DLQ)
```

## Quick start

Requires Docker with Compose, and a free [LocalStack](https://app.localstack.cloud) account for the auth token (recent LocalStack images won't start without one).

```bash
git clone https://github.com/keletso-m/EventForge.git
cd EventForge
echo "LOCALSTACK_AUTH_TOKEN=your-token" > .env
docker compose up -d --build
```

| Service | URL |
|---|---|
| Dashboard | http://localhost:4200 |
| API | http://localhost:8081/events |
| PostgreSQL | localhost:5433 |
| LocalStack (SQS) | http://localhost:4566 |

The queues (`events-queue` and `events-dlq`, with the redrive policy) are created automatically on LocalStack startup by `localstack-init/init-sqs.sh`.

### Try it

Send events from the dashboard, or from the terminal:

```bash
# succeeds
curl -X POST localhost:8081/events -H "Content-Type: application/json" \
  -d '{"type":"order.created","payload":{"orderId":"1234"}}'

# always fails: retries with backoff, then lands in the DLQ and ends as FAILED
curl -X POST localhost:8081/events -H "Content-Type: application/json" \
  -d '{"type":"test.failure","payload":{"x":1}}'
```

### Scale the workers

```bash
docker compose up -d --scale worker=3
docker compose logs worker | grep "Processing event"
```

Each log line is prefixed with the worker that handled the event, so you can see the work spread across instances.

## API

| Method | Path | Description |
|---|---|---|
| `POST` | `/events` | Submit an event (`type`, `payload`). Returns `201` with the stored event. |
| `GET` | `/events` | List all events. |
| `GET` | `/events/{id}` | Get one event, including `status` and `attemptCount`. |

## Configuration

| Property | Default | Purpose |
|---|---|---|
| `eventforge.worker.enabled` | `true` | Whether this instance polls the queues |
| `eventforge.sqs.endpoint` | `http://localhost:4566` | SQS endpoint |
| `eventforge.sqs.queue-url` | LocalStack `events-queue` | Main queue |
| `eventforge.sqs.dlq-url` | LocalStack `events-dlq` | Dead-letter queue |
| `eventforge.cors.allowed-origin` | `http://localhost:4200` | Allowed UI origin |

Any property can be overridden with an environment variable (for example `EVENTFORGE_WORKER_ENABLED=false`).

## Running without Docker for the app

```bash
docker compose up -d postgres localstack
./mvnw spring-boot:run                          # API + worker
cd eventforge-ui && npm install && ng serve     # dashboard on :4200
```

## Tech stack

| Technology | Purpose |
|---|---|
| Java 21, Spring Boot | REST API and workers |
| PostgreSQL 16 | Event persistence |
| AWS SQS (LocalStack locally) | Queue and dead-letter queue |
| Angular | Real-time status dashboard |
| Docker, Docker Compose | Containerization and local orchestration |
| nginx | Serves the built Angular app |

## Known limitations

- If a worker crashes mid-processing, the event stays `PROCESSING` and later redeliveries cannot claim it. A reaper that reclaims stale `PROCESSING` events is the next planned fix.
- The "processing" step is simulated; the `test.failure` event type always fails so the retry path can be demonstrated.
- The dashboard polls the API every 2 seconds rather than using push updates.

## Roadmap

- Kubernetes manifests (api, worker, UI, postgres), tested on a local `kind` cluster
- Deployment to AWS: EKS, ECR, SQS, and RDS
- Reaper for stale `PROCESSING` events
- Automated tests for the retry and idempotency logic
