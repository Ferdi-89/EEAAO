/// Computes great-circle distance in meters using the Haversine formula.
pub fn haversine_meters(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    const EARTH_RADIUS_M: f64 = 6_371_000.0;
    let phi1 = lat1.to_radians();
    let phi2 = lat2.to_radians();
    let dphi = (lat2 - lat1).to_radians();
    let dlambda = (lon2 - lon1).to_radians();

    let a = (dphi / 2.0).sin().powi(2) + phi1.cos() * phi2.cos() * (dlambda / 2.0).sin().powi(2);
    let c = 2.0 * a.sqrt().atan2((1.0 - a).max(0.0).sqrt());
    EARTH_RADIUS_M * c
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum GeofenceTransition {
    Entered,
    Exited,
}

/// Detects whether a device entered or exited a circular geofence between its previous and new location.
pub fn detect_transition(
    prev_inside: Option<bool>,
    center_lat: f64,
    center_lon: f64,
    radius_m: f64,
    new_lat: f64,
    new_lon: f64,
) -> (bool, Option<GeofenceTransition>) {
    let dist = haversine_meters(center_lat, center_lon, new_lat, new_lon);
    let now_inside = dist <= radius_m;
    let transition = match (prev_inside, now_inside) {
        (Some(false), true) => Some(GeofenceTransition::Entered),
        (Some(true), false) => Some(GeofenceTransition::Exited),
        _ => None,
    };
    (now_inside, transition)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn haversine_zero_for_same_point() {
        let d = haversine_meters(-6.2088, 106.8456, -6.2088, 106.8456);
        assert!(d.abs() < 0.001);
    }

    #[test]
    fn haversine_roughly_matches_known_distance() {
        // ~1.11 km per 0.01 deg latitude
        let d = haversine_meters(-6.2000, 106.8000, -6.2100, 106.8000);
        assert!(d > 1050.0 && d < 1160.0);
    }

    #[test]
    fn geofence_detects_enter_and_exit() {
        let (in1, tr1) = detect_transition(Some(false), -6.20, 106.80, 200.0, -6.2005, 106.8005);
        assert!(in1);
        assert_eq!(tr1, Some(GeofenceTransition::Entered));

        let (in2, tr2) = detect_transition(Some(true), -6.20, 106.80, 200.0, -6.25, 106.85);
        assert!(!in2);
        assert_eq!(tr2, Some(GeofenceTransition::Exited));
    }
}
