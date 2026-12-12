# HookFlow — Module 3.3: Kafka Fundamentals

## 1. Why Kafka in HookFlow?

In Module 3.2, HookFlow introduced `outbox_events` so PostgreSQL commits `events`, `deliveries`, and `outbox_events` atomically.
Kafka sits **after** the outbox to decouple event ingestion from HTTP webhook execution:

```text
OutboxPublisher -> Kafka (hookflow.delivery.ready) -> Consumer Group (Delivery Workers)
```

PostgreSQL remains the **source of truth** for delivery state; Kafka is the **distributed asynchronous work transport**.

---

## 2. Core Kafka Concepts Mapped to HookFlow

### 2.1 Topics
- A **topic** is a named, durable, append-only log stream of records.
- HookFlow's primary topic is `hookflow.delivery.ready` (configured via `hookflow.kafka.topics.delivery-ready`).
- Messages are not deleted immediately when read; they are retained for a configured retention window (e.g. 7 days), which allows inspecting lag or re-reading offsets if needed.

### 2.2 Partitions
- A topic is split into **partitions** (`0`, `1`, `2`, ...), which are the **unit of parallelism and ordering** in Kafka.
- Locally, `docker-compose.yml` configures `KAFKA_NUM_PARTITIONS: 3` (`hookflow.kafka.delivery-ready-partitions: 3`).
- Ordering guarantee: Kafka guarantees strict message order **within a single partition**, **not** across all partitions of a topic.
- Concurrency limit: At most **one consumer per partition** inside a single consumer group can read a partition at any time. With 3 partitions, up to 3 worker instances/threads in the group can consume in parallel.

### 2.3 Brokers
- A **broker** is a Kafka server process that stores partition log segments on disk and serves produce/fetch requests.
- Locally we run 1 broker in **KRaft mode** (`apache/kafka:3.9.0` — combined broker + controller, no Zookeeper).
- In production, a cluster runs 3+ brokers so partitions and leaders are distributed across machines.

### 2.4 Producers
- A **producer** writes records to a topic (`OutboxPublisher` in HookFlow, via Module 3.4's Kafka transport).
- Important producer reliability settings:
  - `acks=all` (wait for leader and all in-sync replicas to persist the record before acknowledging).
  - `enable.idempotence=true` (prevents broker-side duplicate appends when the producer retries a network-timed-out send).
  - `retries` / `delivery.timeout.ms` (bounded retries before reporting failure back to `OutboxResultService`).
- **Key rule**: `OutboxPublisher` waits for broker acknowledgment **outside** any PostgreSQL transaction and marks `outbox_events.status = 'PUBLISHED'` only after Kafka confirms.

### 2.5 Consumers
- A **consumer** pulls batches of records (`poll()`) from assigned partitions, processes them, and commits offsets.
- In HookFlow, each Delivery Worker consumer receives a message containing `deliveryId`, loads the authoritative state from PostgreSQL, claims the delivery, executes the HTTP POST, and persists the `DeliveryAttempt`.

### 2.6 Consumer Groups
- A **consumer group** (e.g., `hookflow.kafka.consumer-group: hookflow-delivery-workers`) coordinates multiple worker instances sharing the workload of a topic.
- Within a group, Kafka assigns each partition to **at most one** consumer:
  - **1 worker, 3 partitions** → Worker 1 handles P0, P1, P2.
  - **3 workers, 3 partitions** → Worker 1 gets P0, Worker 2 gets P1, Worker 3 gets P2 (max throughput).
  - **4 workers, 3 partitions** → 3 workers get 1 partition each; Worker 4 sits **idle** (no partition left to assign!).
- Separate consumer groups (e.g. a future analytics consumer group) receive an independent copy of every message without interfering with delivery workers.

### 2.7 Offsets
- Every record in a partition has a monotonically increasing integer **offset** (`0, 1, 2, ...`).
- Consumers commit their **committed offset** to Kafka's internal `__consumer_offsets` topic.
- **Auto-commit vs. Manual Acknowledgment**:
  - **Auto-commit (dangerous)**: Commits offsets on a background timer even if the worker hasn't finished processing—if the worker crashes mid-HTTP call, the message is skipped and **never retried**.
  - **Manual Acknowledgment (`MANUAL_IMMEDIATE` after DB state is saved)**: HookFlow commits the Kafka offset **only after** PostgreSQL has recorded the delivery result (`DELIVERED`, retry `PENDING`, or permanent `FAILED`) or safely skipped an already-claimed/completed delivery.

### 2.8 Message Keys
- Every Kafka record has an optional **key**; Kafka hashes the key (`murmur2(key) % numPartitions`) to choose the target partition.
- Records with the **same key** always land on the **same partition** (assuming partition count doesn't change).
- **HookFlow key choice**:
  - Using **`deliveryId`** as the key spreads deliveries evenly across all partitions—one slow endpoint or noisy tenant does not concentrate all work onto a single partition.
  - *(Trade-off: Using `tenantId` or `endpointId` preserves strict FIFO order per tenant/endpoint, but creates hot partitions if one tenant sends 80% of traffic.)*

### 2.9 Replication
- In multi-broker production clusters, each partition has a **replication factor** (typically `3`):
  - **1 Leader** handles all reads and writes for that partition.
  - **2 Followers** replicate the leader's log (`ISR` = In-Sync Replicas).
- Pairing `replication-factor = 3` with `min.insync.replicas = 2` and producer `acks=all` guarantees no committed message is lost even if one broker crashes.
- Locally in single-node Docker (`docker-compose.yml`), `replication-factor = 1` and `min.insync.replicas = 1`.

### 2.10 Consumer Rebalancing
- **Rebalancing** happens whenever consumer group membership changes or a consumer fails to heartbeat/poll in time:
  - A new worker starts or shuts down.
  - A worker crashes (`session.timeout.ms` expires).
  - A worker blocks longer than `max.poll.interval.ms` between `poll()` calls.
- **Why this is critical for HookFlow**:
  - Webhook endpoints can have `timeout_ms` up to `30,000 ms` (30 seconds).
  - If a consumer polls `500` records (`max.poll.records=500`) and several endpoints take 20–30s to respond, the batch takes minutes—exceeding `max.poll.interval.ms`, kicking the worker out of the group, triggering a **rebalance**, and causing Kafka to **redeliver** uncommitted messages to another worker!
  - **Mitigations**:
    1. Keep `max.poll.records` small (e.g., `10`–`20`) or bound processing time below `max.poll.interval.ms`.
    2. Use PostgreSQL conditional claims + **worker leases** (Module 3.5) so redelivered messages after a rebalance never cause concurrent double-sends or corrupt state.

---

## 3. Concrete Failure Scenarios

| Scenario | What Happens in Kafka | How HookFlow Handles It |
|---|---|---|
| **Worker crashes after HTTP 200, before offset commit** | Kafka redelivers message to another worker on rebalance | New worker checks PostgreSQL; if `DELIVERED` already saved, skips HTTP and ACKs offset |
| **Worker crashes before HTTP, offset uncommitted** | Rebalance reassigns partition; message redelivered | If `PROCESSING` lease expired (Module 3.5), delivery is safely reclaimed and retried |
| **4 workers started for 3-partition topic** | 3 workers active, 1 worker idle | Scale partitions (`>=` max worker concurrency) before scaling workers further |
| **Broker restarts while `OutboxPublisher` runs** | Producer send throws exception | `OutboxResultService` records failure + exponential backoff; retries when broker returns |
| **Slow webhook exceeds `max.poll.interval.ms`** | Consumer evicted, rebalance triggers redelivery | Small `max.poll.records` + DB lease token prevents stale worker from overwriting newer state |
