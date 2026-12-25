import {
  AUTH_CALLBACK_URL,
  createAdminClient,
  EMAIL_REGEX,
  isValidPhone,
  jsonResponse,
  parseJsonObject,
  requireActiveAdmin,
  USERNAME_REGEX,
} from "../_shared/common.ts";

const CSISS_PROJECT_HOST = "zujynwdptdmnopfhbuxn.supabase.co";
const CSISS_SUPPLIER_SETUP_URL = "https://csiss-supplier-setup.csiss-supplier-setup.workers.dev/";

function isDuplicateEmailError(message: string, status?: number): boolean {
  const lower = message.toLowerCase();
  return (
    (status === 422 &&
      (lower.includes("already") ||
        lower.includes("registered") ||
        lower.includes("exists"))) ||
    lower.includes("already been registered") ||
    lower.includes("already registered") ||
    lower.includes("user already exists") ||
    lower.includes("email_exists")
  );
}

Deno.serve(async (req: Request) => {
  try {
    if (req.method !== "POST") {
      return jsonResponse({ code: "METHOD_NOT_ALLOWED", message: "Method not allowed." }, 405);
    }

    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const supabaseAdmin = createAdminClient();
    if (!supabaseUrl || !supabaseAdmin) {
      return jsonResponse({ code: "SERVER_ERROR", message: "Server configuration error." }, 500);
    }

    const auth = await requireActiveAdmin(req, supabaseAdmin, {
      forbiddenMessage: "Only administrators can add and invite suppliers.",
      missingTokenMessage: "Invalid session.",
    });
    if (!auth.ok) return auth.response;

    const parsed = await parseJsonObject(req);
    if (!parsed.ok) {
      const code = parsed.kind === "invalid_json" ? "INVALID_JSON" : "VALIDATION_ERROR";
      return jsonResponse({ code, message: "Invalid request body." }, 400);
    }
    const body = parsed.body;

    const supplierName = typeof body.supplier_name === "string" ? body.supplier_name.trim() : "";
    const contactPerson = typeof body.contact_person === "string" ? body.contact_person.trim() : "";
    const phone = typeof body.phone === "string" ? body.phone.trim() : "";
    const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    const address = typeof body.address === "string" ? body.address.trim() : "";
    const username = typeof body.username === "string" ? body.username.trim() : "";

    if (!supplierName || !phone || !email || !username) {
      return jsonResponse(
        { code: "VALIDATION_ERROR", message: "Supplier name, username, phone, and email are required." },
        400
      );
    }
    if (supplierName.length > 100 || contactPerson.length > 100) {
      return jsonResponse(
        { code: "VALIDATION_ERROR", message: "Supplier name and contact person must be 100 characters or fewer." },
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
      return jsonResponse({ code: "VALIDATION_ERROR", message: "Please enter a valid email address." }, 400);
    }
    if (!USERNAME_REGEX.test(username)) {
      return jsonResponse(
        {
          code: "VALIDATION_ERROR",
          message: "Username must be 3–40 characters using only letters, numbers, dots, underscores, or hyphens.",
        },
        400
      );
    }

    const { data: existingUsername } = await supabaseAdmin
      .from("users")
      .select("user_id")
      .eq("username", username)
      .maybeSingle();

    if (existingUsername) {
      return jsonResponse(
        { code: "USERNAME_EXISTS", message: "This username is already taken. Please choose another username." },
        409
      );
    }

    const { data: existingSupplierEmail } = await supabaseAdmin
      .from("suppliers")
      .select("supplier_id")
      .ilike("email", email)
      .maybeSingle();

    if (existingSupplierEmail) {
      return jsonResponse(
        { code: "EMAIL_ALREADY_REGISTERED", message: "A supplier with this email already exists." },
        409
      );
    }

    const fullName = contactPerson.length > 0 ? contactPerson : supplierName;

    const setupUrl =
      Deno.env.get("CSISS_SUPPLIER_SETUP_URL")?.trim() ||
      (new URL(supabaseUrl).hostname === CSISS_PROJECT_HOST ? CSISS_SUPPLIER_SETUP_URL : undefined);
    let redirectTo = AUTH_CALLBACK_URL;
    if (setupUrl) {
      const url = new URL(setupUrl);
      if (url.protocol !== "https:" || url.username || url.password || url.hash || url.search) {
        throw new Error("CSISS_SUPPLIER_SETUP_URL must be a clean HTTPS page URL.");
      }
      redirectTo = url.href;
    }

    const { data: inviteData, error: inviteError } =
      await supabaseAdmin.auth.admin.inviteUserByEmail(email, {
        redirectTo,
        data: { full_name: fullName, username },
      });

    if (inviteError || !inviteData?.user?.id) {
      const errMsg = inviteError?.message ?? "Invitation failed";
      if (isDuplicateEmailError(errMsg, inviteError?.status)) {
        return jsonResponse(
          { code: "EMAIL_ALREADY_REGISTERED", message: "An account with this email has already been created." },
          409
        );
      }
      console.error("inviteUserByEmail failed:", inviteError);
      return jsonResponse({ code: "INVITE_FAILED", message: "Failed to send supplier invitation email." }, 500);
    }

    const newUserId = inviteData.user.id;

    const { error: userInsertError } = await supabaseAdmin.from("users").insert({
      user_id: newUserId,
      username,
      full_name: fullName,
      role: "SUPPLIER",
      status: "ACTIVE",
    });

    if (userInsertError) {
      console.error("public.users insert failed:", userInsertError);
      const { error: delAuthErr } = await supabaseAdmin.auth.admin.deleteUser(newUserId);
      if (delAuthErr) console.error("Rollback deleteUser failed:", delAuthErr);

      if (userInsertError.code === "23505") {
        return jsonResponse(
          { code: "USERNAME_EXISTS", message: "This username is already taken. Please choose another username." },
          409
        );
      }
      return jsonResponse({ code: "INVITE_FAILED", message: "Failed to create supplier user profile." }, 500);
    }

    const { data: createdSupplier, error: supplierInsertError } = await supabaseAdmin
      .from("suppliers")
      .insert({
        supplier_name: supplierName,
        contact_person: contactPerson,
        phone,
        email,
        address,
        is_active: true,
        user_id: newUserId,
      })
      .select("supplier_id, supplier_name, contact_person, phone, email, address, is_active, created_at")
      .single();

    if (supplierInsertError || !createdSupplier) {
      console.error("public.suppliers insert failed:", supplierInsertError);
      await supabaseAdmin.from("users").delete().eq("user_id", newUserId);
      await supabaseAdmin.auth.admin.deleteUser(newUserId);
      return jsonResponse({ code: "INVITE_FAILED", message: "Failed to save supplier record after invitation." }, 500);
    }

    const { error: linkError } = await supabaseAdmin
      .from("users")
      .update({ supplier_id: createdSupplier.supplier_id })
      .eq("user_id", newUserId);

    if (linkError) {
      console.error("public.users.supplier_id link failed:", linkError);
      await supabaseAdmin.from("suppliers").delete().eq("supplier_id", createdSupplier.supplier_id);
      await supabaseAdmin.from("users").delete().eq("user_id", newUserId);
      await supabaseAdmin.auth.admin.deleteUser(newUserId);
      return jsonResponse({ code: "INVITE_FAILED", message: "Failed to link supplier portal account." }, 500);
    }

    return jsonResponse(
      { success: true, supplier: createdSupplier, message: "Supplier added and invitation sent." },
      201
    );
  } catch (error) {
    console.error("invite-supplier error:", error);
    return jsonResponse({ code: "SERVER_ERROR", message: "Internal server error." }, 500);
  }
});
