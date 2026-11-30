package terminus.co.edu.ufps.codecup.competicion.dto.admin;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InscripcionDTO {
    private UUID id;
    private UUID torneoId;
    private String torneoNombre;
    private UUID equipoId;
    private String equipoNombre;
    private UUID delegadoPersonaId;
    private String delegadoNombre;
    private String estadoInscripcion;
    private String aprobadoPor;
    private String motivoRechazo;
    private LocalDateTime fechaInscripcion;
    private String expulsadoPor;
    private LocalDateTime fechaExpulsion;
    private String motivoExpulsion;
    private BigDecimal montoInscripcion;
    /** Spec 0032: el comprobante de pago de esta inscripción, o null si el delegado no ha subido ninguno. */
    private ComprobanteResumen comprobante;

    /** Spec 0032. {@code estado}: PENDIENTE_REVISION, APROBADO o RECHAZADO. */
    public record ComprobanteResumen(UUID id, String estado, LocalDateTime fechaSubida, String motivoRechazo) {
    }
}
