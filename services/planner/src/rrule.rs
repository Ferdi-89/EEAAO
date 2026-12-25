use chrono::{DateTime, Datelike, Duration, Months, NaiveDateTime, Utc};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Frequency {
    Daily,
    Weekly,
    Monthly,
    Yearly,
}

#[derive(Debug, Clone)]
pub struct ParsedRRule {
    pub freq: Frequency,
    pub interval: u32,
    pub count: Option<usize>,
    pub until: Option<DateTime<Utc>>,
}

/// Parses a practical subset of RFC 5545 RRULE (FREQ, INTERVAL, COUNT, UNTIL).
pub fn parse_rrule(raw: &str) -> Option<ParsedRRule> {
    let rule = raw.trim().trim_start_matches("RRULE:");
    let mut freq = None;
    let mut interval: u32 = 1;
    let mut count = None;
    let mut until = None;

    for part in rule.split(';') {
        let mut kv = part.splitn(2, '=');
        let key = kv.next()?.trim().to_ascii_uppercase();
        let val = kv.next()?.trim();
        match key.as_str() {
            "FREQ" => {
                freq = match val.to_ascii_uppercase().as_str() {
                    "DAILY" => Some(Frequency::Daily),
                    "WEEKLY" => Some(Frequency::Weekly),
                    "MONTHLY" => Some(Frequency::Monthly),
                    "YEARLY" => Some(Frequency::Yearly),
                    _ => return None,
                };
            }
            "INTERVAL" => {
                interval = val.parse::<u32>().ok()?.max(1);
            }
            "COUNT" => {
                count = Some(val.parse::<usize>().ok()?);
            }
            "UNTIL" => {
                until = parse_until(val);
            }
            _ => {}
        }
    }

    Some(ParsedRRule {
        freq: freq?,
        interval,
        count,
        until,
    })
}

fn parse_until(val: &str) -> Option<DateTime<Utc>> {
    if let Ok(dt) = DateTime::parse_from_rfc3339(val) {
        return Some(dt.with_timezone(&Utc));
    }
    if let Ok(naive) = NaiveDateTime::parse_from_str(val, "%Y%m%dT%H%M%SZ") {
        return Some(DateTime::from_naive_utc_and_offset(naive, Utc));
    }
    if let Ok(date) = chrono::NaiveDate::parse_from_str(val, "%Y%m%d") {
        let naive = date.and_hms_opt(23, 59, 59)?;
        return Some(DateTime::from_naive_utc_and_offset(naive, Utc));
    }
    None
}

/// Expands occurrences of an event starting at `start` within `[window_start, window_end]`.
pub fn expand_occurrences(
    start: DateTime<Utc>,
    rrule: Option<&str>,
    window_start: DateTime<Utc>,
    window_end: DateTime<Utc>,
    max_items: usize,
) -> Vec<DateTime<Utc>> {
    let mut results = Vec::new();
    let Some(rule_str) = rrule.filter(|s| !s.trim().is_empty()) else {
        if start >= window_start && start <= window_end {
            results.push(start);
        }
        return results;
    };

    let Some(rule) = parse_rrule(rule_str) else {
        if start >= window_start && start <= window_end {
            results.push(start);
        }
        return results;
    };

    let mut current = start;
    let mut emitted_total = 0usize;

    // Hard safety cap prevents infinite loops on malformed schedules
    for _ in 0..10_000 {
        if current > window_end {
            break;
        }
        if let Some(until) = rule.until {
            if current > until {
                break;
            }
        }
        if let Some(count) = rule.count {
            if emitted_total >= count {
                break;
            }
        }

        emitted_total += 1;
        if current >= window_start {
            results.push(current);
            if results.len() >= max_items {
                break;
            }
        }

        current = match advance(current, rule.freq, rule.interval) {
            Some(next) => next,
            None => break,
        };
    }

    results
}

fn advance(dt: DateTime<Utc>, freq: Frequency, interval: u32) -> Option<DateTime<Utc>> {
    match freq {
        Frequency::Daily => Some(dt + Duration::days(interval as i64)),
        Frequency::Weekly => Some(dt + Duration::weeks(interval as i64)),
        Frequency::Monthly => dt.checked_add_months(Months::new(interval)),
        Frequency::Yearly => {
            let new_year = dt.year() + interval as i32;
            dt.with_year(new_year)
                .or_else(|| dt.checked_add_months(Months::new(interval * 12)))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn expands_weekly_rrule_with_count() {
        let start = DateTime::parse_from_rfc3339("2026-01-01T09:00:00Z")
            .unwrap()
            .with_timezone(&Utc);
        let end = DateTime::parse_from_rfc3339("2026-03-01T00:00:00Z")
            .unwrap()
            .with_timezone(&Utc);

        let items = expand_occurrences(start, Some("FREQ=WEEKLY;INTERVAL=1;COUNT=3"), start, end, 50);
        assert_eq!(items.len(), 3);
        assert_eq!(items[1], start + Duration::weeks(1));
        assert_eq!(items[2], start + Duration::weeks(2));
    }

    #[test]
    fn respects_until_boundary() {
        let start = DateTime::parse_from_rfc3339("2026-01-01T00:00:00Z")
            .unwrap()
            .with_timezone(&Utc);
        let end = DateTime::parse_from_rfc3339("2026-01-20T00:00:00Z")
            .unwrap()
            .with_timezone(&Utc);

        let items = expand_occurrences(
            start,
            Some("RRULE:FREQ=DAILY;INTERVAL=2;UNTIL=20260105T000000Z"),
            start,
            end,
            50,
        );
        assert_eq!(items.len(), 3);
    }
}
