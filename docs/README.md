# CSISS Documentation

Project diagrams and reference materials for the **Cold Storage Inventory & Supply System (CSISS)** (BITU3923 Workshop 2, UTeM).

## Diagrams

- [`diagrams/csiss_system_architecture.drawio`](diagrams/csiss_system_architecture.drawio) — End-to-end system architecture (Android app, ESP32 DS18B20 node, Supplier Setup web portal, and Supabase PostgreSQL / Auth / Storage / Realtime / Edge Functions). Open with [diagrams.net](https://app.diagrams.net/) or the VS Code Draw.io extension.

## Related Documentation

- [Repository Overview & Quick Start](../README.md) — Setup instructions for Android, Supabase, ESP32, and the supplier password setup web app.
- [IoT Hardware & Firmware Guide](../iot/README.md) — ESP32 + DS18B20 + 16x2 I2C LCD wiring, libraries, and `secrets.h` configuration.
- [Live Database Schema Snapshot](../supabase/schema_snapshot.sql) — Reference snapshot of all 15 PostgreSQL tables, constraints, indexes, RPCs, triggers, RLS policies, and storage buckets.
