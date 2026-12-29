import { authenticate, check, Env, HttpError, input, json } from "./common"
import { image, upload } from "./attachments"
import { detail, follow, list, submit } from "./feedback"
import { github, GitHub } from "./github"
import { webhook } from "./webhook"

export async function handle(request: Request, env: Env, gh: GitHub = github(env)): Promise<Response> {
  try {
    const url = new URL(request.url)
    const path = url.pathname
    const method = request.method
    if (method === "GET" && path === "/v1/health") {
      return json({ok: true, storageMode: env.ATTACHMENTS_BUCKET ? "r2" : "d1"})
    }
    if (method === "POST" && path === "/v1/webhooks/github") {
      await webhook(request, env)
      return json({ok: true})
    }
    const picture = path.match(/^\/v1\/attachments\/([^/]+)$/)
    if (picture && method === "GET") return await image(env, picture[1], url.searchParams.get("token"))

    const item = path.match(/^\/v1\/feedback\/([^/]+)(\/comments)?$/)
    if (method === "GET" && (path === "/v1/feedback" || (item && !item[2]))) {
      const owner = await authenticate(request, env, "read", 120)
      if (!item) return json(await list(env, url, owner))
      check(owner, 404, "not_found")
      return json(await detail(env, url.origin, owner, item[1]))
    }
    if (method === "POST" && path === "/v1/attachments") {
      const owner = await authenticate(request, env, "upload", 15)
      return json(await upload(request, env, owner!, url.origin))
    }
    if (method === "POST" && path === "/v1/feedback") {
      const owner = await authenticate(request, env, "create", 5)
      return json(await submit(request, env, gh, url.origin, owner!))
    }
    if (method === "POST" && item?.[2]) {
      const owner = await authenticate(request, env, "comment", 20)
      return json(await follow(request, env, gh, owner!, item[1]))
    }
    if (method === "PUT" && path === "/v1/devices/push-token") {
      const owner = await authenticate(request, env, "push", 20)
      const {platform, token} = await input(request)
      check((platform === "android" || platform === "ios") && typeof token === "string" && /^[!-~]{1,4096}$/.test(token))
      await env.DB.prepare(`INSERT INTO push_tokens VALUES(?,?,?,?) ON CONFLICT(submitter_id,platform)
        DO UPDATE SET token=excluded.token,updated_at=excluded.updated_at`).bind(owner, platform, token, Date.now()).run()
      return json({ok: true})
    }
    return json({error: "not_found"}, 404)
  } catch (error) {
    if (error instanceof HttpError) {
      if (error.status === 502) {
        const safe = /^github_(jwt_invalid|configuration|token_error|(token|issue|comment)_4\d\d|upstream_error|unavailable)$/
        return json({error: safe.test(error.message) ? error.message : "github_unavailable"}, 502)
      }
      return json({error: error.message}, error.status, error.retry ? {"Retry-After": String(error.retry)} : {})
    }
    return json({error: "service_unavailable"}, 503)
  }
}

export default {
  fetch(request: Request, env: Env) { return handle(request, env) },
} satisfies ExportedHandler<Env>
