use std::{collections::HashMap, time::Duration};

use eeaao_common::{
    config::AiConfig,
    error::{AppError, AppResult},
    events::AiToolDescriptor,
};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatMessage {
    pub role: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub content: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub tool_calls: Option<Vec<ToolCall>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub tool_call_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ToolCall {
    pub id: String,
    #[serde(rename = "type")]
    pub call_type: String,
    pub function: ToolCallFunction,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ToolCallFunction {
    pub name: String,
    pub arguments: String,
}

/// Encodes internal dotted tool names (e.g. `planner.list_tasks`) into
/// OpenAI-compatible names matching `^[a-zA-Z0-9_-]+$` (e.g. `planner__list_tasks`).
pub fn encode_llm_tool_name(canonical: &str) -> String {
    canonical.replace('.', "__")
}

/// Maps an LLM-returned tool name back to its canonical catalog name.
pub fn decode_llm_tool_name(encoded: &str, catalog: &[AiToolDescriptor]) -> String {
    if let Some(exact) = catalog.iter().find(|t| t.name == encoded) {
        return exact.name.clone();
    }
    if let Some(mapped) = catalog
        .iter()
        .find(|t| encode_llm_tool_name(&t.name) == encoded)
    {
        return mapped.name.clone();
    }
    encoded.to_string()
}

/// Validates and normalizes a custom OpenAI-compatible base URL.
pub fn normalize_base_url(raw: &str) -> AppResult<String> {
    let trimmed = raw.trim().trim_end_matches('/');
    if !(trimmed.starts_with("http://") || trimmed.starts_with("https://")) {
        return Err(AppError::BadRequest(
            "base_url must start with http:// or https://".into(),
        ));
    }
    Ok(trimmed.to_string())
}

/// Parses model IDs from OpenAI-compatible `{ data: [{ id }] }` or Ollama `{ models: [{ name }] }`.
pub fn parse_models_response(json: &Value) -> Vec<String> {
    let mut ids = Vec::new();

    if let Some(arr) = json.get("data").and_then(|v| v.as_array()) {
        for item in arr {
            if let Some(id) = item.get("id").and_then(|v| v.as_str()) {
                let s = id.trim();
                if !s.is_empty() {
                    ids.push(s.to_string());
                }
            }
        }
    } else if let Some(arr) = json.get("models").and_then(|v| v.as_array()) {
        for item in arr {
            let candidate = item
                .get("id")
                .or_else(|| item.get("name"))
                .and_then(|v| v.as_str());
            if let Some(s) = candidate.map(str::trim).filter(|s| !s.is_empty()) {
                ids.push(s.to_string());
            }
        }
    } else if let Some(arr) = json.as_array() {
        for item in arr {
            if let Some(id) = item
                .as_str()
                .or_else(|| item.get("id").and_then(|v| v.as_str()))
                .or_else(|| item.get("name").and_then(|v| v.as_str()))
            {
                let s = id.trim();
                if !s.is_empty() {
                    ids.push(s.to_string());
                }
            }
        }
    }

    ids.sort();
    ids.dedup();
    ids
}

/// Fetches available model IDs from `{base_url}/models` using optional bearer API key.
pub async fn fetch_models(
    http: &reqwest::Client,
    base_url: &str,
    api_key: Option<&str>,
    extra_headers: &HashMap<String, String>,
    timeout_ms: u64,
) -> AppResult<Vec<String>> {
    let base = normalize_base_url(base_url)?;
    if base.contains("api.example.com") {
        return Err(AppError::BadRequest(
            "please enter a real custom AI base_url first".into(),
        ));
    }

    let url = format!("{base}/models");
    let mut req = http
        .get(&url)
        .timeout(Duration::from_millis(timeout_ms.clamp(3_000, 30_000)));

    if let Some(key) = api_key.map(str::trim).filter(|k| !k.is_empty()) {
        req = req.bearer_auth(key);
    }
    for (k, v) in extra_headers {
        req = req.header(k, v);
    }

    let resp = req
        .send()
        .await
        .map_err(|e| AppError::BadGateway(format!("failed fetching models from {url}: {e}")))?;

    if !resp.status().is_success() {
        let status = resp.status();
        let body = resp.text().await.unwrap_or_default();
        let snippet: String = body.chars().take(240).collect();
        return Err(AppError::BadGateway(format!(
            "models endpoint returned HTTP {status}: {snippet}"
        )));
    }

    let json: Value = resp
        .json()
        .await
        .map_err(|e| AppError::BadGateway(format!("models endpoint returned invalid JSON: {e}")))?;

    Ok(parse_models_response(&json))
}

/// Calls any custom OpenAI-compatible `/chat/completions` endpoint with function calling tools.
pub async fn chat_completions(
    http: &reqwest::Client,
    cfg: &AiConfig,
    api_key: Option<&str>,
    messages: &[ChatMessage],
    tools: &[AiToolDescriptor],
) -> AppResult<ChatMessage> {
    if cfg.base_url.contains("api.example.com") {
        return Err(AppError::ServiceUnavailable(
            "custom AI base_url is not configured yet (set via UI AI & MCP or EEAAO_AI_BASE_URL)"
                .into(),
        ));
    }

    let base = normalize_base_url(&cfg.base_url)?;
    let url = format!("{base}/chat/completions");
    let openai_tools: Vec<Value> = tools
        .iter()
        .map(|t| {
            json!({
                "type": "function",
                "function": {
                    "name": encode_llm_tool_name(&t.name),
                    "description": t.description,
                    "parameters": t.input_schema,
                }
            })
        })
        .collect();

    let mut payload = json!({
        "model": cfg.model,
        "messages": messages,
    });
    if !openai_tools.is_empty() {
        payload["tools"] = Value::Array(openai_tools);
        payload["tool_choice"] = Value::String("auto".to_string());
    }

    let mut req = http
        .post(&url)
        .timeout(Duration::from_millis(cfg.timeout_ms.max(5_000)))
        .json(&payload);

    if let Some(key) = api_key.filter(|k| !k.is_empty()) {
        req = req.bearer_auth(key);
    }
    for (k, v) in &cfg.extra_headers {
        req = req.header(k, v);
    }

    let resp = req
        .send()
        .await
        .map_err(|e| AppError::BadGateway(format!("custom AI request failed: {e}")))?;

    if !resp.status().is_success() {
        let status = resp.status();
        let body = resp.text().await.unwrap_or_default();
        return Err(AppError::BadGateway(format!(
            "custom AI returned HTTP {status}: {body}"
        )));
    }

    let json: Value = resp
        .json()
        .await
        .map_err(|e| AppError::BadGateway(format!("custom AI invalid JSON: {e}")))?;

    let msg_val = json
        .pointer("/choices/0/message")
        .cloned()
        .ok_or_else(|| AppError::BadGateway("custom AI response missing choices[0].message".into()))?;

    serde_json::from_value::<ChatMessage>(msg_val)
        .map_err(|e| AppError::BadGateway(format!("failed parsing AI message: {e}")))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_openai_and_ollama_model_lists() {
        let openai = json!({
            "object": "list",
            "data": [{ "id": "gpt-4o-mini" }, { "id": "claude-sonnet" }, { "id": "gpt-4o-mini" }]
        });
        assert_eq!(parse_models_response(&openai), vec!["claude-sonnet", "gpt-4o-mini"]);

        let ollama = json!({
            "models": [{ "name": "llama3.2" }, { "name": "qwen2.5" }]
        });
        assert_eq!(parse_models_response(&ollama), vec!["llama3.2", "qwen2.5"]);
    }

    #[test]
    fn normalizes_base_url_and_rejects_non_http() {
        assert_eq!(
            normalize_base_url("https://api.openai.com/v1/").unwrap(),
            "https://api.openai.com/v1"
        );
        assert!(normalize_base_url("ftp://example.com").is_err());
    }

    #[test]
    fn encodes_and_decodes_tool_names_for_openai_pattern() {
        let catalog = crate::tools::tool_catalog();
        for t in &catalog {
            let enc = encode_llm_tool_name(&t.name);
            assert!(
                !enc.is_empty()
                    && enc
                        .chars()
                        .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-'),
                "invalid encoded tool name: {enc}"
            );
            assert_eq!(decode_llm_tool_name(&enc, &catalog), t.name);
        }
    }
}
