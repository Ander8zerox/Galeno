package com.galeno.rips;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface EnvioMuvRepository extends JpaRepository<EnvioMuv, UUID> {

    List<EnvioMuv> findByLoteIdOrderByIntentoDesc(UUID loteId);

    boolean existsByLoteIdAndEstado(UUID loteId, EnvioMuv.Estado estado);

    /** Los que toca entregar ya, de todos los consultorios ({@code skip locked}: cada instancia toma otros). */
    @Query(value = """
            select bin_to_uuid(id) as id, bin_to_uuid(tenant_id) as tenantId
            from rips_envios_muv
            where estado = 'ENVIANDO' and proxima_accion <= :ahora
            order by proxima_accion
            limit :limite
            for update skip locked
            """, nativeQuery = true)
    List<Pendiente> bloquearPendientes(Instant ahora, int limite);

    /** Los aparta un rato: si la instancia se cae a mitad, otra los vuelve a tomar cuando venza. */
    @Modifying
    @Query("update EnvioMuv e set e.proximaAccion = :hasta where e.id in :ids")
    int apartar(Collection<UUID> ids, Instant hasta);

    interface Pendiente {
        String getId();

        String getTenantId();
    }
}
