package com.eeaao.app.core.data

/**
 * Static HTTPS Cloudflare Tunnel endpoint used as the default server URL.
 * Replace this value (or run scripts/set_tunnel_url.sh) once the VPS AI
 * completes `cloudflared tunnel route dns`.
 */
object AppDefaults {
    // EEAAO_TUNNEL_URL_PLACEHOLDER
    const val DEFAULT_SERVER_URL = "https://eeaao.domain-anda.com"
}
