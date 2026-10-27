package com.unimatch.service;

/**
 * Resumen: Motor de matching y filtrado de proyectos sugeridos.
 *
 * Calcula el porcentaje de compatibilidad (habilidades requeridas que el usuario cubre)
 * y descarta recomendaciones inválidas:
 *   - proyectos propios, finalizados, con convocatoria cerrada (cupo lleno) o con fecha límite vencida;
 *   - proyectos donde el estudiante ya fue aceptado o rechazado (los pendientes se muestran como "Enviado");
 *   - para docentes, solo proyectos que piden asesor y aún no lo tienen.
 * Cada proyecto aparece una sola vez y la lista se ordena por mayor compatibilidad.
 */
import com.unimatch.exception.ApiException;
import com.unimatch.model.Project;
import com.unimatch.model.Solicitud;
import com.unimatch.model.Usuario;
import com.unimatch.repository.ProjectRepository;
import com.unimatch.repository.SolicitudRepository;
import com.unimatch.repository.UsuarioRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class MatchingService {

    /** Proyecto recomendado junto con su compatibilidad y el estado de la solicitud del usuario (null si no ha solicitado). */
    public record ProyectoSugerido(Project proyecto, int match, String solicitudEstado) {
    }

    private final ProjectRepository projectRepository;
    private final SolicitudRepository solicitudRepository;
    private final UsuarioRepository usuarioRepository;

    public MatchingService(ProjectRepository projectRepository, SolicitudRepository solicitudRepository,
            UsuarioRepository usuarioRepository) {
        this.projectRepository = projectRepository;
        this.solicitudRepository = solicitudRepository;
        this.usuarioRepository = usuarioRepository;
    }

    @Transactional(readOnly = true)
    public List<ProyectoSugerido> sugeridos(Long userId) {
        Usuario user = usuarioRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Sesión no válida. Inicia sesión de nuevo."));
        LocalDate hoy = LocalDate.now();

        Map<Long, String> misSolicitudes = new HashMap<>();
        for (Solicitud s : solicitudRepository.findBySolicitanteId(userId)) {
            misSolicitudes.put(s.getProyectoId(), s.getEstado());
        }

        // LinkedHashMap por ID: garantiza que ningún proyecto se recomiende dos veces
        Map<Long, ProyectoSugerido> unicos = new LinkedHashMap<>();
        for (Project p : projectRepository.findByEstado("activo")) {
            if (p.getId() == null || unicos.containsKey(p.getId())) continue;
            if (!esRecomendable(p, user, misSolicitudes.get(p.getId()), hoy)) continue;
            int match = calcularMatch(user.getHabilidades(), p.getHabilidadesReq());
            unicos.put(p.getId(), new ProyectoSugerido(p, match, misSolicitudes.get(p.getId())));
        }

        return unicos.values().stream()
                .sorted(Comparator.comparingInt(ProyectoSugerido::match).reversed()
                        .thenComparing(s -> s.proyecto().getFechaLimite(), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(s -> s.proyecto().getId(), Comparator.reverseOrder()))
                .toList();
    }

    static boolean esRecomendable(Project p, Usuario user, String estadoSolicitud, LocalDate hoy) {
        if (Objects.equals(p.getDirectorId(), user.getId())) return false;
        if (p.getFechaLimite() != null && p.getFechaLimite().isBefore(hoy)) return false;

        if (user.esMaestro()) {
            return Boolean.TRUE.equals(p.getNecesitaAsesor()) && p.getAsesorId() == null;
        }
        if (!p.aceptaSolicitudes()) return false;
        // Ya es integrante o ya fue rechazado: recomendarlo de nuevo sería inválido
        return estadoSolicitud == null || Solicitud.PENDIENTE.equals(estadoSolicitud);
    }

    /**
     * Porcentaje (0-100) de habilidades requeridas que el usuario posee.
     * Compara sin distinguir mayúsculas/espacios e ignora habilidades repetidas.
     */
    public static int calcularMatch(Collection<String> habilidadesUsuario, Collection<String> habilidadesProyecto) {
        Set<String> requeridas = normalizar(habilidadesProyecto);
        if (requeridas.isEmpty()) return 0;
        Set<String> propias = normalizar(habilidadesUsuario);
        long cubiertas = requeridas.stream().filter(propias::contains).count();
        return (int) Math.round(cubiertas * 100.0 / requeridas.size());
    }

    private static Set<String> normalizar(Collection<String> habilidades) {
        if (habilidades == null) return Set.of();
        return habilidades.stream()
                .filter(Objects::nonNull)
                .map(h -> h.trim().toLowerCase(Locale.ROOT))
                .filter(h -> !h.isEmpty())
                .collect(Collectors.toSet());
    }
}
