# ADR-001: Pessimistic Locking with Deterministic Ordering for Balance Updates

* **Status:** Accepted
* **Date:** 2026-12-05
* **Context:** Core Banking Ledger — Concurrent Transfer Processing

## Context and Problem Statement

In a financial ledger, multiple concurrent requests may attempt to debit or credit the same bank account simultaneously. Without proper concurrency control, two parallel requests reading an initial balance of `100.00 CHF` could both pass the balance check and debit `80.00 CHF`, resulting in a lost update and an unauthorized overdraft (`-60.00 CHF`).

Additionally, when locking two accounts during a transfer ($A \to B$), a concurrent reverse transfer ($B \to A$) can cause a classic **SQL Deadlock** if locks are acquired in arbitrary order.

## Considered Options

1. **Optimistic Locking (`@Version`):**
   * *Pros:* No database row locks held during transaction processing; high throughput when contention is low.
   * *Cons:* Under high contention on popular/merchant accounts, causes frequent `OptimisticLockingFailureException` retries, increasing tail latency and complexity for callers.
2. **Database Isolation Level `SERIALIZABLE`:**
   * *Pros:* Declarative consistency at the database level.
   * *Cons:* PostgreSQL aborts conflicting transactions with serialization errors (`40001`), requiring application-level retry loops for every write operation.
3. **Pessimistic Locking (`SELECT ... FOR UPDATE`) with Deterministic UUID Ordering:**
   * *Pros:* Serializes access directly on the contended account rows without failing valid transactions; ordering locks by `UUID` comparison eliminates circular wait conditions (deadlocks).
   * *Cons:* Slightly higher lock wait time on heavily contended single accounts.

## Decision

We chose **Option 3: Pessimistic Write Locking (`LockModeType.PESSIMISTIC_WRITE`) with Deterministic UUID Ordering**.

Before reading or mutating balances, `TransferService` sorts `sourceAccountId` and `targetAccountId` using `UUID.compareTo()` and acquires row-level locks in ascending order:

```java
UUID firstLockId = sourceAccountId.compareTo(targetAccountId) < 0 ? sourceAccountId : targetAccountId;
UUID secondLockId = sourceAccountId.compareTo(targetAccountId) < 0 ? targetAccountId : sourceAccountId;
```

## Consequences

* **Positive:** Zero risk of race-condition overdrafts or lost updates under burst traffic.
* **Positive:** Mathematically prevents deadlocks between bidirectional transfers ($A \leftrightarrow B$).
* **Positive:** Validated via automated multi-threaded integration tests (`TransferConcurrencyTests`) running against PostgreSQL in Testcontainers.
* **Negative:** Throughput on a single hot account is bounded by database row-lock serialization time (acceptable for standard retail/private banking account contention).