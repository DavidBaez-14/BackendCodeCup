package terminus.co.edu.ufps.codecup.competicion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import terminus.co.edu.ufps.codecup.competicion.model.Equipo;
import terminus.co.edu.ufps.codecup.competicion.model.EquipoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoInscripcion;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoMembresia;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoPartido;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.FaseTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.JugadorEquipo;
import terminus.co.edu.ufps.codecup.competicion.model.MultaConfig;
import terminus.co.edu.ufps.codecup.competicion.model.Partido;
import terminus.co.edu.ufps.codecup.competicion.model.Torneo;
import terminus.co.edu.ufps.codecup.competicion.repository.EquipoRepository;
import terminus.co.edu.ufps.codecup.competicion.repository.EquipoTorneoRepository;
import terminus.co.edu.ufps.codecup.competicion.repository.EventoPartidoRepository;
import terminus.co.edu.ufps.codecup.competicion.repository.JugadorEquipoRepository;
import terminus.co.edu.ufps.codecup.competicion.repository.MultaConfigRepository;
import terminus.co.edu.ufps.codecup.finanzas.model.EstadoMulta;
import terminus.co.edu.ufps.codecup.finanzas.model.Multa;
import terminus.co.edu.ufps.codecup.finanzas.model.TipoSancion;
import terminus.co.edu.ufps.codecup.finanzas.repository.MultaRepository;
import terminus.co.edu.ufps.codecup.identidad.AuthTestSupport;
import terminus.co.edu.ufps.codecup.identidad.model.Cuenta;
import terminus.co.edu.ufps.codecup.identidad.model.Persona;
import terminus.co.edu.ufps.codecup.identidad.model.Rol;

/**
 * Spec 0030: en la planilla solo se le anota a quien está alineado y no ha sido expulsado; el
 * admin del torneo opera la planilla y es el único que la reabre; y cada cuenta ve las
 * invitaciones dirigidas a su correo.
 */
class PlanillaAlineadosTest extends AuthTestSupport {

    private static final String PARTIDOS = "/api/supercopa/admin/partidos";

    @Autowired EquipoRepository equipoRepository;
    @Autowired EquipoTorneoRepository equipoTorneoRepository;
    @Autowired JugadorEquipoRepository jugadorEquipoRepository;
    @Autowired EventoPartidoRepository eventoRepository;
    @Autowired MultaRepository multaRepository;
    @Autowired MultaConfigRepository multaConfigRepository;

    // ── CA-1: solo los alineados ────────────────────────────────────────

    @Test
    void ca1_eventoAUnJugadorSinAlinear_409_yNoSeGuarda() throws Exception {
        var m = mundo();
        evento(m.admin(), m, m.jugadorLocal(), "GOL")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JUGADOR_NO_ALINEADO"));
        assertThat(eventoRepository.findByPartidoIdOrderByOrdenAsc(m.partido().getId())).isEmpty();

        alinear(m.admin(), m, m.jugadorLocal()).andExpect(status().isOk());
        evento(m.admin(), m, m.jugadorLocal(), "GOL").andExpect(status().isOk());
    }

    @Test
    void ca1_alineadoConUnEquipo_noRecibeEventosDelOtro() throws Exception {
        var m = mundo();
        alinear(m.admin(), m, m.jugadorLocal()).andExpect(status().isOk());
        mvc.perform(post(PARTIDOS + "/{id}/eventos", m.partido().getId())
                        .header("Authorization", m.admin().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("personaId", m.jugadorLocal(), "equipoTorneoId", m.visitante().getId(),
                                "tipoEvento", "GOL"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JUGADOR_NO_ALINEADO"));
    }

    // ── CA-2: el expulsado no recibe más eventos ────────────────────────

    @Test
    void ca2_despuesDeUnaRoja_noSeLeAnotaNada_yLaPlanillaLoMarca() throws Exception {
        var m = mundo();
        alinear(m.admin(), m, m.jugadorLocal()).andExpect(status().isOk());
        alinear(m.admin(), m, m.jugadorVisitante()).andExpect(status().isOk());
        evento(m.admin(), m, m.jugadorLocal(), "AMARILLA").andExpect(status().isOk());
        evento(m.admin(), m, m.jugadorLocal(), "ROJA").andExpect(status().isOk());

        for (String tipo : new String[] {"GOL", "AMARILLA", "ROJA"}) {
            evento(m.admin(), m, m.jugadorLocal(), tipo)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("JUGADOR_EXPULSADO"));
        }
        planilla(m.admin(), m)
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].expulsado", m.jugadorLocal()).value(contains(true)))
                .andExpect(jsonPath("$.visitante.jugadores[?(@.personaId == '%s')].expulsado", m.jugadorVisitante())
                        .value(contains(false)))
                .andExpect(jsonPath("$.eventos", hasSize(2)));
    }

    @Test
    void ca2_laAzulTambienExpulsa_yAlQuitarlaVuelveAJugar() throws Exception {
        var m = mundo();
        alinear(m.admin(), m, m.jugadorLocal()).andExpect(status().isOk());
        String azul = evento(m.admin(), m, m.jugadorLocal(), "AZUL").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        evento(m.admin(), m, m.jugadorLocal(), "GOL")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JUGADOR_EXPULSADO"));

        // Si la tarjeta fue un error y se quita, el jugador sigue en el partido.
        mvc.perform(delete(PARTIDOS + "/{id}/eventos/{evento}", m.partido().getId(),
                        objectMapper.readTree(azul).get("id").asText()).header("Authorization", m.admin().bearer()))
                .andExpect(status().isNoContent());
        evento(m.admin(), m, m.jugadorLocal(), "GOL").andExpect(status().isOk());
    }

    // ── CA-3: quien tiene eventos no sale de la alineación ──────────────

    @Test
    void ca3_quitarDeLaAlineacionAQuienTieneEventos_409() throws Exception {
        var m = mundo();
        alinear(m.admin(), m, m.jugadorLocal()).andExpect(status().isOk());
        evento(m.admin(), m, m.jugadorLocal(), "GOL").andExpect(status().isOk());

        mvc.perform(delete(PARTIDOS + "/{id}/alineacion/{persona}", m.partido().getId(), m.jugadorLocal())
                        .header("Authorization", m.admin().bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JUGADOR_CON_EVENTOS"));
        planilla(m.admin(), m)
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].alineado", m.jugadorLocal()).value(contains(true)));
    }

    // ── CA-4: "alinear a todos" respeta a quien no puede jugar ──────────

    @Test
    void ca4_alinearATodos_dejaFueraAQuienDebeUnaMulta() throws Exception {
        var m = mundo();
        // Una multa de un partido anterior (spec 0031: las del propio partido no cuentan dentro de él).
        multaRepository.save(Multa.builder()
                .personaId(m.jugadorLocal()).partidoId(UUID.randomUUID())
                .equipoTorneoId(m.local().getId()).torneoId(m.torneo().getId())
                .tipoSancion(TipoSancion.AMARILLA).monto(new BigDecimal("5000")).estado(EstadoMulta.PENDIENTE)
                .partidosSuspension(0).partidosSuspensionRestantes(0).habilitadoManual(false)
                .fechaGeneracion(LocalDateTime.now())
                .build());

        mvc.perform(post(PARTIDOS + "/{id}/alineacion/add-all", m.partido().getId())
                        .header("Authorization", m.admin().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("equipoTorneoId", m.local().getId()))))
                .andExpect(status().isOk());

        planilla(m.admin(), m)
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].alineado", m.jugadorLocal()).value(contains(false)))
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].motivos[0]", m.jugadorLocal())
                        .value(contains("MULTA_PENDIENTE")))
                .andExpect(jsonPath("$.local.jugadores[?(@.alineado == true)]", hasSize(1)));
    }

    // ── CA-5: al cerrar se respeta la alineación ────────────────────────

    @Test
    void ca5_alCerrar_quienNoSeAlineoNoJugo_yElEquipoSinListaJuegaCompleto() throws Exception {
        var m = mundo();
        // Del local solo se alinea un jugador; al visitante no se le pasa lista.
        alinear(m.admin(), m, m.jugadorLocal()).andExpect(status().isOk());
        cerrar(m.admin(), m).andExpect(status().isOk());

        mvc.perform(get(PARTIDOS + "/{id}/alineacion", m.partido().getId()).header("Authorization", m.admin().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.equipoTorneoId == '%s')].personaId", m.local().getId())
                        .value(contains(m.jugadorLocal().toString())))
                .andExpect(jsonPath("$[?(@.equipoTorneoId == '%s')]", m.visitante().getId()).value(hasSize(2)));
    }

    // ── CA-6: el admin opera la planilla y solo él la reabre ────────────

    @Test
    void ca6_soloElAdminReabre_yLaPlanillaLoDice() throws Exception {
        var m = mundo();
        var arbitro = cuentaConRoles(Rol.JUGADOR);
        hacerArbitro(arbitro, m.torneo().getId(), true);
        alinear(arbitro, m, m.jugadorLocal()).andExpect(status().isOk());
        evento(arbitro, m, m.jugadorLocal(), "GOL").andExpect(status().isOk());

        planilla(m.admin(), m).andExpect(jsonPath("$.editable").value(true)).andExpect(jsonPath("$.puedeReabrir").value(false));
        cerrar(arbitro, m).andExpect(status().isOk());

        planilla(arbitro, m).andExpect(jsonPath("$.editable").value(false)).andExpect(jsonPath("$.puedeReabrir").value(false));
        planilla(m.admin(), m).andExpect(jsonPath("$.editable").value(false)).andExpect(jsonPath("$.puedeReabrir").value(true));

        // El árbitro no anota en un partido cerrado ni lo reabre.
        evento(arbitro, m, m.jugadorLocal(), "GOL").andExpect(status().isBadRequest());
        reabrir(arbitro, m).andExpect(status().isForbidden());

        reabrir(m.admin(), m).andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("EN_CURSO"));
        evento(m.admin(), m, m.jugadorLocal(), "GOL").andExpect(status().isOk());
        cerrar(m.admin(), m).andExpect(status().isOk()).andExpect(jsonPath("$.golesLocal").value(2));
    }

    @Test
    void ca7_reabrirYVolverACerrar_noDuplicaMultas_niDescuentaOtraVezLaSuspension() throws Exception {
        var m = mundo();
        multaConfigRepository.save(MultaConfig.builder()
                .torneoId(m.torneo().getId())
                .montoAmarilla(new BigDecimal("5000")).montoAzul(new BigDecimal("8000")).montoRoja(new BigDecimal("15000"))
                .build());
        // Una suspensión de otro partido, con dos fechas por cumplir.
        var suspension = multaRepository.save(Multa.builder()
                .personaId(m.jugadorVisitante()).partidoId(UUID.randomUUID())
                .equipoTorneoId(m.visitante().getId()).torneoId(m.torneo().getId())
                .tipoSancion(TipoSancion.ROJA).monto(BigDecimal.ZERO).estado(EstadoMulta.PAGADA)
                .partidosSuspension(2).partidosSuspensionRestantes(2).habilitadoManual(false)
                .fechaGeneracion(LocalDateTime.now())
                .build());
        alinear(m.admin(), m, m.jugadorLocal()).andExpect(status().isOk());
        evento(m.admin(), m, m.jugadorLocal(), "AMARILLA").andExpect(status().isOk());
        cerrar(m.admin(), m).andExpect(status().isOk());
        assertThat(multaRepository.findByPartidoId(m.partido().getId())).hasSize(1);
        assertThat(multaRepository.findById(suspension.getId()).orElseThrow().getPartidosSuspensionRestantes()).isEqualTo(1);

        // Se reabre, se agrega una azul que faltaba y se vuelve a cerrar.
        reabrir(m.admin(), m).andExpect(status().isOk());
        evento(m.admin(), m, m.jugadorLocal(), "AZUL").andExpect(status().isOk());
        cerrar(m.admin(), m).andExpect(status().isOk());

        assertThat(multaRepository.findByPartidoId(m.partido().getId()))
                .extracting(Multa::getTipoSancion)
                .containsExactlyInAnyOrder(TipoSancion.AMARILLA, TipoSancion.AZUL);
        assertThat(multaRepository.findById(suspension.getId()).orElseThrow().getPartidosSuspensionRestantes()).isEqualTo(1);
    }

    // ── CA-8: mis invitaciones ──────────────────────────────────────────

    @Test
    void ca8_misInvitaciones_traeLasDeMiCorreo_conSuToken_yNoLasDeOtros() throws Exception {
        var m = mundo();
        var invitado = usuario();
        registrar(invitado);
        var otro = usuario();
        registrar(otro);

        String token = invitar(m, Map.of("rol", "ARBITRO", "correo", invitado.correo().toUpperCase()));
        invitar(m, Map.of("rol", "ARBITRO", "correo", "nadie-" + UUID.randomUUID() + "@correo.test"));
        invitar(m, Map.of("rol", "ARBITRO"));   // por enlace: no es de nadie

        mvc.perform(get("/api/auth/mis-invitaciones").header("Authorization", invitado.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].token").value(token))
                .andExpect(jsonPath("$[0].rol").value("ARBITRO"))
                .andExpect(jsonPath("$[0].ambito").value("TORNEO"))
                .andExpect(jsonPath("$[0].ambitoDescripcion").value(m.torneo().getNombre()))
                .andExpect(jsonPath("$[0].invitadoPor").isNotEmpty());
        mvc.perform(get("/api/auth/mis-invitaciones").header("Authorization", otro.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/auth/mis-invitaciones")).andExpect(status().isUnauthorized());

        // Al aceptarla deja de estar pendiente.
        mvc.perform(post("/api/auth/invitaciones/{token}/aceptar", token).header("Authorization", invitado.bearer()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/auth/mis-invitaciones").header("Authorization", invitado.bearer()))
                .andExpect(jsonPath("$[*].token", not(hasItem(token))));
        mvc.perform(get("/api/supercopa/admin/torneos/{id}/roles", m.torneo().getId()).header("Authorization", m.admin().bearer()))
                .andExpect(jsonPath("$[*].rol").value(containsInAnyOrder("ADMIN", "ARBITRO")));
    }

    // ── Soporte ─────────────────────────────────────────────────────────

    private record Mundo(Torneo torneo, Usuario admin, EquipoTorneo local, EquipoTorneo visitante,
                         UUID jugadorLocal, UUID jugadorVisitante, Partido partido) {
    }

    /** Torneo EN_CURSO con su admin, dos equipos (delegado y un jugador cada uno) y un partido. */
    private Mundo mundo() {
        var torneo = torneoDePrueba(EstadoTorneo.EN_CURSO);
        var admin = cuentaConRoles(Rol.JUGADOR);
        hacerAdmin(admin, torneo.getId());
        var local = inscribir(torneo);
        var visitante = inscribir(torneo);
        UUID jugadorLocal = miembro(local, "Jugador Local");
        UUID jugadorVisitante = miembro(visitante, "Jugador Visitante");
        var partido = soportePartidos.save(Partido.builder()
                .torneo(torneo).equipoLocalTorneo(local).equipoVisitanteTorneo(visitante)
                .fecha(LocalDateTime.now().plusDays(1)).estado(EstadoPartido.PROGRAMADO)
                .fase(FaseTorneo.GRUPOS).grupo("A").jornada(1)
                .build());
        return new Mundo(torneo, admin, local, visitante, jugadorLocal, jugadorVisitante, partido);
    }

    private EquipoTorneo inscribir(Torneo torneo) {
        var delegado = cuentaConRoles(Rol.JUGADOR);
        UUID personaId = cuentaRepository.findConPersona(Cuenta.PROVEEDOR_SUPABASE, delegado.sub()).orElseThrow()
                .getPersona().getId();
        var equipo = equipoRepository.save(Equipo.builder()
                .nombre("Equipo " + UUID.randomUUID().toString().substring(0, 8)).delegadoPersonaId(personaId).build());
        var et = equipoTorneoRepository.save(EquipoTorneo.builder()
                .torneo(torneo).equipo(equipo).delegadoPersonaId(personaId)
                .estadoInscripcion(EstadoInscripcion.APROBADO).build());
        jugadorEquipoRepository.save(JugadorEquipo.builder()
                .personaId(personaId).torneo(torneo).equipoTorneo(et)
                .fechaInicio(LocalDate.now()).estado(EstadoMembresia.ACTIVO).numeroCamiseta(1)
                .nombreSnapshot("Delegado").build());
        return et;
    }

    private UUID miembro(EquipoTorneo et, String nombre) {
        var persona = personaRepository.save(Persona.builder().nombres(nombre).build());
        jugadorEquipoRepository.save(JugadorEquipo.builder()
                .personaId(persona.getId()).torneo(et.getTorneo()).equipoTorneo(et)
                .fechaInicio(LocalDate.now()).estado(EstadoMembresia.ACTIVO).numeroCamiseta(9)
                .nombreSnapshot(nombre).build());
        return persona.getId();
    }

    /** Crea una invitación del torneo y devuelve su token. */
    private String invitar(Mundo m, Map<String, Object> cuerpo) throws Exception {
        String respuesta = mvc.perform(post("/api/supercopa/admin/torneos/{id}/invitaciones", m.torneo().getId())
                        .header("Authorization", m.admin().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(cuerpo)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(respuesta).get("token").asText();
    }

    private ResultActions evento(Usuario u, Mundo m, UUID personaId, String tipo) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/eventos", m.partido().getId())
                .header("Authorization", u.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("personaId", personaId, "equipoTorneoId", equipoDe(m, personaId).getId(),
                        "tipoEvento", tipo))));
    }

    private ResultActions alinear(Usuario u, Mundo m, UUID personaId) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/alineacion", m.partido().getId())
                .header("Authorization", u.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("personaId", personaId, "equipoTorneoId", equipoDe(m, personaId).getId()))));
    }

    private ResultActions cerrar(Usuario u, Mundo m) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/cerrar", m.partido().getId()).header("Authorization", u.bearer()));
    }

    private ResultActions reabrir(Usuario u, Mundo m) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/reabrir", m.partido().getId()).header("Authorization", u.bearer()));
    }

    private ResultActions planilla(Usuario u, Mundo m) throws Exception {
        return mvc.perform(get("/api/supercopa/arbitro/partidos/{id}/planilla", m.partido().getId())
                        .header("Authorization", u.bearer()))
                .andExpect(status().isOk());
    }

    private static EquipoTorneo equipoDe(Mundo m, UUID personaId) {
        return personaId.equals(m.jugadorVisitante()) ? m.visitante() : m.local();
    }
}
