package com.example.wallet;

import org.springframework.http.HttpStatus;
import com.example.wallet.model.Account;
import com.example.wallet.service.WalletService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class WalletServiceTest {

    @Autowired
    private WalletService walletService;

    @Test
    void transferSucceedsWhenFundsAreSufficient() {
        Account alice = walletService.createAccount("Alice");
        Account bob = walletService.createAccount("Bob");
        walletService.deposit(alice.getId(), 10_000L, null);

        walletService.transfer(alice.getId(), bob.getId(), 3_500L, null);

        assertEquals(6_500L, walletService.getAccount(alice.getId()).getBalancePaise());
        assertEquals(3_500L, walletService.getAccount(bob.getId()).getBalancePaise());
    }

    @Test
    void transferRefusedWhenInsufficientFunds() {
        Account alice = walletService.createAccount("Alice");
        Account bob = walletService.createAccount("Bob");
        walletService.deposit(alice.getId(), 1_000L, null);

        assertThrows(ResponseStatusException.class, () ->
                walletService.transfer(alice.getId(), bob.getId(), 1_500L, null));

        assertEquals(1_000L, walletService.getAccount(alice.getId()).getBalancePaise());
        assertEquals(0L, walletService.getAccount(bob.getId()).getBalancePaise());
    }


    @Test
    void depositRejectsBalanceOverflow() {
    Account alice = walletService.createAccount("Alice");

    walletService.deposit(
            alice.getId(), Long.MAX_VALUE, null);

        ResponseStatusException exception = assertThrows(
            ResponseStatusException.class,
            () -> walletService.deposit(
                    alice.getId(), 1L, null)
        );

        assertEquals(
            HttpStatus.UNPROCESSABLE_ENTITY,
            exception.getStatusCode()
        );

        assertEquals(
            Long.MAX_VALUE,
            walletService.getAccount(alice.getId())
                    .getBalancePaise()
        );
    }


    @Test
    void transferRejectsReceiverBalanceOverflow() {
        Account alice = walletService.createAccount("Alice");
        Account bob = walletService.createAccount("Bob");

        walletService.deposit(alice.getId(), 100L, null);
        walletService.deposit(bob.getId(), Long.MAX_VALUE, null);

        ResponseStatusException exception = assertThrows(
            ResponseStatusException.class,
            () -> walletService.transfer(
                    alice.getId(),
                    bob.getId(),
                    1L,
                    null)
        );

        assertEquals(
            HttpStatus.UNPROCESSABLE_ENTITY,
            exception.getStatusCode()
        );

        assertEquals(
            100L,
            walletService.getAccount(alice.getId())
                    .getBalancePaise()
        );

        assertEquals(
            Long.MAX_VALUE,
            walletService.getAccount(bob.getId())
                    .getBalancePaise()
        );
    }

    @Test
    void idempotencyKeyPreventsDuplicateTransfer() {
        Account alice = walletService.createAccount("Alice");
        Account bob = walletService.createAccount("Bob");
        String depKey = java.util.UUID.randomUUID().toString();
        String txKey = java.util.UUID.randomUUID().toString();

        walletService.deposit(alice.getId(), 5_000L, depKey);
        walletService.transfer(alice.getId(), bob.getId(), 2_000L, txKey);
        walletService.transfer(alice.getId(), bob.getId(), 2_000L, txKey);

        assertEquals(3_000L, walletService.getAccount(alice.getId()).getBalancePaise());
        assertEquals(2_000L, walletService.getAccount(bob.getId()).getBalancePaise());
    }

    @Test
    void concurrentTransfersPreserveTotalMoney() throws InterruptedException {
        Account a = walletService.createAccount("A");
        Account b = walletService.createAccount("B");
        walletService.deposit(a.getId(), 100_000L, null);
        walletService.deposit(b.getId(), 100_000L, null);

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            final boolean aToB = (i % 2 == 0);
            pool.submit(() -> {
                try {
                    startLatch.await();
                    if (aToB) walletService.transfer(a.getId(), b.getId(), 1_000L, null);
                    else walletService.transfer(b.getId(), a.getId(), 1_000L, null);
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await(10, TimeUnit.SECONDS);
        pool.shutdown();

        long finalA = walletService.getAccount(a.getId()).getBalancePaise();
        long finalB = walletService.getAccount(b.getId()).getBalancePaise();
        assertEquals(200_000L, finalA + finalB);
    }
}
