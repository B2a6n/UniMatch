package com.unimatch.service;

import com.unimatch.model.Project;
import com.unimatch.model.Solicitud;
import com.unimatch.model.Usuario;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MatchingServiceTest {

    private static final LocalDate HOY = LocalDate.of(2026, 10, 27);

    private final Usuario estudiante = Usuario.builder().id(1L).rol(Usuario.ROL_ESTUDIANTE).build();
    private final Usuario maestro = Usuario.builder().id(2L).rol(Usuario.ROL_MAESTRO).build();

    private Project proyecto() {
        return Project.builder().id(10L).directorId(99L).estado("activo").tamanoEquipo(3)
                .fechaLimite(HOY.plusDays(5)).necesitaAsesor(false).build();
    }

    @Test
    void calcularMatchIgnoresCaseWhitespaceAndDuplicates() {
        int match = MatchingService.calcularMatch(List.of(" java ", "SQL"), List.of("Java", "java", "sql", "Python"));

        assertThat(match).isEqualTo(67);
    }

    @Test
    void calcularMatchReturnsZeroWhenProjectHasNoSkills() {
        assertThat(MatchingService.calcularMatch(List.of("Java"), List.of())).isZero();
        assertThat(MatchingService.calcularMatch(null, null)).isZero();
    }

    @Test
    void calcularMatchNeverExceedsHundred() {
        assertThat(MatchingService.calcularMatch(List.of("Java", "SQL", "Git"), List.of("java", "JAVA"))).isEqualTo(100);
    }

    @Test
    void excludesOwnProjects() {
        Project p = proyecto();
        p.setDirectorId(estudiante.getId());

        assertThat(MatchingService.esRecomendable(p, estudiante, null, HOY)).isFalse();
    }

    @Test
    void excludesExpiredAndClosedProjects() {
        Project vencido = proyecto();
        vencido.setFechaLimite(HOY.minusDays(1));
        Project cerrado = proyecto();
        cerrado.setConvocatoriaAbierta(false);

        assertThat(MatchingService.esRecomendable(vencido, estudiante, null, HOY)).isFalse();
        assertThat(MatchingService.esRecomendable(cerrado, estudiante, null, HOY)).isFalse();
    }

    @Test
    void excludesProjectsAlreadyAcceptedOrRejectedButKeepsPending() {
        Project p = proyecto();

        assertThat(MatchingService.esRecomendable(p, estudiante, Solicitud.ACEPTADA, HOY)).isFalse();
        assertThat(MatchingService.esRecomendable(p, estudiante, Solicitud.RECHAZADA, HOY)).isFalse();
        assertThat(MatchingService.esRecomendable(p, estudiante, Solicitud.PENDIENTE, HOY)).isTrue();
        assertThat(MatchingService.esRecomendable(p, estudiante, null, HOY)).isTrue();
    }

    @Test
    void teachersOnlySeeProjectsLookingForAnAdvisor() {
        Project sinAsesor = proyecto();
        sinAsesor.setNecesitaAsesor(true);
        Project conAsesor = proyecto();
        conAsesor.setNecesitaAsesor(true);
        conAsesor.setAsesorId(50L);
        Project noNecesita = proyecto();

        assertThat(MatchingService.esRecomendable(sinAsesor, maestro, null, HOY)).isTrue();
        assertThat(MatchingService.esRecomendable(conAsesor, maestro, null, HOY)).isFalse();
        assertThat(MatchingService.esRecomendable(noNecesita, maestro, null, HOY)).isFalse();
    }

    @Test
    void legacyProjectWithNullConvocatoriaIsTreatedAsOpen() {
        Project p = proyecto();
        p.setConvocatoriaAbierta(null);

        assertThat(p.aceptaSolicitudes()).isTrue();
    }
}
