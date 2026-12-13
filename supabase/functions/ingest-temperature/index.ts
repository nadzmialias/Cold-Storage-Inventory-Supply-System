import { createClient } from "npm:@supabase/supabase-js@2";

async function keysMatch(a: string, b: string): Promise<boolean> {
  const encoder = new TextEncoder();
  const [hashA, hashB] = await Promise.all([
    crypto.subtle.digest("SHA-256", encoder.encode(a)),
    crypto.subtle.digest("SHA-256", encoder.encode(b)),
  ]);
  const bytesA = new Uint8Array(hashA);
  const bytesB = new Uint8Array(hashB);

  let difference = 0;
  for (let i = 0; i < bytesA.length; i++) {
    difference |= bytesA[i] ^ bytesB[i];
  }
  return difference === 0;
}

function getServiceKey(): string | undefined {
  try {
    const raw = Deno.env.get("SUPABASE_SECRET_KEYS");
    if (raw) {
      const secretKeys = JSON.parse(raw) as Record<string, string>;
      if (secretKeys["default"]) return secretKeys["default"];
    }
  } catch (err) {
    console.error("Invalid SUPABASE_SECRET_KEYS JSON:", err);
  }
  return Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
}

function jsonResponse(body: Record<string, unknown>, status: number): Response {
  return Response.json(body, {
    status,
    headers: { "cache-control": "no-store" },
  });
}

Deno.serve(async (req: Request) => {
  try {
    if (req.method !== "POST") {
      return jsonResponse({ success: false, message: "Method not allowed" }, 405);
    }

    const deviceKey = Deno.env.get("IOT_DEVICE_KEY");
    const storageId = Number(Deno.env.get("IOT_STORAGE_ID"));
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const serverKey = getServiceKey();

    if (
      !deviceKey ||
      !supabaseUrl ||
      !serverKey ||
      !Number.isSafeInteger(storageId) ||
      storageId <= 0
    ) {
      return jsonResponse({ success: false, message: "Server configuration error" }, 500);
    }

    const providedKey = req.headers.get("x-device-key") ?? "";
    if (!(await keysMatch(providedKey, deviceKey))) {
      return jsonResponse({ success: false, message: "Unauthorized device" }, 401);
    }

    let body: unknown;
    try {
      body = await req.json();
    } catch {
      return jsonResponse({ success: false, message: "Invalid JSON" }, 400);
    }

    if (!body || typeof body !== "object" || Array.isArray(body)) {
      return jsonResponse({ success: false, message: "Invalid request body" }, 400);
    }

    const { reading_key, temperature } = body as {
      reading_key?: unknown;
      temperature?: unknown;
    };

    if (
      typeof reading_key !== "string" ||
      !/^[A-Za-z0-9_-]{1,80}$/.test(reading_key) ||
      typeof temperature !== "number" ||
      !Number.isFinite(temperature) ||
      temperature < -55 ||
      temperature > 125
    ) {
      return jsonResponse(
        { success: false, message: "Invalid temperature or reading key" },
        400
      );
    }

    const supabase = createClient(supabaseUrl, serverKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    const { data, error } = await supabase.rpc("ingest_temperature", {
      p_storage_id: storageId,
      p_reading_key: reading_key,
      p_temperature: temperature,
    });

    if (error || !data?.[0]) {
      console.error("Database operation failed:", error);
      return jsonResponse({ success: false, message: "Unable to save reading" }, 500);
    }

    return jsonResponse(
      { success: true, ...data[0] },
      data[0].is_duplicate ? 200 : 201
    );
  } catch (error) {
    console.error("Temperature processing failed:", error);
    return jsonResponse({ success: false, message: "Internal server error" }, 500);
  }
});
