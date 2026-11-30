package terminus.co.edu.ufps.codecup.competicion.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import terminus.co.edu.ufps.codecup.competicion.model.PartidoJugador;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartidoJugadorRepository extends JpaRepository<PartidoJugador, UUID> {
    List<PartidoJugador> findByPersonaIdAndJugoTrue(UUID personaId);
    boolean existsByPersonaId(UUID personaId);
    Optional<PartidoJugador> findByPartidoIdAndPersonaId(UUID partidoId, UUID personaId);
    List<PartidoJugador> findByPartidoId(UUID partidoId);

    /** Spec 0030: ese equipo ya tiene a alguien alineado en el partido. */
    boolean existsByPartidoIdAndEquipoTorneoIdAndJugoTrue(UUID partidoId, UUID equipoTorneoId);

    /** Spec 0031: si al partido ya se le pasó lista. */
    boolean existsByPartidoId(UUID partidoId);
}
