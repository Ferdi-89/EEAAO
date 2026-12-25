use tracing_subscriber::{fmt, EnvFilter};

/// Initializes lightweight structured logging for each microservice.
pub fn init_logging(service_name: &str, default_level: &str) {
    let filter = EnvFilter::try_from_default_env()
        .unwrap_or_else(|_| EnvFilter::new(format!("{default_level},sqlx=warn,hyper=warn")));

    let use_json = std::env::var("EEAAO_LOG_FORMAT")
        .map(|v| v.eq_ignore_ascii_case("json"))
        .unwrap_or(false);

    if use_json {
        fmt()
            .with_env_filter(filter)
            .json()
            .with_current_span(false)
            .with_target(true)
            .init();
    } else {
        fmt()
            .with_env_filter(filter)
            .compact()
            .with_target(false)
            .init();
    }

    tracing::info!(service = service_name, "logging initialized");
}
