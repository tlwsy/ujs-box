import { bytes, check, Env, equal, hash, hmac, utf8, uuid } from "./common"

export type Image = {
  id: string, client_attachment_id: string, byte_size: number, content_type: string,
  storage_mode: "d1" | "r2", data_base64: string | null, r2_key: string | null, access_token_hash: string
}
export const imageColumns = "id,client_attachment_id,byte_size,content_type,access_token_hash,storage_mode,r2_key"

export async function describe(env: Env, origin: string, row: Image) {
  const token = await hmac(env.ATTACHMENT_SIGNING_SECRET, utf8(row.id))
  return {
    attachmentId: row.id, clientAttachmentId: row.client_attachment_id,
    byteSize: row.byte_size, contentType: row.content_type,
    url: origin + "/v1/attachments/" + row.id + "?token=" + token,
  }
}

export async function upload(request: Request, env: Env, owner: string, origin: string) {
  const clientId = uuid(request.headers.get("X-Client-Attachment-Id"))
  const type = request.headers.get("Content-Type")
  check(type === "image/jpeg" || type === "image/png", 415)
  const bucket = env.ATTACHMENTS_BUCKET
  const data = await bytes(request, bucket ? 2097152 : 307200)
  const signature = type === "image/jpeg" ? [255,216,255] : [137,80,78,71,13,10,26,10]
  check(data.length > signature.length && signature.every((v, i) => data[i] === v), 415, "invalid_image")
  const existing = () => env.DB.prepare(`SELECT ${imageColumns} FROM feedback_attachments
    WHERE submitter_id=? AND client_attachment_id=?`).bind(owner, clientId).first<Image>()
  const previous = await existing()
  if (previous) return describe(env, origin, previous)
  const id = crypto.randomUUID()
  const digest = await hash(await hmac(env.ATTACHMENT_SIGNING_SECRET, utf8(id)))
  let encoded: string | null = null
  if (bucket) await bucket.put(id, data)
  else {
    let binary = ""
    for (let offset = 0; offset < data.length; offset += 8192) {
      binary += String.fromCharCode(...data.subarray(offset, offset + 8192))
    }
    encoded = btoa(binary)
  }
  const result = await env.DB.prepare(`INSERT INTO feedback_attachments
    VALUES(?,?,?,NULL,?,?,?,?,?,?,?) ON CONFLICT(submitter_id,client_attachment_id) DO NOTHING`)
    .bind(id, owner, clientId, type, data.length, bucket ? "r2" : "d1", bucket ? id : null, encoded, digest, Date.now()).run()
  if (!result.meta.changes && bucket) await bucket.delete(id)
  const row = await existing()
  check(row, 503)
  return describe(env, origin, row)
}

export async function image(env: Env, id: string, token: string | null) {
  check(token && /^[0-9a-f]{64}$/.test(token), 403, "forbidden")
  const row = await env.DB.prepare(`SELECT ${imageColumns} FROM feedback_attachments WHERE id=?`)
    .bind(uuid(id)).first<Image>()
  check(row && equal(row.access_token_hash, await hash(token)), 403, "forbidden")
  let body: BodyInit
  if (row.storage_mode === "r2") {
    const object = await env.ATTACHMENTS_BUCKET?.get(row.r2_key!)
    check(object, 503, "storage_unavailable")
    body = object.body
  } else {
    const data = await env.DB.prepare("SELECT data_base64 FROM feedback_attachments WHERE id=?").bind(id).first<string>("data_base64")
    check(data, 503, "storage_unavailable")
    body = Uint8Array.from(atob(data), c => c.charCodeAt(0))
  }
  return new Response(body, {headers: {
    "Content-Type": row.content_type, "Cache-Control": "public, max-age=31536000, immutable",
    "X-Content-Type-Options": "nosniff", "Content-Security-Policy": "default-src 'none'",
    "Referrer-Policy": "no-referrer",
  }})
}
