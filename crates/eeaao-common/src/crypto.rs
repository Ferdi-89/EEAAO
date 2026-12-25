use aes_gcm::{
    aead::{Aead, KeyInit},
    Aes256Gcm, Nonce,
};
use base64::{engine::general_purpose::STANDARD as BASE64, Engine};
use rand::RngCore;
use sha2::{Digest, Sha256};

use crate::error::{AppError, AppResult};

/// AES-256-GCM vault for encrypting OAuth tokens and third-party API keys at rest.
#[derive(Clone)]
pub struct SecretVault {
    cipher: Aes256Gcm,
}

impl SecretVault {
    /// Derives a 32-byte key from a 64-character hex string or hashes an arbitrary passphrase.
    pub fn from_master_key(master_key: &str) -> AppResult<Self> {
        if master_key.trim().is_empty() {
            return Err(AppError::Internal("master key must not be empty".into()));
        }

        let key_bytes: [u8; 32] = if master_key.len() == 64 {
            let decoded = hex::decode(master_key)
                .map_err(|_| AppError::Internal("invalid hex master key".into()))?;
            decoded
                .try_into()
                .map_err(|_| AppError::Internal("master key must be 32 bytes".into()))?
        } else {
            let mut hasher = Sha256::new();
            hasher.update(master_key.as_bytes());
            hasher.finalize().into()
        };

        let cipher = Aes256Gcm::new_from_slice(&key_bytes)
            .map_err(|_| AppError::Internal("failed to initialize AES-256-GCM cipher".into()))?;
        Ok(Self { cipher })
    }

    pub fn from_env() -> AppResult<Self> {
        let key = std::env::var("EEAAO_MASTER_KEY")
            .unwrap_or_else(|_| "dev-insecure-master-key-change-in-production".to_string());
        if std::env::var("EEAAO_PRODUCTION").as_deref() == Ok("1")
            && (key.len() != 64 || !key.bytes().all(|b| b.is_ascii_hexdigit()))
        {
            return Err(AppError::Internal("invalid production vault key".into()));
        }
        if key == "dev-insecure-master-key-change-in-production" {
            tracing::warn!("using default dev EEAAO_MASTER_KEY; set a 64-hex key in production");
        }
        Self::from_master_key(&key)
    }

    /// Encrypts plaintext and returns base64(nonce[12] || ciphertext_with_tag).
    pub fn encrypt(&self, plaintext: &str) -> AppResult<String> {
        let mut nonce_bytes = [0u8; 12];
        rand::thread_rng().fill_bytes(&mut nonce_bytes);
        let nonce = Nonce::from_slice(&nonce_bytes);

        let ciphertext = self
            .cipher
            .encrypt(nonce, plaintext.as_bytes())
            .map_err(|_| AppError::Internal("encryption failed".into()))?;

        let mut combined = Vec::with_capacity(12 + ciphertext.len());
        combined.extend_from_slice(&nonce_bytes);
        combined.extend_from_slice(&ciphertext);
        Ok(BASE64.encode(combined))
    }

    /// Decrypts a payload created by `encrypt`.
    pub fn decrypt(&self, encoded: &str) -> AppResult<String> {
        let raw = BASE64
            .decode(encoded)
            .map_err(|_| AppError::BadRequest("invalid encrypted secret encoding".into()))?;
        if raw.len() < 13 {
            return Err(AppError::BadRequest("encrypted secret payload too short".into()));
        }

        let (nonce_bytes, ciphertext) = raw.split_at(12);
        let nonce = Nonce::from_slice(nonce_bytes);

        let plaintext = self
            .cipher
            .decrypt(nonce, ciphertext)
            .map_err(|_| AppError::Internal("decryption failed".into()))?;
        String::from_utf8(plaintext)
            .map_err(|_| AppError::Internal("decrypted secret is not valid UTF-8".into()))
    }
}

/// Returns lowercase hex SHA-256 digest (used for storing device API key hashes).
pub fn sha256_hex(input: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(input.as_bytes());
    hex::encode(hasher.finalize())
}

/// Constant-time string comparison to reduce timing side channels on secrets/tokens.
pub fn constant_time_eq(a: &str, b: &str) -> bool {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    if ab.len() != bb.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in ab.iter().zip(bb.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

fn hmac_sha256(key: &[u8], msg: &[u8]) -> [u8; 32] {
    const BLOCK: usize = 64;
    let mut k = [0u8; BLOCK];
    if key.len() > BLOCK {
        let mut h = Sha256::new();
        h.update(key);
        k[..32].copy_from_slice(&h.finalize());
    } else {
        k[..key.len()].copy_from_slice(key);
    }
    let mut ipad = [0x36u8; BLOCK];
    let mut opad = [0x5cu8; BLOCK];
    for i in 0..BLOCK {
        ipad[i] ^= k[i];
        opad[i] ^= k[i];
    }
    let mut inner = Sha256::new();
    inner.update(ipad);
    inner.update(msg);
    let inner_hash = inner.finalize();

    let mut outer = Sha256::new();
    outer.update(opad);
    outer.update(inner_hash);
    outer.finalize().into()
}

fn pbkdf2_hmac_sha256(password: &[u8], salt: &[u8], rounds: u32) -> [u8; 32] {
    let mut block_input = Vec::with_capacity(salt.len() + 4);
    block_input.extend_from_slice(salt);
    block_input.extend_from_slice(&1u32.to_be_bytes());
    let mut u = hmac_sha256(password, &block_input);
    let mut out = u;
    for _ in 1..rounds {
        u = hmac_sha256(password, &u);
        for (o, b) in out.iter_mut().zip(u.iter()) {
            *o ^= b;
        }
    }
    out
}

pub const DEFAULT_PBKDF2_ROUNDS: u32 = 100_000;

/// Hashes a user password with PBKDF2-HMAC-SHA256 (salted, constant-RAM, zero extra deps).
/// Stored format: `pbkdf2_sha256$<rounds>$<salt_hex>$<hash_hex>`.
pub fn hash_password(password: &str) -> String {
    hash_password_with_rounds(password, DEFAULT_PBKDF2_ROUNDS)
}

pub fn hash_password_with_rounds(password: &str, rounds: u32) -> String {
    let mut salt = [0u8; 16];
    rand::thread_rng().fill_bytes(&mut salt);
    let dk = pbkdf2_hmac_sha256(password.as_bytes(), &salt, rounds.max(1_000));
    format!("pbkdf2_sha256${}${}${}", rounds.max(1_000), hex::encode(salt), hex::encode(dk))
}

/// Verifies a plaintext password against a stored `pbkdf2_sha256$...` hash in constant time.
pub fn verify_password(password: &str, stored: &str) -> bool {
    let mut parts = stored.split('$');
    let (Some(alg), Some(rounds_s), Some(salt_hex), Some(hash_hex), None) =
        (parts.next(), parts.next(), parts.next(), parts.next(), parts.next())
    else {
        return false;
    };
    if alg != "pbkdf2_sha256" {
        return false;
    }
    let Ok(rounds) = rounds_s.parse::<u32>() else {
        return false;
    };
    if !(1_000..=1_000_000).contains(&rounds) {
        return false;
    }
    let Ok(salt) = hex::decode(salt_hex) else {
        return false;
    };
    let dk = pbkdf2_hmac_sha256(password.as_bytes(), &salt, rounds);
    constant_time_eq(&hex::encode(dk), hash_hex)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn vault_round_trip_with_hex_key() {
        let hex_key = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        let vault = SecretVault::from_master_key(hex_key).unwrap();
        let ct = vault.encrypt("oauth_refresh_token_secret").unwrap();
        assert_ne!(ct, "oauth_refresh_token_secret");
        let pt = vault.decrypt(&ct).unwrap();
        assert_eq!(pt, "oauth_refresh_token_secret");
    }

    #[test]
    fn vault_uses_random_nonce_per_encryption() {
        let vault = SecretVault::from_master_key("unit-test-passphrase").unwrap();
        let a = vault.encrypt("same-value").unwrap();
        let b = vault.encrypt("same-value").unwrap();
        assert_ne!(a, b);
    }

    #[test]
    fn constant_time_eq_behaves_correctly() {
        assert!(constant_time_eq("abc123", "abc123"));
        assert!(!constant_time_eq("abc123", "abc124"));
        assert!(!constant_time_eq("abc", "abcd"));
    }

    #[test]
    fn password_hash_and_verify_round_trip() {
        let h1 = hash_password_with_rounds("super-secure-pw", 10_000);
        let h2 = hash_password_with_rounds("super-secure-pw", 10_000);
        assert_ne!(h1, h2);
        assert!(verify_password("super-secure-pw", &h1));
        assert!(!verify_password("wrong-pw", &h1));
        assert!(!verify_password("super-secure-pw", "invalid-format"));
    }
}
