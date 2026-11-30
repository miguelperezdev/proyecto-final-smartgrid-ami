package co.edu.icesi.ami.distribuida.dominio;

/**
 * Codigos de evento del contrato R12.
 * El codigo numerico es el que se guarda en la base de datos; no cambiarlo sin migrar los datos.
 */
public enum CodigoEvento {
    NORMAL(0, false),
    VOLTAGE_DIP(1, false),
    OVERLOAD(2, false),
    LAST_GASP(3, true),
    TAMPER(4, true);

    private final short codigo;
    private final boolean critico;

    CodigoEvento(int codigo, boolean critico) {
        this.codigo = (short) codigo;
        this.critico = critico;
    }

    public short codigo() {
        return codigo;
    }

    /** LAST_GASP y TAMPER son criticos: generan alarma y el emisor los reintenta hasta recibir ACK. */
    public boolean esCritico() {
        return critico;
    }

    /** VOLTAGE_DIP y OVERLOAD ponen el transformador en alerta sin abrir alarma. */
    public boolean esAnomalia() {
        return this == VOLTAGE_DIP || this == OVERLOAD;
    }

    public static CodigoEvento desdeCodigo(int codigo) {
        for (CodigoEvento e : values()) {
            if (e.codigo == codigo) {
                return e;
            }
        }
        throw new IllegalArgumentException("Codigo de evento desconocido: " + codigo);
    }
}
