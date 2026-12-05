# Wallet API

A small transactional wallet service storing balances in integer paise (`long`), supporting account creation, deposits, balance reads, atomic transfers, `Idempotency-Key` deduplication, and file-backed H2 persistence across restarts.

## Run (One Command)
```bash
# Linux / macOS
./mvnw spring-boot:run

# Windows PowerShell
.\mvnw.cmd spring-boot:run
