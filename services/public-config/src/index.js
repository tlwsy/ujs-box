import remoteConfig from "../../../config/remote-config.json";
import releaseManifest from "../../../config/release-manifest.json";

const FILES = {
  "/remote-config.json": JSON.stringify(remoteConfig, null, 2) + "\n",
  "/release-manifest.json": JSON.stringify(releaseManifest, null, 2) + "\n",
};

const etagCache = new Map();

async function getEtag(path, body) {
  let cached = etagCache.get(path);
  if (cached) return cached;
  const data = new TextEncoder().encode(body);
  const hashBuffer = await crypto.subtle.digest("SHA-256", data);
  const hex = Array.from(new Uint8Array(hashBuffer))
    .slice(0, 16)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
  cached = `"${hex}"`;
  etagCache.set(path, cached);
  return cached;
}

function jsonError(status, message) {
  return new Response(JSON.stringify({ error: message }) + "\n", {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}

export default {
  async fetch(request) {
    if (request.method !== "GET" && request.method !== "HEAD") {
      return jsonError(405, "Method Not Allowed");
    }
    const url = new URL(request.url);
    const body = FILES[url.pathname];
    if (!body) {
      return jsonError(404, "Not Found");
    }
    const etag = await getEtag(url.pathname, body);
    const headers = {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "public, max-age=300",
      "ETag": etag,
      "X-Content-Type-Options": "nosniff",
    };
    const ifNoneMatch = request.headers.get("If-None-Match");
    if (ifNoneMatch && ifNoneMatch.split(",").map((v) => v.trim()).includes(etag)) {
      return new Response(null, { status: 304, headers });
    }
    return new Response(request.method === "HEAD" ? null : body, { status: 200, headers });
  },
};
