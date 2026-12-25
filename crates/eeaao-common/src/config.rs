use serde::{Deserialize, Serialize};
use std::{collections::HashMap, fs, path::Path};

use crate::error::{AppError, AppResult};

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(default)]
pub struct EeaaoConfig {
    pub data_dir: String,
    pub log_level: String,
    pub auth: AuthConfig,
    pub services: ServicesConfig,
    pub notify: NotifyConfig,
    pub planner: PlannerConfig,
    pub ai: AiConfig,
    pub sqlite: SqliteConfig,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(default)]
pub struct AuthConfig {
    pub admin_username: String,
    pub jwt_ttl_secs: u64,
    pub allow_registration: bool,
    pub registration_invite_code: String,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(default)]
pub struct ServicesConfig {
    pub gateway_bind: String,
    pub planner_bind: String,
    pub notify_bind: String,
    pub telemetry_bind: String,
    pub accounts_bind: String,
    pub ai_bind: String,
    pub health_bind: String,
    pub spotify_bind: String,
    pub iot_bind: String,
    pub social_bind: String,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(default)]
pub struct NotifyConfig {
    pub ntfy_enabled: bool,
    pub ntfy_base_url: String,
    pub ntfy_topic: String,
    pub fcm_enabled: bool,
    pub web_push_enabled: bool,
    pub scheduler_poll_ms: u64,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(default)]
pub struct PlannerConfig {
    pub default_timezone: String,
    pub holiday_country: String,
    pub holiday_feed_url: String,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(default)]
pub struct AiConfig {
    pub mode: String,
    pub base_url: String,
    pub model: String,
    pub timeout_ms: u64,
    pub approval_ttl_secs: u64,
    pub extra_headers: HashMap<String, String>,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(default)]
pub struct SqliteConfig {
    pub cache_size_kb: i64,
    pub busy_timeout_ms: i64,
}

impl Default for EeaaoConfig {
    fn default() -> Self {
        Self {
            data_dir: "./data".to_string(),
            log_level: "info".to_string(),
            auth: AuthConfig::default(),
            services: ServicesConfig::default(),
            notify: NotifyConfig::default(),
            planner: PlannerConfig::default(),
            ai: AiConfig::default(),
            sqlite: SqliteConfig::default(),
        }
    }
}

impl Default for AuthConfig {
    fn default() -> Self {
        Self {
            admin_username: "admin".to_string(),
            jwt_ttl_secs: 3600,
            allow_registration: true,
            registration_invite_code: String::new(),
        }
    }
}

impl Default for ServicesConfig {
    fn default() -> Self {
        Self {
            gateway_bind: "127.0.0.1:8080".to_string(),
            planner_bind: "127.0.0.1:8081".to_string(),
            notify_bind: "127.0.0.1:8082".to_string(),
            telemetry_bind: "127.0.0.1:8083".to_string(),
            accounts_bind: "127.0.0.1:8084".to_string(),
            ai_bind: "127.0.0.1:8085".to_string(),
            health_bind: "127.0.0.1:8086".to_string(),
            spotify_bind: "127.0.0.1:8087".to_string(),
            iot_bind: "127.0.0.1:8088".to_string(),
            social_bind: "127.0.0.1:8089".to_string(),
        }
    }
}

impl Default for NotifyConfig {
    fn default() -> Self {
        Self {
            ntfy_enabled: true,
            ntfy_base_url: "https://ntfy.sh".to_string(),
            ntfy_topic: "eeaao-alerts-dev".to_string(),
            fcm_enabled: false,
            web_push_enabled: false,
            scheduler_poll_ms: 2000,
        }
    }
}

impl Default for PlannerConfig {
    fn default() -> Self {
        Self {
            default_timezone: "Asia/Jakarta".to_string(),
            holiday_country: "ID".to_string(),
            holiday_feed_url: "https://api-harilibur.vercel.app/api".to_string(),
        }
    }
}

impl Default for AiConfig {
    fn default() -> Self {
        Self {
            mode: "confirm_high_risk".to_string(),
            base_url: "https://api.example.com/v1".to_string(),
            model: "custom-model".to_string(),
            timeout_ms: 30_000,
            approval_ttl_secs: 600,
            extra_headers: HashMap::new(),
        }
    }
}

impl Default for SqliteConfig {
    fn default() -> Self {
        Self {
            cache_size_kb: 4000,
            busy_timeout_ms: 5000,
        }
    }
}

impl EeaaoConfig {
    /// Loads configuration from `EEAAO_CONFIG` (or `config/eeaao.toml` if present),
    /// falling back to defaults and applying environment variable overrides.
    pub fn load() -> AppResult<Self> {
        let mut cfg = match std::env::var("EEAAO_CONFIG") {
            Ok(path) => Self::from_file(&path)?,
            Err(_) if Path::new("config/eeaao.toml").exists() => {
                Self::from_file("config/eeaao.toml")?
            }
            Err(_) => Self::default(),
        };
        cfg.apply_env_overrides();
        if std::env::var("EEAAO_PRODUCTION").as_deref() == Ok("1") {
            cfg.validate_production()?;
            let key = std::env::var("EEAAO_INTERNAL_TOKEN").unwrap_or_default();
            if key.len() != 64 || !key.bytes().all(|b| b.is_ascii_hexdigit()) {
                return Err(AppError::Internal("invalid production internal token".into()));
            }
        }
        Ok(cfg)
    }

    fn validate_production(&self) -> AppResult<()> {
        let s = &self.services;
        for addr in [
            &s.gateway_bind, &s.planner_bind, &s.notify_bind, &s.telemetry_bind,
            &s.accounts_bind, &s.ai_bind, &s.health_bind, &s.spotify_bind,
            &s.iot_bind, &s.social_bind,
        ] {
            if !addr.parse::<std::net::SocketAddr>().is_ok_and(|v| v.ip().is_loopback()) {
                return Err(AppError::Internal("production requires loopback addresses".into()));
            }
        }
        if self.auth.allow_registration && self.auth.registration_invite_code.trim().is_empty() {
            return Err(AppError::Internal("production registration requires an invitation".into()));
        }
        if !matches!(self.ai.mode.as_str(), "off" | "read_only" | "confirm_high_risk") {
            return Err(AppError::Internal("unsafe AI mode for production".into()));
        }
        Ok(())
    }

    pub fn from_file(path: &str) -> AppResult<Self> {
        let raw = fs::read_to_string(path)
            .map_err(|e| AppError::Internal(format!("failed to read config {path}: {e}")))?;
        toml::from_str::<Self>(&raw)
            .map_err(|e| AppError::BadRequest(format!("invalid TOML config {path}: {e}")))
    }

    pub fn db_path(&self, service_name: &str) -> String {
        Path::new(&self.data_dir)
            .join(format!("{service_name}.db"))
            .to_string_lossy()
            .to_string()
    }

    fn apply_env_overrides(&mut self) {
        if let Ok(v) = std::env::var("EEAAO_ADMIN_USERNAME") {
            if !v.trim().is_empty() {
                self.auth.admin_username = v.trim().to_string();
            }
        }
        if let Ok(v) = std::env::var("EEAAO_ALLOW_REGISTRATION") {
            let norm = v.trim().to_ascii_lowercase();
            self.auth.allow_registration = matches!(norm.as_str(), "1" | "true" | "yes" | "on");
        }
        if let Ok(v) = std::env::var("EEAAO_INVITE_CODE") {
            self.auth.registration_invite_code = v;
        }
        if let Ok(v) = std::env::var("EEAAO_DATA_DIR") {
            if !v.is_empty() {
                self.data_dir = v;
            }
        }
        if let Ok(v) = std::env::var("EEAAO_LOG_LEVEL") {
            if !v.is_empty() {
                self.log_level = v;
            }
        }
        if let Ok(v) = std::env::var("EEAAO_NTFY_ENABLED") {
            self.notify.ntfy_enabled = matches!(v.as_str(), "1" | "true");
        }
        if let Ok(v) = std::env::var("EEAAO_NTFY_BASE_URL") {
            if !v.is_empty() {
                self.notify.ntfy_base_url = v;
            }
        }
        if let Ok(v) = std::env::var("EEAAO_NTFY_TOPIC") {
            if !v.is_empty() {
                self.notify.ntfy_topic = v;
            }
        }
        if let Ok(v) = std::env::var("EEAAO_AI_MODE") {
            if !v.is_empty() {
                self.ai.mode = v;
            }
        }
        if let Ok(v) = std::env::var("EEAAO_AI_BASE_URL") {
            if !v.is_empty() {
                self.ai.base_url = v;
            }
        }
        if let Ok(v) = std::env::var("EEAAO_AI_MODEL") {
            if !v.is_empty() {
                self.ai.model = v;
            }
        }
        if let Ok(v) = std::env::var("EEAAO_GATEWAY_BIND") {
            self.services.gateway_bind = v;
        }
        if let Ok(v) = std::env::var("EEAAO_PLANNER_BIND") {
            self.services.planner_bind = v;
        }
        if let Ok(v) = std::env::var("EEAAO_NOTIFY_BIND") {
            self.services.notify_bind = v;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn production_requires_private_listeners_and_closed_registration() {
        let mut config = EeaaoConfig::default();
        assert!(config.validate_production().is_err());
        config.auth.allow_registration = false;
        assert!(config.validate_production().is_ok());
        config.services.gateway_bind = "0.0.0.0:8080".into();
        assert!(config.validate_production().is_err());
    }

    #[test]
    fn default_config_uses_low_memory_sqlite_settings() {
        let cfg = EeaaoConfig::default();
        assert_eq!(cfg.sqlite.cache_size_kb, 4000);
        assert_eq!(cfg.ai.mode, "confirm_high_risk");
        assert!(cfg.db_path("planner").ends_with("planner.db"));
    }

    #[test]
    fn parses_partial_toml_with_defaults() {
        let cfg: EeaaoConfig = toml::from_str(
            r#"
            data_dir = "/var/lib/eeaao"
            [planner]
            holiday_country = "ID"
            "#,
        )
        .unwrap();
        assert_eq!(cfg.data_dir, "/var/lib/eeaao");
        assert_eq!(cfg.services.gateway_bind, "127.0.0.1:8080");
        assert_eq!(cfg.planner.holiday_country, "ID");
    }
}
