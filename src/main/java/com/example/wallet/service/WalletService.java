
package com.example.wallet.service;

import com.example.wallet.model.Account;
import com.example.wallet.model.IdempotencyRecord;
import com.example.wallet.repository.AccountRepository;
import com.example.wallet.repository.IdempotencyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

@Service
public class WalletService {

    private final AccountRepository accountRepo;
    private final IdempotencyRepository idempotencyRepo;

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    private final TransactionTemplate transactionTemplate;

    private final Object idempotencyLock = new Object();

    public WalletService(
            AccountRepository accountRepo,
            IdempotencyRepository idempotencyRepo,
            PlatformTransactionManager transactionManager) {

        this.accountRepo = accountRepo;
        this.idempotencyRepo = idempotencyRepo;

        this.transactionTemplate =
                new TransactionTemplate(transactionManager);

        this.transactionTemplate.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // Create account
    @Transactional
    public Account createAccount(String owner) {

        if (owner == null || owner.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Owner is required");
        }

        if (owner.length() > 255) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Owner name is too long");
        }

        return accountRepo.save(new Account(owner, 0L));
    }

    // Retrieve account balance
    @Transactional(readOnly = true)
    public Account getAccount(Long id) {

        validateAccountId(id);

        return accountRepo.findById(id)
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Account not found"));
    }

    // Deposit money
    public Account deposit(
            Long id,
            long amountPaise,
            String idempotencyKey) {

        validateAccountId(id);

        if (amountPaise <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Deposit amount must be positive");
        }

        String fingerprint =
                "DEPOSIT:" + id + ":" + amountPaise;

        return executeIdempotent(
                idempotencyKey,
                fingerprint,
                Account.class,
                () -> {

                    Account account =
                            accountRepo.findByIdForUpdate(id)
                                    .orElseThrow(() ->
                                            new ResponseStatusException(
                                                    HttpStatus.NOT_FOUND,
                                                    "Account not found"));

                    account.setBalancePaise(
                            safeAdd(
                                    account.getBalancePaise(),
                                    amountPaise));

                    return accountRepo.save(account);
                });
    }

    // Transfer money
    @SuppressWarnings("unchecked")
    public Map<String, Object> transfer(
            Long fromId,
            Long toId,
            long amountPaise,
            String idempotencyKey) {

        if (fromId == null || toId == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Both fromAccountId and toAccountId are required");
        }

        validateAccountId(fromId);
        validateAccountId(toId);

        if (amountPaise <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Transfer amount must be positive");
        }

        if (fromId.equals(toId)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Cannot transfer to the same account");
        }

        String fingerprint =
                "TRANSFER:" + fromId + ":"
                        + toId + ":" + amountPaise;

        return executeIdempotent(
                idempotencyKey,
                fingerprint,
                Map.class,
                () -> {

                    // Lock accounts in ascending ID order
                    Long firstId = Math.min(fromId, toId);
                    Long secondId = Math.max(fromId, toId);

                    Account first =
                            accountRepo.findByIdForUpdate(firstId)
                                    .orElseThrow(() ->
                                            new ResponseStatusException(
                                                    HttpStatus.NOT_FOUND,
                                                    "Account not found: " + firstId));

                    Account second =
                            accountRepo.findByIdForUpdate(secondId)
                                    .orElseThrow(() ->
                                            new ResponseStatusException(
                                                    HttpStatus.NOT_FOUND,
                                                    "Account not found: " + secondId));

                    Account from =
                            fromId.equals(firstId) ? first : second;

                    Account to =
                            toId.equals(firstId) ? first : second;

                    if (from.getBalancePaise() < amountPaise) {
                        throw new ResponseStatusException(
                                HttpStatus.UNPROCESSABLE_ENTITY,
                                "Insufficient funds");
                    }

                    // Check receiver overflow before debiting
                    long newToBalance = safeAdd(
                            to.getBalancePaise(),
                            amountPaise);

                    from.setBalancePaise(
                            from.getBalancePaise() - amountPaise);

                    to.setBalancePaise(newToBalance);

                    accountRepo.save(from);
                    accountRepo.save(to);

                    return Map.of(
                            "fromAccountId", from.getId(),
                            "toAccountId", to.getId(),
                            "transferredPaise", amountPaise,
                            "fromBalancePaise", from.getBalancePaise(),
                            "toBalancePaise", to.getBalancePaise()
                    );
                });
    }

    // Execute an operation with optional idempotency
    private <T> T executeIdempotent(
            String key,
            String fingerprint,
            Class<T> responseType,
            Supplier<T> operation) {

        // Requests without a key still use a transaction
        if (key == null) {
            return transactionTemplate.execute(
                    status -> operation.get());
        }

        if (key.isBlank() || key.length() > 255) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid idempotency key");
        }

        // Serialize keyed requests within this application
        synchronized (idempotencyLock) {

            return transactionTemplate.execute(status -> {

                Optional<IdempotencyRecord> existing =
                        idempotencyRepo.findById(key);

                if (existing.isPresent()) {

                    IdempotencyRecord record = existing.get();

                    if (!fingerprint.equals(
                            record.getRequestFingerprint())) {

                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "Idempotency key already used for a different request");
                    }

                    return deserialize(
                            record.getResponseJson(),
                            responseType);
                }

                T result = operation.get();

                idempotencyRepo.save(
                        new IdempotencyRecord(
                                key,
                                fingerprint,
                                serialize(result)));

                return result;
            });
        }
    }

    // Validate account IDs
    private void validateAccountId(Long id) {

        if (id == null || id <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid account ID");
        }
    }

    // Prevent integer overflow
    private long safeAdd(long balance, long amount) {

        try {
            return Math.addExact(balance, amount);

        } catch (ArithmeticException e) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Balance limit exceeded");
        }
    }

    // Serialize response for idempotency storage
    private String serialize(Object obj) {

        try {
            return objectMapper.writeValueAsString(obj);

        } catch (Exception e) {
            throw new RuntimeException(
                    "Failed to serialize response", e);
        }
    }

    // Deserialize a previously stored response
    private <T> T deserialize(
            String json,
            Class<T> clazz) {

        try {
            return objectMapper.readValue(json, clazz);

        } catch (Exception e) {
            throw new RuntimeException(
                    "Failed to deserialize response", e);
        }
    }
}
