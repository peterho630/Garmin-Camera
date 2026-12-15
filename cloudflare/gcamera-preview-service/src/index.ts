import { DurableObject } from "cloudflare:workers";

interface Env {
  PREVIEWS: DurableObjectNamespace<PreviewObject>;
  INSTALLATIONS: DurableObjectNamespace<InstallationObject>;
  UPLOAD_SECRET?: string;
  PREVIEW_TTL_SECONDS?: string;
}

const DEFAULT_PREVIEW_TTL_MS = 180_000;
const MAX_IMAGE_BYTES = 256 * 1024;
const TOKEN_BYTES = 24;
const TOKEN_PATTERN = /^[A-Za-z0-9_-]{32}$/;
const INSTALLATION_ID_BYTES = 18;
const INSTALLATION_TOKEN_BYTES = 32;
const INSTALLATION_ID_PATTERN = /^[A-Za-z0-9_-]{24}$/;
const INSTALLATION_TOKEN_PATTERN = /^[A-Za-z0-9_-]{43}$/;
const REGISTRATION_WINDOW_MS = 60 * 60 * 1_000;
const MAX_REGISTRATIONS_PER_WINDOW = 10;
const UPLOAD_WINDOW_MS = 60 * 1_000;
const MAX_UPLOADS_PER_WINDOW = 60;

const jsonHeaders = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff"
};

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);

    if (request.method === "GET" && url.pathname === "/health") {
      return json({ ok: true, service: "gcamera-preview", version: 3 });
    }

    if (request.method === "POST" && url.pathname === "/v1/installations") {
      const allowed = await registrationAllowed(request, env);
      if (!allowed) return json({ error: "registration_rate_limited" }, 429);

      const installationId = randomUrlToken(INSTALLATION_ID_BYTES);
      const installationToken = randomUrlToken(INSTALLATION_TOKEN_BYTES);
      const installation = env.INSTALLATIONS.getByName(installationId);
      const initialized = await installation.fetch(
        "https://installation.internal/initialize",
        {
          method: "PUT",
          headers: { Authorization: `Bearer ${installationToken}` }
        }
      );

      if (!initialized.ok) {
        return json({ error: "installation_failed" }, 503);
      }

      return json(
        {
          installationId,
          installationToken,
          createdAt: Date.now()
        },
        201
      );
    }

    if (request.method === "POST" && url.pathname === "/v1/previews") {
      if (!(await isAuthorized(request, env, true))) return unauthorized();

      const contentType = request.headers.get("Content-Type") ?? "";
      if (!contentType.toLowerCase().startsWith("image/jpeg")) {
        return json({ error: "jpeg_required" }, 415);
      }

      const image = await request.arrayBuffer();
      if (image.byteLength === 0 || image.byteLength > MAX_IMAGE_BYTES) {
        return json(
          { error: "invalid_image_size", maxBytes: MAX_IMAGE_BYTES },
          413
        );
      }

      if (!looksLikeJpeg(image)) {
        return json({ error: "invalid_jpeg" }, 415);
      }

      const token = randomToken();
      const expiresAt = Date.now() + previewTtlMs(env);
      const preview = env.PREVIEWS.getByName(token);
      const stored = await preview.fetch("https://preview.internal/store", {
        method: "PUT",
        headers: {
          "Content-Type": "image/jpeg",
          "X-Expires-At": expiresAt.toString()
        },
        body: image
      });

      if (!stored.ok) {
        return json({ error: "store_failed" }, 503);
      }

      console.log(JSON.stringify({
        event: "preview_stored",
        bytes: image.byteLength,
        ttlSeconds: Math.round((expiresAt - Date.now()) / 1_000)
      }));

      const previewUrl = new URL(request.url);
      previewUrl.pathname = `/p/${token}`;
      previewUrl.search = "";
      previewUrl.hash = "";

      return json(
        {
          id: token,
          url: previewUrl.toString(),
          expiresAt,
          byteCount: image.byteLength
        },
        201
      );
    }

    if ((request.method === "GET" || request.method === "HEAD") &&
        url.pathname.startsWith("/p/")) {
      const token = url.pathname.slice(3);
      if (!TOKEN_PATTERN.test(token)) return notFound();

      const preview = env.PREVIEWS.getByName(token);
      const response = await preview.fetch("https://preview.internal/image", {
        method: request.method
      });
      return withPublicImageHeaders(response);
    }

    if (request.method === "DELETE" &&
        url.pathname.startsWith("/v1/previews/")) {
      if (!(await isAuthorized(request, env, false))) return unauthorized();

      const token = url.pathname.slice("/v1/previews/".length);
      if (!TOKEN_PATTERN.test(token)) return notFound();

      const preview = env.PREVIEWS.getByName(token);
      await preview.fetch("https://preview.internal/image", {
        method: "DELETE"
      });
      return new Response(null, {
        status: 204,
        headers: { "Cache-Control": "no-store" }
      });
    }

    return notFound();
  }
} satisfies ExportedHandler<Env>;

export class PreviewObject extends DurableObject<Env> {
  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);

    if (request.method === "PUT" && url.pathname === "/store") {
      const expiresAt = Number(request.headers.get("X-Expires-At"));
      const image = await request.arrayBuffer();
      if (!Number.isFinite(expiresAt) || expiresAt <= Date.now()) {
        return new Response("invalid expiry", { status: 400 });
      }

      await this.ctx.storage.put("image", image);
      await this.ctx.storage.put("expiresAt", expiresAt);
      await this.ctx.storage.setAlarm(expiresAt);
      return new Response(null, { status: 204 });
    }

    if ((request.method === "GET" || request.method === "HEAD") &&
        url.pathname === "/image") {
      const expiresAt =
        await this.ctx.storage.get<number>("expiresAt");
      if (expiresAt == null || expiresAt <= Date.now()) {
        await this.ctx.storage.deleteAll();
        return notFound();
      }

      const image = await this.ctx.storage.get<ArrayBuffer>("image");
      if (image == null) return notFound();

      return new Response(request.method === "HEAD" ? null : image, {
        status: 200,
        headers: {
          "Content-Type": "image/jpeg",
          "Content-Length": image.byteLength.toString()
        }
      });
    }

    if (request.method === "DELETE" && url.pathname === "/image") {
      await this.ctx.storage.deleteAll();
      return new Response(null, { status: 204 });
    }

    return notFound();
  }

  async alarm(): Promise<void> {
    await this.ctx.storage.deleteAll();
  }
}

export class InstallationObject extends DurableObject<Env> {
  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);

    if (request.method === "PUT" && url.pathname === "/initialize") {
      const token = bearerToken(request);
      if (!INSTALLATION_TOKEN_PATTERN.test(token)) return unauthorized();
      if (await this.ctx.storage.get<string>("tokenHash")) {
        return json({ error: "already_initialized" }, 409);
      }

      await this.ctx.storage.put("tokenHash", await sha256(token));
      await this.ctx.storage.put("createdAt", Date.now());
      return new Response(null, { status: 204 });
    }

    if (request.method === "POST" && url.pathname === "/authorize") {
      const token = bearerToken(request);
      if (!INSTALLATION_TOKEN_PATTERN.test(token)) return unauthorized();

      const expectedHash = await this.ctx.storage.get<string>("tokenHash");
      const actualHash = await sha256(token);
      if (!expectedHash || !constantTimeEqual(expectedHash, actualHash)) {
        return unauthorized();
      }

      if (request.headers.get("X-Consume-Upload") === "1") {
        const now = Date.now();
        const recent = (
          await this.ctx.storage.get<number[]>("uploadTimes") ?? []
        ).filter((timestamp) => now - timestamp < UPLOAD_WINDOW_MS);
        if (recent.length >= MAX_UPLOADS_PER_WINDOW) {
          return json({ error: "upload_rate_limited" }, 429);
        }
        recent.push(now);
        await this.ctx.storage.put("uploadTimes", recent);
      }

      return new Response(null, { status: 204 });
    }

    if (request.method === "POST" && url.pathname === "/register-check") {
      const now = Date.now();
      const recent = (
        await this.ctx.storage.get<number[]>("registrationTimes") ?? []
      ).filter((timestamp) => now - timestamp < REGISTRATION_WINDOW_MS);
      if (recent.length >= MAX_REGISTRATIONS_PER_WINDOW) {
        return json({ error: "registration_rate_limited" }, 429);
      }
      recent.push(now);
      await this.ctx.storage.put("registrationTimes", recent);
      return new Response(null, { status: 204 });
    }

    return notFound();
  }
}

async function isAuthorized(
  request: Request,
  env: Env,
  consumeUpload: boolean
): Promise<boolean> {
  const expected = env.UPLOAD_SECRET;
  if (typeof expected === "string" &&
      expected.length >= 24 &&
      request.headers.get("Authorization") === `Bearer ${expected}`) {
    return true;
  }

  const installationId = request.headers.get("X-GCamera-Installation") ?? "";
  const token = bearerToken(request);
  if (!INSTALLATION_ID_PATTERN.test(installationId) ||
      !INSTALLATION_TOKEN_PATTERN.test(token)) {
    return false;
  }

  const installation = env.INSTALLATIONS.getByName(installationId);
  const response = await installation.fetch(
    "https://installation.internal/authorize",
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "X-Consume-Upload": consumeUpload ? "1" : "0"
      }
    }
  );
  return response.ok;
}

async function registrationAllowed(
  request: Request,
  env: Env
): Promise<boolean> {
  const address = request.headers.get("CF-Connecting-IP") ?? "unknown";
  const limiterName = `registration-${await sha256(address)}`;
  const limiter = env.INSTALLATIONS.getByName(limiterName);
  const response = await limiter.fetch(
    "https://installation.internal/register-check",
    { method: "POST" }
  );
  return response.ok;
}

function randomUrlToken(byteCount: number): string {
  const bytes = new Uint8Array(byteCount);
  crypto.getRandomValues(bytes);
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary)
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replaceAll("=", "");
}

function randomToken(): string {
  return randomUrlToken(TOKEN_BYTES);
}

function bearerToken(request: Request): string {
  const authorization = request.headers.get("Authorization") ?? "";
  return authorization.startsWith("Bearer ")
    ? authorization.slice("Bearer ".length)
    : "";
}

async function sha256(value: string): Promise<string> {
  const bytes = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, "0"))
    .join("");
}

function constantTimeEqual(left: string, right: string): boolean {
  if (left.length !== right.length) return false;
  let difference = 0;
  for (let index = 0; index < left.length; index += 1) {
    difference |= left.charCodeAt(index) ^ right.charCodeAt(index);
  }
  return difference === 0;
}

function looksLikeJpeg(image: ArrayBuffer): boolean {
  const bytes = new Uint8Array(image);
  return bytes.length >= 4 &&
    bytes[0] === 0xff &&
    bytes[1] === 0xd8 &&
    bytes[bytes.length - 2] === 0xff &&
    bytes[bytes.length - 1] === 0xd9;
}

function previewTtlMs(env: Env): number {
  const configured = Number(env.PREVIEW_TTL_SECONDS);
  if (Number.isInteger(configured) && configured >= 1 && configured <= 300) {
    return configured * 1_000;
  }
  return DEFAULT_PREVIEW_TTL_MS;
}

function withPublicImageHeaders(response: Response): Response {
  const headers = new Headers(response.headers);
  headers.set("Cache-Control", "no-store, max-age=0");
  headers.set("Pragma", "no-cache");
  headers.set("X-Content-Type-Options", "nosniff");
  headers.set("Content-Security-Policy", "default-src 'none'");
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers
  });
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: jsonHeaders
  });
}

function unauthorized(): Response {
  return json({ error: "unauthorized" }, 401);
}

function notFound(): Response {
  return json({ error: "not_found" }, 404);
}
