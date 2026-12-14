import { createClient } from "npm:@supabase/supabase-js@2";

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const AUTH_CALLBACK_URL = "com.csiss.inventory://auth/callback";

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
  const secretKeys = JSON.parse(
    Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}"
  );
  return (
    secretKeys["default"] ??
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")
  );
}

function isDuplicateEmailError(message: string, status?: number): boolean {
  const lower = message.toLowerCase();
  return (
    status === 422 &&
    (lower.includes("already") || lower.includes("registered") || lower.includes("exists"))
  ) ||
    lower.includes("already been registered") ||
    lower.includes("already registered") ||
    lower.includes("user already exists") ||
    lower.includes("email_exists");
}

async function emailAlreadyExists(
  supabaseAdmin: ReturnType<typeof createClient>,
  email: string
): Promise<boolean> {
  const perPage = 200;
  for (let page = 1; page <= 50; page++) {
    const { data, error } = await supabaseAdmin.auth.admin.listUsers({
      page,
      perPage,
    });
    if (error || !data?.users?.length) {
      break;
    }
    if (data.users.some((u) => u.email?.toLowerCase() === email)) {
      return true;
    }
    if (data.users.length < perPage) {
      break;
    }
  }
  return false;
}

Deno.serve(async (req: Request) => {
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

  const authHeader = req.headers.get("authorization") ?? "";
  const token = authHeader.replace(/^Bearer\s+/i, "").trim();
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

  // 2. Parse & validate payload
  let body: InviteSupplierRequest;
  try {
    body = (await req.json()) as InviteSupplierRequest;
  } catch {
    return jsonResponse(
      { code: "INVALID_JSON", message: "Invalid request body." },
      400
    );
  }

  if (!body || typeof body !== "object") {
    return jsonResponse(
      { code: "VALIDATION_ERROR", message: "Invalid request body." },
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

  if (!EMAIL_REGEX.test(email)) {
    return jsonResponse(
      { code: "VALIDATION_ERROR", message: "Please enter a valid email address." },
      400
    );
  }

  if (username.length < 3 || username.length > 50 || /\s/.test(username)) {
    return jsonResponse(
      {
        code: "VALIDATION_ERROR",
        message: "Username must be 3–50 characters with no spaces.",
      },
      400
    );
  }

  // 3. Reject duplicate username or already-registered email before mutating anything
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

  if (await emailAlreadyExists(supabaseAdmin, email)) {
    return jsonResponse(
      {
        code: "EMAIL_ALREADY_REGISTERED",
        message: "An account with this email has already been created.",
      },
      409
    );
  }

  const fullName = contactPerson.length > 0 ? contactPerson : supplierName;

  // 4. Send invitation email as SUPPLIER
  const { data: inviteData, error: inviteError } =
    await supabaseAdmin.auth.admin.inviteUserByEmail(email, {
      redirectTo: AUTH_CALLBACK_URL,
      data: {
        full_name: fullName,
        username,
        role: "SUPPLIER",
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
    await supabaseAdmin.auth.admin.deleteUser(newUserId);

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

  // 6. Create public.suppliers record linked to newUserId (rollback both on failure)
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
    await supabaseAdmin.from("users").delete().eq("user_id", newUserId);
    await supabaseAdmin.auth.admin.deleteUser(newUserId);

    return jsonResponse(
      {
        code: "INVITE_FAILED",
        message: "Failed to save supplier record after invitation.",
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
});
