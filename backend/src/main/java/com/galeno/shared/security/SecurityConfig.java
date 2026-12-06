package com.galeno.shared.security;

import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

import com.galeno.shared.tenancy.TenantFilter;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, SesionVigenteFilter sesionVigenteFilter, SuscripcionFilter suscripcionFilter,
                            LimiteUsuarioFilter limiteUsuarioFilter) throws Exception {
        http
                .csrf(csrf -> csrf.disable()) // API sin cookies: el token viaja en Authorization
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Públicas
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/recuperar",
                                "/api/v1/auth/restablecer", "/api/v1/auth/restablecer/consultar").permitAll()
                        // El token de invitación viaja en el cuerpo, nunca en la URL (no queda en logs)
                        .requestMatchers(HttpMethod.POST, "/api/v1/invitaciones/consultar", "/api/v1/invitaciones/aceptar").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/registro", "/api/v1/registro/consultar", "/api/v1/registro/confirmar").permitAll()
                        // Verificación en dos pasos al ingresar: solo con el token pendiente que entrega el login
                        // (cada servicio revisa además que sea de su entrada). Configurar la app también sirve con una
                        // sesión normal; lo demás de /mfa es de la sesión ya iniciada, en cualquiera de las tres entradas.
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/mfa", "/api/v1/plataforma/mfa", "/api/v1/partners/mfa")
                                .hasAuthority(TokenService.MFA_PENDIENTE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/mfa/configuracion").hasAnyAuthority(TokenService.MFA_PENDIENTE,
                                TokenService.MIEMBRO, TokenService.PLATAFORMA, TokenService.PARTNER)
                        .requestMatchers("/api/v1/mfa/**", "/api/v1/mfa").hasAnyAuthority(TokenService.MIEMBRO,
                                TokenService.PLATAFORMA, TokenService.PARTNER)
                        // Consola de la plataforma (operadores de Galenum): su propio login y su propio token
                        .requestMatchers(HttpMethod.POST, "/api/v1/plataforma/login").permitAll()
                        .requestMatchers("/api/v1/plataforma/**").hasAuthority(TokenService.PLATAFORMA)
                        // Portal de partners: inscripción, login y validación de códigos son públicos
                        .requestMatchers(HttpMethod.POST, "/api/v1/partners/inscripcion", "/api/v1/partners/inscripcion/consultar",
                                "/api/v1/partners/inscripcion/confirmar", "/api/v1/partners/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/partners/codigos/*").permitAll()
                        .requestMatchers("/api/v1/partners/**").hasAuthority(TokenService.PARTNER)
                        // Buzón de desarrollo: el controlador solo existe con app.correo.proveedor=local
                        .requestMatchers(HttpMethod.GET, "/api/v1/dev/buzon").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/dev/buzon/evento-ses").permitAll()
                        // Solo existe con el perfil local
                        .requestMatchers(HttpMethod.POST, "/api/v1/dev/suscripciones/avisos").permitAll()
                        // Siigo simulado (facturacion.SiigoSimulado): solo existe con el perfil local
                        .requestMatchers("/api/v1/dev/siigo/**").permitAll()
                        // API FEV-RIPS simulada (muv.SisproSimulado): solo existe con el perfil local
                        .requestMatchers("/api/v1/dev/sispro/**").permitAll()
                        .requestMatchers("/actuator/health/**", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // El de selección de consultorio o uno de sesión; nunca el pendiente de la verificación en dos
                        // pasos (sería entrar sin el código), ni los de plataforma o partners
                        .requestMatchers("/api/v1/auth/consultorios", "/api/v1/auth/sesion")
                                .hasAnyAuthority(TokenService.SELECCION, TokenService.MIEMBRO)
                        // Por permiso (los roles solo agrupan permisos, ver identidad.Rol)
                        .requestMatchers("/api/v1/equipo/**").hasAuthority(Permiso.EQUIPO_GESTIONAR.name())
                        .requestMatchers(HttpMethod.POST, "/api/v1/formulacion/formulas").hasAuthority(Permiso.FORMULA_FIRMAR.name())
                        .requestMatchers("/api/v1/formulacion/**").hasAuthority(Permiso.FORMULA_REDACTAR.name())
                        .requestMatchers("/api/v1/apoyo-diagnostico/**").hasAuthority(Permiso.IA_DIAGNOSTICO.name())
                        .requestMatchers("/api/v1/ai-jobs/**").hasAnyAuthority(Permiso.FORMULA_REDACTAR.name(), Permiso.IA_DIAGNOSTICO.name())
                        .requestMatchers("/api/v1/pacientes/**").hasAuthority(Permiso.PACIENTE_GESTIONAR.name())
                        // El catálogo CUPS no es dato clínico: también lo busca quien arma la lista de precios
                        .requestMatchers(HttpMethod.GET, "/api/v1/historia/cups")
                                .hasAnyAuthority(Permiso.HISTORIA_VER.name(), Permiso.RIPS_GESTIONAR.name())
                        .requestMatchers(HttpMethod.GET, "/api/v1/historia/**").hasAuthority(Permiso.HISTORIA_VER.name())
                        .requestMatchers("/api/v1/historia/**").hasAuthority(Permiso.HISTORIA_REGISTRAR.name())
                        .requestMatchers("/api/v1/importaciones/**").hasAuthority(Permiso.IMPORTAR_HISTORIAS.name())
                        .requestMatchers(HttpMethod.PUT, "/api/v1/modulos/**").hasAuthority(Permiso.MODULOS_GESTIONAR.name())
                        // Las listas de SISPRO las usa cualquier pantalla del módulo; los datos RIPS del paciente,
                        // quien lo recibe o factura (no el médico). El resto del módulo, quien gestiona RIPS.
                        .requestMatchers(HttpMethod.GET, "/api/v1/rips/referencias/**").hasAuthority(TokenService.MIEMBRO)
                        .requestMatchers("/api/v1/rips/pacientes/**").hasAuthority(Permiso.RIPS_PACIENTE.name())
                        // La lista de pagadores la usan la cita y la ficha. El cobro de la cita, quien recibe o factura
                        // (no el médico); el de la atención, quien la ve o la registra.
                        .requestMatchers(HttpMethod.GET, "/api/v1/rips/pagadores").hasAuthority(TokenService.MIEMBRO)
                        .requestMatchers("/api/v1/rips/cobros/citas/**", "/api/v1/rips/cobros/citas")
                                .hasAuthority(Permiso.RIPS_PACIENTE.name())
                        .requestMatchers(HttpMethod.GET, "/api/v1/rips/cobros/atenciones/**").hasAuthority(Permiso.HISTORIA_VER.name())
                        .requestMatchers("/api/v1/rips/cobros/atenciones/**").hasAuthority(Permiso.HISTORIA_REGISTRAR.name())
                        // La factura electrónica de la atención, quien recibe o factura; la conexión con Siigo, quien
                        // gestiona RIPS (cae en la regla siguiente)
                        .requestMatchers("/api/v1/rips/facturas/**").hasAuthority(Permiso.RIPS_PACIENTE.name())
                        .requestMatchers("/api/v1/rips/**").hasAuthority(Permiso.RIPS_GESTIONAR.name())
                        .requestMatchers("/api/v1/formatos/consultorio/**").hasAuthority(Permiso.FORMATOS_GESTIONAR.name())
                        .requestMatchers(HttpMethod.GET, "/api/v1/formatos/**").hasAuthority(Permiso.HISTORIA_VER.name())
                        .requestMatchers("/api/v1/formatos/**").hasAuthority(Permiso.HISTORIA_REGISTRAR.name())
                        // Las sugerencias leen el odontograma (dato clínico): solo quien registra el plan
                        .requestMatchers(HttpMethod.GET, "/api/v1/tratamientos/sugerencias")
                                .hasAuthority(Permiso.TRATAMIENTO_REGISTRAR.name())
                        .requestMatchers(HttpMethod.GET, "/api/v1/tratamientos/**", "/api/v1/tratamientos")
                                .hasAuthority(Permiso.TRATAMIENTO_VER.name())
                        .requestMatchers(HttpMethod.POST, "/api/v1/tratamientos/*/aceptacion")
                                .hasAuthority(Permiso.TRATAMIENTO_ACEPTAR.name())
                        .requestMatchers("/api/v1/tratamientos/**", "/api/v1/tratamientos")
                                .hasAuthority(Permiso.TRATAMIENTO_REGISTRAR.name())
                        // El logo va en los documentos clínicos que firma el profesional
                        .requestMatchers("/api/v1/preferencias/logo").hasAuthority(Permiso.HISTORIA_REGISTRAR.name())
                        .requestMatchers("/api/v1/agenda/**").hasAuthority(Permiso.AGENDA_GESTIONAR.name())
                        .requestMatchers("/api/v1/preconsulta/**").hasAuthority(Permiso.PRECONSULTA_REGISTRAR.name())
                        // El estado lo ve cualquier miembro (para el aviso); lo demás, quien administra la suscripción
                        .requestMatchers(HttpMethod.GET, "/api/v1/suscripcion").hasAuthority(TokenService.MIEMBRO)
                        .requestMatchers("/api/v1/suscripcion/**").hasAuthority(Permiso.SUSCRIPCION_GESTIONAR.name())
                        // El resto exige un token de sesión en un consultorio
                        .anyRequest().hasAuthority(TokenService.MIEMBRO))
                .oauth2ResourceServer(rs -> rs.bearerTokenResolver(tokenDeGalenum())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .addFilterAfter(new TenantFilter(), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(sesionVigenteFilter, TenantFilter.class)
                // Antes de la suscripción: un bot con sesión se frena sin consultar nada más
                .addFilterAfter(limiteUsuarioFilter, SesionVigenteFilter.class)
                .addFilterAfter(suscripcionFilter, LimiteUsuarioFilter.class);
        return http.build();
    }

    @Bean
    LimiteUsuarioFilter limiteUsuarioFilter(@Value("${app.limites.usuario-por-minuto:300}") int porMinuto,
                                            @Value("${app.limites.escrituras-usuario-por-minuto:60}") int escrituras) {
        return new LimiteUsuarioFilter(porMinuto, escrituras);
    }

    /** Solo dentro de la cadena de seguridad, donde ya se sabe quién hace la petición. */
    @Bean
    FilterRegistrationBean<LimiteUsuarioFilter> limiteUsuarioFilterRegistration(LimiteUsuarioFilter filter) {
        FilterRegistrationBean<LimiteUsuarioFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    SesionVigenteFilter sesionVigenteFilter(SesionVerifier verifier) {
        return new SesionVigenteFilter(verifier);
    }

    @Bean
    SuscripcionFilter suscripcionFilter(EstadoSuscripcionVerifier verifier) {
        return new SuscripcionFilter(verifier);
    }

    @Bean
    FilterRegistrationBean<SuscripcionFilter> suscripcionFilterRegistration(SuscripcionFilter filter) {
        FilterRegistrationBean<SuscripcionFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    /** Evita que Spring Boot registre el filtro también fuera de la cadena de seguridad. */
    @Bean
    FilterRegistrationBean<SesionVigenteFilter> sesionVigenteFilterRegistration(SesionVigenteFilter filter) {
        FilterRegistrationBean<SesionVigenteFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    JwtEncoder jwtEncoder(JwtProperties props) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(secretKey(props)));
    }

    @Bean
    JwtDecoder jwtDecoder(JwtProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(secretKey(props))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(props.issuer()));
        return decoder;
    }

    /**
     * El encabezado Authorization es el token de Galenum, salvo en el Siigo y la API FEV-RIPS simulados (solo en local):
     * ahí trae el token de Siigo o de SISPRO, que no es un JWT de Galenum y se rechazaría con 401 antes de llegar al simulado.
     */
    private static BearerTokenResolver tokenDeGalenum() {
        DefaultBearerTokenResolver normal = new DefaultBearerTokenResolver();
        return request -> request.getRequestURI().startsWith("/api/v1/dev/siigo/")
                || request.getRequestURI().startsWith("/api/v1/dev/sispro/") ? null : normal.resolve(request);
    }

    private static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName(TokenService.CLAIM_AUTHORITIES);
        roles.setAuthorityPrefix(""); // el claim ya trae ROLE_x y los nombres de permiso
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        return converter;
    }

    private static SecretKey secretKey(JwtProperties props) {
        byte[] bytes = props.secret().getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("app.security.jwt.secret debe tener al menos 32 bytes");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
}
