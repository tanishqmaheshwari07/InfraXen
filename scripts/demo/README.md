# InfraXen — Reusable Cloudflare Demo Setup

This folder provides an isolated, non-destructive workflow for sharing your locally running InfraXen app through a temporary Cloudflare Quick Tunnel without altering normal `localhost` development.

## Architecture

- Only `http://localhost:5173` (Vite) is exposed through Cloudflare Tunnel.
- The frontend uses a relative `/api/v1` base URL, and Vite proxies `/api` to `http://localhost:8080`.
- PostgreSQL (`5433`), RabbitMQ (`5672` / `15672`), and Spring Boot (`8080`) are **never** exposed directly.

## Security Reminders

- **Public access:** Anyone with the `https://<random>.trycloudflare.com` URL can access the login page and any authenticated demo routes.
- **Use demo data only:** Never connect production AWS accounts or share real secrets/tokens during a public demo.
- **No auth bypass:** Spring Security JWT authentication, organization isolation, and RBAC remain fully enforced.

## Starting a Demo Session

1. **Start Docker + Backend (with demo CORS origin once you know the tunnel URL, or update when needed):**
   - For normal local dev, `CORS_ALLOWED_ORIGINS` defaults to `http://localhost:5173`.
   - When sharing via Cloudflare, set `CORS_ALLOWED_ORIGINS` before starting Spring Boot so browser `Origin` headers from the tunnel are accepted:
     ```powershell
     $env:CORS_ALLOWED_ORIGINS = "http://localhost:5173,https://<your-tunnel>.trycloudflare.com"
     ```
2. **Start Vite with demo `allowedHosts` enabled:**
   ```powershell
   cd C:\Users\ACER\Documents\InfraXen\frontend
   $env:VITE_ALLOWED_HOSTS = ".trycloudflare.com"
   npm run dev
   ```
3. **Start the Cloudflare Quick Tunnel:**
   ```powershell
   cd C:\Users\ACER\Documents\InfraXen
   .\scripts\demo\start-demo-tunnel.ps1
   ```
   Copy the generated `https://<random>.trycloudflare.com` URL from the output.

## Stopping the Demo & Returning to Normal Local Dev

Run in another PowerShell window (or press `Ctrl+C` in the tunnel terminal):
```powershell
cd C:\Users\ACER\Documents\InfraXen
.\scripts\demo\stop-demo-tunnel.ps1
```
Then clear `$env:VITE_ALLOWED_HOSTS` / `$env:CORS_ALLOWED_ORIGINS` (or open a fresh terminal) for standard `localhost:5173` development.

## Quick Tunnel Limitations

- `trycloudflare.com` URLs are **ephemeral**: they change every time you restart the tunnel and can be rate-limited (`HTTP 429`) if created repeatedly.
- A **permanent, stable hostname** requires a Cloudflare account, a custom domain managed in Cloudflare DNS, and a named tunnel (`cloudflared tunnel login` + `cloudflared tunnel create`).
