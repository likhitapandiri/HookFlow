
# HookFlow - Docker Infrastructure

## Services

| Service | Image | Port |
|---|---|---|
| PostgreSQL | postgres:15 | 5433 |
| Redis | redis:6 | 6380 |

Kafka will be introduced in Phase 3.

## PostgreSQL

- Database: hookflow
- User: hookflow
- Persistent volume: postgres_data
- Health check: pg_isready

## Redis

- Persistent volume: redis_data
- Persistence: Append Only File (AOF)
- Health check: redis-cli ping

## Networking

Docker Compose creates a default project network.

Spring Boot currently runs on the host machine and
connects using localhost.

Containers communicate using Compose service names.

## Persistence

Named volumes preserve data independently of
container lifecycle.

docker compose down preserves named volumes.

docker compose down -v removes named volumes.

## Environment Variables

PostgreSQL password is supplied through
POSTGRES_PASSWORD.

Local .env files must not be committed.

## Commands

Start:
docker compose up -d

Status:
docker compose ps

Logs:
docker compose logs -f

Stop:
docker compose down

Inspect volumes:
docker volume ls
