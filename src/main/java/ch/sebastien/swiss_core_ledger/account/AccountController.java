package ch.sebastien.swiss_core_ledger.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountRepository accountRepository;

    public AccountController(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    public record CreateAccountRequest(
            @NotBlank @Size(min = 15, max = 34) String iban,
            @NotBlank String ownerName,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @NotNull @PositiveOrZero BigDecimal initialBalance
    ) {}

    public record AccountResponse(
            UUID id,
            String iban,
            String ownerName,
            String currency,
            BigDecimal balance,
            Instant createdAt
    ) {
        public static AccountResponse from(Account account) {
            return new AccountResponse(
                    account.getId(),
                    account.getIban(),
                    account.getOwnerName(),
                    account.getCurrency(),
                    account.getBalance(),
                    account.getCreatedAt()
            );
        }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse createAccount(@Valid @RequestBody CreateAccountRequest request) {
        Account account = new Account(
                request.iban(),
                request.ownerName(),
                request.currency(),
                request.initialBalance()
        );
        return AccountResponse.from(accountRepository.save(account));
    }

    @GetMapping("/{id}")
    public AccountResponse getAccount(@PathVariable UUID id) {
        return accountRepository.findById(id)
                .map(AccountResponse::from)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + id));
    }
}