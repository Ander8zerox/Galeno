package com.galeno.shared.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * Cifra credenciales de servicios externos de cada consultorio (por ahora, la clave de la API de Siigo) con AES-256-GCM
 * y la clave {@code app.cifrado.clave} (APP_CIFRADO_CLAVE, en SSM). Es otra clave que la de MFA: rotar una no deja
 * inservible lo cifrado con la otra.
 *
 * <p>El {@code contexto} (el id del consultorio) va como dato autenticado: un valor cifrado copiado a la fila de otro
 * consultorio no se puede descifrar. Sin la clave configurada, {@link #disponible()} es falso y cifrar o descifrar
 * responde 503: la API arranca igual y lo que no necesita secretos sigue funcionando.
 *
 * <p>Ojo: cambiar la clave deja inservibles las credenciales guardadas (cada consultorio tendría que escribirlas de nuevo).
 */
@Component
public class CifradoSecretos {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec clave;

    public CifradoSecretos(@Value("${app.cifrado.clave:}") String clave) {
        if (clave == null || clave.isBlank()) {
            this.clave = null;
            return;
        }
        if (clave.length() < 32) {
            throw new IllegalStateException("app.cifrado.clave debe tener al menos 32 caracteres");
        }
        this.clave = new SecretKeySpec(sha256("secretos:" + clave), "AES");
    }

    public boolean disponible() {
        return clave != null;
    }

    public String cifrar(String texto, String contexto) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, exigirClave(), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(contexto.getBytes(StandardCharsets.UTF_8));
            byte[] cifrado = cipher.doFinal(texto.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + cifrado.length).put(iv).put(cifrado).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @throws IllegalStateException si el valor no se cifró con esta clave y este contexto */
    public String descifrar(String valor, String contexto) {
        try {
            byte[] todo = Base64.getDecoder().decode(valor);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, exigirClave(), new GCMParameterSpec(TAG_BITS, todo, 0, IV_BYTES));
            cipher.updateAAD(contexto.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(todo, IV_BYTES, todo.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("No se pudo descifrar: la clave o el contexto no coinciden", e);
        }
    }

    private SecretKeySpec exigirClave() {
        if (clave == null) {
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,
                    "Galenum aún no tiene configurado el cifrado de credenciales. Escriba a soporte.");
        }
        return clave;
    }

    private static byte[] sha256(String texto) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
