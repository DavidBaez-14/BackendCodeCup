package terminus.co.edu.ufps.codecup.competicion.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import terminus.co.edu.ufps.codecup.competicion.model.EventoPartido;
import terminus.co.edu.ufps.codecup.competicion.model.TipoEvento;

import java.util.List;
import java.util.UUID;

public interface EventoPartidoRepository extends JpaRepository<EventoPartido, UUID> {
    List<EventoPartido> findByPartidoIdOrderByOrdenAsc(UUID partidoId);
    List<EventoPartido> findByPersonaId(UUID personaId);
    boolean existsByPersonaId(UUID personaId);

    /** Spec 0030: el jugador tiene algo anotado en ese partido. */
    boolean existsByPartidoIdAndPersonaId(UUID partidoId, UUID personaId);

    /** Spec 0031: si el partido ya tiene algo anotado. */
    boolean existsByPartidoId(UUID partidoId);

    /** Spec 0030: el jugador ya tiene una de esas tarjetas en ese partido (expulsión). */
    boolean existsByPartidoIdAndPersonaIdAndTipoEventoIn(UUID partidoId, UUID personaId,
                                                         java.util.Collection<TipoEvento> tipos);
    long countByPartidoIdAndEquipoTorneoIdAndTipoEvento(UUID partidoId, UUID equipoTorneoId, TipoEvento tipoEvento);

    @org.springframework.data.jpa.repository.Query("SELECT COALESCE(MAX(e.orden), 0) FROM EventoPartido e WHERE e.partido.id = :partidoId")
    Integer findMaxOrdenByPartidoId(UUID partidoId);
}
