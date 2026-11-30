package terminus.co.edu.ufps.codecup.finanzas;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import terminus.co.edu.ufps.codecup.competicion.model.Equipo;
import terminus.co.edu.ufps.codecup.competicion.model.EquipoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoInscripcion;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.Torneo;
import terminus.co.edu.ufps.codecup.competicion.repository.EquipoRepository;
import terminus.co.edu.ufps.codecup.competicion.repository.EquipoTorneoRepository;
import terminus.co.edu.ufps.codecup.finanzas.service.StorageService;
import terminus.co.edu.ufps.codecup.identidad.AuthTestSupport;
import terminus.co.edu.ufps.codecup.identidad.model.Cuenta;
import terminus.co.edu.ufps.codecup.identidad.model.Rol;

/**
 * Spec 0032: el comprobante de la inscripción visto por el delegado (inscripcion-info) y por el
 * creador (la lista de inscripciones), a lo largo de su ciclo: subir, rechazar, volver a subir y
 * aprobar. Storage es un mock: aquí importa el estado, no el archivo.
 */
class ComprobanteMovilTest extends AuthTestSupport {

    private static final String COMPROBANTES = "/api/finanzas/comprobantes";

    @Autowired EquipoRepository equipoRepository;
    @Autowired EquipoTorneoRepository equipoTorneoRepository;

    @MockBean StorageService storageService;

    @BeforeEach
    void storageResponde() {
        when(storageService.generarDownloadUrl(anyString())).thenReturn("https://storage/firmada");
        when(storageService.generarUploadUrl(any(UUID.class))).thenAnswer(inv ->
                new StorageService.UploadUrlResult("https://storage/subida", inv.getArgument(0) + "/comprobante"));
    }

    // ── CA-2 y CA-3: subir, rechazar y volver a subir ───────────────────

    @Test
    void ca2_ca3_rechazado_conMotivo_paraAmbos_yAlVolverASubirQuedaEnRevision() throws Exception {
        var m = mundo();
        inscripciones(m)
                .andExpect(jsonPath("$[0].comprobante").doesNotExist())
                .andExpect(jsonPath("$[0].montoInscripcion").value(50000));

        subir(m).andExpect(status().isOk());
        String id = inscripciones(m)
                .andExpect(jsonPath("$[0].comprobante.estado").value("PENDIENTE_REVISION"))
                .andExpect(jsonPath("$[0].comprobante.fechaSubida").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String comprobanteId = objectMapper.readTree(id).get(0).get("comprobante").get("id").asText();

        mvc.perform(post(COMPROBANTES + "/{id}/rechazar", comprobanteId)
                        .header("Authorization", m.admin().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("motivo", "La foto no se ve: tómala de nuevo."))))
                .andExpect(status().isOk());

        inscripciones(m)
                .andExpect(jsonPath("$[0].estadoInscripcion").value("PENDIENTE_PAGO"))
                .andExpect(jsonPath("$[0].comprobante.estado").value("RECHAZADO"))
                .andExpect(jsonPath("$[0].comprobante.motivoRechazo").value("La foto no se ve: tómala de nuevo."));
        info(m)
                .andExpect(jsonPath("$.estadoInscripcion").value("PENDIENTE_PAGO"))
                .andExpect(jsonPath("$.estadoComprobante").value("RECHAZADO"))
                .andExpect(jsonPath("$.motivoRechazoComprobante").value("La foto no se ve: tómala de nuevo."))
                .andExpect(jsonPath("$.cuentaDestino").value("3001234567"))
                .andExpect(jsonPath("$.bancoDestino").value("Nequi"));

        // Vuelve a subir la foto: el mismo comprobante, otra vez en revisión y sin motivo.
        mvc.perform(post(COMPROBANTES + "/upload-url")
                        .header("Authorization", m.delegado().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("equipoTorneoId", m.inscripcion().getId()))))
                .andExpect(status().isOk());
        subir(m).andExpect(status().isOk());

        info(m)
                .andExpect(jsonPath("$.estadoComprobante").value("PENDIENTE_REVISION"))
                .andExpect(jsonPath("$.motivoRechazoComprobante").doesNotExist());
        inscripciones(m)
                .andExpect(jsonPath("$[0].comprobante.id").value(comprobanteId))
                .andExpect(jsonPath("$[0].comprobante.motivoRechazo").doesNotExist());
    }

    // ── CA-4: aprobar el pago aprueba la inscripción ────────────────────

    @Test
    void ca4_aprobarElComprobante_apruebaLaInscripcion() throws Exception {
        var m = mundo();
        subir(m).andExpect(status().isOk());
        String lista = inscripciones(m).andReturn().getResponse().getContentAsString();
        String comprobanteId = objectMapper.readTree(lista).get(0).get("comprobante").get("id").asText();

        mvc.perform(post(COMPROBANTES + "/{id}/aprobar", comprobanteId).header("Authorization", m.admin().bearer()))
                .andExpect(status().isOk());

        inscripciones(m)
                .andExpect(jsonPath("$[0].estadoInscripcion").value("APROBADO"))
                .andExpect(jsonPath("$[0].comprobante.estado").value("APROBADO"));
        info(m)
                .andExpect(jsonPath("$.estadoInscripcion").value("APROBADO"))
                .andExpect(jsonPath("$.estadoComprobante").value("APROBADO"));
    }

    @Test
    void sinInscripcion_infoTraeLosDatosDePago_yNadaDelComprobante() throws Exception {
        var m = mundo();
        var otro = cuentaConRoles(Rol.JUGADOR);

        mvc.perform(get("/api/supercopa/delegado/torneos/{id}/inscripcion-info", m.torneo().getId())
                        .header("Authorization", otro.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipoTorneoId").doesNotExist())
                .andExpect(jsonPath("$.estadoInscripcion").doesNotExist())
                .andExpect(jsonPath("$.titularCuenta").value("Laura Méndez"));
    }

    // ── Soporte ─────────────────────────────────────────────────────────

    private record Mundo(Torneo torneo, Usuario admin, Usuario delegado, EquipoTorneo inscripcion) {
    }

    /** Torneo con cuota y datos de pago, su admin y un equipo inscrito pendiente de pago. */
    private Mundo mundo() {
        var torneo = soporteTorneos.save(Torneo.builder()
                .nombre("Copa " + UUID.randomUUID().toString().substring(0, 8)).edicion(2026)
                .estado(EstadoTorneo.PUBLICADO)
                .montoInscripcion(new BigDecimal("50000"))
                .cuentaDestino("3001234567").bancoDestino("Nequi").titularCuenta("Laura Méndez")
                .build());
        var admin = cuentaConRoles(Rol.JUGADOR);
        hacerAdmin(admin, torneo.getId());
        var delegado = cuentaConRoles(Rol.JUGADOR);
        UUID personaId = cuentaRepository.findConPersona(Cuenta.PROVEEDOR_SUPABASE, delegado.sub()).orElseThrow()
                .getPersona().getId();
        var equipo = equipoRepository.save(Equipo.builder()
                .nombre("Equipo " + personaId.toString().substring(0, 8)).delegadoPersonaId(personaId).build());
        var et = equipoTorneoRepository.save(EquipoTorneo.builder()
                .torneo(torneo).equipo(equipo).delegadoPersonaId(personaId)
                .estadoInscripcion(EstadoInscripcion.PENDIENTE_PAGO).build());
        return new Mundo(torneo, admin, delegado, et);
    }

    private ResultActions subir(Mundo m) throws Exception {
        return mvc.perform(post(COMPROBANTES)
                .header("Authorization", m.delegado().bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("tipo", "INSCRIPCION", "referenciaId", m.inscripcion().getId(),
                        "urlArchivo", m.inscripcion().getId() + "/comprobante"))));
    }

    private ResultActions inscripciones(Mundo m) throws Exception {
        return mvc.perform(get("/api/supercopa/admin/torneos/{id}/inscripciones", m.torneo().getId())
                        .header("Authorization", m.admin().bearer()))
                .andExpect(status().isOk());
    }

    private ResultActions info(Mundo m) throws Exception {
        return mvc.perform(get("/api/supercopa/delegado/torneos/{id}/inscripcion-info", m.torneo().getId())
                        .header("Authorization", m.delegado().bearer()))
                .andExpect(status().isOk());
    }
}
