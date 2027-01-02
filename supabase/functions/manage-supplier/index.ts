import {
  createAdminClient,
  EMAIL_REGEX,
  isValidPhone,
  jsonResponse,
  parseJsonObject,
  PERMANENT_BAN_DURATION,
  requireActiveAdmin,
} from "../_shared/common.ts";

Deno.serve(async (req: Request) => {
  try {
    if (req.method !== "POST") {
      return jsonResponse({ code: "METHOD_NOT_ALLOWED", message: "Method not allowed." }, 405);
    }

    const admin = createAdminClient();
    if (!admin) {
      return jsonResponse({ code: "SERVER_ERROR", message: "Server configuration error." }, 500);
    }

    const auth = await requireActiveAdmin(req, admin, {
      forbiddenMessage: "Only administrators can manage suppliers.",
    });
    if (!auth.ok) return auth.response;

    const parsed = await parseJsonObject(req);
    if (!parsed.ok) {
      return jsonResponse(
        parsed.kind === "invalid_json"
          ? { code: "INVALID_JSON", message: "Invalid JSON." }
          : { code: "VALIDATION_ERROR", message: "Invalid request body." },
        400
      );
    }
    const body = parsed.body;

    const action = String(body.action ?? "");
    const supplierId = Number(body.supplier_id);
    if (!Number.isSafeInteger(supplierId) || supplierId <= 0) {
      return jsonResponse({ code: "VALIDATION_ERROR", message: "Valid supplier_id is required." }, 400);
    }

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
      if (!isValidPhone(phone)) {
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

      const fullName = contactPerson.length > 0 ? contactPerson : supplierName;

      // Keep Supabase Auth email and metadata in sync across all linked supplier portal accounts.
      const currentEmail = (existing.email ?? "").trim().toLowerCase();
      const emailChanged = email !== currentEmail;
      for (const uid of linkedUserIds) {
        const authPatch: {
          email?: string;
          email_confirm?: boolean;
          user_metadata: { full_name: string };
        } = {
          user_metadata: { full_name: fullName },
        };
        if (emailChanged) {
          authPatch.email = email;
          authPatch.email_confirm = true;
        }
        const { error: authUpdateErr } = await admin.auth.admin.updateUserById(
          uid,
          authPatch
        );
        if (authUpdateErr) {
          console.error("Failed to sync supplier auth account:", authUpdateErr);
          return jsonResponse(
            {
              code: "EMAIL_SYNC_FAILED",
              message: emailChanged
                ? "Could not update supplier login email. This email may already be in use."
                : "Could not sync supplier portal account details.",
            },
            emailChanged ? 409 : 500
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

      if (linkedUserIds.size > 0) {
        const { error: userUpdateErr } = await admin
          .from("users")
          .update({ full_name: fullName })
          .in("user_id", Array.from(linkedUserIds))
          .eq("role", "SUPPLIER");
        if (userUpdateErr) {
          console.error("Failed to sync public.users.full_name:", userUpdateErr);
        }
      }

      return jsonResponse({ success: true, supplier: updated, message: "Supplier updated." }, 200);
    }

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

      const newStatus = isActive ? "ACTIVE" : "INACTIVE";
      const banDuration = isActive ? "none" : PERMANENT_BAN_DURATION;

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

    if (action === "delete") {
      return jsonResponse(
        {
          code: "DELETE_DISABLED",
          message: "Suppliers cannot be deleted. Set the supplier as inactive instead.",
        },
        405
      );
    }

    return jsonResponse({ code: "UNKNOWN_ACTION", message: "Unknown action." }, 400);
  } catch (error) {
    console.error("manage-supplier error:", error);
    return jsonResponse({ code: "SERVER_ERROR", message: "Internal server error." }, 500);
  }
});
