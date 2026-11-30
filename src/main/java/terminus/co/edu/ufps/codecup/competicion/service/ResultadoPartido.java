package terminus.co.edu.ufps.codecup.competicion.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import terminus.co.edu.ufps.codecup.competicion.model.EquipoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.FaseTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.Partido;
import terminus.co.edu.ufps.codecup.competicion.model.TipoEvento;
import terminus.co.edu.ufps.codecup.competicion.repository.EventoPartidoRepository;

/**
 * Spec 0031: una sola regla para el resultado de un partido. Gana quien hizo más goles; si es
 * una eliminatoria empatada, quien ganó la tanda de penales. La usan el avance del cuadro y los
 * títulos del torneo, así nunca se contradicen.
 */
@Component
@RequiredArgsConstructor
public class ResultadoPartido {

    private final EventoPartidoRepository eventoRepo;

    /** Todo partido fuera de la fase de grupos. La liga también se genera con {@code GRUPOS}. */
    public static boolean esEliminatoria(Partido p) {
        return p.getFase() != null && p.getFase() != FaseTorneo.GRUPOS;
    }

    public int goles(Partido p, EquipoTorneo et) {
        if (et == null || p.getId() == null) return 0;
        return (int) eventoRepo.countByPartidoIdAndEquipoTorneoIdAndTipoEvento(p.getId(), et.getId(), TipoEvento.GOL);
    }

    /** Null si falta un equipo o si no hay ganador (empate sin penales). */
    public EquipoTorneo ganador(Partido p) {
        int lado = lado(p);
        if (lado > 0) return p.getEquipoLocalTorneo();
        if (lado < 0) return p.getEquipoVisitanteTorneo();
        return null;
    }

    /** Null si falta un equipo o si no hay ganador. */
    public EquipoTorneo perdedor(Partido p) {
        int lado = lado(p);
        if (lado > 0) return p.getEquipoVisitanteTorneo();
        if (lado < 0) return p.getEquipoLocalTorneo();
        return null;
    }

    /** Positivo si gana el local, negativo si gana el visitante y 0 si no hay ganador. */
    private int lado(Partido p) {
        if (p.getEquipoLocalTorneo() == null || p.getEquipoVisitanteTorneo() == null) return 0;
        int porGoles = Integer.compare(goles(p, p.getEquipoLocalTorneo()), goles(p, p.getEquipoVisitanteTorneo()));
        if (porGoles != 0) return porGoles;
        if (p.getPenalesLocal() == null || p.getPenalesVisitante() == null) return 0;
        return Integer.compare(p.getPenalesLocal(), p.getPenalesVisitante());
    }
}
