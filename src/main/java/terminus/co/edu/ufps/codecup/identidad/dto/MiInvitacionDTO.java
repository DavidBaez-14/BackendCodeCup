package terminus.co.edu.ufps.codecup.identidad.dto;

import java.time.LocalDateTime;
import java.util.UUID;
import lombok.Builder;
import lombok.Data;

/**
 * Una invitación pendiente dirigida al correo de quien llama (spec 0030): "Te invitan como árbitro
 * de Copa X". A diferencia de {@link InvitacionVistaDTO}, trae el token, porque la invitación es
 * suya y con él la acepta ({@code POST /api/auth/invitaciones/{token}/aceptar}).
 */
@Data
@Builder
public class MiInvitacionDTO {

    private String token;

    /** ADMINISTRADOR (co-admin si hay ámbito), ARBITRO o DELEGADO. */
    private String rol;

    /** Null = a la plataforma; TORNEO = un torneo concreto. */
    private String ambito;

    private UUID ambitoId;

    /** Por ejemplo el nombre del torneo. */
    private String ambitoDescripcion;

    /** Nombre de quien invita; null si la creó el sistema. */
    private String invitadoPor;

    private LocalDateTime createdAt;
}
