import { check, clean, Env, HttpError, input, uuid } from "./common"
import { describe, Image, imageColumns } from "./attachments"
import { GitHub, GitHubError, Rejected } from "./github"

export type Item = {
  id: string, submitter_id: string, client_submission_id: string, category: string, title: string, description: string,
  device_info_json: string | null, status: string, github_issue_number: number, github_issue_url: string,
  is_spam: number, created_at: number, updated_at: number, last_event_at: number
}
type Comment = {
  id: string, author_role: string, author_label: string, client_comment_id: string | null,
  body: string, created_at: number, updated_at: number
}

// Serialize cursor increments in the same D1 statement as each visible write, including same-ms changes.
export const stamp = "max(?,(SELECT coalesce(max(updated_at),0)+1 FROM feedback_items))"
const literal = (value: string) => value.split("\n").map(line => "    " + line).join("\n")
const categoryLabels = new Map([["bug","bug"], ["suggestion","enhancement"], ["other","other"]])

function comment(row: Comment) {
  return {
    id: row.id, clientCommentId: row.client_comment_id, body: row.body, authorRole: row.author_role,
    authorLabel: row.author_label, createdAtEpochMillis: row.created_at, updatedAtEpochMillis: row.updated_at,
  }
}

async function images(env: Env, origin: string, id: string) {
  const rows = await env.DB.prepare(`SELECT ${imageColumns} FROM feedback_attachments
    WHERE feedback_id=? ORDER BY created_at,id`).bind(id).all<Image>()
  return Promise.all(rows.results.map(row => describe(env, origin, row)))
}

async function ticket(env: Env, origin: string, row: Item) {
  const comments = await env.DB.prepare(`SELECT * FROM feedback_comments WHERE feedback_id=?
    AND github_comment_id IS NOT NULL AND deleted=0 ORDER BY created_at,id`).bind(row.id).all<Comment>()
  return {
    id: row.id, clientSubmissionId: row.client_submission_id, category: row.category, title: row.title,
    description: row.description, deviceInfo: row.device_info_json && JSON.parse(row.device_info_json),
    issueNumber: row.github_issue_number, issueUrl: row.github_issue_url, status: row.status,
    isSpam: Boolean(row.is_spam), createdAtEpochMillis: row.created_at, updatedAtEpochMillis: row.updated_at,
    comments: comments.results.map(comment), attachments: await images(env, origin, row.id),
  }
}

export async function list(env: Env, url: URL, owner: string | null) {
  const since = Number(url.searchParams.get("since") ?? 0)
  check(Number.isSafeInteger(since) && since >= 0)
  if (!owner) return {items: [], serverTimeEpochMillis: 0}
  const rows = await env.DB.prepare(`SELECT * FROM feedback_items WHERE submitter_id=? AND updated_at>?
    AND github_issue_number IS NOT NULL ORDER BY updated_at LIMIT 19`).bind(owner, since).all<Item>()
  const batch = rows.results.slice(0, 18)
  return {
    items: await Promise.all(batch.map(row => ticket(env, url.origin, row))),
    serverTimeEpochMillis: batch.at(-1)?.updated_at ?? since, hasMore: rows.results.length > batch.length,
  }
}

async function owned(env: Env, owner: string, id: string) {
  const item = await env.DB.prepare(`SELECT * FROM feedback_items WHERE id=? AND submitter_id=?
    AND github_issue_number IS NOT NULL`).bind(uuid(id), owner).first<Item>()
  check(item, 404, "not_found")
  return item
}

export async function detail(env: Env, origin: string, owner: string, id: string) {
  return ticket(env, origin, await owned(env, owner, id))
}

// For a lost response, recover the exact bot marker. Never issue a second POST on a timeout.
async function deliver<T>(db: D1Database, key: string, create: (marker: string) => Promise<T>,
                          recover: (marker: string, since: number) => Promise<T | undefined>) {
  const marker = "<!-- ujsbox-feedback:" + crypto.randomUUID() + " -->"
  const claim = await db.prepare("INSERT OR IGNORE INTO deliveries VALUES(?,?,?)").bind(key, marker, Date.now()).run()
  if (!claim.meta.changes) {
    const old = await db.prepare("SELECT * FROM deliveries WHERE delivery_key=?").bind(key)
      .first<{ marker: string, started_at: number }>()
    check(old, 409, "in_progress")
    const found = await recover(old.marker, old.started_at)
    if (!found) throw new HttpError(409, "delivery_uncertain", 30)
    return found
  }
  try {
    return await create(marker)
  } catch (error) {
    if (error instanceof Rejected) {
      await db.prepare("DELETE FROM deliveries WHERE marker=?").bind(marker).run()
    }
    throw error instanceof GitHubError ? error : new GitHubError("github_unavailable")
  }
}

export async function submit(request: Request, env: Env, gh: GitHub, origin: string, owner: string) {
  const body = await input(request)
  const client = uuid(body.clientSubmissionId)
  const db = env.DB
  const get = () => db.prepare("SELECT * FROM feedback_items WHERE submitter_id=? AND client_submission_id=?")
    .bind(owner, client).first<Item>()
  let row = await get()
  if (row?.github_issue_number) return ticket(env, origin, row)
  if (!row) {
    const title = clean(body.title, 120)
    const description = clean(body.description, 5000, true)
    const category = clean(body.category, 16)
    check(categoryLabels.has(category))
    let device: string | null = null
    if (body.deviceInfo != null) {
      const info = body.deviceInfo as Record<string, unknown>
      device = JSON.stringify({
        appVersion: clean(info.appVersion, 80), osVersion: clean(info.osVersion, 80), deviceModel: clean(info.deviceModel, 80),
      })
    }
    const ids = body.attachmentIds ?? []
    check(Array.isArray(ids) && ids.length <= 3 && new Set(ids).size === ids.length)
    ids.forEach(uuid)
    const id = crypto.randomUUID()
    const now = Date.now()
    const placeholders = ids.map(() => "?").join(",") || "NULL"
    const available = `submitter_id=? AND feedback_id IS NULL AND id IN (${placeholders})`
    // Reserve all owned attachments or none, even when two submissions race.
    await db.batch([
      db.prepare(`INSERT OR IGNORE INTO feedback_items(id,submitter_id,client_submission_id,category,title,
        description,device_info_json,created_at,updated_at,last_event_at)
        SELECT ?,?,?,?,?,?,?,?,0,0 WHERE (SELECT count(*) FROM feedback_attachments WHERE ${available})=?`)
        .bind(id, owner, client, category, title, description, device, now, owner, ...ids, ids.length),
      db.prepare(`UPDATE feedback_attachments SET feedback_id=? WHERE ${available}
        AND EXISTS(SELECT 1 FROM feedback_items WHERE id=?)`).bind(id, owner, ...ids, id),
    ])
    row = await get()
    check(row, 403, "invalid_attachment")
  }
  if (row.github_issue_number) return ticket(env, origin, row)
  const saved = row
  const parts = ["## 反馈内容", literal(row.description)]
  if (row.device_info_json) {
    const device = JSON.parse(row.device_info_json)
    parts.push("## 设备信息", literal(`App ${device.appVersion}\nOS ${device.osVersion}\n设备 ${device.deviceModel}`))
  }
  const attachments = await images(env, origin, row.id)
  if (attachments.length) parts.push("## 截图", ...attachments.map((a, i) => `![截图 ${i + 1}](${a.url})`))
  parts.push("---", "匿名应用内反馈 · " + row.id)
  const issue = await deliver(db, "issue:" + row.id,
    marker => gh.createIssue(saved.title.replace(/@/g, "＠"), [...parts, marker].join("\n\n"),
      ["feedback", categoryLabels.get(saved.category)!]),
    gh.findIssue)
  await db.prepare(`UPDATE feedback_items SET github_issue_number=?,github_issue_url=?,updated_at=${stamp}
    WHERE id=? AND github_issue_number IS NULL`).bind(issue.number, issue.html_url, Date.now(), row.id).run()
  return detail(env, origin, owner, row.id)
}

export async function follow(request: Request, env: Env, gh: GitHub, owner: string, id: string) {
  const item = await owned(env, owner, id)
  check(!item.is_spam, 403, "suppressed")
  const data = await input(request)
  const client = uuid(data.clientCommentId)
  const body = clean(data.body, 2000, true)
  const db = env.DB
  const get = () => db.prepare("SELECT * FROM feedback_comments WHERE feedback_id=? AND client_comment_id=?")
    .bind(id, client).first<Comment>()
  const old = await get()
  if (old) return comment(old)
  const issue = item.github_issue_number
  if (item.status === "closed") await gh.reopen(issue)
  const created = await deliver(db, "comment:" + id + ":" + client,
    marker => gh.postComment(issue, "应用内匿名追评\n\n" + literal(body) + "\n\n" + marker),
    (marker, since) => gh.findComment(issue, marker, since))
  const now = Date.now()
  await db.batch([
    db.prepare(`INSERT OR IGNORE INTO feedback_comments VALUES(?,?,'submitter','我',?,?,?,?,?,0)`)
      .bind(crypto.randomUUID(), id, body, client, created.id, now, now),
    db.prepare(`UPDATE feedback_items SET status='open',updated_at=${stamp},last_event_at=max(last_event_at,?)
      WHERE id=? AND is_spam=0 AND changes()=1`).bind(now, now, id),
  ])
  const saved = await get()
  check(saved, 409)
  return comment(saved)
}
