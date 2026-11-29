// GabNote · Function "files": URLs firmadas de subida y descarga para Neon Object Storage.
// Las llaves de S3 viven solo aquí (variables AWS_* que Neon inyecta); la app nunca las ve.
// Cada petición trae el JWT de Managed Better Auth y se verifica contra el JWKS del proyecto.
// Los archivos de cada persona van bajo su id: <sub>/<kind>/<name>.
//
// POST /sign  { items: [{ op: "put" | "get" | "head", kind: "media" | "tags" | "pdf" | "templates" | "recordings", name, size? }] }
//   put  → si el archivo ya existe con ese nombre: { exists: true }; si no: { url, headers }
//   get  → { url } (404 en ese ítem si no existe)
//   head → { exists, size }

import {
	GetObjectCommand,
	HeadObjectCommand,
	PutObjectCommand,
	S3Client,
} from "@aws-sdk/client-s3";
import { getSignedUrl } from "@aws-sdk/s3-request-presigner";
import { createRemoteJWKSet, jwtVerify } from "jose";

const BUCKET = "gabnote-files";
const PUT_TTL_SECONDS = 900;
const GET_TTL_SECONDS = 3_600;
const MAX_ITEMS = 50;

const UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
// Nombres permitidos: imágenes y miniaturas con nombre UUID; PDF con nombre SHA-256 o UUID (los de antes).
const NAME_RULES: Record<string, { pattern: RegExp; contentType: string }> = {
	media: { pattern: new RegExp(`^${UUID}\\.webp$`), contentType: "image/webp" },
	tags: { pattern: new RegExp(`^${UUID}\\.webp$`), contentType: "image/webp" },
	pdf: { pattern: new RegExp(`^(?:[0-9a-f]{64}|${UUID})\\.pdf$`), contentType: "application/pdf" },
	// Etapa 26: plantillas propias (la imagen de cada plantilla).
	templates: { pattern: new RegExp(`^${UUID}\\.webp$`), contentType: "image/webp" },
	// Etapa 30a: grabaciones de audio (AAC en .m4a).
	recordings: { pattern: new RegExp(`^${UUID}\\.m4a$`), contentType: "audio/mp4" },
};

const authUrl = process.env.NEON_AUTH_BASE_URL;
const jwksUrl = process.env.NEON_AUTH_JWKS_URL;
const issuer = authUrl ? new URL(authUrl).origin : "";
const jwks = jwksUrl ? createRemoteJWKSet(new URL(jwksUrl)) : null;

let s3: S3Client | undefined;
function getS3(): S3Client {
	s3 ??= new S3Client({ forcePathStyle: true, requestChecksumCalculation: "WHEN_REQUIRED" });
	return s3;
}

function json(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
	return Response.json(body, { status, headers });
}

async function userId(request: Request): Promise<string | null> {
	if (!jwks) return null;
	const match = /^Bearer\s+(.+)$/i.exec(request.headers.get("authorization") ?? "");
	if (!match) return null;
	try {
		const { payload } = await jwtVerify(match[1].trim(), jwks, {
			issuer,
			audience: issuer,
			algorithms: ["EdDSA"],
		});
		// El id se usa como carpeta: solo caracteres seguros.
		return typeof payload.sub === "string" && /^[A-Za-z0-9_-]{1,128}$/.test(payload.sub) ? payload.sub : null;
	} catch {
		return null;
	}
}

function isNotFound(error: unknown): boolean {
	const e = error as { name?: string; $metadata?: { httpStatusCode?: number } };
	return e?.name === "NotFound" || e?.name === "NoSuchKey" || e?.$metadata?.httpStatusCode === 404;
}

async function head(key: string): Promise<{ exists: boolean; size: number }> {
	try {
		const r = await getS3().send(new HeadObjectCommand({ Bucket: BUCKET, Key: key }));
		return { exists: true, size: r.ContentLength ?? 0 };
	} catch (error) {
		if (isNotFound(error)) return { exists: false, size: 0 };
		throw error;
	}
}

type Item = { op?: unknown; kind?: unknown; name?: unknown };

async function sign(user: string, item: Item): Promise<Record<string, unknown>> {
	const op = item.op;
	const kind = typeof item.kind === "string" ? item.kind : "";
	const name = typeof item.name === "string" ? item.name : "";
	const rule = NAME_RULES[kind];
	if (!rule || !rule.pattern.test(name)) return { name, kind, error: "nombre o tipo no válido", status: 400 };
	const key = `${user}/${kind}/${name}`;

	if (op === "head") return { name, kind, ...(await head(key)) };

	if (op === "get") {
		const h = await head(key);
		if (!h.exists) return { name, kind, error: "no existe", status: 404 };
		const url = await getSignedUrl(getS3(), new GetObjectCommand({ Bucket: BUCKET, Key: key }), {
			expiresIn: GET_TTL_SECONDS,
		});
		return { name, kind, url, size: h.size, expiresIn: GET_TTL_SECONDS };
	}

	if (op === "put") {
		// Dedupe: si ya está (mismo nombre = mismo contenido), no se vuelve a subir.
		const h = await head(key);
		if (h.exists) return { name, kind, exists: true, size: h.size };
		const url = await getSignedUrl(
			getS3(),
			new PutObjectCommand({ Bucket: BUCKET, Key: key, ContentType: rule.contentType }),
			{ expiresIn: PUT_TTL_SECONDS, signableHeaders: new Set(["content-type"]) },
		);
		return { name, kind, exists: false, url, headers: { "content-type": rule.contentType }, expiresIn: PUT_TTL_SECONDS };
	}

	return { name, kind, error: "op debe ser put, get o head", status: 400 };
}

export default {
	async fetch(request: Request): Promise<Response> {
		const { pathname } = new URL(request.url);
		if (pathname === "/") return json({ name: "gabnote-files", routes: ["POST /sign"] });
		if (pathname !== "/sign") return json({ error: "Not found" }, 404);
		if (request.method !== "POST") return json({ error: "Use POST" }, 405, { allow: "POST" });

		const user = await userId(request);
		if (!user) return json({ error: "Unauthorized" }, 401, { "www-authenticate": "Bearer" });

		let body: { items?: unknown };
		try {
			body = (await request.json()) as { items?: unknown };
		} catch {
			return json({ error: "JSON no válido" }, 400);
		}
		const items = Array.isArray(body.items) ? (body.items as Item[]) : null;
		if (!items || items.length === 0 || items.length > MAX_ITEMS) {
			return json({ error: `items: lista de 1 a ${MAX_ITEMS}` }, 400);
		}

		try {
			const results = [];
			for (const item of items) results.push(await sign(user, item));
			return json({ results });
		} catch (error) {
			console.error("[gabnote-files] error de almacenamiento:", error);
			return json({ error: "No se pudo firmar" }, 502);
		}
	},
};
