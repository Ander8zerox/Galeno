package com.galeno.identidad;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface LogoProfesionalRepository extends JpaRepository<LogoProfesional, UUID> {

    Optional<LogoProfesional> findByUsuarioId(UUID usuarioId);

    void deleteByUsuarioId(UUID usuarioId);
}
