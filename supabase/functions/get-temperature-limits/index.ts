import { createClient } from "npm:@supabase/supabase-js@2";

// Uses the same ESP32 key and storage-area configuration as ingest-temperature.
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

Deno.serve(async (req: Request) => {
  if (req.method !== "GET") {
    return Response.json({ success: false, message: "Method not allowed" }, { status: 405 });
  }

  const deviceKey = Deno.env.get("IOT_DEVICE_KEY");
  const storageId = Number(Deno.env.get("IOT_STORAGE_ID"));
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const secretKeys: Record<string, string> = JSON.parse(
    Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}",
  );
  const serverKey =
    secretKeys["default"] ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");

  if (
    !deviceKey || !supabaseUrl || !serverKey ||
    !Number.isSafeInteger(storageId) || storageId <= 0
  ) {
    return Response.json({ success: false, message: "Server configuration error" }, { status: 500 });
  }

  const providedKey = req.headers.get("x-device-key") ?? "";
  if (!(await keysMatch(providedKey, deviceKey))) {
    return Response.json({ success: false, message: "Unauthorized device" }, { status: 401 });
  }

  try {
    const supabase = createClient(supabaseUrl, serverKey);
    const { data, error } = await supabase
      .from("storage_areas")
      .select("min_temperature,max_temperature")
      .eq("storage_id", storageId)
      .eq("is_active", true)
      .single();

    if (error || !data) {
      console.error("Unable to load temperature limits:", error);
      return Response.json({ success: false, message: "Unable to load temperature limits" }, { status: 500 });
    }

    const min = Number(data.min_temperature);
    const max = Number(data.max_temperature);
    if (!Number.isFinite(min) || !Number.isFinite(max) || min >= max) {
      return Response.json({ success: false, message: "Invalid configured limits" }, { status: 500 });
    }

    // Plain text avoids adding a JSON parsing library to the ESP32 firmware.
    return new Response(`${min},${max}\n`, {
      status: 200,
      headers: {
        "content-type": "text/plain; charset=utf-8",
        "cache-control": "no-store",
      },
    });
  } catch (error) {
    console.error("Temperature limit retrieval failed:", error);
    return Response.json({ success: false, message: "Internal server error" }, { status: 500 });
  }
});
