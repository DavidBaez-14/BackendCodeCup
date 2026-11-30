package terminus.co.edu.ufps.codecup.competicion.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import terminus.co.edu.ufps.codecup.shared.error.ApiException;
import terminus.co.edu.ufps.codecup.shared.error.ResourceNotFoundException;
import terminus.co.edu.ufps.codecup.identidad.api.PersonaResumen;
import terminus.co.edu.ufps.codecup.identidad.api.DirectorioPersonas;
import terminus.co.edu.ufps.codecup.competicion.dto.admin.*;
import terminus.co.edu.ufps.codecup.competicion.model.*;
import terminus.co.edu.ufps.codecup.competicion.repository.*;

import lombok.extern.slf4j.Slf4j;
import java.util.List;
import java.util.UUID;
import terminus.co.edu.ufps.codecup.finanzas.service.MultaService;

@Slf4j
@Service
@RequiredArgsConstructor
public class PartidoAdminService {

    private final PartidoRepository partidoRepo;
    private final EventoPartidoRepository eventoRepo;
    private final PartidoJugadorRepository partidoJugadorRepo;
    private final EquipoTorneoRepository equipoTorneoRepo;
    private final JugadorEquipoRepository jugadorEquipoRepo;
    private final DirectorioPersonas directorioPersonas;
    private final FixtureService fixtureService;
    private final BracketAutoFillService bracketAutoFillService;
    private final terminus.co.edu.ufps.codecup.finanzas.service.MultaService multaService;
    private final terminus.co.edu.ufps.codecup.competicion.repository.PartidoArbitroRepository partidoArbitroRepo;
    private final ResultadoPartido resultado;

    @Transactional(readOnly = true)
    public List<PartidoAdminDTO> listarPorTorneo(UUID torneoId) {
        return partidoRepo.findByTorneoIdOrderByFechaAsc(torneoId)
                .stream()
                .map(this::toPartidoDTO)
                .toList();
    }

    // ── Eventos ─────────────────────────────────────────────────

    @Transactional
    public EventoDTO crearEvento(UUID partidoId, EventoRequest req) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            throw new RuntimeException("No se pueden agregar eventos a un partido cerrado.");
        }
        if (partido.getEstado() == EstadoPartido.DESCANSO) {
            throw new RuntimeException("Este partido quedo en DESCANSO porque un equipo fue descalificado.");
        }
        if (req.getPersonaId() == null) {
            throw new RuntimeException("El jugador (personaId) es obligatorio.");
        }
        if (req.getEquipoTorneoId() == null) {
            throw new RuntimeException("El equipo (equipoTorneoId) es obligatorio.");
        }
        TipoEvento tipo;
        try {
            tipo = TipoEvento.valueOf(req.getTipoEvento());
        } catch (Exception e) {
            throw new RuntimeException("Tipo de evento invalido. Valores validos: GOL, AMARILLA, AZUL, ROJA.");
        }

        exigirEquipos(partido);
        UUID personaId = req.getPersonaId();
        directorioPersonas.buscar(personaId)
                .orElseThrow(() -> new ResourceNotFoundException("Jugador no encontrado."));
        var equipoTorneo = equipoTorneoRepo.findById(req.getEquipoTorneoId())
                .orElseThrow(() -> new ResourceNotFoundException("Equipo del torneo no encontrado."));
        exigirQueJuegue(partido, equipoTorneo);

        // Spec 0030: solo se le anota a quien está alineado con ese equipo y sigue en la cancha.
        boolean alineado = partidoJugadorRepo.findByPartidoIdAndPersonaId(partidoId, personaId)
                .map(pj -> Boolean.TRUE.equals(pj.getJugo())
                        && pj.getEquipoTorneo().getId().equals(equipoTorneo.getId()))
                .orElse(false);
        if (!alineado) {
            throw ApiException.conflict("JUGADOR_NO_ALINEADO",
                    "Ese jugador no está en la alineación de su equipo. Alinéalo antes de anotarle algo.");
        }
        if (eventoRepo.existsByPartidoIdAndPersonaIdAndTipoEventoIn(partidoId, personaId, TipoEvento.EXPULSAN)) {
            throw ApiException.conflict("JUGADOR_EXPULSADO",
                    "Ese jugador ya fue expulsado de este partido: no se le puede anotar nada más.");
        }
        // Spec 0031: quien quedó suspendido o debe una multa después de alinearlo tampoco juega.
        exigirApto(partido, personaId);

        Integer max = eventoRepo.findMaxOrdenByPartidoId(partidoId);
        int orden = (max == null ? 0 : max) + 1;

        var evento = EventoPartido.builder()
                .partido(partido)
                .personaId(personaId)
                .equipoTorneo(equipoTorneo)
                .tipoEvento(tipo)
                .orden(orden)
                .build();
        eventoRepo.save(evento);

        if (tipo == TipoEvento.GOL) {
            var pj = partidoJugadorRepo.findByPartidoIdAndPersonaId(partidoId, personaId)
                    .orElseGet(() -> PartidoJugador.builder()
                            .partido(partido)
                            .personaId(personaId)
                            .equipoTorneo(equipoTorneo)
                            .jugo(true)
                            .goles(0)
                            .build());
            pj.setGoles((pj.getGoles() == null ? 0 : pj.getGoles()) + 1);
            partidoJugadorRepo.save(pj);
        }

        if (partido.getEstado() == EstadoPartido.PROGRAMADO) {
            partido.setEstado(EstadoPartido.EN_CURSO);
            partidoRepo.save(partido);
        }

        return toEventoDTO(evento);
    }

    @Transactional(readOnly = true)
    public List<EventoDTO> listarEventos(UUID partidoId) {
        partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        return eventoRepo.findByPartidoIdOrderByOrdenAsc(partidoId)
                .stream()
                .map(this::toEventoDTO)
                .toList();
    }

    @Transactional
    public void eliminarEvento(UUID partidoId, UUID eventoId) {
        var evento = eventoRepo.findById(eventoId)
                .orElseThrow(() -> new ResourceNotFoundException("Evento no encontrado."));
        if (!evento.getPartido().getId().equals(partidoId)) {
            throw new RuntimeException("El evento no pertenece al partido indicado.");
        }
        if (evento.getTipoEvento() == TipoEvento.GOL) {
            var pj = partidoJugadorRepo.findByPartidoIdAndPersonaId(partidoId, evento.getPersonaId())
                    .orElse(null);
            if (pj != null && pj.getGoles() != null && pj.getGoles() > 0) {
                pj.setGoles(pj.getGoles() - 1);
                partidoJugadorRepo.save(pj);
            }
        }
        eventoRepo.delete(evento);
    }

    /** Spec 0031: {@code req} es opcional; sin él se cierra como antes (CA-12). */
    @Transactional
    public PartidoAdminDTO cerrarPartido(UUID partidoId, CerrarPartidoRequest req) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            return toPartidoDTO(partido);
        }
        if (partido.getEstado() == EstadoPartido.DESCANSO) {
            throw new RuntimeException("Este partido quedo en DESCANSO y no puede cerrarse con resultado.");
        }
        exigirEquipos(partido);
        // Spec 0031: se valida antes de tocar nada; si faltan los penales, el partido sigue abierto.
        resolverPenales(partido, req);
        asegurarParticipantes(partido, partido.getEquipoLocalTorneo());
        asegurarParticipantes(partido, partido.getEquipoVisitanteTorneo());
        partido.setEstado(EstadoPartido.FINALIZADO);
        partidoRepo.save(partido);

        // Auto-avance en bracket eliminatorio: el ganador por goles o, si hubo empate, por penales.
        avanzarEnElCuadro(partido, resultado.ganador(partido));

        // Generar multas automaticas si no es WO ni DESCANSO ni SIN_PAGO_ARBITRAJE
        if (partido.getEstado() != EstadoPartido.WO
                && partido.getEstado() != EstadoPartido.DESCANSO
                && partido.getTipoCierre() == null) {
            try {
                multaService.generarPorPartido(partido.getId());
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(PartidoAdminService.class)
                        .error("Multa gen fallo para partido {}: {}", partido.getId(), e.getMessage(), e);
            }
        }

        // Decrementar suspensiones de ambos equipos si el partido finalizo normalmente.
        // Spec 0031: sin contar las que nacieron en este partido; la roja se cumple desde el siguiente.
        if (partido.getEstado() == EstadoPartido.FINALIZADO && partido.getTipoCierre() == null
                && !Boolean.TRUE.equals(partido.getReabierto())) {
            try {
                multaService.decrementarSuspensiones(partido.getEquipoLocalTorneo().getId(), partido.getId());
                multaService.decrementarSuspensiones(partido.getEquipoVisitanteTorneo().getId(), partido.getId());
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(PartidoAdminService.class)
                        .error("Decremento de suspension fallo para partido {}: {}", partido.getId(), e.getMessage(), e);
            }
        }

        poblarEliminatoriasSiTerminanLosGrupos(partido);

        return toPartidoDTO(partido);
    }

    /**
     * Spec 0031: una eliminatoria empatada se define por penales (los del cuerpo o, si se reabrió,
     * los que ya tenía). Fuera de ese caso no se aceptan y los que hubiera se borran.
     */
    private void resolverPenales(Partido partido, CerrarPartidoRequest req) {
        Integer local = req == null ? null : req.getPenalesLocal();
        Integer visitante = req == null ? null : req.getPenalesVisitante();
        boolean enviados = local != null || visitante != null;
        boolean empate = resultado.goles(partido, partido.getEquipoLocalTorneo())
                == resultado.goles(partido, partido.getEquipoVisitanteTorneo());

        if (!ResultadoPartido.esEliminatoria(partido) || !empate) {
            if (enviados) {
                throw ApiException.conflict("PENALES_NO_APLICAN",
                        "Los penales solo se anotan cuando una eliminatoria termina empatada.");
            }
            partido.setPenalesLocal(null);
            partido.setPenalesVisitante(null);
            return;
        }
        if (!enviados) {
            local = partido.getPenalesLocal();
            visitante = partido.getPenalesVisitante();
        }
        if (local == null || visitante == null) {
            throw ApiException.conflict("FALTAN_PENALES",
                    "El partido terminó empatado y es de eliminatoria: anota cómo quedó la tanda de penales.");
        }
        if (local < 0 || visitante < 0 || local.equals(visitante)) {
            throw ApiException.badRequest("PENALES_INVALIDOS", "La tanda de penales tiene que tener un ganador.");
        }
        partido.setPenalesLocal(local);
        partido.setPenalesVisitante(visitante);
    }

    /** El ganador pasa al partido siguiente del cuadro, si lo hay. */
    private void avanzarEnElCuadro(Partido partido, EquipoTorneo ganador) {
        if (partido.getSiguientePartido() != null && ganador != null) {
            fixtureService.avanzarGanador(partido, ganador);
        }
    }

    /**
     * Si el partido es de fase GRUPOS, intenta poblar el cuadro. Try/catch defensivo: si falla, no
     * rompe el cierre del partido.
     */
    private void poblarEliminatoriasSiTerminanLosGrupos(Partido partido) {
        if (partido.getFase() == FaseTorneo.GRUPOS && partido.getTorneo() != null) {
            try {
                bracketAutoFillService.poblarSiFaseGruposCompleta(partido.getTorneo().getId());
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(PartidoAdminService.class)
                        .error("Auto-fill bracket fallo para torneo {}: {}",
                                partido.getTorneo().getId(), ex.getMessage(), ex);
            }
        }
    }

    // ── Alineación ─────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<PartidoJugadorDTO> listarAlineacion(UUID partidoId) {
        partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        return partidoJugadorRepo.findByPartidoId(partidoId)
                .stream()
                .map(this::toPartidoJugadorDTO)
                .toList();
    }

    @Transactional
    public void agregarJugador(UUID partidoId, UUID personaId, UUID equipoTorneoId) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            throw new RuntimeException("No se puede modificar la alineacion de un partido cerrado.");
        }
        exigirEquipos(partido);
        var equipoTorneo = equipoTorneoRepo.findById(equipoTorneoId)
                .orElseThrow(() -> new ResourceNotFoundException("Equipo del torneo no encontrado."));
        exigirQueJuegue(partido, equipoTorneo);
        directorioPersonas.buscar(personaId)
                .orElseThrow(() -> new ResourceNotFoundException("Jugador no encontrado."));
        exigirApto(partido, personaId);

        var existente = partidoJugadorRepo.findByPartidoIdAndPersonaId(partidoId, personaId);
        if (existente.isPresent()) {
            var pj = existente.get();
            pj.setJugo(true);
            partidoJugadorRepo.save(pj);
        } else {
            partidoJugadorRepo.save(PartidoJugador.builder()
                    .partido(partido)
                    .personaId(personaId)
                    .equipoTorneo(equipoTorneo)
                    .jugo(true)
                    .goles(0)
                    .build());
        }
    }

    @Transactional
    public void quitarJugador(UUID partidoId, UUID personaId) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            throw new RuntimeException("No se puede modificar la alineacion de un partido cerrado.");
        }
        var pj = partidoJugadorRepo.findByPartidoIdAndPersonaId(partidoId, personaId)
                .orElseThrow(() -> new ResourceNotFoundException("El jugador no esta en la alineacion."));
        // Spec 0030: con algo anotado no sale de la alineación; primero se quitan sus eventos.
        if (eventoRepo.existsByPartidoIdAndPersonaId(partidoId, personaId)) {
            throw ApiException.conflict("JUGADOR_CON_EVENTOS",
                    "Ese jugador ya tiene eventos en este partido. Quítalos antes de sacarlo de la alineación.");
        }
        partidoJugadorRepo.delete(pj);
    }

    @Transactional
    public void agregarTodosJugadores(UUID partidoId, UUID equipoTorneoId) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            throw new RuntimeException("No se puede modificar la alineacion de un partido cerrado.");
        }
        exigirEquipos(partido);
        var equipoTorneo = equipoTorneoRepo.findById(equipoTorneoId)
                .orElseThrow(() -> new ResourceNotFoundException("Equipo del torneo no encontrado."));
        exigirQueJuegue(partido, equipoTorneo);
        var miembros = jugadorEquipoRepo.findByEquipoTorneoIdOrderByFechaInicioAsc(equipoTorneoId);
        for (var je : miembros) {
            if (je.getEstado() != EstadoMembresia.ACTIVO) continue;
            // Spec 0030: "alinear a todos" no se salta la regla de quién puede jugar.
            if (!elegibilidadEn(partido, je.getPersonaId()).apto()) continue;
            var existente = partidoJugadorRepo.findByPartidoIdAndPersonaId(partidoId, je.getPersonaId());
            if (existente.isEmpty()) {
                partidoJugadorRepo.save(PartidoJugador.builder()
                        .partido(partido)
                        .personaId(je.getPersonaId())
                        .equipoTorneo(equipoTorneo)
                        .jugo(true)
                        .goles(0)
                        .build());
            } else {
                var pj = existente.get();
                pj.setJugo(true);
                partidoJugadorRepo.save(pj);
            }
        }
    }

    // ── WalkOver / Cancelar ────────────────────────────────────

    @Transactional
    public PartidoAdminDTO declararWO(UUID partidoId, UUID ganadorEquipoTorneoId, String motivo) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            throw new RuntimeException("El partido ya esta cerrado.");
        }

        exigirEquipos(partido);
        if (ganadorEquipoTorneoId == null) {
            throw new RuntimeException("Indica qué equipo gana por W.O. (ganadorEquipoTorneoId).");
        }
        var ganador = equipoTorneoRepo.findById(ganadorEquipoTorneoId)
                .orElseThrow(() -> new ResourceNotFoundException("Equipo del torneo no encontrado."));
        exigirQueJuegue(partido, ganador);

        // Limpiar eventos previos
        eventoRepo.deleteAll(eventoRepo.findByPartidoIdOrderByOrdenAsc(partidoId));

        // Crear goles de WO: 3-0
        for (int i = 0; i < 3; i++) {
            eventoRepo.save(EventoPartido.builder()
                    .partido(partido)
                    .personaId(null)
                    .equipoTorneo(ganador)
                    .tipoEvento(TipoEvento.GOL)
                    .orden(i + 1)
                    .build());
        }

        partido.setEstado(EstadoPartido.WO);
        partido.setPenalesLocal(null);
        partido.setPenalesVisitante(null);
        partidoRepo.save(partido);

        limpiarAlineacion(partidoId);

        // Spec 0031: igual que al cerrar, el ganador avanza y, si era el último de grupos, se arma
        // el cuadro. Sin multas ni descuento de suspensiones, como antes.
        avanzarEnElCuadro(partido, ganador);
        poblarEliminatoriasSiTerminanLosGrupos(partido);

        return toPartidoDTO(partido);
    }

    @Transactional
    public void cancelarPartido(UUID partidoId, String motivo) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            throw new RuntimeException("No se puede cancelar un partido ya cerrado.");
        }
        partido.setEstado(EstadoPartido.APLAZADO);
        partidoRepo.save(partido);
    }

    @Transactional
    public PartidoAdminDTO cerrarSinPagoArbitraje(UUID partidoId, String motivo, UUID equipoNoPagoTorneoId) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() == EstadoPartido.FINALIZADO || partido.getEstado() == EstadoPartido.WO) {
            throw new RuntimeException("El partido ya esta cerrado.");
        }

        // Limpiar eventos previos y alineacion
        eventoRepo.deleteAll(eventoRepo.findByPartidoIdOrderByOrdenAsc(partidoId));
        limpiarAlineacion(partidoId);

        partido.setEstado(EstadoPartido.FINALIZADO);
        partido.setTipoCierre("SIN_PAGO_ARBITRAJE");
        partidoRepo.save(partido);

        log.warn("Partido {} cerrado SIN_PAGO_ARBITRAJE. motivo={}, equipoNoPago={}",
                partidoId, motivo, equipoNoPagoTorneoId);

        return toPartidoDTO(partido);
    }

    @Transactional
    public PartidoAdminDTO reabrirPartido(UUID partidoId) {
        var partido = partidoRepo.findById(partidoId)
                .orElseThrow(() -> new ResourceNotFoundException("Partido no encontrado."));
        if (partido.getEstado() != EstadoPartido.FINALIZADO && partido.getEstado() != EstadoPartido.WO) {
            throw new RuntimeException("Solo se puede reabrir un partido FINALIZADO o con W.O.");
        }
        // Spec 0031: en eliminatoria, el resultado solo se cambia si el partido siguiente no empezó;
        // su cupo se vacía y al volver a cerrar lo ocupa el ganador correcto.
        var siguiente = partido.getSiguientePartido();
        if (siguiente != null) {
            boolean empezo = (siguiente.getEstado() != EstadoPartido.PROGRAMADO
                    && siguiente.getEstado() != EstadoPartido.APLAZADO)
                    || eventoRepo.existsByPartidoId(siguiente.getId())
                    || partidoJugadorRepo.existsByPartidoId(siguiente.getId());
            if (empezo) {
                throw ApiException.conflict("SIGUIENTE_PARTIDO_EN_JUEGO",
                        "El partido siguiente de la llave ya empezó: ya no se puede cambiar este resultado.");
            }
            fixtureService.liberarCupo(partido);
        }
        if (partido.getEstado() == EstadoPartido.WO) {
            // El W.O. nunca descontó suspensiones: vuelve a jugarse como un partido nuevo.
            eventoRepo.deleteAll(eventoRepo.findByPartidoIdOrderByOrdenAsc(partidoId));
            partido.setEstado(EstadoPartido.PROGRAMADO);
        } else {
            partido.setEstado(EstadoPartido.EN_CURSO);
            partido.setReabierto(true);
        }
        partidoRepo.save(partido);
        log.info("[AUDIT][PARTIDO_REABIERTO] partido={}", partidoId);
        return toPartidoDTO(partido);
    }

    // ── Privados ───────────────────────────────────────────────

    /** Spec 0031: un partido de una llave que todavía no se define no se opera. */
    private static void exigirEquipos(Partido partido) {
        if (partido.getEquipoLocalTorneo() == null || partido.getEquipoVisitanteTorneo() == null) {
            throw ApiException.conflict("PARTIDO_SIN_EQUIPOS",
                    "Este partido todavía no tiene sus dos equipos: se juega cuando se defina la llave.");
        }
    }

    /** Spec 0031: el equipo tiene que ser uno de los dos del partido. Llamar después de {@link #exigirEquipos}. */
    private static void exigirQueJuegue(Partido partido, EquipoTorneo equipoTorneo) {
        if (!equipoTorneo.getId().equals(partido.getEquipoLocalTorneo().getId())
                && !equipoTorneo.getId().equals(partido.getEquipoVisitanteTorneo().getId())) {
            throw ApiException.conflict("EQUIPO_NO_PARTICIPA", "Ese equipo no juega este partido.");
        }
    }

    /** Spec 0031: si tiene una suspensión o una multa pendiente (de otro partido), no juega. */
    private void exigirApto(Partido partido, UUID personaId) {
        var el = elegibilidadEn(partido, personaId);
        if (!el.apto()) {
            throw ApiException.conflict("JUGADOR_NO_APTO",
                    "Ese jugador no puede jugar este partido (" + el.formatMotivos()
                            + "). Sácalo de la alineación.");
        }
    }

    /** Spec 0031: dentro de un partido no cuentan las multas que nacieron en ese mismo partido. */
    private MultaService.ElegibilidadDTO elegibilidadEn(Partido partido, UUID personaId) {
        return multaService.consultarElegibilidadEnPartido(personaId, partido.getTorneo().getId(), partido.getId());
    }

    /**
     * Si al equipo no se le pasó lista, al cerrar se da por jugado a todo su plantel (como antes).
     * Spec 0030: si ya tiene alineación, se respeta: quien no se alineó no jugó.
     */
    private void asegurarParticipantes(Partido partido, EquipoTorneo equipoTorneo) {
        if (partidoJugadorRepo.existsByPartidoIdAndEquipoTorneoIdAndJugoTrue(partido.getId(), equipoTorneo.getId())) {
            return;
        }
        var miembros = jugadorEquipoRepo.findByEquipoTorneoIdOrderByFechaInicioAsc(equipoTorneo.getId());
        for (var je : miembros) {
            if (je.getEstado() != EstadoMembresia.ACTIVO) continue;
            var existente = partidoJugadorRepo.findByPartidoIdAndPersonaId(partido.getId(), je.getPersonaId());
            if (existente.isEmpty()) {
                partidoJugadorRepo.save(PartidoJugador.builder()
                        .partido(partido)
                        .personaId(je.getPersonaId())
                        .equipoTorneo(equipoTorneo)
                        .jugo(true)
                        .goles(0)
                        .build());
            }
        }
    }

    private void limpiarAlineacion(UUID partidoId) {
        var alineacion = partidoJugadorRepo.findByPartidoId(partidoId);
        partidoJugadorRepo.deleteAll(alineacion);
    }

    private PartidoJugadorDTO toPartidoJugadorDTO(PartidoJugador pj) {
        var persona = directorioPersonas.buscar(pj.getPersonaId()).orElse(null);
        return PartidoJugadorDTO.builder()
                .id(pj.getId())
                .personaId(pj.getPersonaId())
                .numeroDocumento(persona != null ? persona.numeroDocumento() : null)
                .jugadorNombre(nombreEnTorneo(persona, pj.getPersonaId(),
                        pj.getEquipoTorneo().getTorneo().getId()))
                .equipoTorneoId(pj.getEquipoTorneo().getId())
                .equipoNombre(pj.getEquipoTorneo().getEquipo().getNombre())
                .goles(pj.getGoles())
                .jugo(pj.getJugo())
                .build();
    }

    public PartidoAdminDTO toPartidoDTO(Partido p) {
        var local = p.getEquipoLocalTorneo();
        var visitante = p.getEquipoVisitanteTorneo();
        long golesLocal = local == null ? 0 : eventoRepo.countByPartidoIdAndEquipoTorneoIdAndTipoEvento(
                p.getId(), local.getId(), TipoEvento.GOL);
        long golesVisitante = visitante == null ? 0 : eventoRepo.countByPartidoIdAndEquipoTorneoIdAndTipoEvento(
                p.getId(), visitante.getId(), TipoEvento.GOL);
        return PartidoAdminDTO.builder()
                .id(p.getId())
                .fecha(p.getFecha())
                .estado(p.getEstado().name())
                .localEquipoTorneoId(local != null ? local.getId() : null)
                .localNombre(local != null ? local.getEquipo().getNombre() : null)
                .visitanteEquipoTorneoId(visitante != null ? visitante.getId() : null)
                .visitanteNombre(visitante != null ? visitante.getEquipo().getNombre() : null)
                .golesLocal((int) golesLocal)
                .golesVisitante((int) golesVisitante)
                .penalesLocal(p.getPenalesLocal())
                .penalesVisitante(p.getPenalesVisitante())
                .fase(p.getFase() != null ? p.getFase().name() : null)
                .jornada(p.getJornada())
                .grupo(p.getGrupo())
                .torneoId(p.getTorneo() != null ? p.getTorneo().getId() : null)
                .lugar(p.getLugar())
                .arbitros(arbitrosDe(p))
                .build();
    }

    private java.util.List<terminus.co.edu.ufps.codecup.competicion.dto.arbitro.ArbitroAsignadoDTO> arbitrosDe(Partido p) {
        if (p.getId() == null) return java.util.List.of();
        var asignados = partidoArbitroRepo.findByPartidoIdOrderByAsignadoEnAsc(p.getId());
        if (asignados.isEmpty()) return java.util.List.of();
        var nombres = directorioPersonas.nombresDeCuentas(asignados.stream()
                .map(terminus.co.edu.ufps.codecup.competicion.model.PartidoArbitro::getCuentaId).toList());
        return asignados.stream()
                .map(pa -> new terminus.co.edu.ufps.codecup.competicion.dto.arbitro.ArbitroAsignadoDTO(
                        pa.getCuentaId(), nombres.get(pa.getCuentaId()), pa.getAsignadoEn()))
                .toList();
    }

    private EventoDTO toEventoDTO(EventoPartido e) {
        return EventoDTO.builder()
                .id(e.getId())
                .orden(e.getOrden())
                .personaId(e.getPersonaId())
                .jugadorNombre(resolverNombreReal(e))
                .equipoTorneoId(e.getEquipoTorneo().getId())
                .equipoNombre(e.getEquipoTorneo().getEquipo().getNombre())
                .tipoEvento(e.getTipoEvento().name())
                .createdAt(e.getCreatedAt())
                .build();
    }

    private String resolverNombreReal(EventoPartido e) {
        if (e.getPersonaId() == null) return null; // goles de W.O.
        return nombreEnTorneo(directorioPersonas.buscar(e.getPersonaId()).orElse(null),
                e.getPersonaId(), e.getEquipoTorneo().getTorneo().getId());
    }

    /**
     * Spec 0018: el nombre registrado gana, porque lo decide la persona. Si no tiene
     * cuenta, el snapshot del torneo (lo que escribio el delegado al agregarlo); y si
     * tampoco hay snapshot, el nombre de la persona (spec 0022).
     */
    private String nombreEnTorneo(PersonaResumen persona, UUID personaId, UUID torneoId) {
        if (persona != null && persona.tieneCuenta()) return persona.nombreCompleto();
        return jugadorEquipoRepo
                .findByPersonaIdAndTorneoId(personaId, torneoId)
                .map(JugadorEquipo::getNombreSnapshot)
                .filter(s -> s != null && !s.isBlank())
                .orElse(persona != null ? persona.nombreCompleto() : null);
    }
}
