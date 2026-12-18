# Security Policy

**Muse Reflex** runs an HTTP + MCP control server on port `8765` on your Android device. Anyone who has your Bearer token and can reach port `8765` on the network can control your device.

## Best Practices
- **Never expose port `8765` to the public internet.** Always use a private WireGuard/Tailscale network (`100.x.x.x`).
- Keep your per-device Bearer token secret; regenerate it inside the app if compromised.
- Stop the server or disable Accessibility Service when not actively using Reflex.
- Use **Built-in Privacy Mode** when working with sensitive screens or private study notes.

## Reporting a Vulnerability
Please email `ashique25032000@gmail.com` with details so we can investigate and patch promptly.
