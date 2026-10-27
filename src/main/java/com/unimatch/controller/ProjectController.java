package com.unimatch.controller;

/**
 * Resumen: Controlador para la gestión del ciclo de vida de los proyectos.
 *
 * Permite listar, sugerir (matching), crear, editar, finalizar y eliminar proyectos,
 * así como notificar a los involucrados ante cambios drásticos (como borrado).
 * Las operaciones de modificación solo las puede realizar el director del proyecto.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.*;
import com.unimatch.repository.*;
import com.unimatch.service.AuthTokenService;
import com.unimatch.service.MatchingService;
import com.unimatch.service.SolicitudService;
import com.unimatch.service.UsuarioService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/proyectos")
public class ProjectController {

    private static final int MIN_EQUIPO = 2;
    private static final int MAX_EQUIPO = 20;

    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private UsuarioRepository usuarioRepository;
    @Autowired
    private SolicitudRepository solicitudRepository;
    @Autowired
    private MensajeRepository mensajeRepository;
    @Autowired
    private AuthTokenService tokenService;
    @Autowired
    private MatchingService matchingService;
    @Autowired
    private SolicitudService solicitudService;

    /**
     * Lista los proyectos con múltiples filtros.
     *
     * @param estado Estado del proyecto (ej. "activo" o "finalizado")
     * @param directorId Filtrar por proyectos creados por un usuario en particular
     * @param involvedUserId Filtrar por proyectos donde el usuario tiene participación (director o participante)
     * @param limit Número máximo de resultados (los más recientes primero)
     */
    @GetMapping
    public List<Project> list(@RequestParam(required = false) String estado,
            @RequestParam(required = false) Long directorId,
            @RequestParam(required = false) Long involvedUserId,
            @RequestParam(required = false) Integer limit) {

        List<Project> proyectos;
        if (involvedUserId != null) {
            // Proyectos en los que el usuario está involucrado, filtrados por estado si se solicita
            proyectos = projectRepository.findByUserInvolvement(involvedUserId).stream()
                    .filter(p -> estado == null || estado.equalsIgnoreCase(p.getEstado()))
                    .toList();
        } else if (directorId != null) {
            proyectos = projectRepository.findByDirectorId(directorId);
        } else if (estado != null) {
            proyectos = projectRepository.findByEstado(estado);
        } else {
            proyectos = projectRepository.findAll();
        }

        if (limit != null && limit > 0) {
            return proyectos.stream()
                    .sorted(Comparator.comparing(Project::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(limit)
                    .toList();
        }
        return proyectos;
    }

    /**
     * Proyectos recomendados para el usuario autenticado, ordenados por compatibilidad.
     * Ver MatchingService para las reglas de filtrado.
     */
    @GetMapping("/sugeridos")
    public List<MatchingService.ProyectoSugerido> sugeridos(@RequestHeader(value = "Authorization", required = false) String token) {
        return matchingService.sugeridos(tokenService.requireUserId(token));
    }

    /**
     * Obtiene el detalle de un proyecto específico por ID.
     */
    @GetMapping("/{id}")
    public Project get(@PathVariable Long id) {
        return findProject(id);
    }

    /**
     * Crea un nuevo proyecto asignando al usuario actual como director.
     * Incrementa el contador de proyectos dirigidos en su perfil.
     */
    @PostMapping
    @Transactional
    public Project create(@RequestBody Project p, @RequestHeader(value = "Authorization", required = false) String token) {
        Long userId = tokenService.requireUserId(token);
        Usuario user = usuarioRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo."));

        if (p.getTitulo() == null || p.getTitulo().isBlank()) {
            throw ApiException.badRequest("El título del proyecto es obligatorio.");
        }
        validarTamanoEquipo(p.getTamanoEquipo(), 0);
        validarFechaLimite(p.getFechaLimite());

        // Campos controlados por el servidor: el cliente no puede fijarlos
        p.setId(null);
        p.setTitulo(p.getTitulo().trim());
        p.setHabilidadesReq(UsuarioService.normalizarHabilidades(p.getHabilidadesReq()));
        p.setDirectorId(user.getId());
        p.setDirectorNombre(user.getNombre());
        p.setDirectorCarrera(user.getCarrera());
        p.setEstado("activo");
        p.setConvocatoriaAbierta(true);
        p.setAsesorId(null);
        p.setAsesorNombre(null);
        p.setResultadoResumen(null);
        p.setResultadoCalificacion(null);
        p.setResultadoTipo(null);
        p.setResultadoConclusiones(null);

        Project guardado = projectRepository.save(p);

        // Actualiza las estadísticas del perfil del creador
        user.setDirigidos(user.getDirigidos() == null ? 1 : user.getDirigidos() + 1);
        usuarioRepository.save(user);

        return guardado;
    }

    /**
     * Marca un proyecto como finalizado y guarda los resultados y conclusiones obtenidas.
     * Dispara una actualización en cascada para que las solicitudes asociadas también reflejen este estado.
     */
    @PutMapping("/{id}/finalizar")
    @Transactional
    public Project finalizar(@PathVariable Long id, @RequestBody Project results,
            @RequestHeader(value = "Authorization", required = false) String token) {
        Project p = findOwnedProject(id, token);
        if (!p.estaActivo()) {
            throw ApiException.conflict("El proyecto ya está finalizado.");
        }
        if (results.getResultadoResumen() == null || results.getResultadoResumen().isBlank()) {
            throw ApiException.badRequest("El resumen de resultados es obligatorio.");
        }
        p.setEstado("finalizado");
        p.setConvocatoriaAbierta(false);
        p.setResultadoResumen(results.getResultadoResumen());
        p.setResultadoCalificacion(results.getResultadoCalificacion());
        p.setResultadoTipo(results.getResultadoTipo());
        p.setResultadoConclusiones(results.getResultadoConclusiones());

        // Actualiza el campo proyectoEstado en las solicitudes relacionadas
        solicitudRepository.updateProyectoEstadoByProyectoId(id, "finalizado");

        return projectRepository.save(p);
    }

    /**
     * Actualiza información parcial de un proyecto activo (tamaño de equipo, fecha, habilidades).
     * Si cambia el tamaño del equipo, se reabre o cierra la convocatoria según el cupo.
     */
    @PatchMapping("/{id}")
    @Transactional
    @SuppressWarnings("unchecked")
    public Project update(@PathVariable Long id, @RequestBody Map<String, Object> updates,
            @RequestHeader(value = "Authorization", required = false) String token) {
        Project p = findOwnedProject(id, token);
        if (!p.estaActivo()) {
            throw ApiException.badRequest("No se puede editar un proyecto finalizado.");
        }

        boolean cambioCupo = false;
        if (updates.containsKey("tamanoEquipo")) {
            if (!(updates.get("tamanoEquipo") instanceof Number n)) {
                throw ApiException.badRequest("El tamaño del equipo debe ser un número.");
            }
            long aceptados = solicitudRepository.countByProyectoIdAndEstado(id, Solicitud.ACEPTADA);
            validarTamanoEquipo(n.intValue(), aceptados);
            p.setTamanoEquipo(n.intValue());
            cambioCupo = true;
        }
        if (updates.containsKey("fechaLimite")) {
            LocalDate fecha = LocalDate.parse(String.valueOf(updates.get("fechaLimite")));
            validarFechaLimite(fecha);
            p.setFechaLimite(fecha);
        }
        if (updates.containsKey("habilidadesReq")) {
            p.setHabilidadesReq(UsuarioService.normalizarHabilidades((List<String>) updates.get("habilidadesReq")));
        }

        Project guardado = projectRepository.save(p);
        if (cambioCupo) {
            solicitudService.sincronizarConvocatoria(guardado);
        }
        return guardado;
    }

    /**
     * Un docente se une como asesor de un proyecto que lo solicitó y aún no tiene asesor.
     */
    @PostMapping("/{id}/asesor")
    @Transactional
    public Project unirseComoAsesor(@PathVariable Long id, @RequestHeader(value = "Authorization", required = false) String token) {
        Long userId = tokenService.requireUserId(token);
        Usuario user = usuarioRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo."));
        Project p = findProject(id);

        if (!user.esMaestro()) {
            throw ApiException.forbidden("Solo los docentes pueden ser asesores.");
        }
        if (userId.equals(p.getDirectorId())) {
            throw ApiException.badRequest("No puedes asesorar tu propio proyecto.");
        }
        if (!p.estaActivo() || !Boolean.TRUE.equals(p.getNecesitaAsesor())) {
            throw ApiException.badRequest("Este proyecto no está buscando asesor.");
        }
        if (p.getAsesorId() != null) {
            throw ApiException.conflict("Este proyecto ya tiene asesor.");
        }
        p.setAsesorId(user.getId());
        p.setAsesorNombre(user.getNombre());
        return projectRepository.save(p);
    }

    /**
     * Elimina un proyecto por completo.
     * Antes de eliminarlo, envía un mensaje de notificación a cada uno de los solicitantes
     * para avisar que el proyecto ha dejado de existir, y borra las solicitudes.
     */
    @DeleteMapping("/{id}")
    @Transactional
    public void delete(@PathVariable Long id, @RequestHeader(value = "Authorization", required = false) String token) {
        Project p = findOwnedProject(id, token);

        // Obtener todas las solicitudes vinculadas al proyecto para notificar
        List<Solicitud> solicitudes = solicitudRepository.findByProyectoId(id);
        for (Solicitud s : solicitudes) {
            Mensaje notification = Mensaje.builder()
                .remitenteId(p.getDirectorId())
                .destinatarioId(s.getSolicitanteId())
                .contenido("⚠️ El proyecto '" + p.getTitulo() + "' al que estabas vinculado ha sido eliminado por su director.")
                .tipo("texto")
                .fecha(java.time.LocalDateTime.now())
                .leido(false)
                .build();
            mensajeRepository.save(notification);
        }

        // Eliminar las solicitudes (ya que sin proyecto no tienen sentido) y el proyecto en sí
        solicitudRepository.deleteAll(solicitudes);
        projectRepository.delete(p);
    }

    private Project findProject(Long id) {
        return projectRepository.findById(id).orElseThrow(() -> ApiException.notFound("El proyecto no existe."));
    }

    /**
     * Busca el proyecto y verifica que el usuario autenticado sea su director.
     */
    private Project findOwnedProject(Long id, String token) {
        Long userId = tokenService.requireUserId(token);
        Project p = findProject(id);
        if (!userId.equals(p.getDirectorId())) {
            throw ApiException.forbidden("Solo el director puede modificar este proyecto.");
        }
        return p;
    }

    private void validarTamanoEquipo(Integer tamano, long aceptados) {
        if (tamano == null || tamano < MIN_EQUIPO || tamano > MAX_EQUIPO) {
            throw ApiException.badRequest("El equipo debe tener entre " + MIN_EQUIPO + " y " + MAX_EQUIPO + " integrantes.");
        }
        if (tamano - 1 < aceptados) {
            throw ApiException.badRequest("El equipo ya tiene " + aceptados + " colaboradores aceptados más el director; "
                    + "el tamaño no puede ser menor a " + (aceptados + 1) + ".");
        }
    }

    private void validarFechaLimite(LocalDate fecha) {
        if (fecha == null) {
            throw ApiException.badRequest("La fecha límite es obligatoria.");
        }
        if (fecha.isBefore(LocalDate.now())) {
            throw ApiException.badRequest("La fecha límite no puede estar en el pasado.");
        }
    }
}
