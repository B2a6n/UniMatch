package com.unimatch.controller;

/**
 * Resumen: Controlador REST que maneja el sistema de mensajería (Chat).
 *
 * Proporciona endpoints para enviar mensajes, consultar el historial entre
 * dos usuarios y listar las conversaciones activas.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.*;
import com.unimatch.repository.*;
import com.unimatch.service.AuthTokenService;
import com.unimatch.service.ImagenChat;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final int MAX_CONTENIDO = 2000;

    @Autowired
    private MensajeRepository mensajeRepository;
    @Autowired
    private UsuarioRepository usuarioRepository;
    @Autowired
    private AuthTokenService tokenService;

    /**
     * Obtiene una lista de las conversaciones activas del usuario:
     * todas las personas con las que ha intercambiado al menos un mensaje.
     */
    @GetMapping("/conversaciones")
    public List<Map<String, Object>> getConversaciones(@RequestHeader(value = "Authorization", required = false) String token) {
        Long myId = tokenService.requireUserId(token);

        // LinkedHashSet: evita usuarios duplicados y conserva el orden (más reciente primero)
        Set<Long> otrosIds = new LinkedHashSet<>();
        for (Mensaje m : mensajeRepository.findByRemitenteIdOrDestinatarioIdOrderByFechaDesc(myId, myId)) {
            otrosIds.add(myId.equals(m.getRemitenteId()) ? m.getDestinatarioId() : m.getRemitenteId());
        }

        // Construye la lista de respuesta con datos básicos de la otra persona
        Map<Long, Usuario> usuarios = new HashMap<>();
        usuarioRepository.findAllById(otrosIds).forEach(u -> usuarios.put(u.getId(), u));
        List<Map<String, Object>> res = new ArrayList<>();
        for (Long oid : otrosIds) {
            Usuario u = usuarios.get(oid);
            if (u == null) continue;
            res.add(Map.of(
                    "otroUsuarioId", u.getId(),
                    "otroUsuarioNombre", u.getNombre(),
                    "ultimoMensaje", "Haga clic para ver mensajes",
                    "tipo", "texto"));
        }
        return res;
    }

    /**
     * Recupera todos los mensajes intercambiados con un usuario específico.
     */
    @GetMapping("/mensajes/{otroId}")
    public List<Mensaje> getMensajes(@PathVariable Long otroId, @RequestHeader(value = "Authorization", required = false) String token) {
        Long myId = tokenService.requireUserId(token);
        // Consulta cruzada para obtener mensajes donde yo envío o yo recibo con la misma persona
        return mensajeRepository.findByRemitenteIdAndDestinatarioIdOrRemitenteIdAndDestinatarioIdOrderByFechaAsc(
                myId, otroId, otroId, myId);
    }

    /**
     * Envía un nuevo mensaje a un destinatario.
     */
    @PostMapping("/mensajes")
    public Mensaje enviar(@RequestBody Mensaje m, @RequestHeader(value = "Authorization", required = false) String token) {
        Long myId = tokenService.requireUserId(token);
        if (m.getDestinatarioId() == null || !usuarioRepository.existsById(m.getDestinatarioId())) {
            throw ApiException.badRequest("El destinatario no existe.");
        }
        if (myId.equals(m.getDestinatarioId())) {
            throw ApiException.badRequest("No puedes enviarte mensajes a ti mismo.");
        }
        boolean esImagen = "imagen".equals(m.getTipo());
        if (!esImagen && (m.getContenido() == null || m.getContenido().isBlank())) {
            throw ApiException.badRequest("El mensaje está vacío.");
        }
        if (m.getContenido() != null && m.getContenido().length() > MAX_CONTENIDO) {
            throw ApiException.badRequest("El mensaje es demasiado largo (máx. " + MAX_CONTENIDO + " caracteres).");
        }

        // Solo los mensajes de imagen conservan imagenBase64, y únicamente si es una imagen válida
        // (evita XSS almacenado: el frontend la muestra como data URL)
        m.setImagenBase64(esImagen ? ImagenChat.validar(m.getImagenBase64()) : null);

        // El remitente siempre es el usuario autenticado; id, fecha y leído los fija el servidor
        m.setId(null);
        m.setRemitenteId(myId);
        m.setTipo(esImagen ? "imagen" : "texto");
        m.setFecha(LocalDateTime.now());
        m.setLeido(false);
        return mensajeRepository.save(m);
    }
}
