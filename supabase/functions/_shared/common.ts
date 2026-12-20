import { createClient, type SupabaseClient } from "@supabase/supabase-js";

export const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
export const USERNAME_REGEX = /^[A-Za-z0-9._-]{3,40}$/;
export const AUTH_CALLBACK_URL = "com.csiss.inventory://auth/callback";
export const PERMANENT_BAN_DURATION = "876000h";

export function jsonResponse(
  body: Record<string, unknown>,
  status = 200
): Response {
  return Response.json(body, {
    status,
    headers: { "cache-control": "no-store" },
  });
}

export function getServiceKey(): string | undefined {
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

export function createAdminClient(): SupabaseClient | null {
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceKey = getServiceKey();
  if (!supabaseUrl || !serviceKey) return null;

  return createClient(supabaseUrl, serviceKey, {
    auth: { autoRefreshToken: false, persistSession: false },
  });
}

export async function keysMatch(a: string, b: string): Promise<boolean> {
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

export function isValidPhone(phone: string): boolean {
  const digits = phone.replace(/\D/g, "");
  return phone.length <= 20 && digits.length >= 7 && digits.length <= 15;
}

export async function parseJsonObject(
  req: Request
): Promise<
  | { ok: true; body: Record<string, unknown> }
  | { ok: false; kind: "invalid_json" | "invalid_body" }
> {
  let parsed: unknown;
  try {
    parsed = await req.json();
  } catch {
    return { ok: false, kind: "invalid_json" };
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    return { ok: false, kind: "invalid_body" };
  }
  return { ok: true, body: parsed as Record<string, unknown> };
}

export type AdminAuthResult =
  | { ok: true; userId: string }
  | { ok: false; response: Response };

export async function requireActiveAdmin(
  req: Request,
  admin: SupabaseClient,
  options: {
    forbiddenMessage: string;
    includeCode?: boolean;
    missingTokenMessage?: string;
  }
): Promise<AdminAuthResult> {
  const includeCode = options.includeCode ?? true;
  const fail = (
    code: string,
    message: string,
    status: number
  ): AdminAuthResult => ({
    ok: false,
    response: jsonResponse(includeCode ? { code, message } : { message }, status),
  });

  const token = req.headers
    .get("authorization")
    ?.match(/^Bearer\s+(.+)$/i)?.[1]
    ?.trim();

  if (!token) {
    return fail(
      "UNAUTHORIZED",
      options.missingTokenMessage ?? "Authentication required.",
      401
    );
  }

  const {
    data: { user: caller },
    error: authErr,
  } = await admin.auth.getUser(token);

  if (authErr || !caller) {
    return fail("UNAUTHORIZED", "Invalid session.", 401);
  }

  const { data: profile, error: profileErr } = await admin
    .from("users")
    .select("role, status")
    .eq("user_id", caller.id)
    .maybeSingle();

  if (
    profileErr ||
    !profile ||
    profile.status !== "ACTIVE" ||
    profile.role !== "ADMIN"
  ) {
    return fail("FORBIDDEN", options.forbiddenMessage, 403);
  }

  return { ok: true, userId: caller.id };
}
