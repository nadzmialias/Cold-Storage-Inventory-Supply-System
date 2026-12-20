import {
  createAdminClient,
  jsonResponse,
  keysMatch,
  parseJsonObject,
} from "../_shared/common.ts";

Deno.serve(async (req: Request) => {
  try {
    if (req.method !== "POST") {
      return jsonResponse({ success: false, message: "Method not allowed" }, 405);
    }

    const deviceKey = Deno.env.get("IOT_DEVICE_KEY");
    const storageId = Number(Deno.env.get("IOT_STORAGE_ID"));
    const supabase = createAdminClient();

    if (
      !deviceKey ||
      !supabase ||
      !Number.isSafeInteger(storageId) ||
      storageId <= 0
    ) {
      return jsonResponse({ success: false, message: "Server configuration error" }, 500);
    }

    const providedKey = req.headers.get("x-device-key") ?? "";
    if (!(await keysMatch(providedKey, deviceKey))) {
      return jsonResponse({ success: false, message: "Unauthorized device" }, 401);
    }

    const parsed = await parseJsonObject(req);
    if (!parsed.ok) {
      const msg = parsed.kind === "invalid_json" ? "Invalid JSON" : "Invalid request body";
      return jsonResponse({ success: false, message: msg }, 400);
    }

    const { reading_key, temperature } = parsed.body as {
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
