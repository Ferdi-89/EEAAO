use axum::http::HeaderMap;
use chrono::Utc;
use jsonwebtoken::{decode, encode, DecodingKey, EncodingKey, Header, Validation};
use serde::{Deserialize, Serialize};

use crate::{
    crypto::constant_time_eq,
    error::{AppError, AppResult},
};

pub const HEADER_INTERNAL_TOKEN: &str = "x-internal-token";
pub const HEADER_AUTH_SUBJECT: &str = "x-auth-subject";
pub const HEADER_AUTH_SCOPES: &str = "x-auth-scopes";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Claims {
    pub sub: String,
    pub scopes: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub jti: Option<String>,
    pub iat: usize,
    pub exp: usize,
}

#[derive(Debug, Clone)]
pub struct AuthContext {
    pub subject: String,
    pub scopes: Vec<String>,
    pub session_id: Option<String>,
}

impl AuthContext {
    pub fn has_scope(&self, required: &str) -> bool {
        has_scope(&self.scopes, required)
    }

    pub fn require_scope(&self, required: &str) -> AppResult<()> {
        if self.has_scope(required) {
            Ok(())
        } else {
            Err(AppError::Forbidden(format!(
                "missing required scope: {required}"
            )))
        }
    }
}

pub fn issue_jwt(subject: &str, scopes: Vec<String>, secret: &str, ttl_secs: u64) -> AppResult<String> {
    issue_jwt_with_jti(subject, scopes, secret, ttl_secs, None)
}

pub fn issue_jwt_with_jti(
    subject: &str,
    scopes: Vec<String>,
    secret: &str,
    ttl_secs: u64,
    jti: Option<String>,
) -> AppResult<String> {
    let now = Utc::now().timestamp().max(0) as usize;
    let claims = Claims {
        sub: subject.to_string(),
        scopes,
        jti,
        iat: now,
        exp: now + ttl_secs as usize,
    };
    encode(
        &Header::default(),
        &claims,
        &EncodingKey::from_secret(secret.as_bytes()),
    )
    .map_err(|e| AppError::Internal(format!("jwt encode failed: {e}")))
}

pub fn verify_jwt(token: &str, secret: &str) -> AppResult<Claims> {
    let data = decode::<Claims>(
        token,
        &DecodingKey::from_secret(secret.as_bytes()),
        &Validation::default(),
    )
    .map_err(|_| AppError::Unauthorized("invalid or expired token".into()))?;
    Ok(data.claims)
}

/// Checks scope matching including `*`, `admin`, and namespace wildcards like `planner:*`.
pub fn has_scope(scopes: &[String], required: &str) -> bool {
    let req_prefix = required.split(':').next().unwrap_or(required);
    for scope in scopes {
        if scope == "*" || scope == "admin" || scope == required {
            return true;
        }
        if let Some(prefix) = scope.strip_suffix(":*") {
            if prefix == req_prefix {
                return true;
            }
        }
    }
    false
}

/// Verifies gateway-injected internal headers inside backend microservices.
pub fn verify_internal_request(
    headers: &HeaderMap,
    expected_internal_token: &str,
) -> AppResult<AuthContext> {
    let provided = headers
        .get(HEADER_INTERNAL_TOKEN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");

    if !constant_time_eq(provided, expected_internal_token) {
        return Err(AppError::Unauthorized("invalid internal service token".into()));
    }

    let subject = headers
        .get(HEADER_AUTH_SUBJECT)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("internal")
        .to_string();

    let scopes = headers
        .get(HEADER_AUTH_SCOPES)
        .and_then(|v| v.to_str().ok())
        .map(|raw| {
            raw.split(',')
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .collect::<Vec<_>>()
        })
        .unwrap_or_default();

    Ok(AuthContext {
        subject,
        scopes,
        session_id: None,
    })
}

pub fn load_jwt_secret() -> String {
    std::env::var("EEAAO_JWT_SECRET")
        .unwrap_or_else(|_| "dev-insecure-jwt-secret-change-in-production".to_string())
}

pub fn load_internal_token() -> String {
    std::env::var("EEAAO_INTERNAL_TOKEN")
        .unwrap_or_else(|_| "dev-insecure-internal-token-change-in-production".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn jwt_issue_and_verify_round_trip() {
        let token = issue_jwt("admin", vec!["admin".into()], "super-secret-key", 60).unwrap();
        let claims = verify_jwt(&token, "super-secret-key").unwrap();
        assert_eq!(claims.sub, "admin");
        assert!(has_scope(&claims.scopes, "planner:write"));
    }

    #[test]
    fn scope_wildcards_work() {
        let scopes = vec!["planner:*".to_string(), "notify:read".to_string()];
        assert!(has_scope(&scopes, "planner:read"));
        assert!(has_scope(&scopes, "planner:write"));
        assert!(has_scope(&scopes, "notify:read"));
        assert!(!has_scope(&scopes, "notify:write"));
        assert!(!has_scope(&scopes, "iot:write"));
    }
}
