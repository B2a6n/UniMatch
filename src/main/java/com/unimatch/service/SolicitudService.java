package com.unimatch.service;

/**
 * Resumen: Reglas de negocio del ciclo de vida de las solicitudes de unión.
 *
 * Transiciones permitidas (solo las realiza el director del proyecto):
 *   pendiente -> aceptada   (si el proyecto está activo y hay cupo)
 *   pendiente -> rechazada
 *   rechazada -> pendiente  ("deshacer rechazo", si la convocatoria sigue abierta)
 *
 * Cuando el número de aceptados alcanza el cupo, la convocatoria se cierra automáticamente
 * y las solicitudes pendientes restantes se rechazan notificando al solicitante.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.Mensaje;
import com.unimatch.model.Project;
import com.unimatch.model.Solicitud;
import com.unimatch.model.Usuario;
import com.unimatch.repository.MensajeRepository;
import com.unimatch.repository.ProjectRepository;
import com.unimatch.repository.SolicitudRepository;
import com.unimatch.repository.UsuarioRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class SolicitudService {

    private final SolicitudRepository solicitudRepository;
    private final ProjectRepository projectRepository;
    private final UsuarioRepository usuarioRepository;
    private final MensajeRepository mensajeRepository;

    public SolicitudService(SolicitudRepository solicitudRepository, ProjectRepository projectRepository,
            UsuarioRepository usuarioRepository, MensajeRepository mensajeRepository) {
        this.solicitudRepository = solicitudRepository;
        this.projectRepository = projectRepository;
        this.usuarioRepository = usuarioRepository;
        this.mensajeRepository = mensajeRepository;
    }

    /**
     * Crea la solicitud de un estudiante para unirse a un proyecto y avisa al director por chat.
     */
    @Transactional
    public Solicitud crear(Long userId, Long proyectoId) {
        if (proyectoId == null) {
            throw ApiException.badRequest("Falta el proyecto de la solicitud.");
        }
        Usuario user = usuarioRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo."));
        Project proy = projectRepository.findById(proyectoId)
                .orElseThrow(() -> ApiException.notFound("El proyecto no existe."));

        if (user.esMaestro()) {
            throw ApiException.forbidden("Los docentes participan como asesores, no como integrantes del equipo.");
        }
        if (userId.equals(proy.getDirectorId())) {
            throw ApiException.badRequest("No puedes enviar una solicitud a tu propio proyecto.");
        }
        if (!proy.estaActivo()) {
            throw ApiException.badRequest("No se pueden enviar solicitudes a un proyecto finalizado");
        }
        if (!proy.aceptaSolicitudes()) {
            throw ApiException.badRequest("La convocatoria de este proyecto está cerrada: el cupo ya está lleno.");
        }
        if (proy.getFechaLimite() != null && proy.getFechaLimite().isBefore(LocalDate.now())) {
            throw ApiException.badRequest("La fecha límite para unirse a este proyecto ya pasó.");
        }
        if (solicitudRepository.findByProyectoIdAndSolicitanteId(proyectoId, userId).isPresent()) {
            throw ApiException.conflict("Ya enviaste una solicitud a este proyecto.");
        }

        List<String> habilidades = user.getHabilidades() == null ? List.of() : user.getHabilidades();
        Solicitud s = Solicitud.builder()
                .proyectoId(proy.getId())
                .proyectoTitulo(proy.getTitulo())
                .solicitanteId(user.getId())
                .solicitanteNombre(user.getNombre())
                .solicitanteCarrera(user.getCarrera())
                .solicitanteHabilidades(String.join(", ", habilidades))
                .directorId(proy.getDirectorId())
                .estado(Solicitud.PENDIENTE)
                .proyectoEstado(proy.getEstado())
                .build();
        Solicitud guardada = solicitudRepository.save(s);

        notificar(userId, proy.getDirectorId(), "👋 " + user.getNombre() + " quiere colaborar en tu proyecto: '"
                + proy.getTitulo() + "'. Revisa la sección de solicitudes.");
        return guardada;
    }

    /**
     * Cambia el estado de una solicitud aplicando las transiciones permitidas.
     */
    @Transactional
    public Solicitud responder(Long directorId, Long solicitudId, String nuevoEstado) {
        Solicitud s = solicitudRepository.findById(solicitudId)
                .orElseThrow(() -> ApiException.notFound("La solicitud no existe."));
        Project proy = projectRepository.findById(s.getProyectoId())
                .orElseThrow(() -> ApiException.notFound("El proyecto ya no existe."));
        if (!directorId.equals(proy.getDirectorId())) {
            throw ApiException.forbidden("Solo el director del proyecto puede responder solicitudes.");
        }
        if (!proy.estaActivo()) {
            throw ApiException.badRequest("No se pueden modificar solicitudes de un proyecto finalizado");
        }

        String actual = s.getEstado();
        if (Solicitud.ACEPTADA.equals(nuevoEstado) && Solicitud.PENDIENTE.equals(actual)) {
            return aceptar(s, proy);
        }
        if (Solicitud.RECHAZADA.equals(nuevoEstado) && Solicitud.PENDIENTE.equals(actual)) {
            s.setEstado(Solicitud.RECHAZADA);
            return solicitudRepository.save(s);
        }
        if (Solicitud.PENDIENTE.equals(nuevoEstado) && Solicitud.RECHAZADA.equals(actual)) {
            if (!proy.aceptaSolicitudes()) {
                throw ApiException.badRequest("No se puede deshacer: la convocatoria está cerrada porque el cupo está lleno.");
            }
            s.setEstado(Solicitud.PENDIENTE);
            return solicitudRepository.save(s);
        }
        throw ApiException.conflict("La solicitud ya fue " + actual + " y no puede cambiar a '" + nuevoEstado + "'.");
    }

    /**
     * Recalcula si la convocatoria debe estar abierta según los aceptados y el cupo actual.
     * Se usa al aceptar y cuando el director cambia el tamaño del equipo.
     */
    @Transactional
    public void sincronizarConvocatoria(Project proy) {
        long aceptados = solicitudRepository.countByProyectoIdAndEstado(proy.getId(), Solicitud.ACEPTADA);
        boolean lleno = aceptados >= proy.cupoColaboradores();
        proy.setConvocatoriaAbierta(!lleno);
        projectRepository.save(proy);
        if (lleno) {
            rechazarPendientesPorCupo(proy);
        }
    }

    private Solicitud aceptar(Solicitud s, Project proy) {
        if (!proy.aceptaSolicitudes()) {
            throw ApiException.badRequest("El cupo del equipo ya está lleno.");
        }
        long aceptados = solicitudRepository.countByProyectoIdAndEstado(proy.getId(), Solicitud.ACEPTADA);
        if (aceptados >= proy.cupoColaboradores()) {
            throw ApiException.badRequest("El cupo del equipo ya está lleno.");
        }

        s.setEstado(Solicitud.ACEPTADA);
        Solicitud guardada = solicitudRepository.save(s);

        usuarioRepository.findById(s.getSolicitanteId()).ifPresent(u -> {
            u.setParticipaciones(u.getParticipaciones() == null ? 1 : u.getParticipaciones() + 1);
            usuarioRepository.save(u);
        });
        notificar(proy.getDirectorId(), s.getSolicitanteId(),
                "🎉 ¡Tu solicitud para el proyecto '" + proy.getTitulo() + "' fue aceptada! Bienvenido al equipo.");

        sincronizarConvocatoria(proy);
        return guardada;
    }

    private void rechazarPendientesPorCupo(Project proy) {
        List<Solicitud> pendientes = solicitudRepository.findByProyectoIdAndEstado(proy.getId(), Solicitud.PENDIENTE);
        for (Solicitud p : pendientes) {
            p.setEstado(Solicitud.RECHAZADA);
            notificar(proy.getDirectorId(), p.getSolicitanteId(), "ℹ️ El proyecto '" + proy.getTitulo()
                    + "' completó su equipo, por lo que tu solicitud se cerró automáticamente.");
        }
        solicitudRepository.saveAll(pendientes);
    }

    private void notificar(Long remitenteId, Long destinatarioId, String contenido) {
        mensajeRepository.save(Mensaje.builder()
                .remitenteId(remitenteId)
                .destinatarioId(destinatarioId)
                .contenido(contenido)
                .tipo("texto")
                .fecha(LocalDateTime.now())
                .leido(false)
                .build());
    }
}
