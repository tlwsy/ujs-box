/// <reference types="@cloudflare/vitest-pool-workers/types" />
import { env } from "cloudflare:workers"
import { applyD1Migrations } from "cloudflare:test"
import { beforeAll, describe, expect, it, vi } from "vitest"
import { Env, hex, hmac, utf8 } from "../src/common"
import { derElement, github, GitHub } from "../src/github"
import { handle } from "../src/index"

const bindings = env as unknown as Env & {MIGRATIONS: Parameters<typeof applyD1Migrations>[1]}
beforeAll(async () => { await applyD1Migrations(bindings.DB, bindings.MIGRATIONS) })
const id = () => crypto.randomUUID()
const secret = () => hex(crypto.getRandomValues(new Uint8Array(32)).buffer)
const origin = "https://feedback.example"
const jpg = new Uint8Array([255,216,255,1])
let issue = 0
let comment = 1000

function client(r2 = false) {
  const settings: Env = {
    DB: bindings.DB, ATTACHMENTS_BUCKET: r2 ? bindings.ATTACHMENTS_BUCKET : undefined,
    GITHUB_APP_ID: id(), GITHUB_APP_PRIVATE_KEY: "", GITHUB_INSTALLATION_ID: id(),
    GITHUB_REPO_OWNER: "owner", GITHUB_REPO_NAME: "project",
    GITHUB_WEBHOOK_SECRET: secret(), ATTACHMENT_SIGNING_SECRET: secret(),
  }
  const user = id(), token = secret()
  const auth = {"X-Submitter-Id": user, Authorization: "Bearer " + token, "CF-Connecting-IP": id()}
  const gh: GitHub = {
    createIssue: vi.fn(async () => ({number: ++issue, html_url: "https://github.com/owner/project/issues/" + issue})),
    postComment: vi.fn(async () => ({id: ++comment})), reopen: vi.fn(async () => {}),
    findComment: vi.fn(async () => undefined), findIssue: vi.fn(async () => undefined),
  }
  function call(path: string, method = "GET", data?: unknown, headers: Record<string,string> = {}) {
    return handle(new Request(origin + "/v1/" + path, {
      method, headers: {...auth, "Content-Type": "application/json", ...headers},
      body: data instanceof Uint8Array || typeof data === "string" ? data : JSON.stringify(data),
    }), settings, gh)
  }
  const upload = (key = id(), data = jpg) => call("attachments", "POST", data,
    {"X-Client-Attachment-Id": key, "Content-Type": "image/jpeg"})
  const payload = {clientSubmissionId: id(), category: "suggestion", title: "建议", description: "文字\n![非法](https://example.org)"}
  const submit = (extra = {}) => call("feedback", "POST", {...payload, ...extra})
  async function hook(kind: string, action: string, number: number, extra = {}) {
    const body = JSON.stringify({action, repository: {full_name: "owner/project"},
      issue: {number, updated_at: new Date(Date.now() + 5000).toISOString()}, ...extra})
    return call("webhooks/github", "POST", body, {"X-GitHub-Event": kind,
      "X-Hub-Signature-256": "sha256=" + await hmac(settings.GITHUB_WEBHOOK_SECRET, utf8(body))})
  }
  return {call, gh, user, settings, upload, submit, hook, payload}
}

describe("GitHub delivery", () => {
  let pem: string
  beforeAll(async () => {
    const pair = await crypto.subtle.generateKey({name:"RSASSA-PKCS1-v1_5",modulusLength:2048,
      publicExponent:new Uint8Array([1,0,1]),hash:"SHA-256"},true,["sign","verify"]) as CryptoKeyPair
    const der = await crypto.subtle.exportKey("pkcs8", pair.privateKey)
    if (!(der instanceof ArrayBuffer)) throw new Error("Expected binary PKCS#8")
    // WebCrypto RSA-2048 PKCS#8 has a four-byte SEQUENCE header, version and
    // algorithm (18 bytes), then a four-byte OCTET STRING header.
    const bytes = new Uint8Array(der)
    expect(Array.from(bytes.slice(22,24))).toEqual([4, 0x82])
    pem = " \uFEFF\r\n-----BEGIN RSA PRIVATE KEY-----\\n" + btoa(String.fromCharCode(...bytes.slice(26))) +
      "\\n-----END RSA PRIVATE KEY-----\r\n "
  })
  const installation = () => Response.json({token:secret(),expires_at:new Date(Date.now()+3600000).toISOString()})

  it.each([
    ["token", 301], ["token", 302], ["token", 307],
    ["issue", 303], ["issue", 308], ["issue", 304], ["issue", 399],
  ] as const)("blocks %s redirects (%i) in workerd without contacting Location", async (stage, status) => {
    const c = client()
    c.settings.GITHUB_APP_PRIVATE_KEY = pem
    const calls: string[] = []
    Object.assign(c.gh, github(c.settings, async (url, init) => {
      // Use workerd's Request constructor with the actual options, even though the network is stubbed.
      const request = new Request(url, init)
      const exchange = request.url.endsWith("/access_tokens")
      calls.push([new URL(request.url).host, exchange ? "token" : "issue", init?.redirect, request.redirect].join(" "))
      if (exchange && stage === "issue") return installation()
      return new Response(null, {status, headers: {Location: "https://redirect.invalid/other"}})
    }))
    const result = await c.submit()
    const expected = ["api.github.com token manual manual"]
    if (stage === "issue") expected.push("api.github.com issue manual manual")
    expect(calls).toEqual(expected)
    expect(result.status).toBe(502)
    expect(await result.json()).toEqual({error: stage === "token" ? "github_token_error" : "github_upstream_error"})
  })

  it("encodes minimal DER lengths", () => {
    for (const [size, length] of [[0,[0]], [127,[127]], [128,[129,128]], [255,[129,255]],
      [256,[130,1,0]], [65536,[131,1,0,0]]] as const) {
      expect(Array.from(derElement(4,new Uint8Array(size)).slice(0,1+length.length))).toEqual([4,...length])
    }
  })

  it("normalizes BOM and whitespace in GitHub configuration and accepts PKCS#1", async () => {
    const c = client()
    const app = c.settings.GITHUB_APP_ID, install = c.settings.GITHUB_INSTALLATION_ID
    for (const name of ["GITHUB_APP_ID","GITHUB_INSTALLATION_ID","GITHUB_REPO_OWNER","GITHUB_REPO_NAME"] as const) {
      c.settings[name] = " \uFEFF\r\n" + c.settings[name] + "\r\n "
    }
    c.settings.GITHUB_APP_PRIVATE_KEY = pem
    const paths: string[] = []
    Object.assign(c.gh, github(c.settings, async (url, init) => {
      paths.push(new URL(String(url)).pathname)
      if (paths.length === 1) {
        const claims = new Headers(init?.headers).get("Authorization")!.split(".")[1]
        expect(JSON.parse(atob(claims.replace(/-/g,"+").replace(/_/g,"/"))).iss).toBe(app)
        expect(JSON.parse(String(init?.body)).repositories).toEqual(["project"])
        return installation()
      }
      return Response.json({number:++issue, html_url:"https://github.com/owner/project/issues/" + issue})
    }))
    expect((await c.submit()).status).toBe(200)
    expect(paths).toEqual(["/app/installations/" + install + "/access_tokens","/repos/owner/project/issues"])
    expect((await c.hook("issues","closed",issue)).status).toBe(200)
  })

  it.each([
    ["jwt", 0, "github_jwt_invalid", false],
    ["token", 401, "github_token_401", false], ["token", 403, "github_token_403", false],
    ["token", 404, "github_token_404", false], ["token", 422, "github_token_422", false],
    ["token", 503, "github_token_error", false], ["token", 0, "github_token_error", false],
    ["token", 302, "github_token_error", false], ["issue", 307, "github_upstream_error", true],
    ["comment", 308, "github_upstream_error", true],
    ["issue", 403, "github_issue_403", false], ["issue", 404, "github_issue_404", false],
    ["issue", 410, "github_issue_410", false], ["issue", 422, "github_issue_422", false],
    ["issue", 408, "github_upstream_error", true], ["issue", 429, "github_upstream_error", true],
    ["issue", 503, "github_upstream_error", true], ["issue", 0, "github_upstream_error", true],
    ["issue", 201, "github_upstream_error", true], ["comment", 201, "github_upstream_error", true],
    ["comment", 403, "github_comment_403", false], ["comment", 404, "github_comment_404", false],
    ["comment", 422, "github_comment_422", false], ["comment", 502, "github_upstream_error", true],
  ] as const)("sanitizes %s %i and preserves the correct reservation", async (stage,status,code,keep) => {
    const c = client()
    let send = () => c.submit()
    if (stage === "comment") {
      const ticket = await (await c.submit()).json<{id:string}>()
      const data = {clientCommentId:id(),body:"private fixture"}
      send = () => c.call("feedback/" + ticket.id + "/comments","POST",data)
    }
    c.settings.GITHUB_APP_PRIVATE_KEY = stage === "jwt" ? "invalid" : pem
    let writes = 0, searches = 0
    Object.assign(c.gh, github(c.settings, async (url, init) => {
      if (String(url).endsWith("access_tokens")) {
        if (stage !== "token") return installation()
      } else if (init?.method === "GET") {
        searches++
        return Response.json([])
      } else writes++
      if (!status) throw new Error("private fixture")
      return Response.json({message:"private fixture"},{status})
    }))
    const first = await send()
    expect(first.status).toBe(502)
    expect(await first.json()).toEqual({error:code})
    expect((await send()).status).toBe(keep ? 409 : 502)
    expect(searches).toBe(keep ? 1 : 0)
    expect(writes).toBe(stage === "jwt" || stage === "token" ? 0 : keep ? 1 : 2)
  })
})

describe("feedback relay", () => {
  it.each([false,true])("stores a single signed image with R2=%s", async r2 => {
    const c = client(r2)
    expect(await (await c.call("health")).json()).toEqual({ok:true,storageMode:r2 ? "r2" : "d1"})
    const key = id()
    const first = await (await c.upload(key)).json<{attachmentId:string,url:string}>()
    expect(await (await c.upload(key)).json()).toEqual(first)
    expect((await c.call("attachments/" + first.attachmentId + "?token=" + secret())).status).toBe(403)
    const res = await handle(new Request(first.url), c.settings, c.gh)
    expect(res.headers.get("X-Content-Type-Options")).toBe("nosniff")
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(jpg)
    expect((await c.upload(id(), new Uint8Array(4))).status).toBe(415)
    expect((await c.upload(id(), new Uint8Array((r2 ? 2097152 : 307200) + 1))).status).toBe(413)
    expect((await client().submit({attachmentIds:[first.attachmentId]})).status).toBe(403)
    const created = await c.submit({attachmentIds:[first.attachmentId], deviceInfo:{appVersion:"1",osVersion:"2",deviceModel:"3"}})
    expect(created.status).toBe(200)
    expect(c.gh.createIssue).toHaveBeenCalledWith("建议", expect.stringContaining(first.url), ["feedback","enhancement"])
    expect(vi.mocked(c.gh.createIssue).mock.calls[0][1]).toContain("\n    ![非法]")
  })

  it("checks ownership, rejects token mismatch and limits creations", async () => {
    const c = client()
    const first = await (await c.submit()).json<{id:string}>()
    expect((await c.call("feedback/" + first.id)).status).toBe(200)
    expect((await c.call("feedback", "GET", undefined, {Authorization:"Bearer " + secret()})).status).toBe(401)
    expect((await client().call("feedback/" + first.id)).status).toBe(404)
    expect((await c.call("devices/push-token","PUT",{platform:"ios", token:secret()})).status).toBe(200)
    expect((await c.submit({clientSubmissionId:id(), title:" ".repeat(121)})).status).toBe(400)
    for (let i=0; i<3; i++) expect(await (await c.submit()).json()).toEqual(first)
    const rejected = await c.submit()
    expect(rejected.status).toBe(429)
    expect(Number(rejected.headers.get("Retry-After"))).toBeGreaterThan(0)
    expect(c.gh.createIssue).toHaveBeenCalledTimes(1)
  })

  it("recovers an ambiguous issue POST by marker without replay", async () => {
    const c = client()
    vi.mocked(c.gh.createIssue).mockRejectedValueOnce(new Error("timeout"))
    expect((await c.submit()).status).toBe(502)
    expect((await c.submit()).status).toBe(409)
    vi.mocked(c.gh.findIssue).mockResolvedValueOnce({number:++issue, html_url:"https://github.com/owner/project/issues/" + issue})
    expect((await c.submit()).status).toBe(200)
    expect(c.gh.createIssue).toHaveBeenCalledTimes(1)
    const marker = vi.mocked(c.gh.findIssue).mock.calls[0][0]
    expect(vi.mocked(c.gh.createIssue).mock.calls[0][1].endsWith(marker)).toBe(true)
  })

  it("serializes simultaneous duplicate requests and enforces owner and IP limits independently", async () => {
    const c = client()
    const concurrent = await Promise.all([c.submit(),c.submit()])
    expect(concurrent.some(r => r.ok)).toBe(true)
    expect(concurrent.every(r => r.ok || r.status === 409)).toBe(true)
    expect(c.gh.createIssue).toHaveBeenCalledTimes(1)
    for (let i=0; i<3; i++) {
      expect((await c.call("feedback","POST",c.payload,{"CF-Connecting-IP":id()})).status).toBe(200)
    }
    expect((await c.call("feedback","POST",c.payload,{"CF-Connecting-IP":id()})).status).toBe(429)
    const ip = id()
    for (let i=0; i<6; i++) {
      const response = await client().call("feedback","POST",{},{"CF-Connecting-IP":ip})
      expect(response.status).toBe(i===5 ? 429 : 400)
    }
  })

  it("verifies webhooks, merges edits/deletions, reopens once, and suppresses invalid feedback", async () => {
    const c = client()
    const t = await (await c.submit()).json<{id:string,issueNumber:number,updatedAtEpochMillis:number}>()
    const path = "feedback/" + t.id
    const read = async () => (await c.call(path)).json<{status:string,isSpam:boolean,comments:{body:string}[]}>()
    expect((await c.call("webhooks/github","POST",{})).status).toBe(401)
    const time = new Date().toISOString()
    const reply = {id: ++comment, user:{login:"admin",type:"User"}, author_association:"OWNER",
      body:"回复", created_at:time,updated_at:time}
    const send = (action: string, patch = {}) => c.hook("issue_comment",action,t.issueNumber,{comment:{...reply,...patch}})
    await send("created",{author_association:"NONE"})
    await send("created",{user:{type:"Bot"}})
    expect((await read()).comments).toHaveLength(0)
    expect((await send("created")).status).toBe(200)
    await send("created")
    expect(await read()).toMatchObject({status:"replied",comments:[{body:"回复"}]})
    const page = await (await c.call("feedback?since=" + t.updatedAtEpochMillis)).json<{items:unknown[]}>()
    expect(page.items).toHaveLength(1)
    await send("edited",{body:"新内容"})
    expect((await read()).comments[0].body).toBe("新内容")
    await send("deleted")
    await send("created")
    expect((await read()).comments).toHaveLength(0)
    await c.hook("issues","closed",t.issueNumber)
    expect((await read()).status).toBe("closed")
    const data = {clientCommentId:id(),body:"感谢"}
    const follow = () => c.call(path + "/comments","POST",data)
    expect((await follow()).status).toBe(200)
    expect((await follow()).status).toBe(200)
    expect(c.gh.reopen).toHaveBeenCalledTimes(1)
    expect(c.gh.postComment).toHaveBeenCalledTimes(1)
    expect((await read()).status).toBe("open")
    await c.hook("issues","labeled",t.issueNumber,{label:{name:"invalid"}})
    expect((await read()).isSpam).toBe(true)
    expect((await follow()).status).toBe(403)
    await c.hook("issues","unlabeled",t.issueNumber,{label:{name:"invalid"}})
    expect((await read()).isSpam).toBe(false)
  })

  it("signs an RS256 JWT with a transient test key and reuses the scoped installation token", async () => {
    const {settings} = client()
    const pair = await crypto.subtle.generateKey({name:"RSASSA-PKCS1-v1_5",modulusLength:2048,
      publicExponent:new Uint8Array([1,0,1]),hash:"SHA-256"},true,["sign","verify"]) as CryptoKeyPair
    const der = await crypto.subtle.exportKey("pkcs8",pair.privateKey)
    if (!(der instanceof ArrayBuffer)) throw new Error("Expected binary PKCS#8")
    settings.GITHUB_APP_PRIVATE_KEY = btoa(String.fromCharCode(...new Uint8Array(der)))
    const token = secret()
    let exchanges = 0
    const api = github(settings, async (url, init) => {
      const auth = new Headers(init?.headers).get("Authorization")!
      if (String(url).endsWith("access_tokens")) {
        exchanges++
        const parts = auth.slice(7).split(".")
        const sig = Uint8Array.from(atob(parts[2].replace(/-/g,"+").replace(/_/g,"/")), c => c.charCodeAt(0))
        expect(await crypto.subtle.verify("RSASSA-PKCS1-v1_5",pair.publicKey,sig,utf8(parts.slice(0,2).join(".")))).toBe(true)
        return Response.json({token,expires_at:new Date(Date.now()+3600000).toISOString()})
      }
      expect(auth).toBe("Bearer " + token)
      return Response.json({id:++comment})
    })
    await api.postComment(1,"one")
    await api.postComment(1,"two")
    expect(exchanges).toBe(1)
  })
})
