use std::time::Duration;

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
            "custom AI base_url is not configured yet (set [ai].base_url or EEAAO_AI_BASE_URL)"
                .into(),
        ));
    }

    let url = format!("{}/chat/completions", cfg.base_url.trim_end_matches('/'));
    let openai_tools: Vec<Value> = tools
        .iter()
        .map(|t| {
            json!({
                "type": "function",
                "function": {
                    "name": t.name,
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
