package co.edu.icesi.ami.distribuida.dominio;

/** Ciclo de vida de una alarma: ABIERTA -> ATENDIDA -> NORMALIZADA. */
public enum EstadoAlarma {
    ABIERTA,
    ATENDIDA,
    NORMALIZADA;

    /** Una alarma cuenta como pendiente mientras no este normalizada. */
    public boolean pendiente() {
        return this != NORMALIZADA;
    }

    public boolean puedePasarA(EstadoAlarma siguiente) {
        return switch (this) {
            case ABIERTA -> siguiente == ATENDIDA || siguiente == NORMALIZADA;
            case ATENDIDA -> siguiente == NORMALIZADA;
            case NORMALIZADA -> false;
        };
    }
}
