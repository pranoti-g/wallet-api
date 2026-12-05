
# Wallet API

A RESTful wallet backend built using Java, Spring Boot,
Spring Data JPA and H2 Database.

The application supports account creation, deposits,
money transfers and balance retrieval, with transactional
consistency, concurrency protection and idempotency.

## Features

- Create wallet accounts.
- Deposit money into an account.
- Transfer money between accounts.
- Retrieve account balances.
- Store monetary amounts as integer paise.
- Prevent transfers that would result in negative balances.
- Prevent integer overflow in balance calculations.
- Protect against concurrent overspending.
- Support idempotent deposits and transfers.
- Reject idempotency key reuse with different request data.
- Persist accounts and idempotency records across restarts.
- Include 18 automated integration tests.

## Tech Stack

- Java 17
- Spring Boot
- Spring Data JPA
- Hibernate
- H2 Database
- Maven Wrapper
- JUnit 5

## Prerequisites

- JDK 17
- Internet connection for the initial dependency download

Maven does not need to be installed separately because
the Maven Wrapper is included.

## Run the Application

Clone the repository:

```bash
git clone https://github.com/pranoti-g/wallet-api.git
cd wallet-api
```

### Windows

```powershell
.\mvnw.cmd spring-boot:run
```

### Linux / macOS

```bash
./mvnw spring-boot:run
```

The application runs at:

http://localhost:8080

## API Endpoints

| Method | Endpoint | Description |
|--------|----------|-------------|
| POST | /accounts | Create an account |
| GET | /accounts/{id} | Retrieve account and balance |
| POST | /accounts/{id}/deposit | Deposit money |
| POST | /accounts/transfer | Transfer money |

All monetary amounts are represented in integer paise.

For example:

- 100 paise = INR 1
- 1000 paise = INR 10
- 10000 paise = INR 100

## Example API Requests

### 1. Create Account

POST /accounts

```json
{
  "owner": "Alice"
}
```

Create another account:

```json
{
  "owner": "Bob"
}
```

New accounts have a balance of zero.

### 2. Deposit Money

POST /accounts/1/deposit

```json
{
  "amountPaise": 10000
}
```

Alice's balance becomes 10000 paise.

### 3. Transfer Money

POST /accounts/transfer

```json
{
  "fromAccountId": 1,
  "toAccountId": 2,
  "amountPaise": 3000
}
```

Expected response:

```json
{
  "fromAccountId": 1,
  "toAccountId": 2,
  "transferredPaise": 3000,
  "fromBalancePaise": 7000,
  "toBalancePaise": 3000
}
```

### 4. Retrieve Balance

GET /accounts/1

Expected response:

```json
{
  "id": 1,
  "owner": "Alice",
  "balancePaise": 7000
}
```

The account IDs above are examples. Use the IDs returned
when creating accounts.

## Idempotency

Deposit and transfer requests support an optional
Idempotency-Key HTTP header.

Example:

```text
Idempotency-Key: transfer-001
Content-Type: application/json
```

Sending the same request again with the same key returns
the previously stored response without moving money again.

Reusing the same key with different request parameters
or a different operation returns HTTP 409 Conflict.

Only successful operations are stored for replay.

## Error Handling

| HTTP Status | Description |
|-------------|-------------|
| 400 Bad Request | Invalid input or self-transfer |
| 404 Not Found | Account does not exist |
| 409 Conflict | Idempotency key reused with different request data |
| 422 Unprocessable Entity | Insufficient funds or balance overflow |

## Architecture

The application follows a layered architecture:

```text
Client
  |
  v
WalletController
  |
  v
WalletService
  |
  v
Repository Layer
  |
  v
H2 Database
```

- Controller: Handles HTTP requests and responses.
- Service: Implements wallet business logic, validation,
  transaction management and idempotency.
- Repository: Handles database access and account locking.
- Model: Represents account and idempotency entities.

## Transaction Safety and Concurrency

Money transfers execute inside a database transaction,
ensuring that debit and credit operations are atomic.

Pessimistic write locks prevent concurrent requests from
modifying the same account balance simultaneously.

Accounts are locked in ascending ID order to reduce
the risk of deadlocks during transfers.

The available balance is checked while the account
is locked, preventing concurrent overspending.

Math.addExact() detects integer overflow before
a balance is updated.

Idempotent operations use synchronization together
with Spring's TransactionTemplate to ensure that the
transaction commits before the synchronization lock
is released.

## Persistence

The application uses a file-based H2 database.

Account balances and successful idempotency records
are retained across application restarts.

Automated tests use a separate in-memory database.

## Running Tests

### Windows

```powershell
.\mvnw.cmd clean test
```

### Linux / macOS

```bash
./mvnw clean test
```

## Test Coverage

The project contains 18 integration tests covering:

### Core Wallet Operations

- Successful transfer.
- Transfer rejected due to insufficient funds.
- Transfer of the entire available balance.
- Transfer to a nonexistent account.
- Self-transfer rejection.
- Negative and zero deposit amounts.
- Negative and zero transfer amounts.

### Balance Safety

- Deposit overflow protection.
- Transfer overflow protection.
- Concurrent transfers preserve total money.
- Concurrent transfers cannot overspend.

### Idempotency

- Sequential duplicate transfer.
- Sequential duplicate deposit.
- Concurrent duplicate transfers.
- Concurrent duplicate deposits.
- Same key with a different amount.
- Same key with a different account.
- Same key across different operations.

## Design Decisions

- Integer paise avoids floating-point rounding errors.
- H2 keeps the application lightweight and easy to run.
- Database transactions ensure atomic money movements.
- Pessimistic locking protects shared account balances.
- Persistent idempotency records prevent duplicate
  processing of successful requests.
- Java 17 provides an LTS runtime with broad compatibility.

## One Thing I Would Change

The current idempotency implementation uses a shared
application-level lock, which is suitable for a
single-instance application but serializes requests
that use idempotency keys.

For a production system, I would replace this mechanism
with database-backed atomic idempotency key reservation.

This would allow independent requests to execute
concurrently and provide reliable idempotency across
multiple application instances.
