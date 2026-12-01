package com.galeno.facturacion;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface FacturaElectronicaRepository extends JpaRepository<FacturaElectronica, UUID> {

    List<FacturaElectronica> findByAtencionIdOrderByCreadaEnDesc(UUID atencionId);

    List<FacturaElectronica> findByLoteIdOrderByCreadaEnDesc(UUID loteId);

    /** Bloquea las del lote (y el hueco del índice si no hay): la emisión concurrente espera. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FacturaElectronica f where f.loteId = :loteId")
    List<FacturaElectronica> findByLoteIdForUpdate(UUID loteId);

    /** Las facturas por atención de estas atenciones (para no facturarlas otra vez en un lote). */
    List<FacturaElectronica> findByAtencionIdIn(Collection<UUID> atencionIds);

    /** Bloquea las de la atención (y el hueco del índice si no hay): la emisión concurrente espera. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FacturaElectronica f where f.atencionId = :atencionId")
    List<FacturaElectronica> findByAtencionIdForUpdate(UUID atencionId);

    /** La última del paciente: de ahí se toman la dirección y el municipio para la siguiente. */
    java.util.Optional<FacturaElectronica> findFirstByPacienteIdOrderByCreadaEnDesc(UUID pacienteId);

    /**
     * Las que toca mirar ya (de todos los consultorios: se llama con el consultorio del sistema). {@code skip locked}:
     * con dos instancias de la API, cada una toma otras.
     */
    @Query(value = """
            select bin_to_uuid(id) as id, bin_to_uuid(tenant_id) as tenantId
            from facturas_electronicas
            where estado in ('ENVIANDO', 'EN_DIAN') and proxima_accion <= :ahora
            order by proxima_accion
            limit :limite
            for update skip locked
            """, nativeQuery = true)
    List<Pendiente> bloquearPendientes(Instant ahora, int limite);

    /** Las aparta un rato: si la instancia se cae a mitad, otra las vuelve a tomar cuando venza. */
    @Modifying
    @Query("update FacturaElectronica f set f.proximaAccion = :hasta where f.id in :ids")
    int apartar(Collection<UUID> ids, Instant hasta);

    interface Pendiente {
        String getId();

        String getTenantId();
    }
}
