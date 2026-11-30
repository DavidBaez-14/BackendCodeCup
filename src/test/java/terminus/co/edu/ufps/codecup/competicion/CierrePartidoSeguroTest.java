package terminus.co.edu.ufps.codecup.competicion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import terminus.co.edu.ufps.codecup.competicion.model.Equipo;
import terminus.co.edu.ufps.codecup.competicion.model.EquipoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoInscripcion;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoMembresia;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoPartido;
import terminus.co.edu.ufps.codecup.competicion.model.EstadoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.FaseTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.FormatoTorneo;
import terminus.co.edu.ufps.codecup.competicion.model.JugadorEquipo;
import terminus.co.edu.ufps.codecup.competicion.model.MultaConfig;
import terminus.co.edu.ufps.codecup.competicion.model.Partido;
import terminus.co.edu.ufps.codecup.competicion.model.SlotPartido;
import terminus.co.edu.ufps.codecup.competicion.model.Torneo;
import terminus.co.edu.ufps.codecup.competicion.repository.EquipoRepository;
import terminus.co.edu.ufps.codecup.competicion.repository.EquipoTorneoRepository;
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
 * Spec 0031: cerrar un partido nunca deja el cuadro trabado ni el torneo en un estado imposible.
 * El W.O. avanza al ganador, las eliminatorias empatadas se definen por penales, la roja se cumple
 * en el partido siguiente, al no apto no se le anota y reabrir corrige el cuadro.
 */
class CierrePartidoSeguroTest extends AuthTestSupport {

    private static final String PARTIDOS = "/api/supercopa/admin/partidos";

    @Autowired EquipoRepository equipoRepository;
    @Autowired EquipoTorneoRepository equipoTorneoRepository;
    @Autowired JugadorEquipoRepository jugadorEquipoRepository;
    @Autowired MultaRepository multaRepository;
    @Autowired MultaConfigRepository multaConfigRepository;
    @Autowired JdbcTemplate jdbc;

    // ── CA-1: el W.O. avanza el cuadro ──────────────────────────────────

    @Test
    void ca1_woEnEliminatoria_avanzaAlGanador() throws Exception {
        var l = llave();
        wo(l.admin(), l.semi(), l.b()).andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("WO"));

        assertThat(localDe(l.fin())).isEqualTo(l.b().getId());
    }

    @Test
    void ca1_woQueCompletaLosGrupos_llenaLasSemis() throws Exception {
        var torneo = soporteTorneos.save(Torneo.builder()
                .nombre("Grupos " + UUID.randomUUID().toString().substring(0, 8)).edicion(2026)
                .estado(EstadoTorneo.EN_CURSO).formato(FormatoTorneo.GRUPOS_ELIMINATORIAS)
                .numGrupos(2).clasificanPorGrupo(2)
                .build());
        var admin = cuentaConRoles(Rol.JUGADOR);
        hacerAdmin(admin, torneo.getId());
        var a1 = inscribir(torneo);
        var a2 = inscribir(torneo);
        var b1 = inscribir(torneo);
        var b2 = inscribir(torneo);
        var grupoA = partido(torneo, a1, a2, FaseTorneo.GRUPOS, "A", 1);
        var grupoB = partido(torneo, b1, b2, FaseTorneo.GRUPOS, "B", 2);
        var semi1 = partido(torneo, null, null, FaseTorneo.SEMIS, null, 5);
        var semi2 = partido(torneo, null, null, FaseTorneo.SEMIS, null, 6);

        wo(admin, grupoA, a1).andExpect(status().isOk());
        assertThat(localDe(semi1)).isNull();   // falta el grupo B
        wo(admin, grupoB, b2).andExpect(status().isOk());

        // 1A vs 2B y 1B vs 2A.
        assertThat(localDe(semi1)).isEqualTo(a1.getId());
        assertThat(visitanteDe(semi1)).isEqualTo(b1.getId());
        assertThat(localDe(semi2)).isEqualTo(b2.getId());
        assertThat(visitanteDe(semi2)).isEqualTo(a2.getId());
    }

    // ── CA-2: una llave sin definir no revienta ─────────────────────────

    @Test
    void ca2_llaveSinDefinir_409EnEventosAlineacionCerrarYWo() throws Exception {
        var l = llave();
        var fin = l.fin();
        sinEquipos(mvc.perform(post(PARTIDOS + "/{id}/eventos", fin.getId()).header("Authorization", l.admin().bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("personaId", l.jugadorA(), "equipoTorneoId", l.a().getId(), "tipoEvento", "GOL")))));
        sinEquipos(mvc.perform(post(PARTIDOS + "/{id}/alineacion", fin.getId()).header("Authorization", l.admin().bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("personaId", l.jugadorA(), "equipoTorneoId", l.a().getId())))));
        sinEquipos(mvc.perform(post(PARTIDOS + "/{id}/alineacion/add-all", fin.getId())
                .header("Authorization", l.admin().bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("equipoTorneoId", l.a().getId())))));
        sinEquipos(cerrar(l.admin(), fin, null));
        sinEquipos(wo(l.admin(), fin, l.a()));

        assertThat(estadoDe(fin)).isEqualTo("PROGRAMADO");
    }

    // ── CA-3: alinear con un equipo que no juega ────────────────────────

    @Test
    void ca3_alinearConUnEquipoQueNoJuega_409() throws Exception {
        var m = liga();
        var otro = inscribir(m.torneo());
        UUID ajeno = miembro(otro, "Ajeno");

        mvc.perform(post(PARTIDOS + "/{id}/alineacion", m.partido().getId())
                        .header("Authorization", m.admin().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("personaId", ajeno, "equipoTorneoId", otro.getId()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EQUIPO_NO_PARTICIPA"));
        mvc.perform(post(PARTIDOS + "/{id}/alineacion/add-all", m.partido().getId())
                        .header("Authorization", m.admin().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("equipoTorneoId", otro.getId()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EQUIPO_NO_PARTICIPA"));
        mvc.perform(get(PARTIDOS + "/{id}/alineacion", m.partido().getId()).header("Authorization", m.admin().bearer()))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    // ── CA-4: el alineado que quedó suspendido no recibe eventos ────────

    @Test
    void ca4_alineadoQueQuedoSuspendido_noRecibeEventos() throws Exception {
        var m = liga();
        alinear(m.admin(), m.partido(), m.jugadorLocal(), m.local()).andExpect(status().isOk());
        // Después de alinearlo se cerró otro partido donde vio la roja.
        multaRepository.save(Multa.builder()
                .personaId(m.jugadorLocal()).partidoId(UUID.randomUUID())
                .equipoTorneoId(m.local().getId()).torneoId(m.torneo().getId())
                .tipoSancion(TipoSancion.ROJA).monto(BigDecimal.ZERO).estado(EstadoMulta.PAGADA)
                .partidosSuspension(1).partidosSuspensionRestantes(1).habilitadoManual(false)
                .fechaGeneracion(LocalDateTime.now())
                .build());

        evento(m.admin(), m.partido(), m.jugadorLocal(), m.local(), "GOL")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JUGADOR_NO_APTO"));
        planilla(m.admin(), m.partido())
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].alineado", m.jugadorLocal()).value(contains(true)))
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].apto", m.jugadorLocal()).value(contains(false)))
                .andExpect(jsonPath("$.eventos", hasSize(0)));
    }

    // ── CA-5: la roja se cumple en el partido siguiente ─────────────────

    @Test
    void ca5_laRojaSeCumpleEnElPartidoSiguiente() throws Exception {
        var m = liga();
        configurarMultas(m.torneo());
        var segundo = partido(m.torneo(), m.local(), m.visitante(), FaseTorneo.GRUPOS, null, 2);

        alinear(m.admin(), m.partido(), m.jugadorLocal(), m.local()).andExpect(status().isOk());
        evento(m.admin(), m.partido(), m.jugadorLocal(), m.local(), "ROJA").andExpect(status().isOk());
        cerrar(m.admin(), m.partido(), null).andExpect(status().isOk());

        var roja = multaRepository.findByPartidoId(m.partido().getId()).get(0);
        assertThat(roja.getPartidosSuspensionRestantes()).isEqualTo(1);
        planilla(m.admin(), segundo)
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].motivos[*]", m.jugadorLocal())
                        .value(org.hamcrest.Matchers.hasItem("SUSPENSION_ACTIVA")));
        alinear(m.admin(), segundo, m.jugadorLocal(), m.local())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JUGADOR_NO_APTO"));

        // Al jugarse el partido siguiente, la fecha queda cumplida.
        alinear(m.admin(), segundo, m.local().getDelegadoPersonaId(), m.local()).andExpect(status().isOk());
        cerrar(m.admin(), segundo, null).andExpect(status().isOk());
        assertThat(multaRepository.findById(roja.getId()).orElseThrow().getPartidosSuspensionRestantes()).isZero();
    }

    // ── CA-6: al reabrir, la multa del propio partido no cuenta ─────────

    @Test
    void ca6_alReabrir_laMultaDelPropioPartidoNoLoDejaNoApto() throws Exception {
        var m = liga();
        configurarMultas(m.torneo());
        var otroPartido = partido(m.torneo(), m.local(), m.visitante(), FaseTorneo.GRUPOS, null, 2);
        alinear(m.admin(), m.partido(), m.jugadorLocal(), m.local()).andExpect(status().isOk());
        evento(m.admin(), m.partido(), m.jugadorLocal(), m.local(), "AMARILLA").andExpect(status().isOk());
        cerrar(m.admin(), m.partido(), null).andExpect(status().isOk());
        assertThat(multaRepository.findByPartidoId(m.partido().getId()))
                .extracting(Multa::getEstado).containsExactly(EstadoMulta.PENDIENTE);

        reabrir(m.admin(), m.partido()).andExpect(status().isOk());
        planilla(m.admin(), m.partido())
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].apto", m.jugadorLocal()).value(contains(true)));
        evento(m.admin(), m.partido(), m.jugadorLocal(), m.local(), "GOL").andExpect(status().isOk());

        // En otro partido la multa pendiente sí cuenta.
        planilla(m.admin(), otroPartido)
                .andExpect(jsonPath("$.local.jugadores[?(@.personaId == '%s')].apto", m.jugadorLocal()).value(contains(false)));
    }

    // ── CA-7: una eliminatoria empatada se define por penales ───────────

    @Test
    void ca7_empateEnEliminatoria_pidePenales_yAvanzaElGanadorDeLaTanda() throws Exception {
        var l = llave();
        empatar(l);

        cerrar(l.admin(), l.semi(), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FALTAN_PENALES"));
        assertThat(estadoDe(l.semi())).isEqualTo("EN_CURSO");
        cerrar(l.admin(), l.semi(), penales(3, 3))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PENALES_INVALIDOS"));
        cerrar(l.admin(), l.semi(), penales(-1, 2))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PENALES_INVALIDOS"));
        assertThat(localDe(l.fin())).isNull();

        cerrar(l.admin(), l.semi(), penales(4, 3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("FINALIZADO"))
                .andExpect(jsonPath("$.golesLocal").value(1))
                .andExpect(jsonPath("$.golesVisitante").value(1))
                .andExpect(jsonPath("$.penalesLocal").value(4))
                .andExpect(jsonPath("$.penalesVisitante").value(3));
        assertThat(localDe(l.fin())).isEqualTo(l.a().getId());
        planilla(l.admin(), l.semi())
                .andExpect(jsonPath("$.partido.eliminatoria").value(true))
                .andExpect(jsonPath("$.partido.marcador.local").value(1))
                .andExpect(jsonPath("$.partido.marcador.penalesLocal").value(4))
                .andExpect(jsonPath("$.partido.marcador.penalesVisitante").value(3));
    }

    // ── CA-8: penales donde no aplican ──────────────────────────────────

    @Test
    void ca8_penalesDondeNoAplican_409() throws Exception {
        var m = liga();
        cerrar(m.admin(), m.partido(), penales(4, 3))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PENALES_NO_APLICAN"));
        planilla(m.admin(), m.partido()).andExpect(jsonPath("$.partido.eliminatoria").value(false));

        var l = llave();
        alinear(l.admin(), l.semi(), l.jugadorA(), l.a()).andExpect(status().isOk());
        evento(l.admin(), l.semi(), l.jugadorA(), l.a(), "GOL").andExpect(status().isOk());
        cerrar(l.admin(), l.semi(), penales(4, 3))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PENALES_NO_APLICAN"));
        cerrar(l.admin(), l.semi(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.penalesLocal").doesNotExist());
        assertThat(localDe(l.fin())).isEqualTo(l.a().getId());
    }

    // ── CA-9: la final por penales da el campeón ────────────────────────

    @Test
    void ca9_finalPorPenales_daElCampeonAlGanadorDeLaTanda() throws Exception {
        var torneo = torneoDePrueba(EstadoTorneo.EN_CURSO);
        var admin = cuentaConRoles(Rol.JUGADOR);
        hacerAdmin(admin, torneo.getId());
        var a = inscribir(torneo);
        var b = inscribir(torneo);
        var fin = partido(torneo, a, b, FaseTorneo.FINAL, null, 1);
        var l = new Llave(torneo, admin, a, b, a.getDelegadoPersonaId(), b.getDelegadoPersonaId(), fin, null);
        empatar(l);
        cerrar(admin, fin, penales(2, 4)).andExpect(status().isOk());

        mvc.perform(post("/api/supercopa/admin/torneos/{id}/cerrar", torneo.getId()).header("Authorization", admin.bearer()))
                .andExpect(status().isOk());

        var titulos = jdbc.queryForList(
                "select puesto, equipo_torneo_id from competicion.titulos where torneo_id = ?", torneo.getId());
        Map<String, Object> porPuesto = new HashMap<>();
        titulos.forEach(t -> porPuesto.put((String) t.get("puesto"), t.get("equipo_torneo_id")));
        assertThat(porPuesto).containsEntry("CAMPEON", b.getId()).containsEntry("SUBCAMPEON", a.getId());
    }

    // ── CA-10: reabrir corrige el cuadro ────────────────────────────────

    @Test
    void ca10_reabrirEliminatoria_vaciaElCupo_yCorrigeElGanador() throws Exception {
        var l = llave();
        alinear(l.admin(), l.semi(), l.jugadorA(), l.a()).andExpect(status().isOk());
        alinear(l.admin(), l.semi(), l.jugadorB(), l.b()).andExpect(status().isOk());
        String gol = evento(l.admin(), l.semi(), l.jugadorA(), l.a(), "GOL").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        cerrar(l.admin(), l.semi(), null).andExpect(status().isOk());
        assertThat(localDe(l.fin())).isEqualTo(l.a().getId());

        reabrir(l.admin(), l.semi()).andExpect(status().isOk());
        assertThat(localDe(l.fin())).isNull();

        // El gol era del otro equipo: se corrige y gana B.
        mvc.perform(delete(PARTIDOS + "/{id}/eventos/{evento}", l.semi().getId(), objectMapper.readTree(gol).get("id").asText())
                        .header("Authorization", l.admin().bearer()))
                .andExpect(status().isNoContent());
        evento(l.admin(), l.semi(), l.jugadorB(), l.b(), "GOL").andExpect(status().isOk());
        cerrar(l.admin(), l.semi(), null).andExpect(status().isOk());
        assertThat(localDe(l.fin())).isEqualTo(l.b().getId());
    }

    @Test
    void ca10_siguienteEnJuego_409() throws Exception {
        var l = llave();
        wo(l.admin(), l.semi(), l.a()).andExpect(status().isOk());
        var fin = soportePartidos.findById(l.fin().getId()).orElseThrow();
        fin.setEstado(EstadoPartido.EN_CURSO);
        soportePartidos.save(fin);

        reabrir(l.admin(), l.semi())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SIGUIENTE_PARTIDO_EN_JUEGO"));
        assertThat(estadoDe(l.semi())).isEqualTo("WO");
        assertThat(localDe(l.fin())).isEqualTo(l.a().getId());
    }

    // ── CA-11: reabrir un W.O. ──────────────────────────────────────────

    @Test
    void ca11_reabrirUnWo_soloElAdmin() throws Exception {
        var m = liga();
        var arbitro = cuentaConRoles(Rol.JUGADOR);
        hacerArbitro(arbitro, m.torneo().getId(), true);

        wo(arbitro, m.partido(), m.local()).andExpect(status().isOk())
                .andExpect(jsonPath("$.golesLocal").value(3));
        planilla(m.admin(), m.partido()).andExpect(jsonPath("$.puedeReabrir").value(true));
        planilla(arbitro, m.partido()).andExpect(jsonPath("$.puedeReabrir").value(false));
        reabrir(arbitro, m.partido()).andExpect(status().isForbidden());

        reabrir(m.admin(), m.partido())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("PROGRAMADO"))
                .andExpect(jsonPath("$.golesLocal").value(0));
        planilla(m.admin(), m.partido())
                .andExpect(jsonPath("$.editable").value(true))
                .andExpect(jsonPath("$.eventos", hasSize(0)));
    }

    // ── CA-13: el W.O. no cuenta como fecha cumplida (decisión de David) ─

    @Test
    void ca13_elWoNoDescuentaLaSuspension_niAlQueGanaNiAlQuePierde() throws Exception {
        var m = liga();
        var delLocal = suspensionDe(m, m.jugadorLocal(), m.local());
        var delVisitante = suspensionDe(m, m.jugadorVisitante(), m.visitante());

        wo(m.admin(), m.partido(), m.local()).andExpect(status().isOk());

        assertThat(multaRepository.findById(delLocal.getId()).orElseThrow().getPartidosSuspensionRestantes()).isEqualTo(1);
        assertThat(multaRepository.findById(delVisitante.getId()).orElseThrow().getPartidosSuspensionRestantes()).isEqualTo(1);
    }

    // ── Soporte ─────────────────────────────────────────────────────────

    /** Una roja de un partido anterior con una fecha por cumplir. */
    private Multa suspensionDe(Liga m, UUID personaId, EquipoTorneo et) {
        return multaRepository.save(Multa.builder()
                .personaId(personaId).partidoId(UUID.randomUUID())
                .equipoTorneoId(et.getId()).torneoId(m.torneo().getId())
                .tipoSancion(TipoSancion.ROJA).monto(BigDecimal.ZERO).estado(EstadoMulta.PAGADA)
                .partidosSuspension(1).partidosSuspensionRestantes(1).habilitadoManual(false)
                .fechaGeneracion(LocalDateTime.now())
                .build());
    }

    private record Liga(Torneo torneo, Usuario admin, EquipoTorneo local, EquipoTorneo visitante,
                        UUID jugadorLocal, UUID jugadorVisitante, Partido partido) {
    }

    /** Semifinal A vs B cuyo ganador va de local a la final, que todavía no tiene equipos. */
    private record Llave(Torneo torneo, Usuario admin, EquipoTorneo a, EquipoTorneo b,
                         UUID jugadorA, UUID jugadorB, Partido semi, Partido fin) {
    }

    private Liga liga() {
        var torneo = torneoDePrueba(EstadoTorneo.EN_CURSO);
        var admin = cuentaConRoles(Rol.JUGADOR);
        hacerAdmin(admin, torneo.getId());
        var local = inscribir(torneo);
        var visitante = inscribir(torneo);
        UUID jugadorLocal = miembro(local, "Jugador Local");
        UUID jugadorVisitante = miembro(visitante, "Jugador Visitante");
        var partido = partido(torneo, local, visitante, FaseTorneo.GRUPOS, null, 1);
        return new Liga(torneo, admin, local, visitante, jugadorLocal, jugadorVisitante, partido);
    }

    private Llave llave() {
        var torneo = soporteTorneos.save(Torneo.builder()
                .nombre("Llave " + UUID.randomUUID().toString().substring(0, 8)).edicion(2026)
                .estado(EstadoTorneo.EN_CURSO).formato(FormatoTorneo.ELIMINACION_DIRECTA)
                .build());
        var admin = cuentaConRoles(Rol.JUGADOR);
        hacerAdmin(admin, torneo.getId());
        var a = inscribir(torneo);
        var b = inscribir(torneo);
        UUID jugadorA = miembro(a, "Jugador A");
        UUID jugadorB = miembro(b, "Jugador B");
        var fin = partido(torneo, null, null, FaseTorneo.FINAL, null, 2);
        var semi = partido(torneo, a, b, FaseTorneo.SEMIS, null, 1);
        semi.setSiguientePartido(fin);
        semi.setSiguienteSlot(SlotPartido.LOCAL);
        semi = soportePartidos.save(semi);
        return new Llave(torneo, admin, a, b, jugadorA, jugadorB, semi, fin);
    }

    private Partido partido(Torneo torneo, EquipoTorneo local, EquipoTorneo visitante, FaseTorneo fase,
                            String grupo, int dia) {
        return soportePartidos.save(Partido.builder()
                .torneo(torneo).equipoLocalTorneo(local).equipoVisitanteTorneo(visitante)
                .fecha(LocalDateTime.now().plusDays(dia)).estado(EstadoPartido.PROGRAMADO)
                .fase(fase).grupo(grupo).jornada(1)
                .build());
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

    private void configurarMultas(Torneo torneo) {
        multaConfigRepository.save(MultaConfig.builder()
                .torneoId(torneo.getId())
                .montoAmarilla(new BigDecimal("5000")).montoAzul(new BigDecimal("8000")).montoRoja(new BigDecimal("15000"))
                .fechasSuspensionRoja(1)
                .build());
    }

    /** 1-1 en el partido de la llave (la semi, o la final si no hay semi). */
    private void empatar(Llave l) throws Exception {
        alinear(l.admin(), l.semi(), l.jugadorA(), l.a()).andExpect(status().isOk());
        alinear(l.admin(), l.semi(), l.jugadorB(), l.b()).andExpect(status().isOk());
        evento(l.admin(), l.semi(), l.jugadorA(), l.a(), "GOL").andExpect(status().isOk());
        evento(l.admin(), l.semi(), l.jugadorB(), l.b(), "GOL").andExpect(status().isOk());
    }

    private static Map<String, Object> penales(int local, int visitante) {
        return Map.of("penalesLocal", local, "penalesVisitante", visitante);
    }

    private ResultActions evento(Usuario u, Partido p, UUID personaId, EquipoTorneo et, String tipo) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/eventos", p.getId())
                .header("Authorization", u.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("personaId", personaId, "equipoTorneoId", et.getId(), "tipoEvento", tipo))));
    }

    private ResultActions alinear(Usuario u, Partido p, UUID personaId, EquipoTorneo et) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/alineacion", p.getId())
                .header("Authorization", u.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("personaId", personaId, "equipoTorneoId", et.getId()))));
    }

    /** Sin cuerpo si {@code cuerpo} es null, como lo hacen la web vieja y el APK actual. */
    private ResultActions cerrar(Usuario u, Partido p, Map<String, Object> cuerpo) throws Exception {
        var req = post(PARTIDOS + "/{id}/cerrar", p.getId()).header("Authorization", u.bearer());
        if (cuerpo != null) {
            req = req.contentType(MediaType.APPLICATION_JSON).content(json(cuerpo));
        }
        return mvc.perform(req);
    }

    private ResultActions wo(Usuario u, Partido p, EquipoTorneo ganador) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/wo", p.getId())
                .header("Authorization", u.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("ganadorEquipoTorneoId", ganador.getId(), "motivo", "No se presentó"))));
    }

    private ResultActions reabrir(Usuario u, Partido p) throws Exception {
        return mvc.perform(post(PARTIDOS + "/{id}/reabrir", p.getId()).header("Authorization", u.bearer()));
    }

    private ResultActions planilla(Usuario u, Partido p) throws Exception {
        return mvc.perform(get("/api/supercopa/arbitro/partidos/{id}/planilla", p.getId())
                        .header("Authorization", u.bearer()))
                .andExpect(status().isOk());
    }

    private static void sinEquipos(ResultActions r) throws Exception {
        r.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PARTIDO_SIN_EQUIPOS"));
    }

    private UUID localDe(Partido p) {
        return jdbc.queryForObject("select equipo_local_torneo_id from competicion.partidos where id = ?",
                UUID.class, p.getId());
    }

    private UUID visitanteDe(Partido p) {
        return jdbc.queryForObject("select equipo_visitante_torneo_id from competicion.partidos where id = ?",
                UUID.class, p.getId());
    }

    private String estadoDe(Partido p) {
        return jdbc.queryForObject("select estado from competicion.partidos where id = ?", String.class, p.getId());
    }
}
