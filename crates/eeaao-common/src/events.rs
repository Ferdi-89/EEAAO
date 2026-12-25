use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};

/// Real-time event envelope distributed by `eeaao-notify` and `eeaao-gateway` WebSocket hub.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EventEnvelope {
    pub id: String,
    pub topic: String,
    pub source: String,
    pub timestamp: DateTime<Utc>,
    pub payload: serde_json::Value,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum NotificationChannel {
    Ntfy,
    Fcm,
    WebPush,
    Ws,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NotificationRequest {
    pub title: String,
    pub body: String,
    #[serde(default = "default_priority")]
    pub priority: u8,
    #[serde(default)]
    pub channels: Vec<NotificationChannel>,
    #[serde(default)]
    pub topic: Option<String>,
    #[serde(default)]
    pub data: serde_json::Value,
}

fn default_priority() -> u8 {
    3
}

/// Risk tier used by `eeaao-ai` Tool Registry and MCP Server guardrails.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AiRiskTier {
    Read,
    LowWrite,
    Confirm,
    HighRisk,
}

/// Tool contract exported by every microservice so AI / MCP can discover safely.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AiToolDescriptor {
    pub name: String,
    pub service: String,
    pub description: String,
    pub risk_tier: AiRiskTier,
    pub required_scope: String,
    pub input_schema: serde_json::Value,
}

/// Standard health response returned by `/healthz` across all microservices.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HealthResponse {
    pub service: String,
    pub status: &'static str,
    pub version: String,
    pub timestamp: DateTime<Utc>,
}

impl HealthResponse {
    pub fn ok(service: &str) -> Self {
        Self {
            service: service.to_string(),
            status: "ok",
            version: env!("CARGO_PKG_VERSION").to_string(),
            timestamp: Utc::now(),
        }
    }
}
