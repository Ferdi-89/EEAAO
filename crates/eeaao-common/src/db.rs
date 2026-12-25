use std::{path::Path, str::FromStr, time::Duration};

use sqlx::{
    sqlite::{SqliteConnectOptions, SqliteJournalMode, SqlitePoolOptions, SqliteSynchronous},
    SqlitePool,
};

use crate::error::{AppError, AppResult};

/// Opens a lightweight SQLite pool tuned for 2 GB RAM microservices using WAL mode.
pub async fn init_sqlite_pool(
    db_path: &str,
    cache_size_kb: i64,
    busy_timeout_ms: i64,
) -> AppResult<SqlitePool> {
    if db_path != ":memory:" {
        if let Some(parent) = Path::new(db_path).parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent).map_err(|e| {
                    AppError::Internal(format!("failed to create db directory: {e}"))
                })?;
            }
        }
    }

    let url = if db_path == ":memory:" {
        "sqlite::memory:".to_string()
    } else {
        format!("sqlite://{db_path}?mode=rwc")
    };

    let options = SqliteConnectOptions::from_str(&url)
        .map_err(|e| AppError::Internal(format!("invalid sqlite url: {e}")))?
        .create_if_missing(true)
        .journal_mode(SqliteJournalMode::Wal)
        .synchronous(SqliteSynchronous::Normal)
        .foreign_keys(true)
        .busy_timeout(Duration::from_millis(busy_timeout_ms.max(500) as u64))
        .pragma("cache_size", (-cache_size_kb.abs()).to_string())
        .pragma("temp_store", "MEMORY");

    // Each SQLite connection owns a page cache. Keep one reader alongside a writer.
    let max_conns = if db_path == ":memory:" { 1 } else { 2 };

    let pool = SqlitePoolOptions::new()
        .max_connections(max_conns)
        .acquire_timeout(Duration::from_secs(5))
        .connect_with(options)
        .await?;

    Ok(pool)
}
