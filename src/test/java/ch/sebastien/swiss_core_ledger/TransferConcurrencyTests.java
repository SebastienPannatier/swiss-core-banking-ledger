package ch.sebastien.swiss_core_ledger;

import ch.sebastien.swiss_core_ledger.account.Account;
import ch.sebastien.swiss_core_ledger.account.AccountRepository;
import ch.sebastien.swiss_core_ledger.transaction.EntryType;
import ch.sebastien.swiss_core_ledger.transaction.LedgerEntry;
import ch.sebastien.swiss_core_ledger.transaction.LedgerEntryRepository;
import ch.sebastien.swiss_core_ledger.transaction.TransferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
class TransferConcurrencyTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private TransferService transferService;

    @BeforeEach
    void cleanDatabase() {
        ledgerEntryRepository.deleteAll();
        accountRepository.deleteAll();
    }

    @Test
    void shouldPreventOverdraftUnderHeavyConcurrency() throws InterruptedException {
        // Given: Compte source avec 1000.00 CHF
        Account source = accountRepository.save(
                new Account("CH9300762011623852957", "Alice", "CHF", new BigDecimal("1000.0000"))
        );
        Account target = accountRepository.save(
                new Account("CH5604835012345678009", "Bob", "CHF", BigDecimal.ZERO)
        );

        int threadCount = 50;
        BigDecimal transferAmount = new BigDecimal("100.0000");

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        // When: 50 threads tentent simultanément de virer 100 CHF depuis le compte de 1000 CHF
        for (int i = 0; i < threadCount; i++) {
            final String idempotencyKey = "concurrent-tx-" + i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await(); // Synchronise le départ exact de tous les threads
                    transferService.executeTransfer(
                            idempotencyKey,
                            source.getId(),
                            target.getId(),
                            transferAmount,
                            "Stress test transfer"
                    );
                    successCount.incrementAndGet();
                } catch (IllegalStateException e) {
                    // Solde insuffisant attendu pour 40 requêtes
                    failureCount.incrementAndGet();
                } catch (Exception e) {
                    throw new RuntimeException("Unexpected error during transfer", e);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown(); // Top départ simultané !
        doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        // Then: Exactement 10 virements passent, 40 sont rejetés proprement
        assertThat(successCount.get()).isEqualTo(10);
        assertThat(failureCount.get()).isEqualTo(40);

        Account updatedSource = accountRepository.findById(source.getId()).orElseThrow();
        Account updatedTarget = accountRepository.findById(target.getId()).orElseThrow();

        assertThat(updatedSource.getBalance()).isEqualByComparingTo("0.0000");
        assertThat(updatedTarget.getBalance()).isEqualByComparingTo("1000.0000");

        // Vérification de l'invariant de partie double : somme des DEBIT == somme des CREDIT
        List<LedgerEntry> allEntries = ledgerEntryRepository.findAll();
        assertThat(allEntries).hasSize(20); // 10 transactions * 2 écritures

        BigDecimal totalDebits = allEntries.stream()
                .filter(e -> e.getEntryType() == EntryType.DEBIT)
                .map(LedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalCredits = allEntries.stream()
                .filter(e -> e.getEntryType() == EntryType.CREDIT)
                .map(LedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertThat(totalDebits).isEqualByComparingTo(totalCredits);
    }

    @Test
    void shouldAvoidDeadlocksOnBiDirectionalConcurrentTransfers() throws InterruptedException {
        // Given: Deux comptes avec 5000 CHF chacun
        Account accountA = accountRepository.save(
                new Account("CH1100762011623852951", "Account A", "CHF", new BigDecimal("5000.0000"))
        );
        Account accountB = accountRepository.save(
                new Account("CH2204835012345678002", "Account B", "CHF", new BigDecimal("5000.0000"))
        );

        int pairs = 20; // 20 virements A -> B et 20 virements B -> A en même temps
        ExecutorService executor = Executors.newFixedThreadPool(pairs * 2);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < pairs; i++) {
            final int idx = i;
            futures.add(executor.submit(() -> {
                awaitLatch(startLatch);
                transferService.executeTransfer("a-to-b-" + idx, accountA.getId(), accountB.getId(), BigDecimal.TEN, "A->B");
            }));
            futures.add(executor.submit(() -> {
                awaitLatch(startLatch);
                transferService.executeTransfer("b-to-a-" + idx, accountB.getId(), accountA.getId(), BigDecimal.TEN, "B->A");
            }));
        }

        startLatch.countDown();
        for (Future<?> f : futures) {
            try {
                f.get(15, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                throw new AssertionError("Deadlock or failure during bidirectional transfer", e.getCause());
            } catch (TimeoutException e) {
                throw new AssertionError("Timeout - possible SQL deadlock", e);
            }
        }
        executor.shutdown();

        // Then: Les soldes finaux restent intacts à 5000 CHF et aucune exception n'a eu lieu
        assertThat(accountRepository.findById(accountA.getId()).orElseThrow().getBalance())
                .isEqualByComparingTo("5000.0000");
        assertThat(accountRepository.findById(accountB.getId()).orElseThrow().getBalance())
                .isEqualByComparingTo("5000.0000");
    }

    private void awaitLatch(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}