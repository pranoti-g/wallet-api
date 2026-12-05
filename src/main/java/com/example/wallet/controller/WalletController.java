package com.example.wallet.controller;

import com.example.wallet.model.Account;
import com.example.wallet.service.WalletService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/accounts")
public class WalletController {
    private final WalletService service;

    public WalletController(WalletService service) {
        this.service = service;
    }

    public record CreateRequest(String owner) {}
    public record AmountRequest(long amountPaise) {}
    public record TransferRequest(Long fromAccountId, Long toAccountId, long amountPaise) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Account create(@RequestBody CreateRequest req) {
        return service.createAccount(req.owner());
    }

    @GetMapping("/{id}")
    public Account getBalance(@PathVariable Long id) {
        return service.getAccount(id);
    }

    @PostMapping("/{id}/deposit")
    public Account deposit(
            @PathVariable Long id,
            @RequestBody AmountRequest req,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return service.deposit(id, req.amountPaise(), key);
    }

    @PostMapping("/transfer")
    public Map<String, Object> transfer(
            @RequestBody TransferRequest req,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return service.transfer(req.fromAccountId(), req.toAccountId(), req.amountPaise(), key);
    }
}
