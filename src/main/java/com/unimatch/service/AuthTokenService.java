package com.unimatch.service;

/**
 * Resumen: Emisión y verificación de tokens de sesión firmados (HMAC-SHA256).
 *
 * Sustituye al antiguo "mock-jwt-token-{id}", que cualquiera podía falsificar
 * cambiando el número. El token tiene el formato {id}.{expiracion}.{firma}
 * y solo el servidor, que conoce el secreto, puede generarlo.
 *
 * El secreto se lee de la variable de entorno APP_AUTH_SECRET. Si no existe se genera
 * uno aleatorio al arrancar (las sesiones se invalidan al reiniciar el servidor).
 */
import com.unimatch.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

@Service
public class AuthTokenService {

    private static final Logger log = LoggerFactory.getLogger(AuthTokenService.class);
    private static final String BEARER = "Bearer ";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Duration TOKEN_TTL = Duration.ofDays(7);
    private static final int MIN_SECRET_LENGTH = 32;

    private final byte[] secret;

    public AuthTokenService(@Value("${unimatch.auth.secret:}") String configuredSecret) {
        if (configuredSecret == null || configuredSecret.length() < MIN_SECRET_LENGTH) {
            log.warn("APP_AUTH_SECRET no configurado (o < {} caracteres): se usa un secreto aleatorio. "
                    + "Las sesiones se perderán al reiniciar el servidor.", MIN_SECRET_LENGTH);
            byte[] random = new byte[MIN_SECRET_LENGTH];
            new SecureRandom().nextBytes(random);
            this.secret = random;
        } else {
            this.secret = configuredSecret.getBytes(StandardCharsets.UTF_8);
        }
    }

    /**
     * Genera un token de sesión para el usuario indicado.
     */
    public String generate(Long userId) {
        long expiresAt = Instant.now().plus(TOKEN_TTL).getEpochSecond();
        String payload = userId + "." + expiresAt;
        return payload + "." + sign(payload);
    }

    /**
     * Valida la cabecera Authorization y devuelve el ID del usuario autenticado.
     * Lanza 401 si falta, está mal formada, la firma no coincide o ya expiró.
     */
    public Long requireUserId(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith(BEARER)) {
            throw ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo.");
        }
        String[] parts = authorizationHeader.substring(BEARER.length()).trim().split("\\.");
        if (parts.length != 3) {
            throw ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo.");
        }
        String payload = parts[0] + "." + parts[1];
        byte[] expected = sign(payload).getBytes(StandardCharsets.UTF_8);
        byte[] received = parts[2].getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, received)) {
            throw ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo.");
        }
        try {
            long expiresAt = Long.parseLong(parts[1]);
            if (Instant.now().getEpochSecond() > expiresAt) {
                throw ApiException.unauthorized("Tu sesión expiró. Inicia sesión de nuevo.");
            }
            return Long.parseLong(parts[0]);
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo.");
        }
    }

    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            byte[] signature = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo firmar el token", e);
        }
    }
}
