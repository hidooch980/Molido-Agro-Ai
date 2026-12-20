import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2.49.4";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SUPABASE_ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

const USERNAME_RE = /^[A-Za-z0-9_.-]{3,64}$/;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const VALID_SYNC_OPS = new Set(["CREATE", "UPDATE", "DELETE"]);
const VALID_LEAD_STAGES = new Set(["NEW", "QUALIFIED", "PROPOSAL", "WON", "LOST"]);
const VALID_ACTIVITY_TYPES = new Set(["CALL", "EMAIL", "MEETING", "TASK", "NOTE", "VISIT"]);

const CORS_HEADERS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-approval-token",
  "Access-Control-Allow-Methods": "GET, POST, PUT, PATCH, DELETE, OPTIONS",
};

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      ...CORS_HEADERS,
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

function errorJson(detail: string, status: number): Response {
  return json({ detail }, status);
}

function normalizeRoutePath(pathname: string): string {
  let p = pathname.replace(/\/+$/, "") || "/";
  p = p.replace(/^\/functions\/v1\/agro-api(?=\/|$)/, "");
  p = p.replace(/^\/agro-api(?=\/|$)/, "");
  return p || "/";
}

function normalizeEmailAndUsername(raw: string): { email: string; username: string } | null {
  const trimmed = raw.trim();
  if (!trimmed) return null;
  if (trimmed.includes("@")) {
    if (!EMAIL_RE.test(trimmed) || trimmed.length > 128) return null;
    const email = trimmed.toLowerCase();
    const localPart = email.split("@")[0];
    return { email, username: localPart };
  }
  if (!USERNAME_RE.test(trimmed)) return null;
  const username = trimmed;
  return { email: `${trimmed.toLowerCase()}@agro.molido.local`, username };
}

function createAnonClient(): SupabaseClient {
  return createClient(SUPABASE_URL, SUPABASE_ANON_KEY, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

function createAdminClient(): SupabaseClient {
  return createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

function createUserClient(token: string): SupabaseClient {
  return createClient(SUPABASE_URL, SUPABASE_ANON_KEY, {
    global: { headers: { Authorization: `Bearer ${token}` } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

async function sha256Hex(text: string): Promise<string> {
  const bytes = new TextEncoder().encode(text);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function parseBody(req: Request): Promise<Record<string, unknown> | null> {
  try {
    const raw = await req.text();
    if (!raw.trim()) return {};
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : null;
  } catch {
    return null;
  }
}

interface AuthContext {
  token: string;
  userId: string;
  email: string;
  userClient: SupabaseClient;
}

async function requireAuth(req: Request): Promise<AuthContext | Response> {
  const authHeader = req.headers.get("Authorization") ?? "";
  const match = authHeader.match(/^Bearer\s+(.+)$/i);
  if (!match) {
    return errorJson("توکن احراز هویت ارسال نشده است.", 401);
  }
  const token = match[1].trim();
  if (!token) {
    return errorJson("توکن احراز هویت معتبر نیست.", 401);
  }
  const userClient = createUserClient(token);
  const { data, error } = await userClient.auth.getUser(token);
  if (error || !data?.user) {
    return errorJson("نشست کاربری نامعتبر یا منقضی شده است.", 401);
  }
  return {
    token,
    userId: data.user.id,
    email: data.user.email ?? "",
    userClient,
  };
}

async function readProfile(userClient: SupabaseClient, userId: string, fallbackEmail: string) {
  const { data } = await userClient
    .from("profiles")
    .select("username, full_name, role, team_role_label, workspace_owner_id")
    .eq("id", userId)
    .maybeSingle();
  const fallbackUsername = fallbackEmail.includes("@") ? fallbackEmail.split("@")[0] : userId;
  return {
    username: (data?.username as string | undefined) || fallbackUsername,
    fullName: (data?.full_name as string | undefined) || "",
    role: (data?.role as string | undefined) || "OWNER",
    teamRole: (data?.team_role_label as string | undefined) || "",
    workspaceOwnerId: (data?.workspace_owner_id as string | undefined) || null,
  };
}

// ---------------------------------------------------------------------------
// Auth handlers
// ---------------------------------------------------------------------------

async function handleRegister(req: Request): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست JSON معتبر نیست.", 400);

  const rawUsername = String(body.username ?? "").trim();
  const password = String(body.password ?? "");
  const identity = normalizeEmailAndUsername(rawUsername);
  if (!identity) {
    return errorJson("نام کاربری باید بین ۳ تا ۶۴ نویسه مجاز یا یک ایمیل معتبر باشد.", 400);
  }
  if (password.length < 12 || password.length > 256) {
    return errorJson("گذرواژه باید بین ۱۲ تا ۲۵۶ نویسه باشد.", 400);
  }

  const admin = createAdminClient();
  const { data: created, error: createErr } = await admin.auth.admin.createUser({
    email: identity.email,
    password,
    email_confirm: true,
    app_metadata: { role: "OWNER" },
    user_metadata: { username: identity.username },
  });

  if (createErr || !created?.user) {
    const msg = (createErr?.message ?? "").toLowerCase();
    if (msg.includes("already") || msg.includes("exists") || msg.includes("registered")) {
      return errorJson("این نام کاربری قبلاً ثبت شده است.", 409);
    }
    return errorJson("ساخت حساب کاربری انجام نشد.", 400);
  }

  const anon = createAnonClient();
  const { data: signedIn, error: signInErr } = await anon.auth.signInWithPassword({
    email: identity.email,
    password,
  });

  if (signInErr || !signedIn.session) {
    return errorJson("حساب ساخته شد اما ورود خودکار انجام نشد.", 500);
  }

  const accessToken = signedIn.session.access_token;
  const userId = created.user.id;
  const userClient = createUserClient(accessToken);

  await userClient.from("profiles").upsert(
    {
      id: userId,
      username: identity.username,
      full_name: String(body.fullName ?? "").trim(),
      role: "OWNER",
      updated_at: new Date().toISOString(),
    },
    { onConflict: "id" },
  );

  return json(
    {
      accessToken,
      tokenType: "Bearer",
      expiresIn: signedIn.session.expires_in ?? 3600,
      userId,
      username: identity.username,
      role: "OWNER",
    },
    201,
  );
}

async function handleLogin(req: Request): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست JSON معتبر نیست.", 400);

  const rawUsername = String(body.username ?? "").trim();
  const password = String(body.password ?? "");
  const identity = normalizeEmailAndUsername(rawUsername);
  if (!identity || !password) {
    return errorJson("نام کاربری یا گذرواژه نادرست است.", 401);
  }

  const anon = createAnonClient();
  const { data, error } = await anon.auth.signInWithPassword({
    email: identity.email,
    password,
  });

  if (error || !data.session || !data.user) {
    return errorJson("نام کاربری یا گذرواژه نادرست است.", 401);
  }

  const accessToken = data.session.access_token;
  const userClient = createUserClient(accessToken);
  const profile = await readProfile(userClient, data.user.id, data.user.email ?? identity.email);

  return json({
    accessToken,
    tokenType: "Bearer",
    expiresIn: data.session.expires_in ?? 3600,
    userId: data.user.id,
    username: profile.username,
    role: profile.role,
  });
}

async function handleLogout(auth: AuthContext): Promise<Response> {
  const admin = createAdminClient();
  await admin.auth.admin.signOut(auth.token).catch(() => {});
  return json({ status: "ok" });
}

async function handleMe(auth: AuthContext): Promise<Response> {
  const profile = await readProfile(auth.userClient, auth.userId, auth.email);
  return json({
    userId: auth.userId,
    username: profile.username,
    fullName: profile.fullName,
    role: profile.role,
    teamRole: profile.teamRole,
    workspaceOwnerId: profile.workspaceOwnerId,
  });
}

async function handleChangePassword(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست JSON معتبر نیست.", 400);

  const currentPassword = String(body.currentPassword ?? "");
  const newPassword = String(body.newPassword ?? "");
  if (newPassword.length < 12 || newPassword.length > 256) {
    return errorJson("گذرواژه جدید باید بین ۱۲ تا ۲۵۶ نویسه باشد.", 400);
  }

  const anon = createAnonClient();
  const { error: verifyErr } = await anon.auth.signInWithPassword({
    email: auth.email,
    password: currentPassword,
  });
  if (verifyErr) {
    return errorJson("گذرواژه فعلی نادرست است.", 401);
  }

  const admin = createAdminClient();
  const { error: updateErr } = await admin.auth.admin.updateUserById(auth.userId, {
    password: newPassword,
  });
  if (updateErr) {
    return errorJson("تغییر گذرواژه انجام نشد.", 400);
  }

  return json({ status: "ok" });
}

// ---------------------------------------------------------------------------
// Sync handlers (RLS strictly enforced via auth.userClient)
// ---------------------------------------------------------------------------

async function handleSyncPush(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body || !Array.isArray(body.operations)) {
    return errorJson("فهرست operations معتبر نیست.", 400);
  }

  const ops = body.operations as Record<string, unknown>[];
  if (ops.length > 200) {
    return errorJson("تعداد عملیات در هر بسته بیش از حد مجاز است.", 400);
  }

  const results: Record<string, unknown>[] = [];
  for (const op of ops) {
    const idempotencyKey = String(op.idempotencyKey ?? "").trim();
    const entityType = String(op.entityType ?? "").trim();
    const entityId = String(op.entityId ?? "").trim();
    const operation = String(op.operation ?? "UPDATE").trim().toUpperCase();
    const baseVersion = Number(op.baseVersion ?? 0);
    const payload =
      op.payload && typeof op.payload === "object" && !Array.isArray(op.payload)
        ? (op.payload as Record<string, unknown>)
        : {};

    if (!idempotencyKey || !entityType || !entityId || !VALID_SYNC_OPS.has(operation) || !Number.isFinite(baseVersion)) {
      results.push({
        idempotencyKey,
        entityType,
        entityId,
        status: "rejected",
        detail: "Invalid sync operation",
      });
      continue;
    }

    // 1. Check idempotency ledger
    const { data: existingOp } = await auth.userClient
      .from("sync_operations")
      .select("result")
      .eq("user_id", auth.userId)
      .eq("idempotency_key", idempotencyKey)
      .maybeSingle();

    if (existingOp?.result) {
      results.push(existingOp.result as Record<string, unknown>);
      continue;
    }

    // 2. Check current record version
    const { data: currentRecord } = await auth.userClient
      .from("sync_records")
      .select("version")
      .eq("user_id", auth.userId)
      .eq("entity_type", entityType)
      .eq("entity_id", entityId)
      .maybeSingle();

    const currentVersion = currentRecord ? Number(currentRecord.version) : 0;
    if (baseVersion !== currentVersion) {
      results.push({
        idempotencyKey,
        entityType,
        entityId,
        status: "conflict",
        serverVersion: currentVersion,
      });
      continue;
    }

    const nextVersion = currentVersion + 1;
    const deleted = operation === "DELETE";
    const nowIso = new Date().toISOString();

    const { error: upsertErr } = await auth.userClient.from("sync_records").upsert(
      {
        user_id: auth.userId,
        entity_type: entityType,
        entity_id: entityId,
        payload,
        version: nextVersion,
        deleted,
        updated_at: nowIso,
      },
      { onConflict: "user_id,entity_type,entity_id" },
    );

    if (upsertErr) {
      return errorJson(`خطا در ذخیره رکورد همگام‌سازی: ${upsertErr.message}`, 500);
    }

    const { error: logErr } = await auth.userClient.from("sync_change_log").insert({
      user_id: auth.userId,
      entity_type: entityType,
      entity_id: entityId,
      payload,
      version: nextVersion,
      deleted,
      updated_at: nowIso,
    });

    if (logErr) {
      return errorJson(`خطا در ثبت لاگ تغییرات: ${logErr.message}`, 500);
    }

    const result = {
      idempotencyKey,
      entityType,
      entityId,
      status: "applied",
      serverVersion: nextVersion,
    };

    const requestHash = await sha256Hex(
      JSON.stringify({ entityType, entityId, operation, baseVersion, payload }),
    );
    await auth.userClient.from("sync_operations").insert({
      user_id: auth.userId,
      idempotency_key: idempotencyKey,
      request_hash: requestHash,
      result,
    });

    results.push(result);
  }

  return json({ results });
}

async function handleSyncPull(req: Request, auth: AuthContext, url: URL): Promise<Response> {
  let cursor = 0;
  let limit = 100;

  if (req.method === "GET") {
    cursor = Math.max(0, Number(url.searchParams.get("cursor") ?? 0) || 0);
    limit = Math.min(500, Math.max(1, Number(url.searchParams.get("limit") ?? 100) || 100));
  } else {
    const body = (await parseBody(req)) ?? {};
    cursor = Math.max(0, Number(body.cursor ?? 0) || 0);
    limit = Math.min(500, Math.max(1, Number(body.limit ?? 100) || 100));
  }

  const { data: rows, error } = await auth.userClient
    .from("sync_change_log")
    .select("id, entity_type, entity_id, payload, version, deleted, updated_at")
    .eq("user_id", auth.userId)
    .gt("id", cursor)
    .order("id", { ascending: true })
    .limit(limit);

  if (error) {
    return errorJson(`خطا در دریافت تغییرات: ${error.message}`, 500);
  }

  const changes = (rows ?? []).map((row) => ({
    cursorId: Number(row.id),
    entityType: String(row.entity_type),
    entityId: String(row.entity_id),
    version: Number(row.version),
    payload: row.payload ?? {},
    deleted: Boolean(row.deleted),
    updatedAt: Date.parse(String(row.updated_at)) || Date.now(),
  }));

  const nextCursor = changes.length > 0 ? changes[changes.length - 1].cursorId : cursor;
  return json({ cursor: nextCursor, changes });
}

// ---------------------------------------------------------------------------
// CRM & ERP handlers (RLS strictly enforced via auth.userClient)
// ---------------------------------------------------------------------------

async function handleListLeads(auth: AuthContext): Promise<Response> {
  const { data, error } = await auth.userClient
    .from("crm_leads")
    .select("lead_id, stage, estimated_value, currency, payload")
    .eq("user_id", auth.userId)
    .order("updated_at", { ascending: false })
    .limit(200);
  if (error) return errorJson(error.message, 500);

  const items = (data ?? []).map((row) => {
    const p = (row.payload as Record<string, unknown>) ?? {};
    return {
      id: String(row.lead_id),
      title: String(p.title ?? ""),
      stage: String(row.stage ?? "NEW"),
      estimatedValue: Number(row.estimated_value ?? 0),
      currency: String(row.currency ?? "IRR"),
      notes: String(p.notes ?? ""),
    };
  });
  return json({ items });
}

async function handleCreateLead(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست معتبر نیست.", 400);

  const title = String(body.title ?? "").trim();
  if (!title) return errorJson("عنوان سرنخ الزامی است.", 400);
  const stage = String(body.stage ?? "NEW").trim().toUpperCase();
  if (!VALID_LEAD_STAGES.has(stage)) return errorJson("مرحله سرنخ معتبر نیست.", 400);

  const estimatedValue = Number(body.estimatedValue ?? 0);
  const currency = String(body.currency ?? "IRR").trim() || "IRR";
  const notes = String(body.notes ?? "").trim();
  const leadId = String(body.id ?? crypto.randomUUID());
  const nowIso = new Date().toISOString();

  const { error } = await auth.userClient.from("crm_leads").insert({
    user_id: auth.userId,
    lead_id: leadId,
    customer_id: body.customerId ? String(body.customerId) : null,
    stage,
    estimated_value: Number.isFinite(estimatedValue) ? estimatedValue : 0,
    currency,
    payload: { title, notes },
    created_at: nowIso,
    updated_at: nowIso,
  });
  if (error) return errorJson(error.message, 500);

  return json({ id: leadId, title, stage, estimatedValue, currency, notes }, 201);
}

async function handleMoveLead(req: Request, auth: AuthContext, leadId: string): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست معتبر نیست.", 400);
  const stage = String(body.stage ?? "").trim().toUpperCase();
  if (!VALID_LEAD_STAGES.has(stage)) return errorJson("مرحله سرنخ معتبر نیست.", 400);

  const { data, error } = await auth.userClient
    .from("crm_leads")
    .update({ stage, updated_at: new Date().toISOString() })
    .eq("user_id", auth.userId)
    .eq("lead_id", leadId)
    .select("lead_id, stage")
    .maybeSingle();
  if (error) return errorJson(error.message, 500);
  if (!data) return errorJson("سرنخ مورد نظر پیدا نشد.", 404);
  return json({ id: data.lead_id, stage: data.stage });
}

async function handleListActivities(auth: AuthContext): Promise<Response> {
  const { data, error } = await auth.userClient
    .from("crm_activities")
    .select("activity_id, lead_id, activity_type, subject, state, payload")
    .eq("user_id", auth.userId)
    .order("created_at", { ascending: false })
    .limit(200);
  if (error) return errorJson(error.message, 500);

  const items = (data ?? []).map((row) => ({
    id: String(row.activity_id),
    subject: String(row.subject ?? ""),
    activityType: String(row.activity_type ?? "TASK"),
    state: String(row.state ?? "OPEN"),
    leadId: row.lead_id ? String(row.lead_id) : null,
  }));
  return json({ items });
}

async function handleCreateActivity(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست معتبر نیست.", 400);

  const subject = String(body.subject ?? "").trim();
  if (!subject) return errorJson("موضوع فعالیت الزامی است.", 400);
  const activityType = String(body.activityType ?? "TASK").trim().toUpperCase();
  if (!VALID_ACTIVITY_TYPES.has(activityType)) return errorJson("نوع فعالیت معتبر نیست.", 400);

  const activityId = String(body.id ?? crypto.randomUUID());
  const leadId = body.leadId ? String(body.leadId).trim() : null;
  const description = String(body.description ?? "").trim();

  const { error } = await auth.userClient.from("crm_activities").insert({
    user_id: auth.userId,
    activity_id: activityId,
    lead_id: leadId || null,
    activity_type: activityType,
    subject,
    state: "OPEN",
    payload: { description },
  });
  if (error) return errorJson(error.message, 500);

  return json({ id: activityId, subject, activityType, state: "OPEN", leadId }, 201);
}

async function handleListProducts(auth: AuthContext, url: URL): Promise<Response> {
  const limit = Math.min(500, Math.max(1, Number(url.searchParams.get("limit") ?? 200) || 200));
  const { data, error } = await auth.userClient
    .from("business_products")
    .select("product_id, sku, payload")
    .eq("user_id", auth.userId)
    .order("updated_at", { ascending: false })
    .limit(limit);
  if (error) return errorJson(error.message, 500);

  const items = (data ?? []).map((row) => {
    const p = (row.payload as Record<string, unknown>) ?? {};
    return {
      id: String(row.product_id),
      sku: String(row.sku ?? ""),
      name: String(p.name ?? ""),
      unit: String(p.unit ?? "kg"),
    };
  });
  return json({ items });
}

async function handleCreateProduct(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست معتبر نیست.", 400);
  const productId = String(body.id ?? crypto.randomUUID());
  const sku = String(body.sku ?? productId.slice(0, 8)).trim();
  const name = String(body.name ?? "").trim();
  const unit = String(body.unit ?? "kg").trim() || "kg";
  if (!name) return errorJson("نام محصول الزامی است.", 400);

  const nowIso = new Date().toISOString();
  const { error } = await auth.userClient.from("business_products").upsert(
    {
      user_id: auth.userId,
      product_id: productId,
      sku,
      payload: { name, unit },
      updated_at: nowIso,
    },
    { onConflict: "user_id,product_id" },
  );
  if (error) return errorJson(error.message, 500);
  return json({ id: productId, sku, name, unit }, 201);
}

async function handleRecordHarvest(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست معتبر نیست.", 400);

  const idempotencyKey = String(body.idempotencyKey ?? crypto.randomUUID()).trim();
  const greenhouseId = String(body.greenhouseId ?? "").trim();
  const cropCycleId = String(body.cropCycleId ?? "").trim();
  const productId = String(body.productId ?? "").trim();
  const warehouseId = String(body.warehouseId ?? "MAIN").trim();
  const quantity = Number(body.quantity ?? 0);
  const unitPrice = Number(body.unitPrice ?? 0);
  const unit = String(body.unit ?? "kg").trim() || "kg";

  if (!greenhouseId || !productId || !Number.isFinite(quantity) || quantity <= 0) {
    return errorJson("اطلاعات برداشت کامل یا معتبر نیست.", 400);
  }

  // Idempotency check via harvest_id = idempotencyKey
  const { data: existing } = await auth.userClient
    .from("greenhouse_harvests")
    .select("harvest_id, greenhouse_id, product_id, warehouse_id, quantity, unit_price, payload")
    .eq("user_id", auth.userId)
    .eq("harvest_id", idempotencyKey)
    .maybeSingle();

  if (existing) {
    const p = (existing.payload as Record<string, unknown>) ?? {};
    return json({
      id: existing.harvest_id,
      greenhouseId: existing.greenhouse_id,
      productId: existing.product_id,
      warehouseId: existing.warehouse_id,
      quantity: Number(existing.quantity),
      unitPrice: Number(existing.unit_price),
      unit: String(p.unit ?? unit),
    });
  }

  const { error: hErr } = await auth.userClient.from("greenhouse_harvests").insert({
    user_id: auth.userId,
    harvest_id: idempotencyKey,
    greenhouse_id: greenhouseId,
    crop_cycle_id: cropCycleId || null,
    product_id: productId,
    warehouse_id: warehouseId,
    quantity,
    unit_price: Number.isFinite(unitPrice) ? unitPrice : 0,
    payload: { unit, idempotencyKey },
  });
  if (hErr) return errorJson(hErr.message, 500);

  await auth.userClient.from("inventory_movements").insert({
    user_id: auth.userId,
    idempotency_key: `harvest:${idempotencyKey}`,
    warehouse_id: warehouseId,
    product_id: productId,
    movement_type: "HARVEST_IN",
    quantity,
    payload: { greenhouseId, cropCycleId, unitPrice, unit },
  });

  const { data: bal } = await auth.userClient
    .from("inventory_balances")
    .select("quantity")
    .eq("user_id", auth.userId)
    .eq("warehouse_id", warehouseId)
    .eq("product_id", productId)
    .maybeSingle();

  const nextQty = (bal ? Number(bal.quantity) : 0) + quantity;
  await auth.userClient.from("inventory_balances").upsert(
    {
      user_id: auth.userId,
      warehouse_id: warehouseId,
      product_id: productId,
      quantity: nextQty,
      updated_at: new Date().toISOString(),
    },
    { onConflict: "user_id,warehouse_id,product_id" },
  );

  return json(
    { id: idempotencyKey, greenhouseId, productId, warehouseId, quantity, unitPrice, unit },
    201,
  );
}

async function handleListLedgerJournals(auth: AuthContext, url: URL): Promise<Response> {
  const statusFilter = url.searchParams.get("status");
  const limit = Math.min(200, Math.max(1, Number(url.searchParams.get("limit") ?? 50) || 50));
  let q = auth.userClient
    .from("finance_entries")
    .select("entry_id, direction, amount, currency, status, payload")
    .eq("user_id", auth.userId)
    .order("created_at", { ascending: false })
    .limit(limit);
  if (statusFilter) q = q.eq("status", statusFilter);

  const { data, error } = await q;
  if (error) return errorJson(error.message, 500);

  const items = (data ?? []).map((row) => {
    const p = (row.payload as Record<string, unknown>) ?? {};
    return {
      id: String(row.entry_id),
      description: String(p.description ?? ""),
      currency: String(row.currency ?? "IRR"),
      totalDebit: Number(row.amount ?? 0),
      status: String(row.status ?? "PENDING_APPROVAL"),
      lines: Array.isArray(p.lines) ? p.lines : [],
    };
  });
  return json({ items });
}

async function handleApproveLedgerJournal(auth: AuthContext, journalId: string): Promise<Response> {
  const profile = await readProfile(auth.userClient, auth.userId, auth.email);
  if (profile.role !== "OWNER" && profile.role !== "ACCOUNTANT") {
    return errorJson("تنها سرپرست یا حسابدار مجاز به تأیید سند است.", 403);
  }
  const { data, error } = await auth.userClient
    .from("finance_entries")
    .update({ status: "POSTED" })
    .eq("user_id", auth.userId)
    .eq("entry_id", journalId)
    .select("entry_id, status")
    .maybeSingle();
  if (error) return errorJson(error.message, 500);
  if (!data) return errorJson("سند مورد نظر پیدا نشد.", 404);
  return json({ id: data.entry_id, status: data.status });
}

async function handleFinancialReport(auth: AuthContext): Promise<Response> {
  const { data, error } = await auth.userClient
    .from("finance_entries")
    .select("direction, amount, status, payload")
    .eq("user_id", auth.userId)
    .eq("status", "POSTED");
  if (error) return errorJson(error.message, 500);

  let totalIn = 0;
  let totalOut = 0;
  for (const row of data ?? []) {
    const amt = Number(row.amount ?? 0);
    if (String(row.direction).toUpperCase() === "OUT") totalOut += amt;
    else totalIn += amt;
  }

  return json({
    accounts: [
      { code: "1100", name: "نقد و بانک", type: "ASSET", debit: totalIn, credit: totalOut },
      { code: "4100", name: "درآمد فروش", type: "REVENUE", debit: 0, credit: totalIn },
      { code: "5100", name: "هزینه‌ها", type: "EXPENSE", debit: totalOut, credit: 0 },
    ],
  });
}

// ---------------------------------------------------------------------------
// Sensor handlers (RLS strictly enforced via auth.userClient)
// ---------------------------------------------------------------------------

async function handlePostSensorReading(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست معتبر نیست.", 400);

  const idempotencyKey = String(body.idempotencyKey ?? crypto.randomUUID()).trim();
  const greenhouseId = String(body.greenhouseId ?? "").trim();
  const sensorId = String(body.sensorId ?? "manual").trim();
  const measuredAtEpochMillis = Number(body.measuredAtEpochMillis ?? Date.now());
  const temperatureC = body.temperatureC !== undefined && body.temperatureC !== null ? Number(body.temperatureC) : null;
  const relativeHumidityPct =
    body.relativeHumidityPct !== undefined && body.relativeHumidityPct !== null
      ? Number(body.relativeHumidityPct)
      : null;
  const source = String(body.source ?? "MANUAL").trim();

  if (!greenhouseId) return errorJson("شناسه گلخانه الزامی است.", 400);

  const { data: dup } = await auth.userClient
    .from("greenhouse_sensor_readings")
    .select("id")
    .eq("user_id", auth.userId)
    .eq("idempotency_key", idempotencyKey)
    .maybeSingle();

  if (dup) {
    return json({ status: "duplicate", id: dup.id });
  }

  const measuredAtIso = new Date(
    Number.isFinite(measuredAtEpochMillis) ? measuredAtEpochMillis : Date.now(),
  ).toISOString();

  const { data, error } = await auth.userClient
    .from("greenhouse_sensor_readings")
    .insert({
      user_id: auth.userId,
      greenhouse_id: greenhouseId,
      sensor_id: sensorId,
      idempotency_key: idempotencyKey,
      measured_at: measuredAtIso,
      received_at: new Date().toISOString(),
      payload: {
        temperatureC,
        relativeHumidityPct,
        measuredAtEpochMillis,
        source,
      },
    })
    .select("id")
    .single();

  if (error) return errorJson(error.message, 500);
  return json({ status: "recorded", id: data.id }, 201);
}

async function handleSensorStatus(auth: AuthContext, greenhouseId: string): Promise<Response> {
  const [{ data: latest }, { data: threshold }] = await Promise.all([
    auth.userClient
      .from("greenhouse_sensor_readings")
      .select("measured_at, payload")
      .eq("user_id", auth.userId)
      .eq("greenhouse_id", greenhouseId)
      .order("measured_at", { ascending: false })
      .limit(1)
      .maybeSingle(),
    auth.userClient
      .from("greenhouse_sensor_thresholds")
      .select("payload")
      .eq("user_id", auth.userId)
      .eq("greenhouse_id", greenhouseId)
      .maybeSingle(),
  ]);

  if (!latest) {
    return json({
      status: "NO_DATA",
      temperatureC: null,
      relativeHumidityPct: null,
      measuredAtEpochMillis: null,
      alerts: [],
    });
  }

  const p = (latest.payload as Record<string, unknown>) ?? {};
  const t = (threshold?.payload as Record<string, unknown>) ?? {};
  const minTemp = Number(t.minTempC ?? 15);
  const maxTemp = Number(t.maxTempC ?? 32);
  const minHum = Number(t.minHumidityPct ?? 40);
  const maxHum = Number(t.maxHumidityPct ?? 85);

  const temp = typeof p.temperatureC === "number" ? p.temperatureC : null;
  const hum = typeof p.relativeHumidityPct === "number" ? p.relativeHumidityPct : null;
  const measuredAtEpochMillis =
    typeof p.measuredAtEpochMillis === "number"
      ? p.measuredAtEpochMillis
      : Date.parse(String(latest.measured_at)) || null;

  const alerts: string[] = [];
  if (temp !== null && temp < minTemp) alerts.push(`دمای پایین (${temp}°C)`);
  if (temp !== null && temp > maxTemp) alerts.push(`دمای بالا (${temp}°C)`);
  if (hum !== null && hum < minHum) alerts.push(`رطوبت پایین (${hum}%)`);
  if (hum !== null && hum > maxHum) alerts.push(`رطوبت بالا (${hum}%)`);

  return json({
    status: alerts.length > 0 ? "ALERT" : "OK",
    temperatureC: temp,
    relativeHumidityPct: hum,
    measuredAtEpochMillis,
    alerts,
  });
}

async function handleSensorReadingsList(
  auth: AuthContext,
  greenhouseId: string,
  url: URL,
): Promise<Response> {
  const limit = Math.min(500, Math.max(1, Number(url.searchParams.get("limit") ?? 48) || 48));
  const { data, error } = await auth.userClient
    .from("greenhouse_sensor_readings")
    .select("sensor_id, measured_at, payload")
    .eq("user_id", auth.userId)
    .eq("greenhouse_id", greenhouseId)
    .order("measured_at", { ascending: false })
    .limit(limit);
  if (error) return errorJson(error.message, 500);

  const readings = (data ?? []).map((row) => {
    const p = (row.payload as Record<string, unknown>) ?? {};
    return {
      sensorId: row.sensor_id,
      measuredAtEpochMillis:
        typeof p.measuredAtEpochMillis === "number"
          ? p.measuredAtEpochMillis
          : Date.parse(String(row.measured_at)) || 0,
      temperatureC: typeof p.temperatureC === "number" ? p.temperatureC : null,
      relativeHumidityPct: typeof p.relativeHumidityPct === "number" ? p.relativeHumidityPct : null,
      source: String(p.source ?? "MANUAL"),
    };
  });

  return json({ readings });
}


// ---------------------------------------------------------------------------
// Team Invites (Sub-members)
// ---------------------------------------------------------------------------

const ALLOWED_TEAM_ROLES: Record<string, string> = {
  "کارگر": "OPERATOR",
  "کارشناس": "OPERATOR",
  "مدیر سالن": "OPERATOR",
  "حسابدار": "ACCOUNTANT",
};

function mapTeamRoleToServerRole(teamRole: string): string {
  return ALLOWED_TEAM_ROLES[teamRole] ?? "OPERATOR";
}

function generateInviteCode(): string {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const bytes = new Uint8Array(6);
  crypto.getRandomValues(bytes);
  let suffix = "";
  for (let i = 0; i < bytes.length; i++) {
    suffix += alphabet[bytes[i] % alphabet.length];
  }
  return `AGRO-${suffix}`;
}

function serializeInvite(row: Record<string, unknown>) {
  const rawStatus = String(row.status ?? "pending");
  const expiresAt = String(row.expires_at ?? "");
  const isExpired = rawStatus === "pending" && expiresAt && Date.parse(expiresAt) < Date.now();
  return {
    id: String(row.id ?? ""),
    inviteCode: String(row.invite_code ?? ""),
    inviteeName: String(row.invitee_name ?? ""),
    inviteePhone: String(row.invitee_phone ?? ""),
    role: String(row.role ?? "کارگر"),
    serverRole: String(row.server_role ?? "OPERATOR"),
    greenhouseName: String(row.greenhouse_name ?? ""),
    status: isExpired ? "expired" : rawStatus,
    createdAt: String(row.created_at ?? ""),
    expiresAt,
    acceptedBy: row.accepted_by ? String(row.accepted_by) : null,
    acceptedUsername: row.accepted_username ? String(row.accepted_username) : null,
    acceptedAt: row.accepted_at ? String(row.accepted_at) : null,
  };
}

async function handleCreateInvite(req: Request, auth: AuthContext): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست JSON معتبر نیست.", 400);

  const inviteeName = String(body.inviteeName ?? body.invitee_name ?? "").trim();
  const inviteePhone = String(body.inviteePhone ?? body.invitee_phone ?? "").trim().slice(0, 32);
  const role = String(body.role ?? "کارگر").trim();
  const greenhouseName = String(body.greenhouseName ?? body.greenhouse_name ?? "").trim().slice(0, 120);

  if (inviteeName.length < 2 || inviteeName.length > 100) {
    return errorJson("نام فرد دعوت‌شده باید بین ۲ تا ۱۰۰ نویسه باشد.", 400);
  }
  if (!ALLOWED_TEAM_ROLES[role]) {
    return errorJson("نقش انتخاب‌شده معتبر نیست. نقش‌های مجاز: کارگر، کارشناس، حسابدار، مدیر سالن.", 400);
  }

  const serverRole = mapTeamRoleToServerRole(role);
  const expiresAt = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString();

  for (let attempt = 0; attempt < 5; attempt++) {
    const inviteCode = generateInviteCode();
    const { data, error } = await auth.userClient
      .from("team_invites")
      .insert({
        owner_user_id: auth.userId,
        invite_code: inviteCode,
        invitee_name: inviteeName,
        invitee_phone: inviteePhone,
        role,
        server_role: serverRole,
        greenhouse_name: greenhouseName,
        status: "pending",
        expires_at: expiresAt,
      })
      .select("*")
      .single();

    if (!error && data) {
      return json(serializeInvite(data as Record<string, unknown>), 201);
    }
    if (error && !String(error.message ?? "").toLowerCase().includes("duplicate")) {
      return errorJson("ثبت دعوت‌نامه انجام نشد.", 400);
    }
  }
  return errorJson("تولید کد دعوت یکتا ناموفق بود؛ دوباره تلاش کنید.", 500);
}

async function handleListInvites(auth: AuthContext): Promise<Response> {
  const { data, error } = await auth.userClient
    .from("team_invites")
    .select("*")
    .eq("owner_user_id", auth.userId)
    .order("created_at", { ascending: false })
    .limit(100);

  if (error) return errorJson("دریافت فهرست دعوت‌نامه‌ها ناموفق بود.", 500);
  const invites = (data ?? []).map((row) => serializeInvite(row as Record<string, unknown>));
  return json({ invites });
}

async function handleRevokeInvite(auth: AuthContext, rawCode: string): Promise<Response> {
  const code = rawCode.trim().toUpperCase();
  if (!code) return errorJson("کد دعوت معتبر نیست.", 400);

  const { data: existing, error: fetchErr } = await auth.userClient
    .from("team_invites")
    .select("*")
    .eq("owner_user_id", auth.userId)
    .eq("invite_code", code)
    .maybeSingle();

  if (fetchErr || !existing) return errorJson("دعوت‌نامه یافت نشد.", 404);
  if (existing.status !== "pending") {
    return errorJson("فقط دعوت‌نامه‌های در انتظار قابل لغو هستند.", 409);
  }

  const { data: updated, error: updateErr } = await auth.userClient
    .from("team_invites")
    .update({ status: "revoked" })
    .eq("id", existing.id)
    .select("*")
    .single();

  if (updateErr || !updated) return errorJson("لغو دعوت‌نامه ناموفق بود.", 500);
  return json(serializeInvite(updated as Record<string, unknown>));
}

async function handleAcceptInvite(req: Request): Promise<Response> {
  const body = await parseBody(req);
  if (!body) return errorJson("بدنه درخواست JSON معتبر نیست.", 400);

  const inviteCode = String(body.inviteCode ?? body.invite_code ?? "").trim().toUpperCase();
  const rawUsername = String(body.username ?? "").trim();
  const password = String(body.password ?? "");
  const fullName = String(body.fullName ?? body.full_name ?? "").trim();

  if (!/^AGRO-[A-Z0-9]{6}$/.test(inviteCode)) {
    return errorJson("فرمت کد دعوت نادرست است (مثال: AGRO-7K3M9P).", 400);
  }
  const identity = normalizeEmailAndUsername(rawUsername);
  if (!identity) {
    return errorJson("نام کاربری باید بین ۳ تا ۶۴ نویسه مجاز یا یک ایمیل معتبر باشد.", 400);
  }
  if (password.length < 12 || password.length > 256) {
    return errorJson("گذرواژه باید بین ۱۲ تا ۲۵۶ نویسه باشد.", 400);
  }

  const admin = createAdminClient();
  const { data: invite, error: findErr } = await admin
    .from("team_invites")
    .select("*")
    .eq("invite_code", inviteCode)
    .maybeSingle();

  if (findErr || !invite) {
    return errorJson("کد دعوت یافت نشد.", 404);
  }
  if (invite.status !== "pending") {
    return errorJson("این کد دعوت قبلاً استفاده یا لغو شده است.", 409);
  }
  if (invite.expires_at && Date.parse(String(invite.expires_at)) < Date.now()) {
    await admin.from("team_invites").update({ status: "expired" }).eq("id", invite.id);
    return errorJson("مهلت استفاده از این کد دعوت به پایان رسیده است.", 410);
  }

  const serverRole = String(invite.server_role ?? "OPERATOR");
  const { data: created, error: createErr } = await admin.auth.admin.createUser({
    email: identity.email,
    password,
    email_confirm: true,
    app_metadata: {
      role: serverRole,
      workspace_owner_id: invite.owner_user_id,
      team_role: invite.role,
    },
    user_metadata: {
      username: identity.username,
      full_name: fullName || invite.invitee_name,
    },
  });

  if (createErr || !created?.user) {
    const msg = (createErr?.message ?? "").toLowerCase();
    if (msg.includes("already") || msg.includes("exists") || msg.includes("registered")) {
      return errorJson("این نام کاربری قبلاً ثبت شده است.", 409);
    }
    return errorJson("ساخت حساب زیرمجموعه انجام نشد.", 400);
  }

  const userId = created.user.id;
  await admin.from("profiles").upsert(
    {
      id: userId,
      username: identity.username,
      full_name: fullName || String(invite.invitee_name ?? ""),
      role: serverRole,
      workspace_owner_id: invite.owner_user_id,
      team_role_label: String(invite.role ?? "کارگر"),
      updated_at: new Date().toISOString(),
    },
    { onConflict: "id" },
  );

  await admin
    .from("team_invites")
    .update({
      status: "accepted",
      accepted_by: userId,
      accepted_username: identity.username,
      accepted_at: new Date().toISOString(),
    })
    .eq("id", invite.id);

  const anon = createAnonClient();
  const { data: signedIn, error: signInErr } = await anon.auth.signInWithPassword({
    email: identity.email,
    password,
  });

  if (signInErr || !signedIn.session) {
    return errorJson("عضویت انجام شد اما ورود خودکار ناموفق بود؛ لطفاً وارد شوید.", 500);
  }

  return json(
    {
      accessToken: signedIn.session.access_token,
      tokenType: "Bearer",
      expiresIn: signedIn.session.expires_in ?? 3600,
      userId,
      username: identity.username,
      role: serverRole,
      teamRole: String(invite.role ?? "کارگر"),
      workspaceOwnerId: String(invite.owner_user_id),
      inviteCode,
    },
    201,
  );
}

// ---------------------------------------------------------------------------
// Router
// ---------------------------------------------------------------------------

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: CORS_HEADERS });
  }

  const url = new URL(req.url);
  const path = normalizeRoutePath(url.pathname);
  const method = req.method.toUpperCase();

  try {
    // Public routes
    if (method === "GET" && (path === "/health" || path === "/")) {
      return json({ status: "ok", backend: "supabase" });
    }
    if (method === "POST" && path === "/v1/auth/register") {
      return await handleRegister(req);
    }
    if (method === "POST" && path === "/v1/auth/login") {
      return await handleLogin(req);
    }
    if (method === "POST" && (path === "/v1/invites/accept" || path === "/invites/accept")) {
      return await handleAcceptInvite(req);
    }

    // All remaining routes require a verified Supabase user JWT
    const auth = await requireAuth(req);
    if (auth instanceof Response) return auth;

    if (method === "POST" && path === "/v1/auth/logout") return await handleLogout(auth);
    if (method === "GET" && path === "/v1/auth/me") return await handleMe(auth);
    if (method === "POST" && (path === "/v1/auth/password" || path === "/v1/auth/change-password")) {
      return await handleChangePassword(req, auth);
    }

    // Team Invites
    if (method === "POST" && (path === "/v1/invites" || path === "/invites")) {
      return await handleCreateInvite(req, auth);
    }
    if (method === "GET" && (path === "/v1/invites" || path === "/invites")) {
      return await handleListInvites(auth);
    }
    const revokeInviteMatch = path.match(/^\/(?:v1\/)?invites\/([^/]+)\/revoke$/);
    if (method === "POST" && revokeInviteMatch) {
      return await handleRevokeInvite(auth, decodeURIComponent(revokeInviteMatch[1]));
    }

    // Sync
    if (method === "POST" && path === "/v1/sync/push") return await handleSyncPush(req, auth);
    if ((method === "POST" || method === "GET") && path === "/v1/sync/pull") {
      return await handleSyncPull(req, auth, url);
    }

    // CRM
    if (method === "GET" && path === "/v1/crm/leads") return await handleListLeads(auth);
    if (method === "POST" && path === "/v1/crm/leads") return await handleCreateLead(req, auth);
    const leadStageMatch = path.match(/^\/v1\/crm\/leads\/([^/]+)\/stage$/);
    if (method === "POST" && leadStageMatch) {
      return await handleMoveLead(req, auth, decodeURIComponent(leadStageMatch[1]));
    }
    if (method === "GET" && path === "/v1/crm/activities") return await handleListActivities(auth);
    if (method === "POST" && path === "/v1/crm/activities") return await handleCreateActivity(req, auth);

    // ERP
    if (method === "GET" && path === "/v1/erp/products") return await handleListProducts(auth, url);
    if (method === "POST" && path === "/v1/erp/products") return await handleCreateProduct(req, auth);
    if (method === "POST" && path === "/v1/erp/harvest") return await handleRecordHarvest(req, auth);
    if (method === "GET" && path === "/v1/erp/ledger/journals") {
      return await handleListLedgerJournals(auth, url);
    }
    const approveMatch = path.match(/^\/v1\/erp\/ledger\/journals\/([^/]+)\/approve$/);
    if (method === "POST" && approveMatch) {
      return await handleApproveLedgerJournal(auth, decodeURIComponent(approveMatch[1]));
    }
    if (method === "GET" && path === "/v1/erp/reports/financial") {
      return await handleFinancialReport(auth);
    }

    // Sensors
    if (method === "POST" && path === "/v1/sensors/readings") {
      return await handlePostSensorReading(req, auth);
    }
    const sensorStatusMatch = path.match(/^\/v1\/sensors\/greenhouses\/([^/]+)\/status$/);
    if (method === "GET" && sensorStatusMatch) {
      return await handleSensorStatus(auth, decodeURIComponent(sensorStatusMatch[1]));
    }
    const sensorReadingsMatch = path.match(/^\/v1\/sensors\/greenhouses\/([^/]+)\/readings$/);
    if (method === "GET" && sensorReadingsMatch) {
      return await handleSensorReadingsList(auth, decodeURIComponent(sensorReadingsMatch[1]), url);
    }

    return errorJson("مسیر درخواستی یافت نشد.", 404);
  } catch (err) {
    console.error("agro-api unhandled error:", err);
    return errorJson("خطای داخلی سرور رخ داد.", 500);
  }
});
