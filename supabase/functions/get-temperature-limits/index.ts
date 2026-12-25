import {
  createAdminClient,
  jsonResponse,
  keysMatch,
} from "../_shared/common.ts";

Deno.serve(async (req: Request) => {
  try {
    if (req.method !== "GET") {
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
