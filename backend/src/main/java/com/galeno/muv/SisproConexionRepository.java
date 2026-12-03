package com.galeno.muv;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** El filtro por consultorio lo pone Hibernate (@TenantId): hay como mucho una fila. */
interface SisproConexionRepository extends JpaRepository<SisproConexion, UUID> {

    Optional<SisproConexion> findFirstBy();
}
