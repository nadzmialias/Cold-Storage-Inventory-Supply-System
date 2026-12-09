import { createClient } from "npm:@supabase/supabase-js@2";

const url = Deno.env.get("SUPABASE_URL") ?? "";

function getSecretKey(): string | undefined {
  try {
    const raw = Deno.env.get("SUPABASE_SECRET_KEYS");
    if (raw) {
      const parsed = JSON.parse(raw) as Record<string, string>;
      if (parsed["default"]) return parsed["default"];
    }
  } catch (err) {
    console.error("Invalid SUPABASE_SECRET_KEYS JSON:", err);
  }
  return Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
}

const reply = (message: string, status: number) =>
  Response.json({ message }, { status });

Deno.serve(async (req) => {
  if (req.method !== "POST") {
    return reply("Method not allowed.", 405);
  }

  const secretKey = getSecretKey();
  if (!url || !secretKey) {
    return reply("Server configuration error.", 500);
  }

  const token = req.headers
    .get("Authorization")
    ?.match(/^Bearer (.+)$/i)?.[1];

  if (!token) {
    return reply("Authentication required.", 401);
  }

  const admin = createClient(url, secretKey, {
    auth: { autoRefreshToken: false, persistSession: false },
  });

  try {
    // Verify the actual authenticated user.
    const { data: authData, error: authError } =
      await admin.auth.getUser(token);

    if (authError || !authData.user) {
      return reply("Invalid session.", 401);
    }

    const actorId = authData.user.id;

    // Check the role from the database.
    const { data: actor, error: actorError } =
      await admin
        .from("users")
        .select("role,status")
        .eq("user_id", actorId)
        .single();

    if (
      actorError ||
      actor?.role !== "ADMIN" ||
      actor?.status !== "ACTIVE"
    ) {
      return reply("Administrator access required.", 403);
    }

    let body: Record<string, unknown>;

    try {
      body = await req.json();
      if (!body || typeof body !== "object" || Array.isArray(body)) {
        return reply("Invalid request.", 400);
      }
    } catch {
      return reply("Invalid JSON.", 400);
    }

    const action = String(body.action ?? "");

    // LIST USERS
    if (action === "list") {
      const { data: profiles, error } = await admin
        .from("users")
        .select(
          "user_id,username,full_name,role,status,created_at"
        )
        .order("created_at", { ascending: false });

      if (error) throw error;

      // Get email addresses from Supabase Auth.
      const { data: authUsers, error: listError } =
        await admin.auth.admin.listUsers({
          page: 1,
          perPage: 1000,
        });

      if (listError) throw listError;

      const emails = new Map(
        authUsers.users.map((u) => [
          u.id,
          u.email ?? "",
        ])
      );

      return Response.json({
        users: (profiles ?? []).map((p) => ({
          ...p,
          email: emails.get(p.user_id) ?? "",
        })),
      });
    }

    const userId = String(body.user_id ?? "");
    const fullName = String(body.full_name ?? "").trim();
    const username = String(body.username ?? "").trim();
    const role = String(body.role ?? "");
    const email = String(body.email ?? "").trim().toLowerCase();

    // CREATE USER THROUGH EMAIL INVITATION
    if (action === "invite") {
      if (fullName.length < 2 || fullName.length > 100) {
        return reply(
          "Full name must contain 2 to 100 characters.",
          400
        );
      }

      if (!/^[A-Za-z0-9._-]{3,40}$/.test(username)) {
        return reply(
          "Username must contain 3 to 40 characters. " +
            "Only letters, numbers, dots, underscores and hyphens are allowed.",
          400
        );
      }

      if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
        return reply(
          "Please enter a valid email address.",
          400
        );
      }

      if (!["ADMIN", "STAFF"].includes(role)) {
        return reply(
          "Please select a valid user role.",
          400
        );
      }

      // Check duplicate username BEFORE sending an invitation email.
      const { data: existingUsername } = await admin
        .from("users")
        .select("user_id")
        .eq("username", username)
        .maybeSingle();

      if (existingUsername) {
        return reply(
          "This username is already taken. Please choose another username.",
          409
        );
      }

      const { data: invited, error: inviteError } =
        await admin.auth.admin.inviteUserByEmail(email, {
          redirectTo: "com.csiss.inventory://auth/callback",
        });

      if (inviteError || !invited.user) {
        const lower = (inviteError?.message ?? "").toLowerCase();
        if (lower.includes("already") || lower.includes("exists")) {
          return reply("An account with this email already exists.", 409);
        }
        return reply("Unable to send invitation email.", 400);
      }

      const { error: insertError } = await admin
        .from("users")
        .insert({
          user_id: invited.user.id,
          username,
          full_name: fullName,
          role,
          status: "ACTIVE",
        });

      if (insertError) {
        const { error: delErr } = await admin.auth.admin.deleteUser(invited.user.id);
        if (delErr) console.error("Rollback deleteUser failed:", delErr);

        return reply(
          "Could not create the user profile. Check the username.",
          400
        );
      }

      return Response.json({
        message: "Invitation sent successfully.",
      });
    }

    if (!userId) {
      return reply("User ID is required.", 400);
    }

    // Do not allow an administrator to modify themselves
    if (userId === actorId) {
      return reply(
        "You cannot modify your own account here.",
        403
      );
    }

    const { data: target, error: targetError } =
      await admin
        .from("users")
        .select("role,status,supplier_id")
        .eq("user_id", userId)
        .single();

    if (targetError || !target) {
      return reply("User not found.", 404);
    }

    async function isLastActiveAdmin(): Promise<boolean> {
      const { count, error } = await admin
        .from("users")
        .select("user_id", {
          count: "exact",
          head: true,
        })
        .eq("role", "ADMIN")
        .eq("status", "ACTIVE");

      if (error) throw error;

      return (count ?? 0) <= 1;
    }

    // UPDATE USER
    if (action === "update") {
      if (target.role === "SUPPLIER") {
        return reply(
          "Supplier profiles are managed in Supplier Management.",
          400
        );
      }

      if (
        fullName.length < 2 ||
        fullName.length > 100 ||
        !/^[A-Za-z0-9._-]{3,40}$/.test(username) ||
        !["ADMIN", "STAFF"].includes(role)
      ) {
        return reply("Invalid user information.", 400);
      }

      if (
        target.role === "ADMIN" &&
        target.status === "ACTIVE" &&
        role !== "ADMIN" &&
        (await isLastActiveAdmin())
      ) {
        return reply(
          "At least one active Administrator is required.",
          400
        );
      }

      const { error } = await admin
        .from("users")
        .update({
          full_name: fullName,
          username,
          role,
        })
        .eq("user_id", userId);

      if (error) {
        return reply("Unable to update user.", 400);
      }

      return Response.json({
        message: "User updated successfully.",
      });
    }

    // ACTIVATE OR DEACTIVATE (+ sync Supabase Auth ban & supplier status)
    if (action === "status") {
      const status = String(body.status ?? "");

      if (!["ACTIVE", "INACTIVE"].includes(status)) {
        return reply("Invalid status.", 400);
      }

      if (
        target.role === "ADMIN" &&
        target.status === "ACTIVE" &&
        status === "INACTIVE" &&
        (await isLastActiveAdmin())
      ) {
        return reply(
          "Cannot deactivate the last active Administrator.",
          400
        );
      }

      const { error } = await admin
        .from("users")
        .update({ status })
        .eq("user_id", userId);

      if (error) {
        return reply("Unable to change user status.", 400);
      }

      const isActive = status === "ACTIVE";
      const { error: banErr } = await admin.auth.admin.updateUserById(userId, {
        ban_duration: isActive ? "none" : "876000h",
      });
      if (banErr) {
        console.error("Failed to sync auth ban state:", banErr);
      }

      if (target.role === "SUPPLIER") {
        if (target.supplier_id) {
          await admin
            .from("suppliers")
            .update({ is_active: isActive })
            .eq("supplier_id", target.supplier_id);
        }
        await admin
          .from("suppliers")
          .update({ is_active: isActive })
          .eq("user_id", userId);
      }

      return Response.json({
        message: "Status updated successfully.",
      });
    }

    return reply("Unknown action.", 400);
  } catch (error) {
    console.error("User management error:", error);
    return reply("Internal server error.", 500);
  }
});
