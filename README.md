# Swiss Core Banking Ledger

![CI - Build & Integration Tests](https://github.com/SebastienPannatier/swiss-core-banking-ledger//actions/workflows/ci.yml/badge.svg)
![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-brightgreen)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-blue)

A high-integrity **double-entry bookkeeping core banking engine** built with Java 21, Spring Boot, and PostgreSQL. Designed to guarantee financial consistency, immutability, and strict concurrency control under high load.

---

## Key Architectural Guarantees

* **Double-Entry Bookkeeping:** Every transfer generates two symmetric, immutable `LedgerEntry` records (`DEBIT` and `CREDIT`). The sum of all debits always equals the sum of all credits ($\sum \text{DEBIT} - \sum \text{CREDIT} = 0$).
* **Append-Only Immutability:** Financial ledger entries cannot be updated or deleted once persisted.
* **Strict Concurrency & Deadlock Prevention:** Account rows are locked using pessimistic locking (`SELECT ... FOR UPDATE`) in a deterministic UUID order (`min(sourceId, targetId)` first) to prevent both race-condition overdrafts and bidirectional SQL deadlocks.
* **Idempotent API:** Every transfer requires an `Idempotency-Key` HTTP header backed by a unique database constraint, ensuring network retries never execute a payment twice.
* **Financial Precision:** All monetary amounts use `BigDecimal` (`NUMERIC(19, 4)` in PostgreSQL) with Banker's Rounding (`RoundingMode.HALF_EVEN`).
* **Standardized Error Handling:** Implements RFC 7807 (`ProblemDetail`) for structured HTTP error responses.

---

## Transfer Execution Flow

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant API as TransferController
    participant Service as TransferService
    participant DB as PostgreSQL (ACID)

    Client->>API: POST /api/v1/transfers (Header: Idempotency-Key)
    API->>Service: executeTransfer(...)
    activate Service
    Service->>DB: Check existing Idempotency-Key
    alt Key already exists
        DB-->>Service: Existing Transaction
        Service-->>API: Return existing Transaction (Idempotent)
    else New Transaction
        Service->>DB: Lock accounts in deterministic UUID order (FOR UPDATE)
        DB-->>Service: Locked Source & Target Accounts
        Service->>Service: Validate currency & balance >= amount
        Service->>DB: Update balances & insert Transaction
        Service->>DB: Insert immutable DEBIT & CREDIT entries
        DB-->>Service: Commit Transaction
        Service-->>API: Return completed Transaction
    end
    deactivate Service
    API-->>Client: 201 Created (TransferResponse)
```

---

## Tech Stack

* **Language:** Java 21 (Records, Pattern Matching)
* **Framework:** Spring Boot 4.2 (Spring Web MVC, Spring Data JPA, Bean Validation)
* **Database & Migrations:** PostgreSQL 16, Flyway (`ddl-auto: validate`)
* **Testing:** JUnit 5, AssertJ, **Testcontainers** (real PostgreSQL instance in Docker)
* **CI/CD:** GitHub Actions

---

## Quickstart

### Prerequisites
* Java 21+
* Docker & Docker Compose

### 1. Start PostgreSQL
```bash
docker compose up -d
```

### 2. Run the Application
```bash
./mvnw spring-boot:run
```
Flyway will automatically apply the schema migrations (`V1__init_ledger_schema.sql`) on startup.

### 3. Run Integration & Concurrency Tests
```bash
./mvnw test
```
This spins up an ephemeral PostgreSQL container via Testcontainers and runs:
* **50-thread concurrent overdraft stress test** (verifies exact balance deduction and zero negative balances).
* **40-thread bidirectional transfer test** (verifies deadlock freedom when Account A and Account B transfer funds to each other simultaneously).

---

## API Usage Examples

### Create two CHF accounts
```bash
curl -X POST http://localhost:8080/api/v1/accounts \
  -H "Content-Type: application/json" \
  -d '{
    "iban": "CH9300762011623852957",
    "ownerName": "Alice",
    "currency": "CHF",
    "initialBalance": 1000.00
  }'

curl -X POST http://localhost:8080/api/v1/accounts \
  -H "Content-Type: application/json" \
  -d '{
    "iban": "CH5604835012345678009",
    "ownerName": "Bob",
    "currency": "CHF",
    "initialBalance": 250.00
  }'
```

### Execute an idempotent transfer
```bash
curl -X POST http://localhost:8080/api/v1/transfers \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: 550e8400-e29b-41d4-a716-446655440000" \
  -d '{
    "sourceAccountId": "<ALICE_ACCOUNT_UUID>",
    "targetAccountId": "<BOB_ACCOUNT_UUID>",
    "amount": 150.50,
    "reference": "Invoice #2026-01"
  }'
```

### Audit immutable ledger entries for an account
```bash
curl http://localhost:8080/api/v1/accounts/<ALICE_ACCOUNT_UUID>/entries
```

---

## Architecture Decision Records (ADR)

* [ADR-001: Pessimistic Locking with Deterministic Ordering for Balance Updates](docs/adr/001-pessimistic-locking.md)