package com.unimatch.controller;

/**
 * Resumen: Controlador para gestionar solicitudes de unión a proyectos.
 *
 * Permite a los estudiantes solicitar formar parte de un equipo y
 * a los directores aceptar, rechazar o deshacer un rechazo.
 * Las reglas de negocio (cupo, autocierre, duplicados) viven en SolicitudService.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.*;
import com.unimatch.repository.*;
import com.unimatch.service.AuthTokenService;
import com.unimatch.service.SolicitudService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/solicitudes")
public class SolicitudController {

    @Autowired
    private SolicitudRepository solicitudRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private SolicitudService solicitudService;
    @Autowired
    private AuthTokenService tokenService;

    /**
     * Crea una nueva solicitud para formar parte del proyecto y notifica al director.
     */
    @PostMapping
    public Solicitud crear(@RequestBody Map<String, Long> body, @RequestHeader(value = "Authorization", required = false) String token) {
        return solicitudService.crear(tokenService.requireUserId(token), body.get("proyectoId"));
    }

    /**
     * Retorna todas las solicitudes que el usuario actual ha enviado.
     */
    @GetMapping("/enviadas")
    public List<Solicitud> enviadas(@RequestHeader(value = "Authorization", required = false) String token) {
        return solicitudRepository.findBySolicitanteId(tokenService.requireUserId(token));
    }

    /**
     * Retorna todas las solicitudes que el usuario (como director) ha recibido.
     */
    @GetMapping("/recibidas")
    public List<Solicitud> recibidas(@RequestHeader(value = "Authorization", required = false) String token) {
        return solicitudRepository.findByDirectorId(tokenService.requireUserId(token));
    }

    /**
     * Retorna solicitudes de un proyecto en particular, filtradas por estado.
     * Los participantes aceptados son públicos; pendientes y rechazadas solo las ve el director.
     */
    @GetMapping("/proyecto/{id}")
    public List<Solicitud> porProyecto(@PathVariable Long id, @RequestParam String estado,
            @RequestHeader(value = "Authorization", required = false) String token) {
        Long userId = tokenService.requireUserId(token);
        if (!Solicitud.ACEPTADA.equals(estado)) {
            Project p = projectRepository.findById(id).orElseThrow(() -> ApiException.notFound("El proyecto no existe."));
            if (!userId.equals(p.getDirectorId())) {
                throw ApiException.forbidden("Solo el director puede ver estas solicitudes.");
            }
        }
        return solicitudRepository.findByProyectoIdAndEstado(id, estado);
    }

    /**
     * Indica si el usuario ya envió una solicitud para un proyecto y en qué estado está.
     * El frontend lo usa para mostrar el botón como 'Enviado'.
     */
    @GetMapping("/check")
    public Map<String, Object> check(@RequestParam Long proyectoId, @RequestHeader(value = "Authorization", required = false) String token) {
        Optional<Solicitud> s = solicitudRepository.findByProyectoIdAndSolicitanteId(proyectoId, tokenService.requireUserId(token));
        Map<String, Object> res = new HashMap<>();
        res.put("existe", s.isPresent());
        res.put("estado", s.map(Solicitud::getEstado).orElse(null));
        return res;
    }

    /**
     * Responde a una solicitud: 'aceptada', 'rechazada' o 'pendiente' (para deshacer un rechazo).
     * Solo el director del proyecto puede hacerlo.
     */
    @PutMapping("/{id}")
    public Solicitud responder(@PathVariable Long id, @RequestBody Map<String, String> body,
            @RequestHeader(value = "Authorization", required = false) String token) {
        return solicitudService.responder(tokenService.requireUserId(token), id, body.get("estado"));
    }
}
