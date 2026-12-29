import { Env, HttpError, utf8 } from "./common"

export type Issue = { number: number, html_url: string }
export interface GitHub {
  createIssue(title: string, body: string, labels: string[]): Promise<Issue>
  postComment(issue: number, body: string): Promise<{id: number}>
  reopen(issue: number): Promise<void>
  findIssue(marker: string, since: number): Promise<Issue | undefined>
  findComment(issue: number, marker: string, since: number): Promise<{id: number} | undefined>
}

export class GitHubError extends HttpError {
  constructor(code = "github_upstream_error") { super(502, code) }
}

// No write dispatched, or GitHub definitively rejected it.
export class Rejected extends GitHubError {}

function definite(status: number) {
  return status >= 400 && status < 500 && status !== 408 && status !== 429
}

export function derElement(tag: number, data: Uint8Array) {
  const length = [data.length % 256]
  for (let n = Math.floor(data.length / 256); n > 0; n = Math.floor(n / 256)) length.unshift(n % 256)
  if (data.length >= 128) length.unshift(0x80 | length.length)
  const result = new Uint8Array(1 + length.length + data.length)
  result[0] = tag
  result.set(length, 1)
  result.set(data, 1 + length.length)
  return result
}

function b64(data: Uint8Array) {
  return btoa(String.fromCharCode(...data)).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_")
}

async function jwt(appId: string, privateKey: string) {
  if (!appId) throw new Rejected("github_jwt_invalid")
  const pem = privateKey.replace(/\\r\\n|\\n/g, "\n").trim()
  const der = Uint8Array.from(atob(pem.replace(/-----[^-]+-----|\s/g, "")), c => c.charCodeAt(0))
  // GitHub also supplies PKCS#1. Wrap the RSA key in PKCS#8 for WebCrypto.
  const keyData = pem.includes("BEGIN RSA PRIVATE KEY")
    ? derElement(0x30, new Uint8Array([2,1,0,48,13,6,9,42,134,72,134,247,13,1,1,1,5,0,...derElement(4, der)]))
    : der
  const key = await crypto.subtle.importKey("pkcs8", keyData,
    {name: "RSASSA-PKCS1-v1_5", hash: "SHA-256"}, false, ["sign"])
  const now = Math.floor(Date.now() / 1000)
  const head = b64(utf8(JSON.stringify({alg: "RS256", typ: "JWT"})))
  const payload = b64(utf8(JSON.stringify({iat: now - 60, exp: now + 540, iss: appId})))
  const data = head + "." + payload
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, utf8(data))
  return data + "." + b64(new Uint8Array(signature))
}

const tokens = new Map<string, { token: string, expires: number }>()
export function github(env: Env, transport: typeof fetch = fetch): GitHub {
  const root = "https://api.github.com"
  const appId = env.GITHUB_APP_ID?.trim()
  const installation = env.GITHUB_INSTALLATION_ID?.trim()
  const owner = env.GITHUB_REPO_OWNER?.trim()
  const name = env.GITHUB_REPO_NAME?.trim()
  const repo = "/repos/" + encodeURIComponent(owner) + "/" + encodeURIComponent(name)
  const cacheKey = [appId, installation, repo].join(":")
  const headers = (token: string) => ({
    "User-Agent": "UJSBox-Feedback", Authorization: "Bearer " + token,
    Accept: "application/vnd.github+json", "Content-Type": "application/json",
  })

  // Compatible with the pinned workerd date. Never forward credentials or bodies to Location.
  async function send(path: string, init: RequestInit) {
    const response = await transport(root + path, {...init, redirect: "manual"})
    if (response.status >= 300 && response.status < 400) throw new GitHubError()
    return response
  }

  async function token() {
    const cached = tokens.get(cacheKey)
    if (cached && cached.expires > Date.now() + 90000) return cached.token
    if (!installation || !owner || !name) throw new Rejected("github_configuration")
    const path = "/app/installations/" + encodeURIComponent(installation) + "/access_tokens"
    const signed = await jwt(appId, env.GITHUB_APP_PRIVATE_KEY).catch(() => { throw new Rejected("github_jwt_invalid") })
    try {
      const response = await send(path, {
        method: "POST", headers: headers(signed),
        body: JSON.stringify({repositories: [name], permissions: {issues: "write"}}),
      })
      if (definite(response.status)) throw new Rejected("github_token_" + response.status)
      if (!response.ok) throw new Rejected("github_token_error")
      const result = await response.json<{ token: string, expires_at: string }>()
      if (typeof result.token !== "string" || !/^[!-~]+$/.test(result.token)) throw new Rejected("github_token_error")
      tokens.set(cacheKey, {token: result.token, expires: Date.parse(result.expires_at)})
      return result.token
    } catch (error) {
      throw error instanceof Rejected ? error : new Rejected("github_token_error")
    }
  }

  async function api<T>(path: string, method = "GET", body?: unknown): Promise<T> {
    const access = await token()
    try {
      const response = await send(repo + "/issues" + path, {
        method, headers: headers(access), body: JSON.stringify(body),
      })
      if (response.status === 401) tokens.delete(cacheKey)
      if (definite(response.status)) {
        const stage = path.includes("/comments") ? "comment" : "issue"
        throw new Rejected("github_" + stage + "_" + response.status)
      }
      if (!response.ok) throw new GitHubError()
      return await response.json<T>()
    } catch (error) {
      throw error instanceof GitHubError ? error : new GitHubError()
    }
  }

  async function find<T>(path: string, marker: string, since: number): Promise<T | undefined> {
    const start = encodeURIComponent(new Date(since - 60000).toISOString())
    for (let page = 1; page <= 5; page++) {
      const rows = await api<Array<T & {body?: string, user?: {type: string}}>>(
        path + "since=" + start + "&per_page=100&page=" + page)
      if (!Array.isArray(rows)) throw new GitHubError()
      const match = rows.find(row => row?.user?.type === "Bot" && typeof row.body === "string" && row.body.endsWith(marker))
      if (match || rows.length < 100) return match
    }
  }

  function validIssue(issue: Issue) {
    if (!Number.isSafeInteger(issue?.number) || issue.number < 1 ||
        typeof issue.html_url !== "string" || !/^https:\/\/github\.com\/[\w.-]+\/[\w.-]+\/issues\/\d+$/.test(issue.html_url)) {
      throw new GitHubError()
    }
    return issue
  }

  function validComment(comment: {id: number}) {
    if (!Number.isSafeInteger(comment?.id) || comment.id < 1) throw new GitHubError()
    return comment
  }

  return {
    createIssue: (title, body, labels) => api<Issue>("", "POST", {title, body, labels}).then(validIssue),
    postComment: (issue, body) => api<{id: number}>(`/${issue}/comments`, "POST", {body}).then(validComment),
    async reopen(issue) { await api("/" + issue, "PATCH", {state: "open"}) },
    async findIssue(marker, since) {
      const row = await find<Issue>("?state=all&", marker, since)
      return row && validIssue(row)
    },
    async findComment(issue, marker, since) {
      const row = await find<{id: number}>(`/${issue}/comments?`, marker, since)
      return row && validComment(row)
    },
  }
}
