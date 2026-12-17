package vyshmarket.payments.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vyshmarket.payments.api.dto.AccountResponse;
import vyshmarket.payments.api.dto.DepositRequest;
import vyshmarket.payments.service.AccountService;

@RestController
@RequestMapping("/api/accounts")
@Tag(name = "Accounts", description = "Счёт пользователя: создание, пополнение, баланс")
public class AccountController {

    private final AccountService service;

    public AccountController(AccountService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Создать счёт с нулевым балансом")
    public ResponseEntity<AccountResponse> create(@RequestHeader("X-User-Id") String userId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(AccountResponse.from(service.createAccount(userId)));
    }

    @PostMapping("/deposit")
    @Operation(summary = "Пополнить счёт (атомарный CAS с ретраями)")
    public AccountResponse deposit(@RequestHeader("X-User-Id") String userId,
                                   @Valid @RequestBody DepositRequest request) {
        return AccountResponse.from(service.deposit(userId, request.amount()));
    }

    @GetMapping("/balance")
    @Operation(summary = "Текущий баланс и версия счёта")
    public AccountResponse balance(@RequestHeader("X-User-Id") String userId) {
        return AccountResponse.from(service.getAccount(userId));
    }
}