package terminus.co.edu.ufps.codecup.competicion.model;

public enum TipoEvento {
    GOL,
    AMARILLA,
    AZUL,
    ROJA;

    /** Spec 0030: tarjetas que sacan al jugador del partido. Después de una, no se le anota nada más. */
    public static final java.util.Set<TipoEvento> EXPULSAN = java.util.Set.of(AZUL, ROJA);
}
