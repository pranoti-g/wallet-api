
package com.example.wallet;

import com.example.wallet.model.Account;
import com.example.wallet.service.WalletService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class WalletServiceTest {

    @Autowired
    private WalletService walletService;

    // ==========================================
    // 1. BASIC TRANSFER TESTS
    // ==========================================

    @Test
    void transferSucceedsWhenFundsAreSufficient() {

        Account alice = createFundedAccount("Alice", 1_000L);
        Account bob = walletService.createAccount("Bob");

        walletService.transfer(
                alice.getId(), bob.getId(), 400L, null);

        assertEquals(600L, balance(alice));
        assertEquals(400L, balance(bob));
    }

    @Test
    void transferRefusedWhenInsufficientFunds() {

        Account alice = createFundedAccount("Alice", 500L);
        Account bob = walletService.createAccount("Bob");

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.transfer(
                        alice.getId(), bob.getId(), 800L, null)
        );

        assertEquals(
                HttpStatus.UNPROCESSABLE_ENTITY,
                exception.getStatusCode());

        assertEquals("Insufficient funds", exception.getReason());

        assertEquals(500L, balance(alice));
        assertEquals(0L, balance(bob));
    }

    // ==========================================
    // 2. INTEGER OVERFLOW TESTS
    // ==========================================

    @Test
    void depositRejectsBalanceOverflow() {

        Account alice = createFundedAccount(
                "Alice", Long.MAX_VALUE);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.deposit(
                        alice.getId(), 1L, null)
        );

        assertEquals(
                HttpStatus.UNPROCESSABLE_ENTITY,
                exception.getStatusCode());

        assertEquals(Long.MAX_VALUE, balance(alice));
    }

    @Test
    void transferRejectsReceiverBalanceOverflow() {

        Account alice = createFundedAccount("Alice", 100L);
        Account bob = createFundedAccount(
                "Bob", Long.MAX_VALUE);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.transfer(
                        alice.getId(), bob.getId(), 1L, null)
        );

        assertEquals(
                HttpStatus.UNPROCESSABLE_ENTITY,
                exception.getStatusCode());

        assertEquals(100L, balance(alice));
        assertEquals(Long.MAX_VALUE, balance(bob));
    }

    // ==========================================
    // 3. SEQUENTIAL IDEMPOTENCY TESTS
    // ==========================================

    @Test
    void idempotencyKeyPreventsDuplicateTransfer() {

        Account alice = createFundedAccount("Alice", 1_000L);
        Account bob = walletService.createAccount("Bob");

        String key = newKey();

        var first = walletService.transfer(
                alice.getId(), bob.getId(), 300L, key);

        var second = walletService.transfer(
                alice.getId(), bob.getId(), 300L, key);

        assertEquals(first.keySet(), second.keySet());

        // JSON deserialization may change numeric Java types.
        first.forEach((field, value) ->
                assertEquals(
                        String.valueOf(value),
                        String.valueOf(second.get(field))));

        assertEquals(700L, balance(alice));
        assertEquals(300L, balance(bob));
    }

    @Test
    void idempotencyKeyPreventsDuplicateDeposit() {

        Account alice = walletService.createAccount("Alice");

        String key = newKey();

        Account first = walletService.deposit(
                alice.getId(), 500L, key);

        Account second = walletService.deposit(
                alice.getId(), 500L, key);

        assertEquals(first.getId(), second.getId());

        assertEquals(
                first.getBalancePaise(),
                second.getBalancePaise());

        assertEquals(500L, balance(alice));
    }

    // ==========================================
    // 4. CONCURRENCY TESTS
    // ==========================================

    @Test
    void concurrentTransfersPreserveTotalMoney()
            throws Exception {

        Account a = createFundedAccount("A", 100_000L);
        Account b = createFundedAccount("B", 100_000L);

        int threads = 20;

        ExecutorService pool =
                Executors.newFixedThreadPool(threads);

        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {

                final boolean aToB = (i % 2 == 0);

                futures.add(pool.submit(() -> {

                    startLatch.await();

                    if (aToB) {
                        walletService.transfer(
                                a.getId(), b.getId(),
                                1_000L, null);
                    } else {
                        walletService.transfer(
                                b.getId(), a.getId(),
                                1_000L, null);
                    }

                    return null;
                }));
            }

            startLatch.countDown();

            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }

            long finalA = balance(a);
            long finalB = balance(b);

            assertEquals(100_000L, finalA);
            assertEquals(100_000L, finalB);
            assertEquals(200_000L, finalA + finalB);

        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentTransfersCannotOverspend()
            throws Exception {

        Account alice = createFundedAccount("Alice", 1_000L);
        Account bob = walletService.createAccount("Bob");
        Account charlie = walletService.createAccount("Charlie");

        ExecutorService pool =
                Executors.newFixedThreadPool(2);

        CountDownLatch startLatch = new CountDownLatch(1);

        try {
            Future<Boolean> first = pool.submit(() -> {
                startLatch.await();
                return attemptTransfer(alice, bob, 800L);
            });

            Future<Boolean> second = pool.submit(() -> {
                startLatch.await();
                return attemptTransfer(alice, charlie, 800L);
            });

            startLatch.countDown();

            boolean firstSucceeded =
                    first.get(10, TimeUnit.SECONDS);

            boolean secondSucceeded =
                    second.get(10, TimeUnit.SECONDS);

            int successfulTransfers =
                    (firstSucceeded ? 1 : 0)
                    + (secondSucceeded ? 1 : 0);

            assertEquals(1, successfulTransfers);

            assertEquals(200L, balance(alice));

            assertEquals(
                    firstSucceeded ? 800L : 0L,
                    balance(bob));

            assertEquals(
                    secondSucceeded ? 800L : 0L,
                    balance(charlie));

            assertEquals(
                    1_000L,
                    balance(alice)
                            + balance(bob)
                            + balance(charlie));

        } finally {
            pool.shutdownNow();
        }
    }

    // ==========================================
    // 5. CONCURRENT IDEMPOTENCY TESTS
    // ==========================================

    @Test
    void concurrentDuplicateTransfersExecuteOnlyOnce()
            throws Exception {

        Account alice = createFundedAccount("Alice", 1_000L);
        Account bob = walletService.createAccount("Bob");

        String key = newKey();

        ExecutorService pool =
                Executors.newFixedThreadPool(10);

        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < 10; i++) {

                futures.add(pool.submit(() -> {

                    startLatch.await();

                    var result = walletService.transfer(
                            alice.getId(),
                            bob.getId(),
                            300L,
                            key);

                    assertEquals(
                            "700",
                            String.valueOf(
                                    result.get("fromBalancePaise")));

                    assertEquals(
                            "300",
                            String.valueOf(
                                    result.get("toBalancePaise")));

                    return null;
                }));
            }

            startLatch.countDown();

            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }

            assertEquals(700L, balance(alice));
            assertEquals(300L, balance(bob));

        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentDuplicateDepositsExecuteOnlyOnce()
            throws Exception {

        Account alice = walletService.createAccount("Alice");

        String key = newKey();

        ExecutorService pool =
                Executors.newFixedThreadPool(10);

        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < 10; i++) {

                futures.add(pool.submit(() -> {

                    startLatch.await();

                    Account result = walletService.deposit(
                            alice.getId(), 500L, key);

                    assertEquals(
                            500L, result.getBalancePaise());

                    return null;
                }));
            }

            startLatch.countDown();

            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }

            assertEquals(500L, balance(alice));

        } finally {
            pool.shutdownNow();
        }
    }

    // ==========================================
    // 6. IDEMPOTENCY CONFLICT TESTS
    // ==========================================

    @Test
    void sameKeyWithDifferentAmountIsRejected() {

        Account alice = createFundedAccount("Alice", 1_000L);
        Account bob = walletService.createAccount("Bob");

        String key = newKey();

        walletService.transfer(
                alice.getId(), bob.getId(), 200L, key);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.transfer(
                        alice.getId(), bob.getId(), 300L, key)
        );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode());

        assertEquals(800L, balance(alice));
        assertEquals(200L, balance(bob));
    }

    @Test
    void sameKeyWithDifferentAccountIsRejected() {

        Account alice = createFundedAccount("Alice", 1_000L);
        Account bob = walletService.createAccount("Bob");
        Account charlie = walletService.createAccount("Charlie");

        String key = newKey();

        walletService.transfer(
                alice.getId(), bob.getId(), 200L, key);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.transfer(
                        alice.getId(), charlie.getId(), 200L, key)
        );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode());

        assertEquals(800L, balance(alice));
        assertEquals(200L, balance(bob));
        assertEquals(0L, balance(charlie));
    }

    @Test
    void sameKeyAcrossDifferentOperationsIsRejected() {

        Account alice = walletService.createAccount("Alice");
        Account bob = walletService.createAccount("Bob");

        String key = newKey();

        walletService.deposit(alice.getId(), 500L, key);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.transfer(
                        alice.getId(), bob.getId(), 200L, key)
        );

        assertEquals(
                HttpStatus.CONFLICT,
                exception.getStatusCode());

        assertEquals(500L, balance(alice));
        assertEquals(0L, balance(bob));
    }

    // ==========================================
    // 7. REQUEST VALIDATION TESTS
    // ==========================================

    @Test
    void negativeAndZeroDepositsAreRejected() {

        Account alice = createFundedAccount("Alice", 500L);

        for (long amount : new long[]{-100L, 0L}) {

            ResponseStatusException exception = assertThrows(
                    ResponseStatusException.class,
                    () -> walletService.deposit(
                            alice.getId(), amount, null)
            );

            assertEquals(
                    HttpStatus.BAD_REQUEST,
                    exception.getStatusCode());
        }

        assertEquals(500L, balance(alice));
    }

    @Test
    void negativeAndZeroTransfersAreRejected() {

        Account alice = createFundedAccount("Alice", 500L);
        Account bob = walletService.createAccount("Bob");

        for (long amount : new long[]{-100L, 0L}) {

            ResponseStatusException exception = assertThrows(
                    ResponseStatusException.class,
                    () -> walletService.transfer(
                            alice.getId(), bob.getId(), amount, null)
            );

            assertEquals(
                    HttpStatus.BAD_REQUEST,
                    exception.getStatusCode());
        }

        assertEquals(500L, balance(alice));
        assertEquals(0L, balance(bob));
    }

    @Test
    void selfTransferIsRejected() {

        Account alice = createFundedAccount("Alice", 500L);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.transfer(
                        alice.getId(), alice.getId(), 200L, null)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode());

        assertEquals(500L, balance(alice));
    }

    @Test
    void transferToNonexistentAccountIsRejected() {

        Account alice = createFundedAccount("Alice", 500L);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> walletService.transfer(
                        alice.getId(), Long.MAX_VALUE, 200L, null)
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode());

        assertEquals(500L, balance(alice));
    }

    @Test
    void transferEntireAvailableBalanceSucceeds() {

        Account alice = createFundedAccount("Alice", 500L);
        Account bob = walletService.createAccount("Bob");

        walletService.transfer(
                alice.getId(), bob.getId(), 500L, null);

        assertEquals(0L, balance(alice));
        assertEquals(500L, balance(bob));
    }

    // ==========================================
    // HELPER METHODS
    // ==========================================

    private Account createFundedAccount(
            String owner, long amount) {

        Account account = walletService.createAccount(owner);

        walletService.deposit(
                account.getId(), amount, null);

        return account;
    }

    private long balance(Account account) {

        return walletService
                .getAccount(account.getId())
                .getBalancePaise();
    }

    private String newKey() {

        return UUID.randomUUID().toString();
    }

    private boolean attemptTransfer(
            Account from, Account to, long amount) {

        try {
            walletService.transfer(
                    from.getId(), to.getId(), amount, null);

            return true;

        } catch (ResponseStatusException e) {

            assertEquals(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    e.getStatusCode());

            assertEquals(
                    "Insufficient funds",
                    e.getReason());

            return false;
        }
    }
}
