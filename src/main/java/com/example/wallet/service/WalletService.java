package com.example.wallet.service;

import com.example.wallet.model.Account;
import com.example.wallet.model.IdempotencyRecord;
import com.example.wallet.repository.AccountRepository;
import com.example.wallet.repository.IdempotencyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

@Service
public class WalletService {
    private final AccountRepository accountRepo;
    private final IdempotencyRepository idempotencyRepo;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public WalletService(AccountRepository accountRepo, IdempotencyRepository idempotencyRepo) {
        this.accountRepo = accountRepo;
        this.idempotencyRepo = idempotencyRepo;
    }

    @Transactional
    public Account createAccount(String owner) {
        if (owner == null || owner.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Owner is required");
        }
        return accountRepo.save(new Account(owner, 0L));
    }

    @Transactional(readOnly = true)
    public Account getAccount(Long id) {
        return accountRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    @Transactional
    public Account deposit(Long id, long amountPaise, String idempotencyKey) {
        if (amountPaise <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Deposit amount must be positive");
        }
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<IdempotencyRecord> existing = idempotencyRepo.findById(idempotencyKey);
            if (existing.isPresent()) {
                return deserialize(existing.get().getResponseJson(), Account.class);
            }
        }

        Account account = accountRepo.findByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
        account.setBalancePaise(account.getBalancePaise() + amountPaise);
        Account saved = accountRepo.save(account);

        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            idempotencyRepo.save(new IdempotencyRecord(idempotencyKey, serialize(saved)));
        }
        return saved;
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> transfer(Long fromId, Long toId, long amountPaise, String idempotencyKey) {
        if (fromId == null || toId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Both fromAccountId and toAccountId are required");
        }
        if (amountPaise <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Transfer amount must be positive");
        }
        if (fromId.equals(toId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot transfer to the same account");
        }
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<IdempotencyRecord> existing = idempotencyRepo.findById(idempotencyKey);
            if (existing.isPresent()) {
                return deserialize(existing.get().getResponseJson(), Map.class);
            }
        }

        // Lock rows in ascending ID order to avoid deadlocks under concurrent bidirectional transfers
        Long firstId = Math.min(fromId, toId);
        Long secondId = Math.max(fromId, toId);

        Account first = accountRepo.findByIdForUpdate(firstId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found: " + firstId));
        Account second = accountRepo.findByIdForUpdate(secondId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found: " + secondId));

        Account from = fromId.equals(firstId) ? first : second;
        Account to = toId.equals(firstId) ? first : second;

        if (from.getBalancePaise() < amountPaise) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Insufficient funds");
        }

        from.setBalancePaise(from.getBalancePaise() - amountPaise);
        to.setBalancePaise(to.getBalancePaise() + amountPaise);
        accountRepo.save(from);
        accountRepo.save(to);

        Map<String, Object> result = Map.of(
                "fromAccountId", from.getId(),
                "toAccountId", to.getId(),
                "transferredPaise", amountPaise,
                "fromBalancePaise", from.getBalancePaise(),
                "toBalancePaise", to.getBalancePaise()
        );

        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            idempotencyRepo.save(new IdempotencyRecord(idempotencyKey, serialize(result)));
        }
        return result;
    }

    private String serialize(Object obj) {
        try { return objectMapper.writeValueAsString(obj); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    private <T> T deserialize(String json, Class<T> clazz) {
        try { return objectMapper.readValue(json, clazz); }
        catch (Exception e) { throw new RuntimeException(e); }
    }
}
