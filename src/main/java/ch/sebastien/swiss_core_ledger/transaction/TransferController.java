package ch.sebastien.swiss_core_ledger.transaction;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class TransferController {

    private final TransferService transferService;
    private final LedgerEntryRepository ledgerEntryRepository;

    public TransferController(TransferService transferService, LedgerEntryRepository ledgerEntryRepository) {
        this.transferService = transferService;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    public record TransferRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID targetAccountId,
            @NotNull @Positive BigDecimal amount,
            String reference
    ) {}

    public record TransferResponse(
            UUID transactionId,
            String idempotencyKey,
            TransactionStatus status,
            String reference,
            Instant createdAt
    ) {
        public static TransferResponse from(Transaction tx) {
            return new TransferResponse(
                    tx.getId(),
                    tx.getIdempotencyKey(),
                    tx.getStatus(),
                    tx.getReference(),
                    tx.getCreatedAt()
            );
        }
    }

    public record LedgerEntryResponse(
            UUID id,
            UUID transactionId,
            EntryType entryType,
            BigDecimal amount,
            Instant createdAt
    ) {
        public static LedgerEntryResponse from(LedgerEntry entry) {
            return new LedgerEntryResponse(
                    entry.getId(),
                    entry.getTransactionId(),
                    entry.getEntryType(),
                    entry.getAmount(),
                    entry.getCreatedAt()
            );
        }
    }

    @PostMapping("/transfers")
    @ResponseStatus(HttpStatus.CREATED)
    public TransferResponse executeTransfer(
            @RequestHeader("Idempotency-Key") @NotBlank String idempotencyKey,
            @Valid @RequestBody TransferRequest request
    ) {
        Transaction tx = transferService.executeTransfer(
                idempotencyKey,
                request.sourceAccountId(),
                request.targetAccountId(),
                request.amount(),
                request.reference()
        );
        return TransferResponse.from(tx);
    }

    @GetMapping("/accounts/{accountId}/entries")
    public List<LedgerEntryResponse> getAccountEntries(@PathVariable UUID accountId) {
        return ledgerEntryRepository.findByAccountIdOrderByCreatedAtDesc(accountId)
                .stream()
                .map(LedgerEntryResponse::from)
                .toList();
    }
}