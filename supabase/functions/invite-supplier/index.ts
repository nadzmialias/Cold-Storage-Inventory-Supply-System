import { createClient } from "npm:@supabase/supabase-js@2";

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const USERNAME_REGEX = /^[A-Za-z0-9._-]{3,40}$/;
const AUTH_CALLBACK_URL = "com.csiss.inventory://auth/callback";
const CSISS_PROJECT_HOST = "zujynwdptdmnopfhbuxn.supabase.co";
const CSISS_SUPPLIER_SETUP_URL = "https://csiss-supplier-setup.csiss-supplier-setup.workers.dev/";

interface InviteSupplierRequest {
  supplier_name?: unknown;
  contact_person?: unknown;
  phone?: unknown;
  email?: unknown;
  address?: unknown;
  username?: unknown;
}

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
      return jsonResponse(
        { code: "METHOD_NOT_ALLOWED", message: "Method not allowed." },
        405
      );
    }

    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const serviceKey = getServiceKey();
    if (!supabaseUrl || !serviceKey) {
      return jsonResponse(
        { code: "SERVER_ERROR", message: "Server configuration error." },
        500
      );
    }

    const token = req.headers
      .get("authorization")
      ?.match(/^Bearer\s+(.+)$/i)?.[1]
      ?.trim();

    if (!token) {
      return jsonResponse(
        { code: "UNAUTHORIZED", message: "Invalid session." },
        401
      );
    }

    const supabaseAdmin = createClient(supabaseUrl, serviceKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    // 1. Verify caller session and require ACTIVE ADMIN
    const {
      data: { user: caller },
      error: callerAuthError,
    } = await supabaseAdmin.auth.getUser(token);

    if (callerAuthError || !caller) {
      return jsonResponse(
        { code: "UNAUTHORIZED", message: "Invalid session." },
        401
      );
    }

    const { data: callerProfile, error: profileError } = await supabaseAdmin
      .from("users")
      .select("role, status")
      .eq("user_id", caller.id)
      .maybeSingle();

    if (
      profileError ||
      !callerProfile ||
      callerProfile.status !== "ACTIVE" ||
      callerProfile.role !== "ADMIN"
    ) {
      return jsonResponse(
        {
          code: "FORBIDDEN",
          message: "Only administrators can add and invite suppliers.",
        },
        403
      );
    }

    // 2. Parse & validate payload BEFORE sending any invitation email
    let body: InviteSupplierRequest;
    try {
      const parsed = await req.json();
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        return jsonResponse(
          { code: "VALIDATION_ERROR", message: "Invalid request body." },
          400
        );
      }
      body = parsed as InviteSupplierRequest;
    } catch {
      return jsonResponse(
        { code: "INVALID_JSON", message: "Invalid request body." },
        400
      );
    }

    const supplierName =
      typeof body.supplier_name === "string" ? body.supplier_name.trim() : "";
    const contactPerson =
      typeof body.contact_person === "string" ? body.contact_person.trim() : "";
    const phone = typeof body.phone === "string" ? body.phone.trim() : "";
    const email =
      typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    const address = typeof body.address === "string" ? body.address.trim() : "";
    const username =
      typeof body.username === "string" ? body.username.trim() : "";

    if (!supplierName || !phone || !email || !username) {
      return jsonResponse(
        {
          code: "VALIDATION_ERROR",
          message: "Supplier name, username, phone, and email are required.",
        },
        400
      );
    }

    if (supplierName.length > 100) {
      return jsonResponse(
        {
          code: "VALIDATION_ERROR",
          message: "Supplier name must be 100 characters or fewer.",
        },
        400
      );
    }

    if (contactPerson.length > 100) {
      return jsonResponse(
        {
          code: "VALIDATION_ERROR",
          message: "Contact person must be 100 characters or fewer.",
        },
        400
      );
    }

    const phoneDigits = phone.replace(/\D/g, "");
    if (phone.length > 20 || phoneDigits.length < 7 || phoneDigits.length > 15) {
      return jsonResponse(
        {
          code: "VALIDATION_ERROR",
          message: "Enter a valid phone number (7–15 digits, max 20 characters).",
        },
        400
      );
    }

    if (email.length > 100 || !EMAIL_REGEX.test(email)) {
      return jsonResponse(
        { code: "VALIDATION_ERROR", message: "Please enter a valid email address." },
        400
      );
    }

    if (!USERNAME_REGEX.test(username)) {
      return jsonResponse(
        {
          code: "VALIDATION_ERROR",
          message:
            "Username must be 3–40 characters using only letters, numbers, dots, underscores, or hyphens.",
        },
        400
      );
    }

    // 3. Reject duplicate username or existing supplier email before emailing
    const { data: existingUsername } = await supabaseAdmin
      .from("users")
      .select("user_id")
      .eq("username", username)
      .maybeSingle();

    if (existingUsername) {
      return jsonResponse(
        {
          code: "USERNAME_EXISTS",
          message: "This username is already taken. Please choose another username.",
        },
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
        {
          code: "EMAIL_ALREADY_REGISTERED",
          message: "A supplier with this email already exists.",
        },
        409
      );
    }

    const fullName = contactPerson.length > 0 ? contactPerson : supplierName;

    // 4. Send invitation email (do NOT store role in user-editable user_metadata)
    const setupUrl = Deno.env.get("CSISS_SUPPLIER_SETUP_URL")?.trim() ||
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
        data: {
          full_name: fullName,
          username,
        },
      });

    if (inviteError || !inviteData?.user?.id) {
      const errMsg = inviteError?.message ?? "Invitation failed";
      if (isDuplicateEmailError(errMsg, inviteError?.status)) {
        return jsonResponse(
          {
            code: "EMAIL_ALREADY_REGISTERED",
            message: "An account with this email has already been created.",
          },
          409
        );
      }

      console.error("inviteUserByEmail failed:", inviteError);
      return jsonResponse(
        {
          code: "INVITE_FAILED",
          message: "Failed to send supplier invitation email.",
        },
        500
      );
    }

    const newUserId = inviteData.user.id;

    // 5. Create public.users record (rollback auth user on failure)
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
          {
            code: "USERNAME_EXISTS",
            message: "This username is already taken. Please choose another username.",
          },
          409
        );
      }

      return jsonResponse(
        {
          code: "INVITE_FAILED",
          message: "Failed to create supplier user profile.",
        },
        500
      );
    }

    // 6. Create public.suppliers record linked to newUserId
    const { data: createdSupplier, error: supplierInsertError } =
      await supabaseAdmin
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
        .select(
          "supplier_id, supplier_name, contact_person, phone, email, address, is_active, created_at"
        )
        .single();

    if (supplierInsertError || !createdSupplier) {
      console.error("public.suppliers insert failed:", supplierInsertError);
      const { error: delUserErr } = await supabaseAdmin
        .from("users")
        .delete()
        .eq("user_id", newUserId);
      if (delUserErr) console.error("Rollback public.users delete failed:", delUserErr);
      const { error: delAuthErr } = await supabaseAdmin.auth.admin.deleteUser(newUserId);
      if (delAuthErr) console.error("Rollback auth deleteUser failed:", delAuthErr);

      return jsonResponse(
        {
          code: "INVITE_FAILED",
          message: "Failed to save supplier record after invitation.",
        },
        500
      );
    }

    // 7. Link public.users.supplier_id -> createdSupplier.supplier_id so Reorder & Claims stay synced
    const { error: linkError } = await supabaseAdmin
      .from("users")
      .update({ supplier_id: createdSupplier.supplier_id })
      .eq("user_id", newUserId);

    if (linkError) {
      console.error("public.users.supplier_id link failed:", linkError);
      await supabaseAdmin
        .from("suppliers")
        .delete()
        .eq("supplier_id", createdSupplier.supplier_id);
      await supabaseAdmin.from("users").delete().eq("user_id", newUserId);
      await supabaseAdmin.auth.admin.deleteUser(newUserId);

      return jsonResponse(
        {
          code: "INVITE_FAILED",
          message: "Failed to link supplier portal account.",
        },
        500
      );
    }

    return jsonResponse(
      {
        success: true,
        supplier: createdSupplier,
        message: "Supplier added and invitation sent.",
      },
      201
    );
  } catch (error) {
    console.error("invite-supplier error:", error);
    return jsonResponse(
      { code: "SERVER_ERROR", message: "Internal server error." },
      500
    );
  }
});
