import { createClient } from "npm:@supabase/supabase-js@2";

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

function jsonResponse(
  body: Record<string, unknown>,
  status: number
): Response {
  return Response.json(body, { status });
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

Deno.serve(async (req: Request) => {
  try {
    if (req.method !== "POST") {
      return jsonResponse({ code: "METHOD_NOT_ALLOWED", message: "Method not allowed." }, 405);
    }

    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const serviceKey = getServiceKey();
    if (!supabaseUrl || !serviceKey) {
      return jsonResponse({ code: "SERVER_ERROR", message: "Server configuration error." }, 500);
    }

    const token = req.headers
      .get("authorization")
      ?.match(/^Bearer\s+(.+)$/i)?.[1]
      ?.trim();

    if (!token) {
      return jsonResponse({ code: "UNAUTHORIZED", message: "Authentication required." }, 401);
    }

    const admin = createClient(supabaseUrl, serviceKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    // 1. Verify caller is an ACTIVE ADMIN
    const {
      data: { user: caller },
      error: authErr,
    } = await admin.auth.getUser(token);

    if (authErr || !caller) {
      return jsonResponse({ code: "UNAUTHORIZED", message: "Invalid session." }, 401);
    }

    const { data: callerProfile, error: profileErr } = await admin
      .from("users")
      .select("role, status")
      .eq("user_id", caller.id)
      .maybeSingle();

    if (
      profileErr ||
      !callerProfile ||
      callerProfile.status !== "ACTIVE" ||
      callerProfile.role !== "ADMIN"
    ) {
      return jsonResponse(
        { code: "FORBIDDEN", message: "Only administrators can manage suppliers." },
        403
      );
    }

    // 2. Parse request body
    let body: Record<string, unknown>;
    try {
      const parsed = await req.json();
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        return jsonResponse({ code: "VALIDATION_ERROR", message: "Invalid request body." }, 400);
      }
      body = parsed as Record<string, unknown>;
    } catch {
      return jsonResponse({ code: "INVALID_JSON", message: "Invalid JSON." }, 400);
    }

    const action = String(body.action ?? "");
    const supplierId = Number(body.supplier_id);
    if (!Number.isSafeInteger(supplierId) || supplierId <= 0) {
      return jsonResponse({ code: "VALIDATION_ERROR", message: "Valid supplier_id is required." }, 400);
    }

    // Load current supplier & find any linked portal user(s)
    const { data: existing, error: fetchErr } = await admin
      .from("suppliers")
      .select("supplier_id, supplier_name, contact_person, phone, email, address, is_active, created_at, user_id")
      .eq("supplier_id", supplierId)
      .maybeSingle();

    if (fetchErr || !existing) {
      return jsonResponse({ code: "NOT_FOUND", message: "Supplier not found." }, 404);
    }

    const { data: linkedUsers } = await admin
      .from("users")
      .select("user_id")
      .eq("supplier_id", supplierId);

    const linkedUserIds = new Set<string>();
    if (typeof existing.user_id === "string" && existing.user_id.length > 0) {
      linkedUserIds.add(existing.user_id);
    }
    for (const u of linkedUsers ?? []) {
      if (typeof u.user_id === "string" && u.user_id.length > 0) {
        linkedUserIds.add(u.user_id);
      }
    }

    // --- ACTION: UPDATE SUPPLIER ---
    if (action === "update") {
      const supplierName = typeof body.supplier_name === "string" ? body.supplier_name.trim() : "";
      const contactPerson = typeof body.contact_person === "string" ? body.contact_person.trim() : "";
      const phone = typeof body.phone === "string" ? body.phone.trim() : "";
      const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
      const address = typeof body.address === "string" ? body.address.trim() : "";

      if (!supplierName || !phone || !email) {
        return jsonResponse(
          { code: "VALIDATION_ERROR", message: "Supplier name, phone, and email are required." },
          400
        );
      }
      if (supplierName.length > 100 || contactPerson.length > 100) {
        return jsonResponse(
          { code: "VALIDATION_ERROR", message: "Name and contact person must be 100 characters or fewer." },
          400
        );
      }
      const phoneDigits = phone.replace(/\D/g, "");
      if (phone.length > 20 || phoneDigits.length < 7 || phoneDigits.length > 15) {
        return jsonResponse(
          { code: "VALIDATION_ERROR", message: "Enter a valid phone number (7–15 digits, max 20 characters)." },
          400
        );
      }
      if (email.length > 100 || !EMAIL_REGEX.test(email)) {
        return jsonResponse(
          { code: "VALIDATION_ERROR", message: "Please enter a valid email address." },
          400
        );
      }

      // Keep Supabase Auth email in sync when updating a linked supplier's email
      const currentEmail = (existing.email ?? "").trim().toLowerCase();
      if (email !== currentEmail && typeof existing.user_id === "string" && existing.user_id) {
        const { error: authUpdateErr } = await admin.auth.admin.updateUserById(
          existing.user_id,
          { email, email_confirm: true }
        );
        if (authUpdateErr) {
          console.error("Failed to sync supplier auth email:", authUpdateErr);
          return jsonResponse(
            {
              code: "EMAIL_SYNC_FAILED",
              message: "Could not update supplier login email. This email may already be in use.",
            },
            409
          );
        }
      }

      const { data: updated, error: updateErr } = await admin
        .from("suppliers")
        .update({
          supplier_name: supplierName,
          contact_person: contactPerson,
          phone,
          email,
          address,
        })
        .eq("supplier_id", supplierId)
        .select("supplier_id, supplier_name, contact_person, phone, email, address, is_active, created_at")
        .single();

      if (updateErr || !updated) {
        console.error("public.suppliers update failed:", updateErr);
        return jsonResponse({ code: "UPDATE_FAILED", message: "Failed to update supplier." }, 500);
      }

      return jsonResponse({ success: true, supplier: updated, message: "Supplier updated." }, 200);
    }

    // --- ACTION: ACTIVATE / DEACTIVATE SUPPLIER + SYNC PORTAL ACCOUNT ---
    if (action === "status") {
      if (typeof body.is_active !== "boolean") {
        return jsonResponse({ code: "VALIDATION_ERROR", message: "is_active boolean is required." }, 400);
      }
      const isActive = body.is_active;

      const { data: updated, error: updateErr } = await admin
        .from("suppliers")
        .update({ is_active: isActive })
        .eq("supplier_id", supplierId)
        .select("supplier_id, supplier_name, contact_person, phone, email, address, is_active, created_at")
        .single();

      if (updateErr || !updated) {
        console.error("public.suppliers status update failed:", updateErr);
        return jsonResponse({ code: "STATUS_FAILED", message: "Failed to update supplier status." }, 500);
      }

      // Sync linked SUPPLIER portal user status + Supabase Auth ban state
      const newStatus = isActive ? "ACTIVE" : "INACTIVE";
      const banDuration = isActive ? "none" : "876000h";

      for (const uid of linkedUserIds) {
        const { error: uErr } = await admin
          .from("users")
          .update({ status: newStatus })
          .eq("user_id", uid)
          .eq("role", "SUPPLIER");
        if (uErr) console.error("Failed to sync public.users status:", uErr);

        const { error: banErr } = await admin.auth.admin.updateUserById(uid, {
          ban_duration: banDuration,
        });
        if (banErr) console.error("Failed to sync auth ban state:", banErr);
      }

      return jsonResponse(
        {
          success: true,
          supplier: updated,
          message: isActive ? "Supplier activated." : "Supplier deactivated.",
        },
        200
      );
    }

    // --- ACTION: DELETE SUPPLIER + CLEAN UP LINKED PORTAL ACCOUNT ---
    if (action === "delete") {
      // Unlink public.users.supplier_id temporarily only AFTER checking if batches/reorders/claims block delete
      // First check if any business records reference this supplier
      const [batchCheck, reorderCheck, claimCheck] = await Promise.all([
        admin.from("inventory_batches").select("batch_id", { count: "exact", head: true }).eq("supplier_id", supplierId),
        admin.from("reorders").select("id", { count: "exact", head: true }).eq("supplier_id", supplierId),
        admin.from("supplier_claims").select("id", { count: "exact", head: true }).eq("supplier_id", supplierId),
      ]);

      const linkedRecords =
        (batchCheck.count ?? 0) + (reorderCheck.count ?? 0) + (claimCheck.count ?? 0);

      if (linkedRecords > 0) {
        return jsonResponse(
          {
            code: "SUPPLIER_IN_USE",
            message:
              "This supplier is linked to existing batches, reorders, or claims. Deactivate it instead.",
          },
          409
        );
      }

      // Detach users.supplier_id so FK doesn't block supplier delete
      if (linkedUserIds.size > 0) {
        const { error: detachErr } = await admin
          .from("users")
          .update({ supplier_id: null })
          .eq("supplier_id", supplierId);
        if (detachErr) {
          console.error("Failed to detach users.supplier_id:", detachErr);
          return jsonResponse({ code: "DELETE_FAILED", message: "Unable to delete supplier." }, 500);
        }
      }

      const { error: delSupplierErr } = await admin
        .from("suppliers")
        .delete()
        .eq("supplier_id", supplierId);

      if (delSupplierErr) {
        console.error("public.suppliers delete failed:", delSupplierErr);
        // Re-attach supplier_id if delete failed
        for (const uid of linkedUserIds) {
          await admin.from("users").update({ supplier_id: supplierId }).eq("user_id", uid);
        }
        return jsonResponse(
          {
            code: "SUPPLIER_IN_USE",
            message:
              "This supplier is linked to existing records and cannot be deleted. Deactivate it instead.",
          },
          409
        );
      }

      // Clean up linked SUPPLIER auth/profile accounts so email/username aren't permanently orphaned
      for (const uid of linkedUserIds) {
        const { error: delProfileErr } = await admin
          .from("users")
          .delete()
          .eq("user_id", uid)
          .eq("role", "SUPPLIER");

        if (delProfileErr) {
          // If historical rows reference this user_id, deactivate & ban instead of leaving active
          await admin.from("users").update({ status: "INACTIVE" }).eq("user_id", uid);
          await admin.auth.admin.updateUserById(uid, { ban_duration: "876000h" });
        } else {
          const { error: delAuthErr } = await admin.auth.admin.deleteUser(uid);
          if (delAuthErr) console.error("Failed to delete supplier auth account:", delAuthErr);
        }
      }

      return jsonResponse({ success: true, message: "Supplier deleted." }, 200);
    }

    return jsonResponse({ code: "UNKNOWN_ACTION", message: "Unknown action." }, 400);
  } catch (error) {
    console.error("manage-supplier error:", error);
    return jsonResponse({ code: "SERVER_ERROR", message: "Internal server error." }, 500);
  }
});
