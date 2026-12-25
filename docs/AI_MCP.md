# EEAAO — AI Control Plane & MCP Server

Dokumen ini menjelaskan cara kerja **AI Control Plane** (`eeaao-ai`) agar AI (internal via Custom OpenAI-compatible API maupun eksternal via MCP) dapat membaca, mengonfigurasi, menyambungkan, menjalankan fungsi, mengendalikan, dan melaporkan seluruh kondisi sistem EEAAO secara aman.

## 1. Custom AI Provider Configuration

Di `eeaao.toml` (atau environment variable):
```toml
[ai]
mode = "confirm_high_risk" # off | read_only | confirm_high_risk | full
base_url = "https://your-custom-openai-compatible-endpoint/v1"
model = "your-model-name"
timeout_ms = 30000
approval_ttl_secs = 600
# api_key diset via env EEAAO_AI_API_KEY atau disimpan terenkripsi di vault
```

Header tambahan kustom (mis. proxy auth) dikonfigurasi via `[ai.extra_headers]`.

## 2. Permission Risk Tiers

Setiap tool di **Tool Registry** memiliki salah satu tingkat risiko berikut:

| Tier | Mode `off` | Mode `read_only` | Mode `confirm_high_risk` (Default) | Mode `full` |
|---|---|---|---|---|
| `read` | Tolak | Izinkan | Izinkan | Izinkan |
| `low_write` | Tolak | Tolak | Izinkan + audit | Izinkan + audit |
| `confirm` | Tolak | Tolak | Butuh approval | Izinkan + audit |
| `high_risk` | Tolak | Tolak | **Wajib approval** | **Wajib approval*** |

*\*Perubahan ke mode tanpa approval untuk `high_risk` hanya boleh diubah secara manual di file konfigurasi lokal server.*

## 3. Aturan Keamanan Mutlak

1. **Zero Raw Secrets**: Nilai `api_key`, OAuth `access_token`/`refresh_token`, `jwt_secret`, dan `master_key` **tidak pernah** dikirim ke context LLM atau dicatat di `ai_action_logs`.
2. **Validasi JSON Schema**: AI hanya dapat memanggil tool yang terdaftar dan tervalidasi; **tidak** ada tool eksekusi shell/SQL mentah.
3. **Human-in-the-loop Approval**: Permintaan `confirm`/`high_risk` disimpan di `ai_pending_approvals`, memicu notifikasi `ntfy`, dan kedaluwarsa otomatis setelah `approval_ttl_secs` (default 10 menit).
4. **Full Audit Trail**: Semua pemanggilan tool dicatat ke `ai_action_logs` (aktor, tool, argumen ter-redaksi, hasil, status approval, durasi ms, timestamp).

## 4. MCP Endpoint

`POST /api/v1/mcp` mengikuti spesifikasi **Model Context Protocol** (JSON-RPC 2.0: `initialize`, `tools/list`, `tools/call`) sehingga agen eksternal (IDE/CLI/desktop AI) dapat terhubung memakai scoped token ber-scope `mcp:access`.
