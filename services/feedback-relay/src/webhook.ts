import { bytes, check, clean, Env, equal, hmac, parse } from "./common"
import { Item, stamp } from "./feedback"

type Event = {
  action: string, repository?: { full_name: string },
  issue?: { number: number, updated_at: string, state: string, labels?: {name: string}[] },
  label?: {name: string},
  comment?: {
    id: number, user: {login: string, type: string}, author_association: string, body: string,
    created_at: string, updated_at: string,
  }
}

export async function webhook(request: Request, env: Env) {
  const raw = await bytes(request, 1048576)
  const signature = request.headers.get("X-Hub-Signature-256")
  check(signature && /^sha256=[0-9a-f]{64}$/.test(signature) &&
    equal(signature, "sha256=" + await hmac(env.GITHUB_WEBHOOK_SECRET, raw)), 401, "invalid_signature")
  const event = parse(raw) as Event
  const kind = request.headers.get("X-GitHub-Event")
  if (kind !== "issues" && kind !== "issue_comment") return
  check(event.repository?.full_name.toLowerCase() === (env.GITHUB_REPO_OWNER.trim() + "/" + env.GITHUB_REPO_NAME.trim()).toLowerCase(), 403)
  const issue = event.issue
  check(issue && Number.isSafeInteger(issue.number))
  const db = env.DB
  const row = await db.prepare("SELECT * FROM feedback_items WHERE github_issue_number=?").bind(issue.number).first<Item>()
  if (!row) return
  const now = Date.now()
  if (kind === "issues") {
    if (!["closed","reopened","labeled","unlabeled"].includes(event.action)) return
    const time = Date.parse(issue.updated_at)
    check(Number.isFinite(time))
    const suppressed = (label: string) => ["spam","invalid"].includes(label.toLowerCase())
    const spam = issue.labels ? issue.labels.some(label => suppressed(label.name)) :
      suppressed(event.label?.name ?? "") ? event.action === "labeled" : Boolean(row.is_spam)
    const status = event.action === "closed" ? "closed" : event.action === "reopened" ? "open" : null
    await db.prepare(`UPDATE feedback_items SET is_spam=?,status=coalesce(?,status),updated_at=${stamp},last_event_at=?
      WHERE id=? AND last_event_at<=? AND (is_spam!=? OR status!=coalesce(?,status) OR last_event_at<?)`)
      .bind(+spam, status, now, time, row.id, time, +spam, status, time).run()
    return
  }
  if (!["created","edited","deleted"].includes(event.action)) return
  const c = event.comment
  check(c && Number.isSafeInteger(c.id))
  if (c.user.type === "Bot" || !["OWNER","MEMBER","COLLABORATOR"].includes(c.author_association) ||
      /<!-- ujsbox-feedback:[a-f0-9-]{36} -->$/.test(c.body)) return
  const created = Date.parse(c.created_at)
  const updated = Date.parse(c.updated_at)
  check(Number.isFinite(created) && Number.isFinite(updated))
  const deleted = event.action === "deleted"
  const body = deleted ? "" : clean(c.body.slice(0, 65536), 65536, true)
  // Keep tombstones so redelivery of an older create cannot resurrect a removed comment.
  await db.batch([
    db.prepare(`INSERT INTO feedback_comments VALUES(?,?,'maintainer',?,?,NULL,?,?,?,?)
      ON CONFLICT(github_comment_id) DO UPDATE SET body=excluded.body,updated_at=excluded.updated_at,
      deleted=excluded.deleted WHERE author_role='maintainer' AND deleted=0 AND feedback_id=excluded.feedback_id
      AND (excluded.deleted=1 OR updated_at<excluded.updated_at OR (updated_at=excluded.updated_at AND body!=excluded.body))`)
      .bind(crypto.randomUUID(), row.id, clean(c.user.login, 80), body, c.id, created, updated, +deleted),
    db.prepare(`UPDATE feedback_items SET updated_at=${stamp},last_event_at=max(?,last_event_at),
      status=CASE WHEN status='closed' THEN 'closed'
        WHEN EXISTS(SELECT 1 FROM feedback_comments WHERE feedback_id=? AND author_role='maintainer'
          AND deleted=0 AND created_at>=coalesce((SELECT max(created_at) FROM feedback_comments
          WHERE feedback_id=? AND author_role='submitter'),0)) THEN 'replied'
        ELSE 'open' END WHERE id=? AND changes()=1`).bind(now, updated, row.id, row.id, row.id),
  ])
}
