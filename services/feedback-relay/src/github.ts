import { check, Env, HttpError, utf8 } from "./common"

export type Issue = { number: number, html_url: string }
export interface GitHub {
  createIssue(title: string, body: string, labels: string[]): Promise<Issue>
  postComment(issue: number, body: string): Promise<{id: number}>
  reopen(issue: number): Promise<void>
  findIssue(marker: string, since: number): Promise<Issue | undefined>
  findComment(issue: number, marker: string, since: number): Promise<{id: number} | undefined>
}

// Only a definite rejection may release the delivery reservation.
export class Rejected extends HttpError {
  constructor() { super(502, "github_rejected") }
}

function b64(data: Uint8Array) {
  return btoa(String.fromCharCode(...data)).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_")
}

async function jwt(env: Env) {
  const pem = env.GITHUB_APP_PRIVATE_KEY.replace(/\\n/g, "\n")
  const der = Uint8Array.from(atob(pem.replace(/-----[^-]+-----|\s/g, "")), c => c.charCodeAt(0))
  // GitHub also supplies PKCS#1. Wrap the RSA key in PKCS#8 for WebCrypto.
  function element(tag: number, data: Uint8Array) {
    return new Uint8Array([tag, 0x82, data.length >> 8, data.length & 255, ...data])
  }
  const keyData = pem.includes("BEGIN RSA PRIVATE KEY")
    ? element(0x30, new Uint8Array([2,1,0,48,13,6,9,42,134,72,134,247,13,1,1,1,5,0,...element(4, der)]))
    : der
  const key = await crypto.subtle.importKey("pkcs8", keyData,
    {name: "RSASSA-PKCS1-v1_5", hash: "SHA-256"}, false, ["sign"])
  const now = Math.floor(Date.now() / 1000)
  const head = b64(utf8(JSON.stringify({alg: "RS256", typ: "JWT"})))
  const payload = b64(utf8(JSON.stringify({iat: now - 60, exp: now + 540, iss: env.GITHUB_APP_ID})))
  const data = head + "." + payload
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, utf8(data))
  return data + "." + b64(new Uint8Array(signature))
}

const tokens = new Map<string, { token: string, expires: number }>()
export function github(env: Env, transport: typeof fetch = fetch): GitHub {
  const root = "https://api.github.com"
  const repo = "/repos/" + encodeURIComponent(env.GITHUB_REPO_OWNER) + "/" + encodeURIComponent(env.GITHUB_REPO_NAME)
  const cacheKey = [env.GITHUB_APP_ID, env.GITHUB_INSTALLATION_ID, repo].join(":")
  const headers = (token: string) => ({
    "User-Agent": "UJSBox-Feedback", Authorization: "Bearer " + token,
    Accept: "application/vnd.github+json", "Content-Type": "application/json",
  })

  async function token() {
    const cached = tokens.get(cacheKey)
    if (cached && cached.expires > Date.now() + 90000) return cached.token
    const path = "/app/installations/" + encodeURIComponent(env.GITHUB_INSTALLATION_ID) + "/access_tokens"
    try {
      const response = await transport(root + path, {
        method: "POST", headers: headers(await jwt(env)), redirect: "error",
        body: JSON.stringify({repositories: [env.GITHUB_REPO_NAME], permissions: {issues: "write"}}),
      })
      check(response.ok, 502)
      const result = await response.json<{ token: string, expires_at: string }>()
      check(result.token, 502)
      tokens.set(cacheKey, {token: result.token, expires: Date.parse(result.expires_at)})
      return result.token
    } catch { throw new Rejected() }
  }

  async function api<T>(path: string, method = "GET", body?: unknown): Promise<T> {
    const response = await transport(root + repo + "/issues" + path, {
      method, headers: headers(await token()), body: JSON.stringify(body), redirect: "error",
    })
    if (response.status === 401) tokens.delete(cacheKey)
    if (response.status >= 400 && response.status < 500 && response.status !== 408) throw new Rejected()
    check(response.ok, 502, "github_unavailable")
    return response.json<T>()
  }

  async function find<T>(path: string, marker: string, since: number): Promise<T | undefined> {
    const start = encodeURIComponent(new Date(since - 60000).toISOString())
    for (let page = 1; page <= 5; page++) {
      const rows = await api<Array<T & {body?: string, user?: {type: string}}>>(
        path + "since=" + start + "&per_page=100&page=" + page)
      const match = rows.find(row => row.user?.type === "Bot" && row.body?.endsWith(marker))
      if (match || rows.length < 100) return match
    }
  }

  return {
    createIssue: (title, body, labels) => api<Issue>("", "POST", {title, body, labels}),
    postComment: (issue, body) => api<{id: number}>(`/${issue}/comments`, "POST", {body}),
    async reopen(issue) { await api("/" + issue, "PATCH", {state: "open"}) },
    findIssue: (marker, since) => find<Issue>("?state=all&", marker, since),
    findComment: (issue, marker, since) => find<{id: number}>(`/${issue}/comments?`, marker, since),
  }
}
