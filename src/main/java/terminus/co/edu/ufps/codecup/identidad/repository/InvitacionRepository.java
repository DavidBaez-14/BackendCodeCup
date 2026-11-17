package terminus.co.edu.ufps.codecup.identidad.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import terminus.co.edu.ufps.codecup.identidad.model.AmbitoInvitacion;
import terminus.co.edu.ufps.codecup.identidad.model.EstadoInvitacion;
import terminus.co.edu.ufps.codecup.identidad.model.Invitacion;
import terminus.co.edu.ufps.codecup.identidad.model.Rol;

public interface InvitacionRepository extends JpaRepository<Invitacion, UUID> {

    Optional<Invitacion> findByToken(String token);

    List<Invitacion> findByCorreoAndEstado(String correo, EstadoInvitacion estado);

    List<Invitacion> findByCorreoAndEstadoOrderByCreatedAtDesc(String correo, EstadoInvitacion estado);

    boolean existsByCorreoAndRolAndEstado(String correo, Rol rol, EstadoInvitacion estado);

    boolean existsByCorreoAndRolAndEstadoAndAmbitoIsNull(String correo, Rol rol, EstadoInvitacion estado);

    boolean existsByCorreoAndRolAndAmbitoAndAmbitoIdAndEstado(String correo, Rol rol, AmbitoInvitacion ambito,
                                                              UUID ambitoId, EstadoInvitacion estado);

    List<Invitacion> findByAmbitoIsNullOrderByCreatedAtDesc();

    List<Invitacion> findByAmbitoIsNullAndEstadoOrderByCreatedAtDesc(EstadoInvitacion estado);

    List<Invitacion> findByAmbitoAndAmbitoIdAndEstadoOrderByCreatedAtDesc(AmbitoInvitacion ambito, UUID ambitoId,
                                                                         EstadoInvitacion estado);
}
