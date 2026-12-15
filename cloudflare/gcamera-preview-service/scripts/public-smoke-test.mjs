import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";

const baseUrl = process.env.TEST_BASE_URL;
const secret = process.env.TEST_UPLOAD_SECRET;
const imagePath = process.argv[2];

assert.ok(baseUrl, "TEST_BASE_URL is required");
assert.ok(secret, "TEST_UPLOAD_SECRET is required");
assert.ok(imagePath, "JPEG path is required");

const image = await readFile(imagePath);
const health = await fetch(`${baseUrl}/health`);
assert.equal(health.status, 200);

const unauthorized = await fetch(`${baseUrl}/v1/previews`, {
  method: "POST",
  headers: { "Content-Type": "image/jpeg" },
  body: image
});
assert.equal(unauthorized.status, 401);

const upload = await fetch(`${baseUrl}/v1/previews`, {
  method: "POST",
  headers: {
    Authorization: `Bearer ${secret}`,
    "Content-Type": "image/jpeg"
  },
  body: image
});
assert.equal(upload.status, 201);
const created = await upload.json();

const read = await fetch(created.url);
assert.equal(read.status, 200);
assert.equal(read.headers.get("content-type"), "image/jpeg");
assert.equal((await read.arrayBuffer()).byteLength, image.byteLength);

const deleted = await fetch(`${baseUrl}/v1/previews/${created.id}`, {
  method: "DELETE",
  headers: { Authorization: `Bearer ${secret}` }
});
assert.equal(deleted.status, 204);
assert.equal((await fetch(created.url)).status, 404);

console.log(
  JSON.stringify(
    {
      health: 200,
      unauthorized: 401,
      upload: 201,
      read: 200,
      bytes: image.byteLength,
      deleted: 404
    },
    null,
    2
  )
);
