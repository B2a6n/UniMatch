package com.unimatch.service;

/**
 * Resumen: Validación de las imágenes que se envían por el chat.
 *
 * El frontend muestra la imagen como data URL, así que un valor arbitrario en imagenBase64
 * permitía inyectar atributos HTML (XSS almacenado). Aquí solo se acepta Base64 estricto
 * (el decodificador rechaza comillas, espacios y cualquier carácter fuera del alfabeto),
 * con un formato de imagen reconocible por sus bytes iniciales y dentro del tamaño máximo.
 */
import com.unimatch.exception.ApiException;
import java.util.Base64;

public final class ImagenChat {

    /** Tamaño máximo de la imagen decodificada; coincide con el límite del frontend (chat.js). */
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    /** Longitud máxima del texto Base64 para MAX_BYTES (4 caracteres por cada 3 bytes, con relleno). */
    private static final int MAX_BASE64_CHARS = (MAX_BYTES + 2) / 3 * 4;

    private static final byte[] FIRMA_JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF };
    private static final byte[] FIRMA_PNG = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' };
    private static final byte[] FIRMA_GIF = { 'G', 'I', 'F', '8' };
    private static final byte[] FIRMA_RIFF = { 'R', 'I', 'F', 'F' };
    private static final byte[] FIRMA_WEBP = { 'W', 'E', 'B', 'P' };
    private static final int OFFSET_WEBP = 8;

    private ImagenChat() {
    }

    /**
     * Devuelve la imagen en Base64 si es válida; si no, lanza 400 con un mensaje legible.
     */
    public static String validar(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw ApiException.badRequest("La imagen no es válida.");
        }
        if (base64.length() > MAX_BASE64_CHARS) {
            throw ApiException.badRequest("La imagen es demasiado grande (máx. 5 MB).");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("La imagen no es válida.");
        }
        if (bytes.length > MAX_BYTES) {
            throw ApiException.badRequest("La imagen es demasiado grande (máx. 5 MB).");
        }
        if (!esFormatoPermitido(bytes)) {
            throw ApiException.badRequest("Formato de imagen no permitido (usa JPG, PNG, GIF o WebP).");
        }
        return base64;
    }

    private static boolean esFormatoPermitido(byte[] bytes) {
        return empiezaCon(bytes, FIRMA_JPEG, 0)
                || empiezaCon(bytes, FIRMA_PNG, 0)
                || empiezaCon(bytes, FIRMA_GIF, 0)
                || (empiezaCon(bytes, FIRMA_RIFF, 0) && empiezaCon(bytes, FIRMA_WEBP, OFFSET_WEBP));
    }

    private static boolean empiezaCon(byte[] bytes, byte[] firma, int offset) {
        if (bytes.length < offset + firma.length) {
            return false;
        }
        for (int i = 0; i < firma.length; i++) {
            if (bytes[offset + i] != firma[i]) {
                return false;
            }
        }
        return true;
    }
}
