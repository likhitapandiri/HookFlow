
# HookFlow - PostgreSQL Integration

## Technology

- PostgreSQL 15
- Spring Data JPA
- Hibernate
- JDBC
- Flyway
- HikariCP

## Database Configuration

Database: hookflow
Host: localhost
Port: 5432

## Persistence Architecture

Controller
-> Service
-> Repository
-> Hibernate / JPA
-> JDBC
-> HikariCP
-> PostgreSQL

## Database Migrations

Migration location:

src/main/resources/db/migration/

Current migrations:

- V1__create_tenants_table.sql

Flyway manages schema changes.

Existing migrations must not be modified
after they have been applied.

## Entity Mapping

Tenant entity maps to the tenants table.

UUID is used as the primary key.

TenantStatus is persisted as a string.

## Transactions

Spring transaction management uses
@Transactional.

Read operations use readOnly = true
where appropriate.

## Connection Pool

Pool: HikariCP

Maximum pool size: 10
Minimum idle: 2
Connection timeout: 30 seconds

These are initial local development settings.

## Schema Management

Flyway owns database schema changes.

Hibernate uses ddl-auto: validate.

## Testing

Integration tests verify:

- Spring application context
- Entity mapping
- Repository operations
- Database persistence
- Transaction behavior
