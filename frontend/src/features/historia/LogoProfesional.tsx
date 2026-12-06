import { useEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, expectOk, subirArchivo, urlDeImagen } from "../../api/client";

const RUTA = "/api/v1/preferencias/logo";
const LADO = 600;
const MAXIMO = 300 * 1024;

/**
 * Reduce la imagen a 600 px por lado. Queda en PNG (conserva la transparencia); si aun así pesa más de 300 KB (una
 * foto), pasa a JPG sobre fondo blanco.
 */
async function reducir(archivo: File): Promise<Blob> {
  const img = await createImageBitmap(archivo);
  const escala = Math.min(1, LADO / Math.max(img.width, img.height));
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(img.width * escala);
  canvas.height = Math.round(img.height * escala);
  const ctx = canvas.getContext("2d")!;
  ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
  const comoBlob = (tipo: string, calidad?: number) =>
    new Promise<Blob>((ok, mal) => canvas.toBlob((b) => (b ? ok(b) : mal(new Error("No se pudo procesar la imagen"))), tipo, calidad));
  const png = await comoBlob("image/png");
  if (png.size <= MAXIMO) return png;
  ctx.globalCompositeOperation = "destination-over";
  ctx.fillStyle = "#ffffff";
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  return comoBlob("image/jpeg", 0.85);
}

export function LogoProfesionalPage() {
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [error, setError] = useState<string | null>(null);

  const logo = useQuery({ queryKey: ["logo-profesional"], queryFn: () => urlDeImagen(RUTA) });
  useEffect(() => () => { if (logo.data) URL.revokeObjectURL(logo.data); }, [logo.data]);

  const subir = useMutation({
    mutationFn: async (archivo: File) => {
      if (!/^image\/(png|jpeg)$/.test(archivo.type)) throw new Error("El logo debe ser una imagen PNG o JPG");
      const datos = new FormData();
      const reducida = await reducir(archivo);
      datos.append("archivo", reducida, reducida.type === "image/png" ? "logo.png" : "logo.jpg");
      await subirArchivo<void>(RUTA, datos, "PUT");
    },
    onMutate: () => setError(null),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["logo-profesional"] }),
    onError: (e: Error) => setError(e.message),
    onSettled: () => { if (input.current) input.current.value = ""; },
  });

  const quitar = useMutation({
    mutationFn: async () => expectOk(await api.DELETE(RUTA)),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["logo-profesional"] }),
    onError: (e: Error) => setError(e.message),
  });

  return (
    <>
      <div className="page-header"><h1>Mi logo</h1></div>
      <div className="card stack">
        <p className="muted">
          Su logo aparece en el encabezado de los documentos que usted genera en este consultorio: la atención, la
          fórmula, las órdenes, los formatos (incapacidad, remisión…) y el presupuesto. El nombre y el NIT del
          consultorio se siguen mostrando.
        </p>
        <p className="muted">
          Los documentos se generan al imprimirlos: si cambia el logo, también cambia en las atenciones que ya firmó.
        </p>
        <div className="logo-profesional">
          {logo.isLoading ? <span className="muted">Cargando…</span>
            : logo.data ? <img src={logo.data} alt="Su logo actual" />
            : <span className="muted">Aún no tiene logo.</span>}
        </div>
        <label>{logo.data ? "Cambiar el logo" : "Subir un logo"} (PNG o JPG)
          <input ref={input} type="file" accept="image/png,image/jpeg" disabled={subir.isPending}
            onChange={(e) => { const f = e.target.files?.[0]; if (f) subir.mutate(f); }} />
        </label>
        {subir.isPending && <p className="muted">Subiendo…</p>}
        {logo.data && (
          <div>
            <button type="button" className="btn-link danger" disabled={quitar.isPending} onClick={() => quitar.mutate()}>
              Quitar el logo
            </button>
          </div>
        )}
        {error && <p className="alert alert-error">{error}</p>}
      </div>
    </>
  );
}

