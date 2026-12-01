import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, unwrap, type Schemas } from "../../api/client";
import { AvisoConexionSiigo, EstadoFactura } from "./FacturaAtencion";
import { pesos } from "./modulos";

type Factura = Schemas["FacturaVista"];
const enCurso = (f: Factura) => f.estado === "ENVIANDO" || f.estado === "EN_DIAN";

/**
 * Factura electrónica del lote a la EPS o al convenio, emitida en Siigo. Al aceptarse, Galenum carga su XML en el
 * lote y su número queda como el de la factura del RIPS.
 */
export function FacturaLote({ loteId }: { loteId: string }) {
  const queryClient = useQueryClient();
  const [revisando, setRevisando] = useState(false);
  const previa = useQuery({
    queryKey: ["factura-lote", loteId],
    queryFn: async () => unwrap(await api.GET("/api/v1/rips/lotes/{loteId}/factura-electronica", { params: { path: { loteId } } })),
    refetchInterval: (q) => (q.state.data?.facturas?.some(enCurso) ? 3000 : false),
    refetchIntervalInBackground: true,
  });
  const emitir = useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/rips/lotes/{loteId}/factura-electronica", { params: { path: { loteId } } })),
    onSuccess: () => { setRevisando(false); queryClient.invalidateQueries({ queryKey: ["factura-lote", loteId] }); },
  });
  const traerXml = useMutation({
    mutationFn: async (facturaId: string) => unwrap(await api.POST("/api/v1/rips/lotes/{loteId}/factura-electronica/{facturaId}/xml",
      { params: { path: { loteId, facturaId } } })),
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: ["factura-lote", loteId] });
      queryClient.invalidateQueries({ queryKey: ["rips-lote", loteId] });
    },
  });
  // Cuando la factura queda aceptada, el lote ya tiene el número y el XML: se recarga
  const aceptada = previa.data?.facturas?.find((f) => f.estado === "ACEPTADA")?.id;
  useEffect(() => {
    if (aceptada) queryClient.invalidateQueries({ queryKey: ["rips-lote", loteId] });
  }, [aceptada, loteId, queryClient]);

  const p = previa.data;
  if (!p) return null;
  if (!p.conexionLista && !p.facturas?.length) return <AvisoConexionSiigo que="este lote" envoltura="nota" />;
  const facturas = p.facturas ?? [];
  return (
    <div className="nota stack-sm">
      <div className="row between">
        <strong>Factura electrónica en Siigo</strong>
        {p.puedeEmitir && !revisando && <button type="button" className="btn" onClick={() => setRevisando(true)}>Emitir en Siigo</button>}
      </div>
      {facturas.map((f) => (
        <div key={f.id} className="stack-sm">
          <EstadoFactura factura={f} clave={["factura-lote", loteId]} />
          {f.estado === "ACEPTADA" && f.error && (
            <div><button type="button" className="btn btn-secondary" disabled={traerXml.isPending} onClick={() => traerXml.mutate(f.id!)}>Traer el XML</button></div>
          )}
        </div>
      ))}
      {!facturas.some((f) => f.estado !== "ERROR") && !p.puedeEmitir && <span className="muted small">{p.motivo}</span>}
      {revisando && p.puedeEmitir && (
        <div className="stack-sm">
          <table className="tabla">
            <thead><tr><th>CUPS</th><th>Servicio</th><th>Cant.</th><th>Valor</th></tr></thead>
            <tbody>
              {p.items?.map((i, n) => <tr key={n}><td>{i.codigoCups}</td><td>{i.descripcion}</td><td>{i.cantidad}</td><td>{pesos(i.total)}</td></tr>)}
              <tr><td colSpan={3}><strong>Total</strong></td><td><strong>{pesos(p.total)}</strong></td></tr>
            </tbody>
          </table>
          <p className="small muted">
            A nombre de {p.pagadorNombre} (NIT {p.pagadorNit}), que debe existir como cliente en Siigo Nube. SS-SinAporte por
            evento, plan {p.plan}{p.contrato ? `, contrato ${p.contrato}` : ", sin contrato"}, del {p.desde} al {p.hasta}.
          </p>
          {emitir.error && <p className="alert alert-error">{emitir.error.message}</p>}
          <div className="row">
            <button type="button" className="btn" disabled={emitir.isPending} onClick={() => emitir.mutate()}>Emitir factura electrónica</button>
            <button type="button" className="btn btn-secondary" onClick={() => setRevisando(false)}>Cancelar</button>
          </div>
        </div>
      )}
    </div>
  );
}
