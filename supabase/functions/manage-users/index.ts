import {
  AUTH_CALLBACK_URL,
  createAdminClient,
  EMAIL_REGEX,
  jsonResponse,
  parseJsonObject,
  PERMANENT_BAN_DURATION,
  requireActiveAdmin,
  USERNAME_REGEX,
} from "../_shared/common.ts";

const reply = (message: string, status: number) =>
  jsonResponse({ message }, status);

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return reply("Method not allowed.", 405);
  }

  const admin = createAdminClient();
  if (!admin) {
    return reply("Server configuration error.", 500);
  }

  try {
    const auth = await requireActiveAdmin(req, admin, {
      forbiddenMessage: "Administrator access required.",
      includeCode: false,
    });
    if (!auth.ok) return auth.response;

    const actorId = auth.userId;

    const parsed = await parseJsonObject(req);
    if (!parsed.ok) {
      return reply(parsed.kind === "invalid_json" ? "Invalid JSON." : "Invalid request.", 400);
    }
    const body = parsed.body;
    const action = String(body.action ?? "");

    if (action === "list") {
      const { data: profiles, error } = await admin
        .from("users")
        .select("user_id,username,full_name,role,status,created_at")
        .order("created_at", { ascending: false });

      if (error) throw error;

      const { data: authUsers, error: listError } =
        await admin.auth.admin.listUsers({
          page: 1,
          perPage: 1000,
        });

      if (listError) throw listError;

      const emails = new Map(
        authUsers.users.map((u) => [u.id, u.email ?? ""])
      );

      return jsonResponse({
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

    if (action === "invite") {
      if (fullName.length < 2 || fullName.length > 100) {
        return reply("Full name must contain 2 to 100 characters.", 400);
      }

      if (!USERNAME_REGEX.test(username)) {
        return reply(
          "Username must contain 3 to 40 characters. " +
            "Only letters, numbers, dots, underscores and hyphens are allowed.",
          400
        );
      }

      if (!EMAIL_REGEX.test(email)) {
        return reply("Please enter a valid email address.", 400);
      }

      if (!["ADMIN", "STAFF"].includes(role)) {
        return reply("Please select a valid user role.", 400);
      }

      // Check duplicate username before sending an invitation email.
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
          redirectTo: AUTH_CALLBACK_URL,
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

        return reply("Could not create the user profile. Check the username.", 400);
      }

      return jsonResponse({ message: "Invitation sent successfully." });
    }

    if (!userId) {
      return reply("User ID is required.", 400);
    }

    if (userId === actorId) {
      return reply("You cannot modify your own account here.", 403);
    }

    const { data: target, error: targetError } = await admin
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
        .select("user_id", { count: "exact", head: true })
        .eq("role", "ADMIN")
        .eq("status", "ACTIVE");

      if (error) throw error;
      return (count ?? 0) <= 1;
    }

    if (action === "update") {
      if (target.role === "SUPPLIER") {
        return reply("Supplier profiles are managed in Supplier Management.", 400);
      }

      if (
        fullName.length < 2 ||
        fullName.length > 100 ||
        !USERNAME_REGEX.test(username) ||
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
        return reply("At least one active Administrator is required.", 400);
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

      return jsonResponse({ message: "User updated successfully." });
    }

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
        return reply("Cannot deactivate the last active Administrator.", 400);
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
        ban_duration: isActive ? "none" : PERMANENT_BAN_DURATION,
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

      return jsonResponse({ message: "Status updated successfully." });
    }

    return reply("Unknown action.", 400);
  } catch (error) {
    console.error("User management error:", error);
    return reply("Internal server error.", 500);
  }
});
