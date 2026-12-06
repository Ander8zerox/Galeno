import createClient, { type Middleware } from "openapi-fetch";
import type { components, paths } from "./schema";

/** Tipos generados desde contracts/openapi.json (npm run gen:api). */
export type Schemas = components["schemas"];

/** Error de la API en formato problem+json (RFC 9457). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
    readonly errores: Record<string, string> = {},
  ) {
    super(message);
  }
}

let token: string | null = null;
let onUnauthorized: () => void = () => {};

export function setToken(newToken: string | null) {
  token = newToken;
}

export function setUnauthorizedHandler(handler: () => void) {
  onUnauthorized = handler;
}

const auth: Middleware = {
  onRequest({ request }) {
    if (token) request.headers.set("Authorization", `Bearer ${token}`);
    return request;
  },
  onResponse({ response, request }) {
    if (response.status === 401 && !request.url.endsWith("/auth/login")) onUnauthorized();
    return response;
  },
};

export const api = createClient<paths>({ baseUrl: "/" });
api.use(auth);

/** Si la respuesta no trae detalle (p. ej. un 429 del WAF de CloudFront, sin cuerpo JSON). */
function mensajeSinDetalle(status: number): string {
  return status === 429 ? "Demasiadas solicitudes seguidas. Espere un momento e intente de nuevo." : "Error inesperado";
}

export async function problema(res: Response): Promise<ApiError> {
  const p = (await res.json().catch(() => ({}))) as { detail?: string; errores?: Record<string, string> };
  return new ApiError(res.status, p.detail ?? mensajeSinDetalle(res.status), p.errores);
}

/** Sube un archivo (multipart). openapi-fetch no maneja bien FormData, así que va con fetch directo. */
export async function subirArchivo<T>(ruta: string, datos: FormData, metodo: "POST" | "PUT" = "POST"): Promise<T> {
  const res = await fetch(ruta, { method: metodo, body: datos, headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (res.status === 401) onUnauthorized();
  if (!res.ok) throw await problema(res);
  return (res.status === 204 ? undefined : await res.json()) as T;
}

/** Una imagen protegida (con el token) como URL local para un <img>; null si no existe (404). */
export async function urlDeImagen(ruta: string): Promise<string | null> {
  const res = await fetch(ruta, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (res.status === 401) onUnauthorized();
  if (res.status === 404) return null;
  if (!res.ok) throw await problema(res);
  return URL.createObjectURL(await res.blob());
}

/** Nombre del archivo según el servidor (Content-Disposition); `filename*` (UTF-8) tiene prioridad. */
export function nombreDeDescarga(cabecera: string | null): string | null {
  if (!cabecera) return null;
  const utf8 = /filename\*\s*=\s*UTF-8''([^;]+)/i.exec(cabecera);
  if (utf8) {
    try { return decodeURIComponent(utf8[1].trim()); } catch { /* sigue con filename */ }
  }
  const simple = /filename\s*=\s*"?([^";]+)"?/i.exec(cabecera);
  return simple ? simple[1].trim() : null;
}

/**
 * Descarga con el token (un enlace normal no lo enviaría) y la guarda con el nombre que indica el servidor (o el dado,
 * si no indica ninguno). Devuelve el nombre y una URL local del archivo, válida 5 minutos, para abrirlo también en una
 * pestaña (algunos navegadores guardan sin avisar).
 */
export async function descargarArchivo(ruta: string, nombre: string): Promise<{ url: string; nombre: string }> {
  const res = await fetch(ruta, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (res.status === 401) onUnauthorized();
  if (!res.ok) throw await problema(res);
  const final = nombreDeDescarga(res.headers.get("Content-Disposition")) ?? nombre;
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement("a");
  a.href = url;
  a.download = final;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 5 * 60_000);
  return { url, nombre: final };
}

/** Para respuestas sin cuerpo (204): lanza ApiError si la petición falló. */
export function expectOk(result: { error?: unknown; response: Response }): void {
  if (!result.response.ok) {
    const problem = (result.error ?? {}) as { detail?: string; errores?: Record<string, string> };
    throw new ApiError(result.response.status, problem.detail ?? mensajeSinDetalle(result.response.status), problem.errores);
  }
}

/** Devuelve `data` o lanza ApiError con el detalle del problema. */
export function unwrap<T>(result: { data?: T; error?: unknown; response: Response }): T {
  if (result.error !== undefined || result.data === undefined) {
    const problem = (result.error ?? {}) as { detail?: string; errores?: Record<string, string> };
    throw new ApiError(result.response.status, problem.detail ?? mensajeSinDetalle(result.response.status), problem.errores);
  }
  return result.data;
}
