package co.edu.icesi.ami.distribuida.dominio;

/** Estado que la consola pinta para cada transformador. */
public enum EstadoOperativo {
    SIN_DATOS,
    NORMAL,
    /** Ultimo evento fue VOLTAGE_DIP u OVERLOAD. */
    ALERTA,
    /** Tiene alarmas criticas sin normalizar (LAST_GASP o TAMPER). */
    CRITICO
}
