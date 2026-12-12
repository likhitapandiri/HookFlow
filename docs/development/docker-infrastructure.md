
# HookFlow - Docker Infrastructure

## Services

| Service | Image | Port |
|---|---|---|
| PostgreSQL | postgres:15 | 5433 |
| Redis | redis:6 | 6380 |
| Apache Kafka (KRaft) | apache/kafka:3.9.0 | 9092 |

## PostgreSQL

- Database: hookflow
- User: hookflow
- Persistent volume: postgres_data
- Health check: pg_isready

## Redis

- Persistent volume: redis_data
- Persistence: Append Only File (AOF)
- Health check: redis-cli ping

## Apache Kafka (KRaft Mode)

- Single-node combined broker + controller (no Zookeeper required)
- Host listener: `localhost:9092` (`PLAINTEXT`)
- Container network listener: `kafka:29092` (`PLAINTEXT_INTERNAL`)
- Default partitions per new topic: `3`
- Persistent volume: `kafka_data`
- Health check: `/opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list`

### Useful Kafka CLI Commands

Create the HookFlow delivery topic manually (3 partitions):

```bash
docker exec -it hookflow-kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:9092 \
  --create --if-not-exists \
  --topic hookflow.delivery.ready \
  --partitions 3 \
  --replication-factor 1
```

Inspect topic partitions and leaders:

```bash
docker exec -it hookflow-kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:9092 \
  --describe --topic hookflow.delivery.ready
```

Inspect consumer group offsets and lag:

```bash
docker exec -it hookflow-kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:9092 \
  --describe --group hookflow-delivery-workers
```

## Networking

Docker Compose creates a default project network.

Spring Boot currently runs on the host machine and
connects using localhost (`localhost:5433`, `localhost:6380`, `localhost:9092`).

Containers communicate using Compose service names (`postgres`, `redis`, `kafka`).

## Persistence

Named volumes preserve data independently of
container lifecycle.

`docker compose down` preserves named volumes.

`docker compose down -v` removes named volumes.

## Environment Variables

PostgreSQL password is supplied through
`POSTGRES_PASSWORD`.

Local `.env` files must not be committed.

## Commands

Start:
`docker compose up -d`

Status:
`docker compose ps`

Logs:
`docker compose logs -f`

Stop:
`docker compose down`

Inspect volumes:
`docker volume ls`
