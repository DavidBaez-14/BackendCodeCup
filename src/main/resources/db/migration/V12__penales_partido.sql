-- ═════════════════════════════════════════════════════════════════════════════
-- V12 · Penales en eliminatoria (spec 0031)
--
-- Un partido de eliminatoria que termina empatado se define por penales. El
-- árbitro, o el admin al revisar la planilla física, anota cómo quedó la tanda;
-- se muestra como "1-1 (4-3 pen.)". Null cuando el partido no fue a penales.
-- ═════════════════════════════════════════════════════════════════════════════

alter table competicion.partidos add column penales_local integer;
alter table competicion.partidos add column penales_visitante integer;
