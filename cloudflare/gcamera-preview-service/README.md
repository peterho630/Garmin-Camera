# GCamera Preview Service

Temporary HTTPS image relay for GCamera.

## Endpoints

- `GET /health` checks service availability.
- `POST /v1/previews` accepts a JPEG of at most 256 KiB.
- `GET|HEAD /p/:token` reads an unexpired preview.
- `DELETE /v1/previews/:token` deletes a preview early.

Uploads and deletes require:

```text
Authorization: Bearer <UPLOAD_SECRET>
```

Every preview receives a unique 192-bit token and is deleted automatically
after 180 seconds. Successful watch delivery can trigger an earlier delete.

## Local setup

Copy `.dev.vars.example` to `.dev.vars`, replace the placeholder with a
long random secret, then run:

```text
npm install
npm run check
npm run dev
```

## Cloudflare deployment

Authenticate Wrangler, create the `UPLOAD_SECRET` secret, and deploy:

```text
npx wrangler login
npx wrangler secret put UPLOAD_SECRET
npm run deploy
```
