package terminus.co.edu.ufps.codecup.competicion.dto.admin;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Spec 0031: cuerpo opcional de {@code POST …/cerrar}. Solo hace falta cuando una eliminatoria
 * termina empatada: cómo quedó la tanda de penales.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CerrarPartidoRequest {
    private Integer penalesLocal;
    private Integer penalesVisitante;
}
