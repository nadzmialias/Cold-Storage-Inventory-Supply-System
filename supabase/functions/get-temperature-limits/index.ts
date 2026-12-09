import { createClient } from "npm:@supabase/supabase-js@2";

async function keysMatch(a: string, b: string): Promise<boolean> {
  const encoder = new TextEncoder();
  const [hashA, hashB] = await Promise.all([
    crypto.subtle.digest("SHA-256", encoder.encode(a)),
    crypto.subtle.digest("SHA-256", encoder.encode(b)),
  ]);
  const left = new Uint8Array(hashA);
  const right = new Uint8Array(hashB);

  let difference = 0;
  for (let i = 0; i < left.length; i++) {
    difference |= left[i] ^ right[i];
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
    if (req.method !== "GET") {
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

    const supabase = createClient(supabaseUrl, serverKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    const { data, error } = await supabase
      .from("storage_areas")
      .select("min_temperature,max_temperature")
      .eq("storage_id", storageId)
      .eq("is_active", true)
      .single();

    if (error || !data) {
      console.error("Unable to load temperature limits:", error);
      return jsonResponse({ success: false, message: "Unable to load temperature limits" }, 500);
    }

    const min = Number(data.min_temperature);
    const max = Number(data.max_temperature);
    if (!Number.isFinite(min) || !Number.isFinite(max) || min >= max) {
      return jsonResponse({ success: false, message: "Invalid configured limits" }, 500);
    }

    // Plain text avoids adding a JSON parsing library to the ESP32 firmware.
    return new Response(String(min) + "," + String(max) + "\n", {
      status: 200,
      headers: {
        "content-type": "text/plain; charset=utf-8",
        "cache-control": "no-store",
      },
    });
  } catch (error) {
    console.error("Temperature limit retrieval failed:", error);
    return jsonResponse({ success: false, message: "Internal server error" }, 500);
  }
});
