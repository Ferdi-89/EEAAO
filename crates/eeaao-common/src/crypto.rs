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
}
