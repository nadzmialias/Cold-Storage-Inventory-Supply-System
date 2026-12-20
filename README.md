# Cold Storage Inventory & Supply System (CSISS)

CSISS is a cold-chain inventory, supply management, and IoT temperature monitoring system built for **BITU3923 Workshop 2 (UTeM)**. It connects an Android Jetpack Compose app, an ESP32 DS18B20 temperature node, and a Supabase (PostgreSQL + Auth + Storage + Edge Functions + Realtime) backend.

## Repository Structure

| Folder | Description |
| :--- | :--- |
| `android/` | Native Android app (Kotlin, Jetpack Compose, Material 3, Supabase KT SDK) |
| `web/` | Supplier invitation password setup for desktop and mobile browsers |
| `iot/csiss_esp32/` | ESP32 firmware reading DS18B20 temperature, driving a 16x2 I2C LCD, and syncing with Supabase |
| `supabase/` | Supabase CLI configuration, database migrations, full live schema snapshot (`schema_snapshot.sql`), and Deno Edge Functions |
| `docs/` | UML diagrams, system architecture, and project documentation |

## Quick Start

### 1. Android App (`android/`)
1. Copy `android/local.properties.example` to `android/local.properties`.
2. Fill in `SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY`, and your local `sdk.dir` (Android Studio sets `sdk.dir` automatically on first open).
3. Open the `android/` directory in Android Studio and run **Sync Project with Gradle Files**.
   - **Build output note:** `android/build.gradle.kts` currently redirects Gradle build artifacts to `%TEMP%/csiss-build/` to avoid local file-locking issues. Always run Gradle Sync after pulling changes so Android Studio installs the freshly built APK rather than any stale local `android/app/build/` folder.
4. Build and run on an Android device/emulator (`minSdk 26`).

### 2. Supabase Backend (`supabase/`)
- **Migrations:** `supabase/migrations/` tracks all recorded remote migrations.
- **Full Live Schema Snapshot:** `supabase/schema_snapshot.sql` captures the complete current PostgreSQL schema (all 15 tables, constraints, indexes, functions, triggers, RLS policies, and the `product-images` bucket).
- **Edge Functions** (shared helpers in `supabase/functions/_shared/common.ts`, import map in `supabase/functions/deno.json`):
  - `supabase/functions/ingest-temperature` (`verify_jwt = false`, device-key authenticated)
  - `supabase/functions/get-temperature-limits` (`verify_jwt = false`, device-key authenticated)
  - `supabase/functions/manage-users` (`verify_jwt = true`, Admin-only)
  - `supabase/functions/invite-supplier` (`verify_jwt = true`, Admin-only; invites suppliers and links portal accounts)
  - `supabase/functions/manage-supplier` (`verify_jwt = true`, Admin-only; updates, toggles status + Auth ban, or deletes suppliers)

### 3. ESP32 Firmware (`iot/csiss_esp32/`)
See [`iot/README.md`](iot/README.md) for wiring, required Arduino libraries, and `secrets.h` setup.

### 4. Supplier Password Setup (`web/`)

1. With a supported Node.js version in `web/` (22.12+ or 24 LTS), run `npm ci`. Add `VITE_SUPABASE_URL` and `VITE_SUPABASE_PUBLISHABLE_KEY` to `web/.env.local` or the host's build environment. Use the Android app's Supabase project and its publishable key.
2. Run `npm run build` and publish `web/dist/` on an HTTPS static host. Open the resulting URL and confirm the page loads. Opening it without an invitation shows the unavailable message.
3. Add the exact page URL to **Supabase → Authentication → URL Configuration → Redirect URLs** and deploy `invite-supplier`. The CSISS production project defaults to the Cloudflare page. To use a different deployment, set `CSISS_SUPPLIER_SETUP_URL` in Edge Function Secrets. Keep the invite email template's `{{ .ConfirmationURL }}` link so Supabase can verify the invitation and redirect to the page.
4. Send a fresh supplier invitation through **Save & Invite**. Open the email link in a desktop or mobile browser, save a password, then sign in to CSISS for Android with the supplier's email and new password.

Other Supabase projects use the Android callback until a web URL is configured. Previously sent invitations keep the redirect they were issued with. Admin and staff invites and Android password recovery continue to use the Android callback.
