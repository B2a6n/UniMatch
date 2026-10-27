package com.unimatch.controller;

/**
 * Resumen: Controlador REST de gestión de perfiles de usuario.
 *
 * Permite la visualización y edición del perfil, así como la consulta
 * de estadísticas y la creación y consulta de evaluaciones.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.*;
import com.unimatch.repository.*;
import com.unimatch.service.AuthTokenService;
import com.unimatch.service.UsuarioService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api")
public class UserController {

    private static final int MIN_ESTRELLAS = 1;
    private static final int MAX_ESTRELLAS = 5;

    @Autowired
    private UsuarioRepository usuarioRepository;
    @Autowired
    private EvaluacionRepository evaluacionRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private SolicitudRepository solicitudRepository;
    @Autowired
    private AuthTokenService tokenService;

    /**
     * Obtiene los datos públicos de un usuario dado su ID (la contraseña nunca se serializa).
     */
    @GetMapping("/usuarios/{id}")
    public Usuario get(@PathVariable Long id) {
        return findUsuario(id);
    }

    /**
     * Obtiene estadísticas rápidas del usuario para mostrar en el perfil.
     */
    @GetMapping("/usuarios/{id}/stats")
    public Map<String, Integer> stats(@PathVariable Long id) {
        Usuario u = findUsuario(id);
        // Envía el conteo de proyectos donde participa y los que dirige
        return Map.of(
                "participaciones", Objects.requireNonNullElse(u.getParticipaciones(), 0),
                "dirigidos", Objects.requireNonNullElse(u.getDirigidos(), 0));
    }

    /**
     * Actualiza la información del perfil del usuario. Solo el propio usuario puede editarse.
     */
    @PutMapping("/usuarios/{id}")
    public Usuario update(@PathVariable Long id, @RequestBody Usuario profileUpdate,
            @RequestHeader(value = "Authorization", required = false) String token) {
        if (!id.equals(tokenService.requireUserId(token))) {
            throw ApiException.forbidden("Solo puedes editar tu propio perfil.");
        }
        Usuario u = findUsuario(id);

        // IMPORTANTE: Solo permitimos editar ciertos campos (whitelisting) para evitar vulnerabilidades.
        // No se permite cambiar correo, contraseña o rol desde aquí.
        if (profileUpdate.getNombre() != null) u.setNombre(UsuarioService.normalizarNombre(profileUpdate.getNombre()));
        if (profileUpdate.getCarrera() != null && !profileUpdate.getCarrera().isBlank()) u.setCarrera(profileUpdate.getCarrera());
        if (profileUpdate.getSemestre() != null && !u.esMaestro()) u.setSemestre(profileUpdate.getSemestre());
        if (profileUpdate.getHabilidades() != null) u.setHabilidades(UsuarioService.normalizarHabilidades(profileUpdate.getHabilidades()));

        return usuarioRepository.save(u);
    }

    /**
     * Lista todas las evaluaciones/reseñas que ha recibido un usuario específico.
     */
    @GetMapping("/evaluaciones/usuario/{id}")
    public List<Evaluacion> evals(@PathVariable Long id) {
        return evaluacionRepository.findByEvaluadoId(id);
    }

    /**
     * Crea una evaluación. Solo el director del proyecto puede evaluar, únicamente a
     * participantes aceptados y una sola vez por participante y proyecto.
     */
    @PostMapping("/evaluaciones")
    public Evaluacion crearEval(@RequestBody Evaluacion ev, @RequestHeader(value = "Authorization", required = false) String token) {
        Long evaluadorId = tokenService.requireUserId(token);
        if (ev.getProyectoId() == null || ev.getEvaluadoId() == null) {
            throw ApiException.badRequest("Faltan datos de la evaluación.");
        }
        Project p = projectRepository.findById(ev.getProyectoId())
                .orElseThrow(() -> ApiException.notFound("El proyecto no existe."));
        if (!evaluadorId.equals(p.getDirectorId())) {
            throw ApiException.forbidden("Solo el director del proyecto puede evaluar a sus integrantes.");
        }
        boolean esParticipante = solicitudRepository.findByProyectoIdAndSolicitanteId(p.getId(), ev.getEvaluadoId())
                .filter(s -> Solicitud.ACEPTADA.equals(s.getEstado()))
                .isPresent();
        if (!esParticipante) {
            throw ApiException.badRequest("Solo se puede evaluar a integrantes aceptados del proyecto.");
        }
        if (ev.getEstrellas() == null || ev.getEstrellas() < MIN_ESTRELLAS || ev.getEstrellas() > MAX_ESTRELLAS) {
            throw ApiException.badRequest("La calificación debe ser de " + MIN_ESTRELLAS + " a " + MAX_ESTRELLAS + " estrellas.");
        }
        if (evaluacionRepository.existsByProyectoIdAndEvaluadoId(p.getId(), ev.getEvaluadoId())) {
            throw ApiException.conflict("Este integrante ya fue evaluado en el proyecto.");
        }

        ev.setId(null);
        ev.setEvaluadorId(evaluadorId);
        ev.setProyectoTitulo(p.getTitulo());
        ev.setFecha(LocalDateTime.now());
        return evaluacionRepository.save(ev);
    }

    private Usuario findUsuario(Long id) {
        return usuarioRepository.findById(id).orElseThrow(() -> ApiException.notFound("El usuario no existe."));
    }
}
