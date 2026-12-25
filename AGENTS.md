# AGENTS.md — Instructions for Any AI Agent Cloning This Repo

> Read this file first before editing anything in **EEAAO**.

## 1. Mandatory Startup Sequence

1. Read **`TODO.md`** — inspect **Current State (AI Handoff Snapshot)** and locate the first item marked `[/]` or `[ ]`.
2. Read **`docs/AI_HANDOFF.md`** — review architecture conventions, internal ports, and the **Latest Handoff Log**.
3. Read **`docs/ARCHITECTURE.md`** and **`docs/API.md`** if adding or changing endpoints or inter-service calls.
4. Read **`docs/DEPLOY_CLOUDFLARED.md`** if deploying to a VPS or configuring/updating the static HTTPS Cloudflare Tunnel URL across apps.
4. Before finishing your session (or when hitting limits), **update `TODO.md` and `docs/AI_HANDOFF.md`** with:
   - `[x]` for every completed and verified task,
   - `[/]` for partially completed work,
   - new `[ ]` items for any discovered bugs, follow-ups, or scope additions,
   - updated **Last Updated**, **Blocker / Verification Pending**, and **Next Exact Step**.

## 2. Locked Architecture Decisions (Do NOT Violate Without User Approval)

- **Language**: **Rust** (`edition = "2021"`, Cargo Workspace).
- **Infrastructure**: **Native Microservices** via Arch Linux `systemd` (`eeaao.target`). **NO Docker**.
- **Hardware Budget**: **Arch Linux, Intel CPU, 2 GB RAM**. Keep total active RSS under ~460 MB.
- **Databases**: **SQLite WAL mode per-service** (`sqlx 0.8`, `PRAGMA cache_size = -4000;`). **NO** Postgres, Redis, Kafka, RabbitMQ, or Elasticsearch.
- **External Exposure**: **Cloudflare Tunnel (`cloudflared`)** → only `eeaao-gateway` (`127.0.0.1:5555`).
- **Notifications**: **ntfy + FCM / Web Push + WebSocket**. **NO Telegram Bot**.
- **AI Control Plane**: **Custom OpenAI-compatible API** + built-in **MCP Server** (`POST /api/v1/mcp`). Default mode: `confirm_high_risk`.
  - **Never** expose raw secrets/tokens/API keys to LLM context or audit logs (always pass through `guardrails::redact_secrets`).
  - `HighRisk` tools **always** require human approval.
- **Android Client**: Headless Kotlin background service **with NO UI / NO launcher Activity** (`clients/android-service`).
- **Delivery Order**: **Social Media (`eeaao-social`) + scheduled upload MUST be built last (Fase 6)**.

## 3. Repository Map

- `crates/eeaao-common` — shared config, SQLite WAL pool, AES-256-GCM vault, JWT/device-token auth, errors, events.
- `services/gateway` (`:5555`) — single public router, auth, rate limit, WS hub, reverse proxy.
- `services/planner` (`:5556`) — alarms, RRULE schedules, tasks, todos, goals, FTS5 notes, national holidays, Google Calendar & Notion sync.
- `services/notify` (`:5557`) — persistent scheduler with exponential backoff, ntfy, FCM/WebPush adapters, WS fan-out.
- `services/telemetry` (`:5558`) — device telemetry batch/summary/retention + Find My Phone + Haversine geofences.
- `services/accounts` (`:5559`) — devices, sessions, OAuth vault metadata-only health, login alerts.
- `services/ai` (`:5560`) — Custom OpenAI-compatible LLM client, 77-tool registry (full CRUD, unlimited loop w/ duplicate-call brake), guardrails, approvals, reports, MCP server.
- `clients/android-service` — headless Kotlin Android service for FMP & telemetry.
- `tests/smoke_test.sh` — end-to-end curl/jq verification script for phases 1–3.
- `.github/workflows/ci.yml` — Linux CI (`cargo test --workspace` + release build + binary sizes).

## 4. Standard Verification Commands

```bash
# Rust unit & compile tests (Linux / Arch Linux / allowed Windows host)
cargo test --workspace

# Release build (optimized for small binary size on 2 GB RAM Arch Linux)
cargo build --release --workspace

# End-to-end smoke test (after starting the 6 microservices; see docs/TESTING.md)
./tests/smoke_test.sh
```

## 5. Coding Rules

- Keep every service lightweight (`#[tokio::main(flavor = "multi_thread", worker_threads = 2)]`).
- Pin `axum` at `0.7.9` (`:id` route params, `Message::Text(String)`).
- Always use `sqlx::raw_sql(...)` for multi-statement SQLite schema initialization.
- Never commit `config/eeaao.toml`, `config/cloudflared.yml`, `*.db`, `.env`, `target/`, or secrets.
- Every new service must:
  1. Have a `GET /healthz` returning `eeaao_common::events::HealthResponse::ok("<name>")`.
  2. Verify internal gateway headers via `eeaao_common::auth::verify_internal_request`.
  3. Be added to root `Cargo.toml` workspace members and wired into `services/gateway`.
  4. Include unit tests and update `TODO.md`, `docs/API.md`, and `docs/AI_HANDOFF.md`.
