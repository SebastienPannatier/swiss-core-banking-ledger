package ch.sebastien.swiss_core_ledger.transaction;

import ch.sebastien.swiss_core_ledger.account.Account;
import ch.sebastien.swiss_core_ledger.account.AccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Service
public class TransferService {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;

    public TransferService(AccountRepository accountRepository,
                           TransactionRepository transactionRepository,
                           LedgerEntryRepository ledgerEntryRepository) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    @Transactional
    public Transaction executeTransfer(String idempotencyKey, UUID sourceAccountId, UUID targetAccountId, BigDecimal rawAmount, String reference) {
        // 1. Vérification d'idempotence (si déjà exécuté, on retourne la transaction existante)
        var existingTx = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existingTx.isPresent()) {
            return existingTx.get();
        }

        if (sourceAccountId.equals(targetAccountId)) {
            throw new IllegalArgumentException("Source and target accounts must be different");
        }

        BigDecimal amount = rawAmount.setScale(4, RoundingMode.HALF_EVEN);
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Transfer amount must be strictly positive");
        }

        // 2. Verrouillage déterministe par ordre d'UUID pour prévenir tout Deadlock SQL
        UUID firstLockId = sourceAccountId.compareTo(targetAccountId) < 0 ? sourceAccountId : targetAccountId;
        UUID secondLockId = sourceAccountId.compareTo(targetAccountId) < 0 ? targetAccountId : sourceAccountId;

        Account firstLocked = accountRepository.findByIdForUpdate(firstLockId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + firstLockId));
        Account secondLocked = accountRepository.findByIdForUpdate(secondLockId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + secondLockId));

        Account source = sourceAccountId.equals(firstLocked.getId()) ? firstLocked : secondLocked;
        Account target = targetAccountId.equals(firstLocked.getId()) ? firstLocked : secondLocked;

        if (!source.getCurrency().equals(target.getCurrency())) {
            throw new IllegalArgumentException("Currency mismatch: " + source.getCurrency() + " vs " + target.getCurrency());
        }

        // 3. Mise à jour des soldes
        source.debit(amount);
        target.credit(amount);

        // 4. Création de la transaction et des 2 écritures comptables symétriques (Partie double)
        Transaction transaction = transactionRepository.save(new Transaction(idempotencyKey, reference));

        LedgerEntry debitEntry = new LedgerEntry(transaction.getId(), source.getId(), EntryType.DEBIT, amount);
        LedgerEntry creditEntry = new LedgerEntry(transaction.getId(), target.getId(), EntryType.CREDIT, amount);

        ledgerEntryRepository.save(debitEntry);
        ledgerEntryRepository.save(creditEntry);

        return transaction;
    }
}