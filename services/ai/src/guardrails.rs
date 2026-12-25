use eeaao_common::events::AiRiskTier;
use serde_json::Value;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AiMode {
    Off,
    ReadOnly,
    ConfirmHighRisk,
    Full,
}

impl AiMode {
    pub fn parse(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "off" => Self::Off,
            "read_only" => Self::ReadOnly,
            "full" => Self::Full,
            _ => Self::ConfirmHighRisk,
        }
    }

    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Off => "off",
            Self::ReadOnly => "read_only",
            Self::ConfirmHighRisk => "confirm_high_risk",
            Self::Full => "full",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PolicyDecision {
    Allow,
    RequireApproval,
    Deny(&'static str),
}

/// Evaluates whether an AI tool call may run immediately, needs human approval, or is blocked.
/// Safety invariant: `HighRisk` ALWAYS requires human approval (never silently auto-run).
pub fn evaluate_policy(mode: AiMode, tier: AiRiskTier) -> PolicyDecision {
    match (mode, tier) {
        (AiMode::Off, _) => PolicyDecision::Deny("AI control plane is disabled (ai.mode=off)"),
        (AiMode::ReadOnly, AiRiskTier::Read) => PolicyDecision::Allow,
        (AiMode::ReadOnly, _) => {
            PolicyDecision::Deny("write/control tools blocked in read_only mode")
        }
        (AiMode::ConfirmHighRisk, AiRiskTier::Read | AiRiskTier::LowWrite) => PolicyDecision::Allow,
        (AiMode::ConfirmHighRisk, AiRiskTier::Confirm | AiRiskTier::HighRisk) => {
            PolicyDecision::RequireApproval
        }
        (AiMode::Full, AiRiskTier::Read | AiRiskTier::LowWrite | AiRiskTier::Confirm) => {
            PolicyDecision::Allow
        }
        (AiMode::Full, AiRiskTier::HighRisk) => PolicyDecision::RequireApproval,
    }
}

fn is_sensitive_key(key: &str) -> bool {
    let k = key.to_ascii_lowercase();
    [
        "api_key",
        "apikey",
        "token",
        "access_token",
        "refresh_token",
        "secret",
        "password",
        "master_key",
        "authorization",
        "encrypted_secret",
        "secret_payload",
        "credential",
    ]
    .iter()
    .any(|pat| k.contains(pat))
}

fn redact_string_value(s: &str) -> String {
    if s.starts_with("eeaao_dev_") || s.starts_with("Bearer ") || s.starts_with("sk-") {
        "[REDACTED]".to_string()
    } else {
        s.to_string()
    }
}

/// Recursively strips secret fields and token-like strings before sending to LLM or audit logs.
pub fn redact_secrets(value: &Value) -> Value {
    match value {
        Value::Object(map) => {
            let mut out = serde_json::Map::new();
            for (k, v) in map {
                if is_sensitive_key(k) && !(k.starts_with("has_") && v.is_boolean()) {
                    out.insert(k.clone(), Value::String("[REDACTED]".to_string()));
                } else {
                    out.insert(k.clone(), redact_secrets(v));
                }
            }
            Value::Object(out)
        }
        Value::Array(arr) => Value::Array(arr.iter().map(redact_secrets).collect()),
        Value::String(s) => Value::String(redact_string_value(s)),
        other => other.clone(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn policy_matrix_enforces_high_risk_approval() {
        assert!(matches!(evaluate_policy(AiMode::Off, AiRiskTier::Read), PolicyDecision::Deny(_)));
        assert_eq!(evaluate_policy(AiMode::ReadOnly, AiRiskTier::Read), PolicyDecision::Allow);
        assert!(matches!(
            evaluate_policy(AiMode::ReadOnly, AiRiskTier::LowWrite),
            PolicyDecision::Deny(_)
        ));
        assert_eq!(
            evaluate_policy(AiMode::ConfirmHighRisk, AiRiskTier::LowWrite),
            PolicyDecision::Allow
        );
        assert_eq!(
            evaluate_policy(AiMode::ConfirmHighRisk, AiRiskTier::Confirm),
            PolicyDecision::RequireApproval
        );
        assert_eq!(
            evaluate_policy(AiMode::Full, AiRiskTier::Confirm),
            PolicyDecision::Allow
        );
        // Even in full mode, high_risk ALWAYS requires approval
        assert_eq!(
            evaluate_policy(AiMode::Full, AiRiskTier::HighRisk),
            PolicyDecision::RequireApproval
        );
    }

    #[test]
    fn redacts_nested_secrets_and_tokens() {
        let input = serde_json::json!({
            "user": "admin",
            "api_key": "sk-super-secret",
            "nested": {
                "oauth_token": "abc",
                "note": "eeaao_dev_12345.abcdef",
                "safe": "hello"
            },
            "list": [{ "password": "pw" }, "Bearer xyz"]
        });
        let clean = redact_secrets(&input);
        let serialized = clean.to_string();
        assert!(!serialized.contains("sk-super-secret"));
        assert!(!serialized.contains("eeaao_dev_12345"));
        assert!(!serialized.contains("Bearer xyz"));
        assert!(!serialized.contains("\"pw\""));
        assert_eq!(clean["nested"]["safe"], "hello");
    }
}
