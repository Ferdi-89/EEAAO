use chrono::Utc;
use serde::{Deserialize, Serialize};
use sqlx::SqlitePool;
use uuid::Uuid;

use eeaao_common::error::{AppError, AppResult};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HolidayEntry {
    pub date: String,
    pub name: String,
    pub country: String,
    pub is_national: bool,
    pub source: String,
}

/// Parses JSON arrays returned by Indonesian national holiday feeds (e.g. api-harilibur.vercel.app)
/// as well as generic `{ date, name, is_national }` feeds.
pub fn parse_holiday_feed(raw_json: &serde_json::Value, country: &str) -> Vec<HolidayEntry> {
    let Some(arr) = raw_json.as_array() else {
        return Vec::new();
    };

    arr.iter()
        .filter_map(|item| {
            let date = item
                .get("holiday_date")
                .or_else(|| item.get("date"))
                .and_then(|v| v.as_str())?
                .trim()
                .to_string();
            let name = item
                .get("holiday_name")
                .or_else(|| item.get("name"))
                .and_then(|v| v.as_str())?
                .trim()
                .to_string();
            if date.is_empty() || name.is_empty() {
                return None;
            }
            let is_national = item
                .get("is_national_holiday")
                .or_else(|| item.get("is_national"))
                .and_then(|v| v.as_bool())
                .unwrap_or(true);
            Some(HolidayEntry {
                date,
                name,
                country: country.to_uppercase(),
                is_national,
                source: "remote_sync".to_string(),
            })
        })
        .collect()
}

pub async fn upsert_holidays(pool: &SqlitePool, entries: &[HolidayEntry]) -> AppResult<usize> {
    let now = Utc::now().to_rfc3339();
    let mut count = 0usize;
    for h in entries {
        let id = format!("{}:{}:{}", h.country.to_uppercase(), h.date, h.name.to_lowercase());
        sqlx::query(
            r#"
            INSERT INTO holidays (id, date, name, country, is_national, source, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                is_national = excluded.is_national,
                source = excluded.source,
                updated_at = excluded.updated_at
            "#,
        )
        .bind(&id)
        .bind(&h.date)
        .bind(&h.name)
        .bind(&h.country)
        .bind(if h.is_national { 1_i64 } else { 0_i64 })
        .bind(&h.source)
        .bind(&now)
        .execute(pool)
        .await?;
        count += 1;
    }
    Ok(count)
}

pub async fn sync_holidays_from_url(
    http: &reqwest::Client,
    pool: &SqlitePool,
    feed_url: &str,
    country: &str,
    year: Option<i32>,
) -> AppResult<serde_json::Value> {
    let url = match year {
        Some(y) if !feed_url.contains("year=") => {
            if feed_url.contains('?') {
                format!("{feed_url}&year={y}")
            } else {
                format!("{feed_url}?year={y}")
            }
        }
        _ => feed_url.to_string(),
    };

    let resp = http
        .get(&url)
        .send()
        .await
        .map_err(|e| AppError::BadGateway(format!("holiday feed request failed: {e}")))?;
    if !resp.status().is_success() {
        return Err(AppError::BadGateway(format!(
            "holiday feed returned HTTP {}",
            resp.status()
        )));
    }

    let json: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| AppError::BadGateway(format!("holiday feed invalid JSON: {e}")))?;

    let entries = parse_holiday_feed(&json, country);
    let synced = upsert_holidays(pool, &entries).await?;
    record_sync_state(pool, "holidays", "ok", Some(&format!("synced {synced} entries"))).await?;

    Ok(serde_json::json!({
        "status": "ok",
        "country": country.to_uppercase(),
        "year": year,
        "synced": synced,
    }))
}

/// Syncs tasks/schedule items from a Notion database when EEAAO_NOTION_TOKEN and
/// EEAAO_NOTION_DATABASE_ID are configured.
pub async fn sync_notion_database(
    http: &reqwest::Client,
    pool: &SqlitePool,
) -> AppResult<serde_json::Value> {
    let token = std::env::var("EEAAO_NOTION_TOKEN").ok().filter(|s| !s.is_empty());
    let db_id = std::env::var("EEAAO_NOTION_DATABASE_ID")
        .ok()
        .filter(|s| !s.is_empty());

    let (Some(token), Some(db_id)) = (token, db_id) else {
        return Ok(serde_json::json!({
            "status": "not_configured",
            "message": "Set EEAAO_NOTION_TOKEN and EEAAO_NOTION_DATABASE_ID to enable Notion sync"
        }));
    };

    let url = format!("https://api.notion.com/v1/databases/{db_id}/query");
    let resp = http
        .post(&url)
        .bearer_auth(token)
        .header("Notion-Version", "2022-06-28")
        .json(&serde_json::json!({ "page_size": 50 }))
        .send()
        .await
        .map_err(|e| AppError::BadGateway(format!("notion request failed: {e}")))?;

    if !resp.status().is_success() {
        return Err(AppError::BadGateway(format!(
            "notion returned HTTP {}",
            resp.status()
        )));
    }

    let body: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| AppError::BadGateway(format!("notion invalid JSON: {e}")))?;

    let results = body
        .get("results")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();

    let now = Utc::now().to_rfc3339();
    let mut imported = 0usize;
    for page in results {
        let Some(page_id) = page.get("id").and_then(|v| v.as_str()) else {
            continue;
        };
        let title = extract_notion_title(&page).unwrap_or_else(|| "Notion Item".into());
        let task_id = format!("notion:{page_id}");
        sqlx::query(
            r#"
            INSERT INTO tasks (id, title, description, priority, status, due_at, tags, source, created_at, updated_at)
            VALUES (?, ?, '', 'medium', 'pending', NULL, 'notion', 'notion', ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                title = excluded.title,
                updated_at = excluded.updated_at
            "#,
        )
        .bind(&task_id)
        .bind(&title)
        .bind(&now)
        .bind(&now)
        .execute(pool)
        .await?;
        imported += 1;
    }

    record_sync_state(pool, "notion", "ok", Some(&format!("imported {imported} items"))).await?;
    Ok(serde_json::json!({
        "status": "ok",
        "imported": imported,
    }))
}

fn extract_notion_title(page: &serde_json::Value) -> Option<String> {
    let props = page.get("properties")?.as_object()?;
    for prop in props.values() {
        if prop.get("type").and_then(|v| v.as_str()) == Some("title") {
            let arr = prop.get("title")?.as_array()?;
            let text = arr
                .iter()
                .filter_map(|t| t.get("plain_text").and_then(|s| s.as_str()))
                .collect::<String>();
            if !text.trim().is_empty() {
                return Some(text);
            }
        }
    }
    None
}

/// Google Calendar sync scaffold using OAuth access token from EEAAO_GOOGLE_CAL_ACCESS_TOKEN.
/// Full OAuth2 refresh flow will connect through `eeaao-accounts` vault in Fase 2.
pub async fn sync_google_calendar(
    http: &reqwest::Client,
    pool: &SqlitePool,
) -> AppResult<serde_json::Value> {
    let token = std::env::var("EEAAO_GOOGLE_CAL_ACCESS_TOKEN")
        .ok()
        .filter(|s| !s.is_empty());

    let Some(token) = token else {
        return Ok(serde_json::json!({
            "status": "not_configured",
            "message": "Set EEAAO_GOOGLE_CAL_ACCESS_TOKEN (or link OAuth in eeaao-accounts during Fase 2)"
        }));
    };

    let calendar_id =
        std::env::var("EEAAO_GOOGLE_CALENDAR_ID").unwrap_or_else(|_| "primary".to_string());
    let now_rfc = Utc::now().to_rfc3339();
    let url = format!(
        "https://www.googleapis.com/calendar/v3/calendars/{calendar_id}/events?singleEvents=false&maxResults=50&timeMin={now_rfc}"
    );

    let resp = http
        .get(&url)
        .bearer_auth(token)
        .send()
        .await
        .map_err(|e| AppError::BadGateway(format!("google calendar request failed: {e}")))?;

    if !resp.status().is_success() {
        return Err(AppError::BadGateway(format!(
            "google calendar returned HTTP {}",
            resp.status()
        )));
    }

    let body: serde_json::Value = resp
        .json()
        .await
        .map_err(|e| AppError::BadGateway(format!("google calendar invalid JSON: {e}")))?;

    let items = body
        .get("items")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();

    let mut imported = 0usize;
    for ev in items {
        let Some(ev_id) = ev.get("id").and_then(|v| v.as_str()) else {
            continue;
        };
        let title = ev
            .get("summary")
            .and_then(|v| v.as_str())
            .unwrap_or("Google Event");
        let start_at = ev
            .pointer("/start/dateTime")
            .or_else(|| ev.pointer("/start/date"))
            .and_then(|v| v.as_str());
        let Some(start_raw) = start_at else {
            continue;
        };
        let normalized_start = if start_raw.len() == 10 {
            format!("{start_raw}T00:00:00Z")
        } else {
            start_raw.to_string()
        };
        let end_at = ev
            .pointer("/end/dateTime")
            .or_else(|| ev.pointer("/end/date"))
            .and_then(|v| v.as_str())
            .map(|s| {
                if s.len() == 10 {
                    format!("{s}T23:59:59Z")
                } else {
                    s.to_string()
                }
            });
        let rrule = ev
            .get("recurrence")
            .and_then(|v| v.as_array())
            .and_then(|a| a.iter().find_map(|x| x.as_str()))
            .map(|s| s.to_string());

        let schedule_id = format!("gcal:{ev_id}");
        sqlx::query(
            r#"
            INSERT INTO schedules (id, title, description, start_at, end_at, rrule, timezone, source, external_id, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, 'UTC', 'google_calendar', ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                title = excluded.title,
                start_at = excluded.start_at,
                end_at = excluded.end_at,
                rrule = excluded.rrule,
                updated_at = excluded.updated_at
            "#,
        )
        .bind(&schedule_id)
        .bind(title)
        .bind(ev.get("description").and_then(|v| v.as_str()).unwrap_or(""))
        .bind(&normalized_start)
        .bind(end_at)
        .bind(rrule)
        .bind(ev_id)
        .bind(&now_rfc)
        .bind(&now_rfc)
        .execute(pool)
        .await?;
        imported += 1;
    }

    let sync_token = body.get("nextSyncToken").and_then(|v| v.as_str());
    record_sync_state(pool, "google_calendar", "ok", sync_token).await?;

    Ok(serde_json::json!({
        "status": "ok",
        "imported": imported,
    }))
}

async fn record_sync_state(
    pool: &SqlitePool,
    provider: &str,
    status: &str,
    cursor: Option<&str>,
) -> AppResult<()> {
    let now = Utc::now().to_rfc3339();
    sqlx::query(
        r#"
        INSERT INTO external_sync_state (id, provider, cursor, last_status, last_synced_at)
        VALUES (?, ?, ?, ?, ?)
        ON CONFLICT(provider) DO UPDATE SET
            cursor = excluded.cursor,
            last_status = excluded.last_status,
            last_synced_at = excluded.last_synced_at
        "#,
    )
    .bind(Uuid::new_v4().to_string())
    .bind(provider)
    .bind(cursor)
    .bind(status)
    .bind(&now)
    .execute(pool)
    .await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_indonesian_holiday_feed() {
        let raw = serde_json::json!([
            {
                "holiday_date": "2026-08-17",
                "holiday_name": "Hari Kemerdekaan RI",
                "is_national_holiday": true
            }
        ]);
        let entries = parse_holiday_feed(&raw, "id");
        assert_eq!(entries.len(), 1);
        assert_eq!(entries[0].country, "ID");
        assert_eq!(entries[0].name, "Hari Kemerdekaan RI");
        assert!(entries[0].is_national);
    }
}
