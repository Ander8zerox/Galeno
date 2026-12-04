import { useState, type ReactNode } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, unwrap } from "../../api/client";

/**
 * Preferencia del profesional: mostrar plegados los signos vitales, la revisión por sistemas y el examen físico (por
 * ejemplo en odontología). Sin preferencia guardada, el servidor los pliega si la especialidad es de odontología.
 */
export function usePlegarGenerales() {
  const queryClient = useQueryClient();
  const preferencias = useQuery({
    queryKey: ["preferencias"],
    queryFn: async () => unwrap(await api.GET("/api/v1/preferencias")),
    staleTime: Infinity,
  });
  const cambiar = useMutation({
    mutationFn: async (plegarGenerales: boolean) => unwrap(await api.PUT("/api/v1/preferencias", { body: { plegarGenerales } })),
    onSuccess: (p) => queryClient.setQueryData(["preferencias"], p),
  });
  return { plegado: !!preferencias.data?.plegarGenerales, cambiar: cambiar.mutate, cambiando: cambiar.isPending };
}

/**
 * Una sección que puede ir plegada. Sin plegar, muestra el contenido tal cual (con su {@code encabezado}, si lo trae).
 * Plegada, queda como una línea que se abre con un clic; si ya tiene datos (p. ej. los signos de la preconsulta), arranca
 * abierta para que no se escondan.
 */
export function Plegable({ titulo, plegado, conDatos, encabezado, children }: {
  titulo: string; plegado: boolean; conDatos: boolean; encabezado?: ReactNode; children: ReactNode;
}) {
  // Abierta o no se decide al montar: si dependiera de los datos, se cerraría al borrar lo escrito
  const [abierto, setAbierto] = useState(conDatos);
  if (!plegado) return <>{encabezado}{children}</>;
  return (
    <details className="plegable" open={abierto} onToggle={(e) => setAbierto(e.currentTarget.open)}>
      <summary>{titulo} <span className="muted small">· opcional</span></summary>
      <div className="stack">{children}</div>
    </details>
  );
}
