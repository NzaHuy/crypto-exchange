# Auth Service

The **Auth Service** (`auth-service`) serves as the identity provider, credential validator, and cryptographic token authority for the Crypto Exchange platform. It issues digitally signed asymmetric **RS256 JSON Web Tokens (JWTs)** for stateless authorization across microservices, manages persistent sessions via SHA-256 hashed refresh tokens, and enforces financial-grade security defenses against credential stuffing, timing attacks, and token forgery.

---

## Table of Contents

- [Architectural Overview](#architectural-overview)
- [Cryptographic Token Architecture (RS256)](#cryptographic-token-architecture-rs256)
  - [Asymmetric Key Pair Management](#asymmetric-key-pair-management)
  - [Access Token Claims & Structure](#access-token-claims--structure)
  - [Development Key Fallback](#development-key-fallback)
- [Session Management & Refresh Token Lifecycle](#session-management--refresh-token-lifecycle)
  - [Opaque Refresh Token Generation](#opaque-refresh-token-generation)
  - [Hashed Storage & Partial Indexes](#hashed-storage--partial-indexes)
  - [Refresh Token Rotation (RTR) & Reuse Detection](#refresh-token-rotation-rtr--reuse-detection)
- [Security Defenses & OWASP Hardening](#security-defenses--owasp-hardening)
  - [Zero User Enumeration & Constant-Time BCrypt](#zero-user-enumeration--constant-time-bcrypt)
  - [BCrypt 72-Byte Truncation Neutralization](#bcrypt-72-byte-truncation-neutralization)
  - [Log Masking & Credential Sanitization](#log-masking--credential-sanitization)
  - [Attack Simulation Integration Testing](#attack-simulation-integration-testing)
- [Database Schema & Migrations](#database-schema--migrations)
- [Two-Factor Authentication (TOTP 2FA) Roadmap](#two-factor-authentication-totp-2fa-roadmap)
- [Usage & Verification Guide](#usage--verification-guide)
  - [Configuration Properties](#configuration-properties)
  - [Verification Commands](#verification-commands)

---

## Architectural Overview

In a high-throughput microservices architecture, authenticating requests must avoid continuous database lookups while maintaining perimeter security:

- **Perimeter Gatekeeper Pattern**: Incoming client traffic passes through the **API Gateway**, which verifies short-lived RS256 access tokens using the exchange's public key.
- **Zero-Trust Token Issuance**: Only the **Auth Service** holds the RSA private key, ensuring no other service can forge authentication credentials.
- **Dual-Mode Verification**: Supports downstream calls authenticated either via perimeter gateway headers (`X-User-Id`) or direct Bearer JWT tokens.

```mermaid
flowchart TD
    Client["Client (Web / Mobile / Bot)"]
    Gateway["api-gateway\n(Public Key Verifier)"]
    Auth["auth-service\n(Private Key Signer)"]
    DB[("PostgreSQL\nauth_db")]

    Client -->|"POST /api/v1/auth/login"| Gateway
    Gateway -->|"Route /login"| Auth
    Auth -->|"BCrypt Match & Audit"| DB
    Auth -->|"Persist SHA-256 Hash"| DB
    Auth --"Issue RS256 JWT + Refresh Token"--> Client

    Client -->|"GET /api/v1/orders (Bearer JWT)"| Gateway
    Gateway -->|"Verify RS256 Signature via Public Key"| Gateway
    Gateway -->|"Forward with X-User-Id"| Trading["trading-service"]
```

---

## Cryptographic Token Architecture (RS256)

### Asymmetric Key Pair Management

Unlike symmetric HS256 where every verifying service shares the secret HMAC key (meaning a compromise in any consumer allows platform-wide token forgery), the platform standardizes on **RS256 (RSA Signature with SHA-256)**:

- **Private Key (PKCS#8)**: Held strictly by `auth-service` via secure environment configuration (`jwt.private-key`).
- **Public Key (X.509)**: Exported to `api-gateway` and internal consumers (`jwt.public-key`) to verify token integrity statelessly.

### Access Token Claims & Structure

Access tokens have a **15-minute Time-To-Live (TTL)** and contain canonical identity claims:

```json
{
  "iss": "crypto-exchange",
  "sub": "0192e4ab-89cd-7ef0-a1b2-c3d4e5f6a7b8",
  "role": "ROLE_USER",
  "type": "ACCESS",
  "jti": "550e8400-e29b-41d4-a716-446655440000",
  "iat": 1775894400,
  "exp": 1775895300
}
```

### Development Key Fallback

When running integration tests or local development without mounted PEM keys, `JwtTokenProvider` automatically generates an ephemeral in-memory 2048-bit RSA key pair on startup, eliminating brittle file dependencies while guaranteeing deterministic execution.

---

## Session Management & Refresh Token Lifecycle

### Opaque Refresh Token Generation

Upon successful authentication, `auth-service` issues a high-entropy cryptographically random opaque refresh token:
- **Entropy**: 32 bytes (256 bits) generated via `java.security.SecureRandom`.
- **Encoding**: URL-safe Base64 without padding (RFC 4648).
- **TTL**: 7 days (604,800 seconds).

### Hashed Storage & Partial Indexes

To protect long-lived sessions against database exfiltration or SQL dumps, refresh tokens are **never stored in plaintext**:
1. `auth-service` computes `SHA-256(refreshToken)`.
2. Only the 64-character lowercase hexadecimal hash is stored in `refresh_tokens.token_hash`.
3. Fast $O(1)$ lookups utilize a PostgreSQL partial index:
   ```sql
   CREATE INDEX idx_refresh_tokens_active ON refresh_tokens(token_hash) WHERE revoked = FALSE;
   ```

### Refresh Token Rotation (RTR) & Reuse Detection

Under ADR 0015 and the session roadmap (Issue #7):
1. **Rotation**: Presenting an active refresh token immediately revokes it and issues a fresh token pair.
2. **Reuse Detection (Compromise Defense)**: If an already-revoked refresh token is submitted, the platform flags a potential session hijacking attack and immediately revokes **all** active refresh tokens belonging to that user.

---

## Security Defenses & OWASP Hardening

### Zero User Enumeration & Constant-Time BCrypt

To prevent attackers from discovering registered emails via response timing variances (Timing Attack):
- Non-existent emails trigger a dummy BCrypt evaluation against a pre-computed cost-12 hash (`DUMMY_BCRYPT_HASH`).
- Authentication failures uniformly return HTTP 401 with `ErrorCode.INVALID_CREDENTIALS` and generic message `"Invalid email or password"`.

### BCrypt 72-Byte Truncation Neutralization

The standard BCrypt algorithm silently truncates input passwords at 72 bytes. Passwords sharing the first 72 bytes would yield identical hashes. `RegisterRequest` and `LoginRequest` enforce `@Utf8ByteSize(max = 72)` validation at the HTTP boundary, completely closing this vulnerability.

### Log Masking & Credential Sanitization

To comply with PCI-DSS and OWASP logging standards:
- **DTO Sanitization**: `RegisterRequest` and `LoginRequest` override `toString()` to mask sensitive passwords (`[PROTECTED]`).
- **Global Error Sanitization**: `GlobalExceptionHandler` masks `rejectedValue` on sensitive credential fields (`password`, `token`, `secret`).
- **Logback Filter**: `MaskingPatternConverter` inspects console and JSON log pipelines, applying regex masking to strip Bearer tokens, passwords, and secrets before writing to stdout.

### Attack Simulation Integration Testing

The security test suite (`AuthSecurityAttackIT`) simulates real-world offensive attacks:
- **Rogue Key Forgery**: Asserting tokens signed with untrusted private keys throw `SignatureException`.
- **Payload Tampering**: Asserting privilege escalation edits (e.g. changing role to `ROLE_ADMIN`) invalidate signatures.
- **Algorithm Confusion**: Asserting unsigned tokens (`alg: none`) and symmetric HMAC conversions are rejected.
- **Expired Replay**: Asserting expired access tokens throw `ExpiredJwtException`.
- **Credential Stuffing**: Asserting high-frequency invalid logins exhibit uniform timing and zero enumeration.

---

## Database Schema & Migrations

Database migrations are managed via **Flyway** under `src/main/resources/db/migration/`:

| Version | File | Purpose |
|---|---|---|
| `V1` | `V1__init.sql` | Baseline schema: `users`, `refresh_tokens`, `two_factor_secrets`, `backup_codes`. |
| `V2` | `V2__case_insensitive_username.sql` | Enforces lower-case uniqueness on usernames (`idx_users_username_lower`). |

### Key Schema Elements

- **UUID v7 Primary Keys**: Monotonically increasing time-ordered identifiers via `com.github.f4b6a3:uuid-creator`.
- **Audit Columns**: `created_at`, `updated_at`, `last_login_at`, and `last_login_ip` (truncated to `VARCHAR(45)` for IPv6).
- **Soft Deletion**: `deleted_at TIMESTAMPTZ` preserving audit records.

---

## Two-Factor Authentication (TOTP 2FA) Roadmap

Two-Factor Authentication tables and foundations are prepared in the base schema:
- **`two_factor_secrets`**: Holds AES-encrypted 20-byte base32 TOTP secrets (`secret_encrypted`), `enabled`, and `verified_at`.
- **`backup_codes`**: Holds 10 one-time emergency backup codes hashed via BCrypt (`code_hash`), marked `used` upon consumption.

Full enrollment (`POST /2fa/setup`), verification (`POST /2fa/verify`), and challenged login (`POST /login/2fa`) are scheduled under roadmap Issues #9, #10, and #11.

---

## Usage & Verification Guide

### Configuration Properties

Configured in `application.yml` under prefix `jwt`:

```yaml
jwt:
  issuer: crypto-exchange
  access-token-expiration-seconds: 900       # 15 minutes
  refresh-token-expiration-seconds: 604800   # 7 days
  private-key: ""                           # PKCS#8 PEM private key (optional in dev)
  public-key: ""                            # X.509 PEM public key (optional in dev)
```

### Verification Commands

```bash
# Run Unit Tests and Static Analysis (Checkstyle & SpotBugs)
./gradlew :auth-service:test :auth-service:checkstyleMain :auth-service:spotbugsMain

# Run Integration Tests with Testcontainers PostgreSQL
./gradlew :auth-service:integrationTest

# Generate JaCoCo Coverage Report
./gradlew :auth-service:jacocoTestReport

# Verify Google Java Format Spotless Compliance
./gradlew :auth-service:spotlessCheck

# Apply Spotless Formatting
./gradlew :auth-service:spotlessApply
```
