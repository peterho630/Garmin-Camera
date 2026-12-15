import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";

const baseUrl = process.env.TEST_BASE_URL ?? "http://127.0.0.1:8791";
const secret =
  process.env.TEST_UPLOAD_SECRET ?? "gcamera-local-test-secret-2026-only";
const imagePath =
  process.argv[2] ?? "../garmin-image-request-poc/test-server/preview.jpg";
const image = await readFile(imagePath);

const health = await fetch(`${baseUrl}/health`);
assert.equal(health.status, 200);
assert.equal((await health.json()).ok, true);

const unauthorized = await fetch(`${baseUrl}/v1/previews`, {
  method: "POST",
  headers: { "Content-Type": "image/jpeg" },
  body: image
});
assert.equal(unauthorized.status, 401);

const first = await upload(image);
const firstRead = await fetch(first.url);
assert.equal(firstRead.status, 200);
assert.equal(firstRead.headers.get("content-type"), "image/jpeg");
assert.equal((await firstRead.arrayBuffer()).byteLength, image.byteLength);

await new Promise((resolve) => setTimeout(resolve, 4_000));
assert.equal((await fetch(first.url)).status, 404);

const second = await upload(image);
const deleted = await fetch(`${baseUrl}/v1/previews/${second.id}`, {
  method: "DELETE",
  headers: { Authorization: `Bearer ${secret}` }
});
assert.equal(deleted.status, 204);
assert.equal((await fetch(second.url)).status, 404);

console.log(
  JSON.stringify(
    {
      health: 200,
      unauthorized: 401,
      upload: 201,
      read: 200,
      bytes: image.byteLength,
      expired: 404,
      deleted: 404
    },
    null,
    2
  )
);

async function upload(body) {
  const response = await fetch(`${baseUrl}/v1/previews`, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${secret}`,
      "Content-Type": "image/jpeg"
    },
    body
  });
  assert.equal(response.status, 201);
  return response.json();
}
