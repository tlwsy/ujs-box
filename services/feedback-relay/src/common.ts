export interface Env {
  DB: D1Database
  ATTACHMENTS_BUCKET?: R2Bucket
  GITHUB_APP_ID: string
  GITHUB_APP_PRIVATE_KEY: string
  GITHUB_INSTALLATION_ID: string
  GITHUB_REPO_OWNER: string
  GITHUB_REPO_NAME: string
  GITHUB_WEBHOOK_SECRET: string
  ATTACHMENT_SIGNING_SECRET: string
}

export class HttpError extends Error {
  constructor(readonly status: number, message: string, readonly retry?: number) { super(message) }
}

export function check(value: unknown, status = 400, code = "invalid_request"): asserts value {
  if (!value) throw new HttpError(status, code)
}

export function json(value: unknown, status = 200, headers: Record<string, string> = {}) {
  return Response.json(value, {status, headers: {"Cache-Control": "no-store", ...headers}})
}

export function uuid(value: unknown) {
  check(typeof value === "string" && /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/.test(value))
  return value
}

export function clean(value: unknown, max: number, multiline = false) {
  check(typeof value === "string" && value.length <= max)
  const text = value.replace(/[\u0000-\u0009\u000b-\u001f\u007f-\u009f\u202a-\u202e\u2066-\u2069]/g, "")
    .replace(/\n/g, multiline ? "\n" : " ").trim()
  check(text.length > 0)
  return text
}

export async function bytes(request: Request, limit: number) {
  check(Number(request.headers.get("Content-Length") ?? 0) <= limit, 413, "too_large")
  const reader = request.body?.getReader()
  check(reader)
  const output = new Uint8Array(limit)
  let size = 0
  while (true) {
    const chunk = await reader.read()
    if (chunk.done) break
    if (size + chunk.value.length > limit) {
      await reader.cancel()
      throw new HttpError(413, "too_large")
    }
    output.set(chunk.value, size)
    size += chunk.value.length
  }
  return output.slice(0, size)
}

export function parse(data: Uint8Array): Record<string, unknown> {
  try {
    const value = JSON.parse(new TextDecoder("utf-8", {fatal: true, ignoreBOM: false}).decode(data))
    check(value && typeof value === "object" && !Array.isArray(value))
    return value
  } catch { throw new HttpError(400, "invalid_json") }
}

export async function input(request: Request) {
  check(request.headers.get("Content-Type")?.split(";")[0] === "application/json", 415)
  return parse(await bytes(request, 32768))
}

export const utf8 = (value: string) => new TextEncoder().encode(value)
export const hex = (data: ArrayBuffer) => Array.from(new Uint8Array(data), b => b.toString(16).padStart(2, "0")).join("")
export const hash = async (value: string) => hex(await crypto.subtle.digest("SHA-256", utf8(value)))
export async function hmac(secret: string, body: Uint8Array) {
  check(secret && secret.length >= 32, 503, "configuration")
  const key = await crypto.subtle.importKey("raw", utf8(secret), {name: "HMAC", hash: "SHA-256"}, false, ["sign"])
  return hex(await crypto.subtle.sign("HMAC", key, body))
}
export function equal(a: string, b: string) {
  return a.length === b.length && crypto.subtle.timingSafeEqual(utf8(a), utf8(b))
}

export async function rate(db: D1Database, key: string, limit: number) {
  const now = Date.now()
  const start = now - now % 3600000
  const count = await db.prepare(`INSERT INTO rate_limits VALUES(?,?,1) ON CONFLICT(bucket_key) DO UPDATE
    SET count=CASE WHEN window_start=excluded.window_start THEN count+1 ELSE 1 END,
    window_start=excluded.window_start RETURNING count`).bind(key, start).first<number>("count")
  if (!count || count > limit) throw new HttpError(429, "rate_limited", Math.ceil((start + 3600000 - now) / 1000))
}

export async function authenticate(request: Request, env: Env, bucket: string, limit: number) {
  const db = env.DB
  const id = uuid(request.headers.get("X-Submitter-Id"))
  const token = request.headers.get("Authorization")?.match(/^Bearer ([a-f0-9]{64})$/)?.[1]
  check(token, 401, "unauthorized")
  const ip = request.headers.get("CF-Connecting-IP") ?? "local"
  await rate(db, bucket + ":ip:" + await hash(ip), limit)
  const digest = await hash(token)
  const now = Date.now()
  if (request.method !== "GET") {
    await db.prepare("INSERT OR IGNORE INTO submitters VALUES(?,?,?,?)").bind(id, digest, now, now).run()
  }
  const stored = await db.prepare("SELECT token_hash FROM submitters WHERE submitter_id=?").bind(id).first<string>("token_hash")
  if (!stored && request.method === "GET") return null
  check(stored && equal(stored, digest), 401, "unauthorized")
  await rate(db, bucket + ":user:" + id, limit)
  await db.prepare("UPDATE submitters SET last_seen_at=? WHERE submitter_id=?").bind(now, id).run()
  return id
}
