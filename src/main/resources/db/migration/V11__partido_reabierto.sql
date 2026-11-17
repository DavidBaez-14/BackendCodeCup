-- ═════════════════════════════════════════════════════════════════════════════
-- V11 · Partido reabierto (spec 0030)
--
-- El admin del torneo puede reabrir un partido cerrado para corregir la planilla y
-- volver a cerrarlo. La marca evita que el segundo cierre descuente otra vez las
-- fechas de suspensión, que ya se descontaron en el primero.
-- ═════════════════════════════════════════════════════════════════════════════

alter table competicion.partidos add column reabierto boolean not null default false;
